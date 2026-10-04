"""Authentication and authorization primitives.

Every request is authenticated with a Firebase ID token. Tenant (organizationId) and role come from
custom claims that only this backend sets, so a client cannot elevate itself. Authorization is
enforced here and again in each module — never only at the gateway.
"""

from dataclasses import dataclass
from enum import StrEnum
from typing import Annotated, Protocol

from fastapi import Depends, HTTPException, status
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer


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
    """Verifies Firebase ID tokens with firebase-admin (signature, expiry, audience, revocation)."""

    def __init__(self, project_id: str) -> None:
        from app.core.firebase import ensure_firebase_app

        ensure_firebase_app(project_id)

    def verify(self, id_token: str) -> dict:
        from firebase_admin import auth

        return auth.verify_id_token(id_token, check_revoked=True)


_bearer = HTTPBearer(auto_error=False)
_verifier: TokenVerifier | None = None


def set_token_verifier(verifier: TokenVerifier) -> None:
    global _verifier
    _verifier = verifier


def get_token_verifier() -> TokenVerifier:
    if _verifier is None:
        raise RuntimeError("Token verifier not configured")
    return _verifier


def get_principal(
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
    return Principal(
        uid=claims["uid"],
        email=claims.get("email"),
        organization_id=claims.get("org"),
        role=Role(role) if role in Role._value2member_map_ else None,
    )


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
