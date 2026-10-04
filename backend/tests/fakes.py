from app.core.security import Role
from app.modules.organizations.repository import AuditEntry, Invite, Member, Organization


class InMemoryOrganizationRepository:
    def __init__(self) -> None:
        self.orgs: dict[str, Organization] = {}
        self.members: dict[tuple[str, str], Member] = {}
        self.users: dict[str, tuple[str, str]] = {}
        self.invites: dict[str, Invite] = {}
        self.audit: list[AuditEntry] = []

    def find_membership(self, uid):
        return self.users.get(uid)

    def get_organization(self, org_id):
        return self.orgs.get(org_id)

    def create_organization(self, org, admin, audit):
        self.orgs[org.id] = org
        self._member(admin)
        self.audit.append(audit)

    def get_member(self, org_id, uid):
        return self.members.get((org_id, uid))

    def save_invite(self, invite, audit):
        self.invites[invite.code] = invite
        self.audit.append(audit)

    def get_invite(self, code):
        return self.invites.get(code)

    def accept_invite(self, invite, member, audit):
        invite.status = "accepted"
        invite.accepted_by = member.uid
        self._member(member)
        self.audit.append(audit)

    def _member(self, m):
        self.members[(m.organization_id, m.uid)] = m
        self.users[m.uid] = (m.organization_id, m.role)


class FakeClaims:
    def __init__(self) -> None:
        self.claims: dict[str, dict] = {}

    def set_claims(self, uid: str, organization_id: str, role: Role) -> None:
        self.claims[uid] = {"org": organization_id, "role": role.value}
