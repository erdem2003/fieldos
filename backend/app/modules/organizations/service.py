import secrets
import uuid
from collections.abc import Callable
from datetime import UTC, datetime, timedelta
from typing import Protocol

from app.core.security import Principal, Role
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

# Who may invite whom. Nobody can invite a super admin; only company admins create other admins.
INVITABLE_ROLES: dict[Role, set[Role]] = {
    Role.COMPANY_ADMIN: {
        Role.COMPANY_ADMIN,
        Role.OPERATIONS_MANAGER,
        Role.TEAM_LEADER,
        Role.FIELD_TECHNICIAN,
        Role.CUSTOMER,
    },
    Role.OPERATIONS_MANAGER: {Role.TEAM_LEADER, Role.FIELD_TECHNICIAN, Role.CUSTOMER},
}


class OrganizationError(Exception):
    """Business rule violation; `code` maps to an HTTP status in the API layer."""

    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code


class ClaimsWriter(Protocol):
    def set_claims(self, uid: str, organization_id: str, role: Role) -> None: ...


class FirebaseClaimsWriter:
    def set_claims(self, uid: str, organization_id: str, role: Role) -> None:
        from firebase_admin import auth

        auth.set_custom_user_claims(uid, {"org": organization_id, "role": role.value})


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
        admin = Member(principal.uid, org.id, principal.email, admin_name, Role.COMPANY_ADMIN.value, now)
        self.repo.create_organization(
            org, admin, AuditEntry(org.id, "organization.created", principal.uid, now, {"name": name})
        )
        self.claims.set_claims(principal.uid, org.id, Role.COMPANY_ADMIN)
        return org

    def create_invite(
        self,
        principal: Principal,
        organization_id: str,
        *,
        email: str,
        role: Role,
        team_name: str | None = None,
        team_id: str | None = None,
    ) -> Invite:
        if role not in INVITABLE_ROLES.get(principal.role, set()):
            raise OrganizationError("forbidden", "Role cannot be invited by this user")
        org = self.repo.get_organization(organization_id)
        inviter = self.repo.get_member(organization_id, principal.uid)
        if org is None or inviter is None:
            raise OrganizationError("not_found", "Organization not found")
        if role != Role.CUSTOMER and self.seats and not self.seats(organization_id):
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
            role=role.value,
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
                {"email": invite.email, "role": role.value},
            ),
        )
        return invite

    def pending_invites(self, principal: Principal, organization_id: str) -> list[Invite]:
        """Unexpired, unused invites (newest first) so admins can resend a code."""
        if principal.role not in INVITABLE_ROLES:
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
        if invite.role != Role.CUSTOMER and self.seats and not self.seats(invite.organization_id):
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
        self.claims.set_claims(principal.uid, invite.organization_id, Role(invite.role))
        return member
