"""Authentication and authorization primitives.

Every request is authenticated with a Firebase ID token. Tenant (organizationId) and role come from
custom claims that only this backend sets, so a client cannot elevate itself. Authorization is
enforced here and again in each module — never only at the gateway.
"""

import logging
import threading
import time
from collections.abc import Callable
from dataclasses import dataclass
from enum import StrEnum
from typing import Annotated, Protocol

from fastapi import Depends, HTTPException, Request, status
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer

logger = logging.getLogger(__name__)


class Role(StrEnum):
    SUPER_ADMIN = "super_admin"
    COMPANY_ADMIN = "company_admin"
    OPERATIONS_MANAGER = "operations_manager"
    TEAM_LEADER = "team_leader"
    FIELD_TECHNICIAN = "field_technician"
    CUSTOMER = "customer"


@dataclass(frozen=True)
class Principal:
    uid: str
    email: str | None
    organization_id: str | None
    role: Role | None

    def require_organization(self) -> str:
        if not self.organization_id:
            raise HTTPException(status.HTTP_403_FORBIDDEN, "User is not a member of an organization")
        return self.organization_id


class TokenVerifier(Protocol):
    def verify(self, id_token: str) -> dict: ...


class FirebaseTokenVerifier:
    """Verifies Firebase ID tokens with firebase-admin (signature, expiry, audience, revocation).

    The signature is checked locally on every request. The revocation / disabled-account check needs a
    network call to Firebase, so its answer is cached per user for [revocation_ttl_seconds]: a revoked
    session or disabled account stops working within that window instead of costing a round trip
    on every request (a dashboard fires several requests at once).
    """

    def __init__(self, project_id: str, revocation_ttl_seconds: float = 300) -> None:
        from app.core.firebase import ensure_firebase_app

        ensure_firebase_app(project_id)
        self._ttl = revocation_ttl_seconds
        self._lock = threading.Lock()
        # uid -> (checked_at monotonic, tokens_valid_after epoch seconds, disabled, custom claims)
        self._users: dict[str, tuple[float, float, bool, dict | None]] = {}

    def verify(self, id_token: str) -> dict:
        from firebase_admin import auth

        claims = auth.verify_id_token(id_token, check_revoked=False)
        valid_after, disabled, current = self._revocation_state(claims["uid"])
        if disabled:
            raise auth.UserDisabledError("User is disabled")
        if claims.get("iat", 0) < valid_after:
            raise auth.RevokedIdTokenError("Token has been revoked")
        if current and "role" in current:
            # A role changed in Settings applies within the cache window, without waiting up to an
            # hour for the client's token to be refreshed with the new claims.
            claims = {**claims, "role": current["role"], "org": current.get("org", claims.get("org"))}
        return claims

    def forget(self, uid: str) -> None:
        """Drop the cached state, e.g. right after this instance changed the user's role."""
        with self._lock:
            self._users.pop(uid, None)

    def _revocation_state(self, uid: str) -> tuple[float, bool, dict | None]:
        from firebase_admin import auth

        now = time.monotonic()
        with self._lock:
            cached = self._users.get(uid)
        if cached and now - cached[0] < self._ttl:
            return cached[1], cached[2], cached[3]
        try:
            user = auth.get_user(uid)
        except auth.UserNotFoundError:
            raise
        except Exception:  # noqa: BLE001 - Firebase unreachable: the signature was still verified locally
            logger.warning("Revocation check unavailable; using last known state")
            return (cached[1], cached[2], cached[3]) if cached else (0.0, False, None)
        valid_after = (user.tokens_valid_after_timestamp or 0) / 1000
        current = getattr(user, "custom_claims", None)
        with self._lock:
            self._users[uid] = (now, valid_after, user.disabled, current)
        return valid_after, user.disabled, current


_bearer = HTTPBearer(auto_error=False)
_verifier: TokenVerifier | None = None
# org id -> suspended?  Set by the app (platform module); None = no suspensions.
_suspended: "Callable[[str], bool] | None" = None


def set_suspension_check(check: "Callable[[str], bool] | None") -> None:
    global _suspended
    _suspended = check


# org id -> read-only (trial over, no paid plan)?  Set by the app (billing module).
_read_only: "Callable[[str], bool] | None" = None
# Writes that stay open for a read-only company: paying, and the user's own device / notification state.
_READ_ONLY_OPEN = ("/v1/billing", "/v1/me", "/v1/notifications")


def set_read_only_check(check: "Callable[[str], bool] | None") -> None:
    global _read_only
    _read_only = check


def set_token_verifier(verifier: TokenVerifier) -> None:
    global _verifier
    _verifier = verifier


def get_token_verifier() -> TokenVerifier:
    if _verifier is None:
        raise RuntimeError("Token verifier not configured")
    return _verifier


def get_principal(
    request: Request,
    credentials: Annotated[HTTPAuthorizationCredentials | None, Depends(_bearer)],
    verifier: Annotated[TokenVerifier, Depends(get_token_verifier)],
) -> Principal:
    if credentials is None or credentials.scheme.lower() != "bearer":
        raise HTTPException(
            status.HTTP_401_UNAUTHORIZED, "Missing bearer token", {"WWW-Authenticate": "Bearer"}
        )
    try:
        claims = verifier.verify(credentials.credentials)
    except Exception as exc:  # firebase-admin raises several token error types
        raise HTTPException(
            status.HTTP_401_UNAUTHORIZED, "Invalid token", {"WWW-Authenticate": "Bearer"}
        ) from exc
    role = claims.get("role")
    principal = Principal(
        uid=claims["uid"],
        email=claims.get("email"),
        organization_id=claims.get("org"),
        role=Role(role) if role in Role._value2member_map_ else None,
    )
    if (
        principal.organization_id
        and principal.role != Role.SUPER_ADMIN
        and _suspended
        and _suspended(principal.organization_id)
    ):
        raise HTTPException(
            status.HTTP_403_FORBIDDEN, {"code": "suspended", "message": "This organization is suspended"}
        )
    if (
        principal.organization_id
        and principal.role != Role.SUPER_ADMIN
        and request.method not in ("GET", "HEAD", "OPTIONS")
        and not request.url.path.startswith(_READ_ONLY_OPEN)
        and _read_only
        and _read_only(principal.organization_id)
    ):
        raise HTTPException(
            status.HTTP_402_PAYMENT_REQUIRED,
            {"code": "read_only", "message": "The trial has ended; choose a plan to make changes"},
        )
    return principal


CurrentPrincipal = Annotated[Principal, Depends(get_principal)]


def require_roles(*roles: Role):
    """Dependency factory: 403 unless the caller has one of [roles]."""

    def _check(principal: CurrentPrincipal) -> Principal:
        if principal.role not in roles:
            raise HTTPException(status.HTTP_403_FORBIDDEN, "Insufficient role")
        return principal

    return _check


def ensure_same_tenant(principal: Principal, organization_id: str) -> None:
    """Tenant isolation guard. Responds 404 (not 403) so other tenants' ids are not disclosed."""
    if principal.role == Role.SUPER_ADMIN:
        return
    if principal.organization_id != organization_id:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Not found")
