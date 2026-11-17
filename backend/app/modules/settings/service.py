"""Settings (Figma: Ayarlar): profile and photo, organization settings and logo, users and roles.

Photos and the logo are small JPEGs (center-cropped, 256 px) stored in Firestore and served by the
API, so no Cloud Storage bucket is needed. A version number in the member / organization document
changes on every upload; clients put it in the image URL so caches never show an old picture.

Firestore layout:
    organizations/{orgId}                    name, timeZone, slaHours {CRITICAL..LOW},
                                             locationIntervalSeconds, locationRetentionDays, logoVersion
    organizations/{orgId}/members/{uid}      displayName, phone, photoVersion, role, disabled
    organizations/{orgId}/images/{key}       data (bytes), version, updatedAt   key: member-{uid} | logo
    invites/{code}                           status pending → cancelled
"""

from __future__ import annotations

import io
from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import UTC, datetime
from typing import Protocol
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from app.core.permissions import CUSTOMER_APP, OWNER_ROLE_ID
from app.core.security import Principal, ResolvedRole

# Who sees Settings > Users (the list behind role assignment, freezing and invites).
_USER_ADMIN = ("employees.assign_role", "employees.freeze", "employees.invite")
MAX_UPLOAD = 5 * 1024 * 1024
IMAGE_SIZE = 256
DEFAULT_SLA_HOURS = {"CRITICAL": 4, "HIGH": 8, "MEDIUM": 24, "LOW": 72}
DEFAULT_INTERVAL = 30
DEFAULT_RETENTION_DAYS = 7


class SettingsError(Exception):
    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code


@dataclass
class Profile:
    uid: str
    display_name: str
    email: str | None
    role: str
    phone: str | None = None
    photo_version: int | None = None
    disabled: bool = False


@dataclass
class OrgSettings:
    name: str
    time_zone: str = "Europe/Istanbul"
    sla_hours: dict[str, int] = field(default_factory=lambda: dict(DEFAULT_SLA_HOURS))
    location_interval_seconds: int = DEFAULT_INTERVAL
    location_retention_days: int = DEFAULT_RETENTION_DAYS
    logo_version: int | None = None


@dataclass
class PendingInvite:
    code: str
    email: str
    role: str
    expires_at: datetime


class SettingsRepository(Protocol):
    def profile(self, org_id: str, uid: str) -> Profile | None: ...
    def profiles(self, org_id: str) -> list[Profile]: ...
    def update_profile(self, org_id: str, uid: str, values: dict) -> None: ...
    def org(self, org_id: str) -> OrgSettings: ...
    def update_org(self, org_id: str, values: dict) -> None: ...
    def save_image(self, org_id: str, key: str, data: bytes, version: int) -> None: ...
    def image(self, org_id: str, key: str) -> bytes | None: ...
    def delete_image(self, org_id: str, key: str) -> None: ...
    def pending_invites(self, org_id: str) -> list[PendingInvite]: ...
    def cancel_invite(self, org_id: str, code: str) -> bool: ...


class AuthAdmin(Protocol):
    """Firebase Auth operations (custom claims, disabled flag)."""

    def set_role(self, uid: str, org_id: str, role_id: str) -> None: ...
    def set_disabled(self, uid: str, disabled: bool) -> None: ...


def square_jpeg(data: bytes, size: int = IMAGE_SIZE) -> bytes:
    """Center-crops to a square, scales to [size] and re-encodes as JPEG (drops metadata)."""
    from PIL import Image, ImageOps, UnidentifiedImageError

    if len(data) > MAX_UPLOAD:
        raise SettingsError("invalid", "Image is larger than 5 MB")
    try:
        img = Image.open(io.BytesIO(data))
        img = ImageOps.exif_transpose(img)
        img = ImageOps.fit(img.convert("RGB"), (size, size), Image.Resampling.LANCZOS)
    except (UnidentifiedImageError, OSError, ValueError) as e:
        raise SettingsError("invalid", "Not a JPG or PNG image") from e
    out = io.BytesIO()
    img.save(out, "JPEG", quality=85, optimize=True)
    return out.getvalue()


class SettingsService:
    def __init__(
        self,
        repo: SettingsRepository,
        auth: AuthAdmin,
        forget_session: Callable[[str], None] = lambda uid: None,
        now: Callable[[], datetime] = lambda: datetime.now(UTC),
        cache: OrgSettingsCache | None = None,
    ) -> None:
        self.cache = cache
        self.repo = repo
        self.auth = auth
        self.forget_session = forget_session
        self.now = now
        # (org id, role id) -> role; set by the app (roles module).
        self.roles: Callable[[str, str], ResolvedRole | None] | None = None
        # Change log writer (principal, action, kind, target=, details=); set by the app.
        self.audit: Callable[..., object] | None = None

    # ---- profile ------------------------------------------------------------------------------

    def me(self, principal: Principal) -> Profile:
        org_id = self._member(principal)
        p = self.repo.profile(org_id, principal.uid)
        if p is None:
            raise SettingsError("not_found", "Profile not found")
        return p

    def update_me(self, principal: Principal, display_name: str, phone: str | None) -> Profile:
        org_id = self._member(principal)
        name = (display_name or "").strip()
        if len(name) < 2:
            raise SettingsError("invalid", "Name is too short")
        phone = (phone or "").strip() or None
        self.repo.update_profile(
            org_id, principal.uid, {"displayName": name, "phone": phone, "updatedAt": self.now()}
        )
        return self.me(principal)

    def set_photo(self, principal: Principal, data: bytes) -> Profile:
        org_id = self._member(principal)
        version = self._version()
        self.repo.save_image(org_id, f"member-{principal.uid}", square_jpeg(data), version)
        self.repo.update_profile(org_id, principal.uid, {"photoVersion": version})
        return self.me(principal)

    def remove_photo(self, principal: Principal) -> Profile:
        org_id = self._member(principal)
        self.repo.delete_image(org_id, f"member-{principal.uid}")
        self.repo.update_profile(org_id, principal.uid, {"photoVersion": None})
        return self.me(principal)

    def photo(self, principal: Principal, uid: str) -> bytes:
        org_id = self._member(principal)
        data = self.repo.image(org_id, f"member-{uid}")
        if data is None:
            raise SettingsError("not_found", "No photo")
        return data

    # ---- organization -------------------------------------------------------------------------

    def org(self, principal: Principal) -> OrgSettings:
        return self.repo.org(self._member(principal))

    def update_org(self, principal: Principal, s: OrgSettings) -> OrgSettings:
        org_id = self._admin(principal)
        name = s.name.strip()
        if len(name) < 2:
            raise SettingsError("invalid", "Company name is too short")
        try:
            ZoneInfo(s.time_zone)
        except (ZoneInfoNotFoundError, ValueError) as e:
            raise SettingsError("invalid", "Unknown time zone") from e
        if set(s.sla_hours) != set(DEFAULT_SLA_HOURS) or not all(1 <= h <= 720 for h in s.sla_hours.values()):
            raise SettingsError("invalid", "SLA hours must be 1–720 for every priority")
        if not 15 <= s.location_interval_seconds <= 600:
            raise SettingsError("invalid", "Location interval must be 15–600 seconds")
        if not 1 <= s.location_retention_days <= 90:
            raise SettingsError("invalid", "Retention must be 1–90 days")
        self.repo.update_org(
            org_id,
            {
                "name": name,
                "timeZone": s.time_zone,
                "slaHours": dict(s.sla_hours),
                "locationIntervalSeconds": s.location_interval_seconds,
                "locationRetentionDays": s.location_retention_days,
            },
        )
        if self.cache:
            self.cache.forget(org_id)
        return self.repo.org(org_id)

    def set_logo(self, principal: Principal, data: bytes) -> OrgSettings:
        org_id = self._admin(principal)
        version = self._version()
        self.repo.save_image(org_id, "logo", square_jpeg(data), version)
        self.repo.update_org(org_id, {"logoVersion": version})
        return self.repo.org(org_id)

    def remove_logo(self, principal: Principal) -> OrgSettings:
        org_id = self._admin(principal)
        self.repo.delete_image(org_id, "logo")
        self.repo.update_org(org_id, {"logoVersion": None})
        return self.repo.org(org_id)

    def logo(self, principal: Principal) -> bytes:
        data = self.repo.image(self._member(principal), "logo")
        if data is None:
            raise SettingsError("not_found", "No logo")
        return data

    # ---- users and roles ----------------------------------------------------------------------

    def users(self, principal: Principal) -> tuple[list[Profile], list[PendingInvite]]:
        org_id = principal.require_organization()
        if not any(principal.can(p) for p in _USER_ADMIN):
            raise SettingsError("forbidden", "Role cannot manage users")
        people = sorted(self.repo.profiles(org_id), key=lambda p: (p.disabled, p.display_name.lower()))
        invites = sorted(self.repo.pending_invites(org_id), key=lambda i: i.expires_at)
        return people, invites

    def set_role(self, principal: Principal, uid: str, role_id: str) -> Profile:
        from app.modules.organizations.service import may_grant

        org_id = principal.require_organization()
        if not principal.can("employees.assign_role"):
            raise SettingsError("forbidden", "Role cannot assign roles")
        new = self._role(org_id, role_id)
        if new is None:
            raise SettingsError("invalid", "Role not found")
        target = self._target(org_id, principal, uid)
        current = self._role(org_id, target.role)
        if not may_grant(principal, role_id, new) or (
            current is not None and not may_grant(principal, target.role, current)
        ):
            # Nobody moves a person into, or out of, a role stronger than their own.
            raise SettingsError("forbidden", "This role cannot be assigned by you")
        if current is not None and (current.app == CUSTOMER_APP) != (new.app == CUSTOMER_APP):
            raise SettingsError("invalid", "Customers and employees cannot switch roles")
        if target.role == OWNER_ROLE_ID and role_id != OWNER_ROLE_ID:
            self._keep_an_admin(org_id, uid)
        self.auth.set_role(uid, org_id, role_id)
        self.repo.update_profile(org_id, uid, {"role": role_id, "updatedAt": self.now()})
        self.forget_session(uid)
        before = current.name if current else target.role
        self._log(principal, "user.role", "assignment", target.display_name, {"from": before, "to": new.name})
        return self.repo.profile(org_id, uid)

    def set_disabled(
        self, principal: Principal, uid: str, disabled: bool, reason: str | None = None
    ) -> Profile:
        org_id = principal.require_organization()
        if not principal.can("employees.freeze"):
            raise SettingsError("forbidden", "Role cannot freeze accounts")
        target = self._target(org_id, principal, uid)
        if target.role == OWNER_ROLE_ID and not principal.is_owner:
            raise SettingsError("forbidden", "Only an owner can freeze an owner")
        if disabled and target.role == OWNER_ROLE_ID:
            self._keep_an_admin(org_id, uid)
        self.auth.set_disabled(uid, disabled)
        self.repo.update_profile(org_id, uid, {"disabled": disabled, "updatedAt": self.now()})
        self.forget_session(uid)
        details = {"reason": " ".join(reason.split())[:200]} if reason and reason.strip() else {}
        action = "user.frozen" if disabled else "user.unfrozen"
        self._log(principal, action, "account", target.display_name, details)
        return self.repo.profile(org_id, uid)

    def cancel_invite(self, principal: Principal, code: str) -> None:
        org_id = principal.require_organization()
        if not principal.can("employees.invite"):
            raise SettingsError("forbidden", "Role cannot cancel invites")
        if not self.repo.cancel_invite(org_id, code):
            raise SettingsError("not_found", "Invite not found")
        self._log(principal, "invite.cancelled", "invite", code, {})

    # ---- helpers ------------------------------------------------------------------------------

    def _version(self) -> int:
        return int(self.now().timestamp() * 1000)

    @staticmethod
    def _member(principal: Principal) -> str:
        org_id = principal.require_organization()
        if principal.app == CUSTOMER_APP or not principal.app:
            raise SettingsError("forbidden", "Role cannot use settings")
        return org_id

    @staticmethod
    def _admin(principal: Principal) -> str:
        org_id = principal.require_organization()
        if not principal.can("settings.org"):
            raise SettingsError("forbidden", "Role cannot change company settings")
        return org_id

    def _role(self, org_id: str, role_id: str) -> ResolvedRole | None:
        if self.roles is not None:
            return self.roles(org_id, role_id)
        from app.core.permissions import PRESETS

        p = PRESETS.get(role_id)
        return ResolvedRole(p.id, p.name, p.app, p.grants, role_id == OWNER_ROLE_ID) if p else None

    def _log(self, principal: Principal, action: str, kind: str, target: str, details: dict) -> None:
        if self.audit:
            self.audit(principal, action, kind, target=target, details=details)

    def _target(self, org_id: str, principal: Principal, uid: str) -> Profile:
        if uid == principal.uid:
            raise SettingsError("invalid", "You cannot change your own role or access")
        target = self.repo.profile(org_id, uid)
        if target is None:
            raise SettingsError("not_found", "User not found")
        return target

    def _keep_an_admin(self, org_id: str, uid: str) -> None:
        others = [
            p
            for p in self.repo.profiles(org_id)
            if p.uid != uid and p.role == OWNER_ROLE_ID and not p.disabled
        ]
        if not others:
            raise SettingsError("conflict", "The organization needs at least one active company admin")


class OrgSettingsCache:
    """Organization settings for hot paths (work order creation, every location fix), re-read at
    most once a minute per organization; a save through SettingsService refreshes it at once."""

    def __init__(self, repo: SettingsRepository, ttl_seconds: float = 60) -> None:
        import threading
        import time

        self.repo = repo
        self.ttl = ttl_seconds
        self._clock = time.monotonic
        self._lock = threading.Lock()
        self._items: dict[str, tuple[float, OrgSettings]] = {}

    def get(self, org_id: str) -> OrgSettings:
        now = self._clock()
        with self._lock:
            hit = self._items.get(org_id)
        if hit and now - hit[0] < self.ttl:
            return hit[1]
        value = self.repo.org(org_id)
        with self._lock:
            self._items[org_id] = (now, value)
        return value

    def forget(self, org_id: str) -> None:
        with self._lock:
            self._items.pop(org_id, None)

    def sla_hours(self, org_id: str) -> dict[str, int]:
        return self.get(org_id).sla_hours

    def location(self, org_id: str) -> tuple[int, int]:
        s = self.get(org_id)
        return s.location_interval_seconds, s.location_retention_days


class FirebaseAuthAdmin:
    def set_role(self, uid: str, org_id: str, role_id: str) -> None:
        from firebase_admin import auth

        auth.set_custom_user_claims(uid, {"org": org_id, "role": role_id})

    def set_disabled(self, uid: str, disabled: bool) -> None:
        from firebase_admin import auth

        auth.update_user(uid, disabled=disabled)
        if disabled:
            # Signs the person out everywhere: existing ID tokens stop at the next revocation check.
            auth.revoke_refresh_tokens(uid)
