import secrets
import uuid
from collections.abc import Callable
from datetime import UTC, datetime, timedelta
from typing import Protocol

from app.core.permissions import CUSTOMER_APP, OWNER_ROLE_ID, covers
from app.core.security import Principal, ResolvedRole
from app.modules.organizations.repository import (
    AuditEntry,
    Invite,
    Member,
    Organization,
    OrganizationRepository,
)

INVITE_TTL = timedelta(days=7)
# Unambiguous alphabet (no 0/O, 1/I/L): 9 symbols ≈ 45 bits, formatted XXX-XXX-XXX.
_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"


class OrganizationError(Exception):
    """Business rule violation; `code` maps to an HTTP status in the API layer."""

    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code


class ClaimsWriter(Protocol):
    def set_claims(self, uid: str, organization_id: str, role_id: str) -> None: ...


class FirebaseClaimsWriter:
    def set_claims(self, uid: str, organization_id: str, role_id: str) -> None:
        from firebase_admin import auth

        auth.set_custom_user_claims(uid, {"org": organization_id, "role": role_id})


def may_grant(principal: Principal, role_id: str, role: ResolvedRole) -> bool:
    """Who may invite into / assign [role]: the owner role only by an owner, any other role only by
    someone whose own permissions cover it (nobody hands out more than they have)."""
    if principal.is_owner:
        return True
    if role_id == OWNER_ROLE_ID:
        return False
    return covers(principal.grants or {}, role.grants)


def generate_invite_code() -> str:
    raw = "".join(secrets.choice(_ALPHABET) for _ in range(9))
    return f"{raw[:3]}-{raw[3:6]}-{raw[6:]}"


class OrganizationService:
    def __init__(
        self,
        repo: OrganizationRepository,
        claims: ClaimsWriter,
        now: Callable[[], datetime] = lambda: datetime.now(UTC),
    ) -> None:
        self.repo = repo
        self.claims = claims
        self.now = now
        # org id -> room for one more user on the plan? Set by the app (billing); None = unlimited.
        self.seats: Callable[[str], bool] | None = None
        # (org id, role id) -> role; set by the app (roles module). None: built-in presets only.
        self.roles: Callable[[str, str], ResolvedRole | None] | None = None
        # Change log writer (principal, action, kind, target=, details=); set by the app.
        self.audit: Callable[..., object] | None = None

    def _role(self, organization_id: str, role_id: str) -> ResolvedRole | None:
        if self.roles is not None:
            return self.roles(organization_id, role_id)
        from app.core.permissions import PRESETS

        p = PRESETS.get(role_id)
        return ResolvedRole(p.id, p.name, p.app, p.grants, role_id == OWNER_ROLE_ID) if p else None

    def role_name(self, organization_id: str, role_id: str) -> str:
        role = self._role(organization_id, role_id)
        return role.name if role else role_id

    def role_app(self, organization_id: str, role_id: str) -> str:
        role = self._role(organization_id, role_id)
        return role.app if role else "admin"

    def create_organization(
        self, principal: Principal, *, name: str, sector: str, team_size: str, time_zone: str, admin_name: str
    ) -> Organization:
        if principal.organization_id or self.repo.find_membership(principal.uid):
            raise OrganizationError("conflict", "User already belongs to an organization")
        now = self.now()
        org = Organization(
            id=uuid.uuid4().hex,
            name=name,
            sector=sector,
            team_size=team_size,
            time_zone=time_zone,
            created_by=principal.uid,
            created_at=now,
        )
        admin = Member(principal.uid, org.id, principal.email, admin_name, OWNER_ROLE_ID, now)
        self.repo.create_organization(
            org, admin, AuditEntry(org.id, "organization.created", principal.uid, now, {"name": name})
        )
        self.claims.set_claims(principal.uid, org.id, OWNER_ROLE_ID)
        return org

    def create_invite(
        self,
        principal: Principal,
        organization_id: str,
        *,
        email: str,
        role: str,
        team_name: str | None = None,
        team_id: str | None = None,
    ) -> Invite:
        if not principal.can("employees.invite"):
            raise OrganizationError("forbidden", "Role cannot invite")
        resolved = self._role(organization_id, role)
        if resolved is None:
            raise OrganizationError("invalid", "Role not found")
        if not may_grant(principal, role, resolved):
            raise OrganizationError("forbidden", "Role cannot be invited by this user")
        org = self.repo.get_organization(organization_id)
        inviter = self.repo.get_member(organization_id, principal.uid)
        if org is None or inviter is None:
            raise OrganizationError("not_found", "Organization not found")
        if resolved.app != CUSTOMER_APP and self.seats and not self.seats(organization_id):
            raise OrganizationError("plan_limit", "The plan's user limit is reached")
        if team_id:
            team_name = self.repo.team_name(organization_id, team_id)
            if team_name is None:
                raise OrganizationError("invalid", "Team not found")
        now = self.now()
        invite = Invite(
            code=generate_invite_code(),
            organization_id=organization_id,
            organization_name=org.name,
            email=email.strip().lower(),
            role=role,
            invited_by_uid=principal.uid,
            invited_by_name=inviter.display_name,
            created_at=now,
            expires_at=now + INVITE_TTL,
            team_name=team_name,
            team_id=team_id,
        )
        self.repo.save_invite(
            invite,
            AuditEntry(
                organization_id,
                "invite.created",
                principal.uid,
                now,
                {"email": invite.email, "role": role},
            ),
        )
        if self.audit:
            self.audit(
                principal,
                "invite.created",
                "invite",
                target=invite.email,
                details={"role": resolved.name, "team": team_name or ""},
            )
        return invite

    def pending_invites(self, principal: Principal, organization_id: str) -> list[Invite]:
        """Unexpired, unused invites (newest first) so admins can resend a code."""
        if not principal.can("employees.invite"):
            raise OrganizationError("forbidden", "Role cannot view invites")
        now = self.now()
        invites = [i for i in self.repo.pending_invites(organization_id) if i.expires_at > now]
        return sorted(invites, key=lambda i: i.created_at, reverse=True)

    def get_valid_invite(self, code: str) -> Invite:
        invite = self.repo.get_invite(code.strip().upper())
        if invite is None or invite.status != "pending" or invite.expires_at <= self.now():
            raise OrganizationError("not_found", "Invite not found")
        return invite

    def accept_invite(self, principal: Principal, code: str, display_name: str | None = None) -> Member:
        invite = self.get_valid_invite(code)
        if (principal.email or "").lower() != invite.email:
            # Same answer as an unknown code: do not confirm that the code exists.
            raise OrganizationError("not_found", "Invite not found")
        if principal.organization_id or self.repo.find_membership(principal.uid):
            raise OrganizationError("conflict", "User already belongs to an organization")
        role = self._role(invite.organization_id, invite.role)
        if role is None:
            # The role was deleted after the invite was sent.
            raise OrganizationError("not_found", "Invite not found")
        if role.app != CUSTOMER_APP and self.seats and not self.seats(invite.organization_id):
            raise OrganizationError("plan_limit", "The plan's user limit is reached")
        now = self.now()
        member = Member(
            principal.uid,
            invite.organization_id,
            invite.email,
            display_name or invite.email.split("@")[0],
            invite.role,
            now,
        )
        self.repo.accept_invite(
            invite,
            member,
            AuditEntry(invite.organization_id, "invite.accepted", principal.uid, now, {"code": invite.code}),
        )
        self.claims.set_claims(principal.uid, invite.organization_id, invite.role)
        return member
