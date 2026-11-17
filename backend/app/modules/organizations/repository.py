"""Persistence for organizations, members and invites.

Firestore layout (all tenant data under the organization document):
    organizations/{orgId}                      name, sector, teamSize, timeZone, plan, status, created*
    organizations/{orgId}/members/{uid}        uid, email, displayName, role, organizationId, createdAt
    organizations/{orgId}/auditLogs/{autoId}   action, actorUid, organizationId, at, data
    users/{uid}                                organizationId, role            (lookup by user)
    invites/{code}                             organizationId, email, role, ... (looked up before sign-up)
"""

from dataclasses import asdict, dataclass, field
from datetime import datetime
from typing import Protocol


@dataclass
class Organization:
    id: str
    name: str
    sector: str
    team_size: str
    time_zone: str
    created_by: str
    created_at: datetime
    plan: str = "trial"
    status: str = "active"


@dataclass
class Member:
    uid: str
    organization_id: str
    email: str | None
    display_name: str
    role: str
    created_at: datetime


@dataclass
class Invite:
    code: str
    organization_id: str
    organization_name: str
    email: str
    role: str
    invited_by_uid: str
    invited_by_name: str
    created_at: datetime
    expires_at: datetime
    team_name: str | None = None
    status: str = "pending"
    team_id: str | None = None
    accepted_by: str | None = None


@dataclass
class AuditEntry:
    organization_id: str
    action: str
    actor_uid: str
    at: datetime
    data: dict = field(default_factory=dict)


class OrganizationRepository(Protocol):
    def find_membership(self, uid: str) -> tuple[str, str] | None: ...
    def get_organization(self, org_id: str) -> Organization | None: ...
    def create_organization(self, org: Organization, admin: Member, audit: AuditEntry) -> None: ...
    def get_member(self, org_id: str, uid: str) -> Member | None: ...
    def save_invite(self, invite: Invite, audit: AuditEntry) -> None: ...
    def get_invite(self, code: str) -> Invite | None: ...
    def accept_invite(self, invite: Invite, member: Member, audit: AuditEntry) -> None: ...
    def pending_invites(self, org_id: str) -> list[Invite]: ...
    def team_name(self, org_id: str, team_id: str) -> str | None: ...
    def add_member(self, member: Member, team_id: str | None) -> None: ...


class FirestoreOrganizationRepository:
    """Firestore implementation. Multi-document writes use a batch so they commit atomically."""

    def __init__(self, client) -> None:
        self.db = client

    def find_membership(self, uid: str) -> tuple[str, str] | None:
        snap = self.db.collection("users").document(uid).get()
        if not snap.exists:
            return None
        d = snap.to_dict()
        return d["organizationId"], d["role"]

    def get_organization(self, org_id: str) -> Organization | None:
        snap = self.db.collection("organizations").document(org_id).get()
        if not snap.exists:
            return None
        d = snap.to_dict()
        return Organization(
            id=org_id,
            name=d["name"],
            sector=d["sector"],
            team_size=d["teamSize"],
            time_zone=d["timeZone"],
            created_by=d["createdBy"],
            created_at=d["createdAt"],
            plan=d.get("plan", "trial"),
            status=d.get("status", "active"),
        )

    def create_organization(self, org: Organization, admin: Member, audit: AuditEntry) -> None:
        org_ref = self.db.collection("organizations").document(org.id)
        batch = self.db.batch()
        batch.create(
            org_ref,
            {
                "organizationId": org.id,
                "name": org.name,
                "sector": org.sector,
                "teamSize": org.team_size,
                "timeZone": org.time_zone,
                "plan": org.plan,
                "status": org.status,
                "createdAt": org.created_at,
                "createdBy": org.created_by,
                "updatedAt": org.created_at,
            },
        )
        self._write_member(batch, admin)
        self._write_audit(batch, audit)
        batch.commit()

    def get_member(self, org_id: str, uid: str) -> Member | None:
        snap = self.db.collection("organizations").document(org_id).collection("members").document(uid).get()
        if not snap.exists:
            return None
        d = snap.to_dict()
        return Member(uid, org_id, d.get("email"), d.get("displayName", ""), d["role"], d["createdAt"])

    def save_invite(self, invite: Invite, audit: AuditEntry) -> None:
        batch = self.db.batch()
        batch.create(self.db.collection("invites").document(invite.code), _camel(asdict(invite)))
        self._write_audit(batch, audit)
        batch.commit()

    def get_invite(self, code: str) -> Invite | None:
        snap = self.db.collection("invites").document(code).get()
        if not snap.exists:
            return None
        return _invite(code, snap.to_dict())

    def pending_invites(self, org_id: str) -> list[Invite]:
        from google.cloud.firestore_v1.base_query import FieldFilter

        query = (
            self.db.collection("invites")
            .where(filter=FieldFilter("organizationId", "==", org_id))
            .where(filter=FieldFilter("status", "==", "pending"))
        )
        return [_invite(d.id, d.to_dict()) for d in query.stream()]

    def team_name(self, org_id: str, team_id: str) -> str | None:
        snap = (
            self.db.collection("organizations").document(org_id).collection("teams").document(team_id).get()
        )
        return snap.to_dict()["name"] if snap.exists else None

    def accept_invite(self, invite: Invite, member: Member, audit: AuditEntry) -> None:
        batch = self.db.batch()
        batch.update(
            self.db.collection("invites").document(invite.code),
            {"status": "accepted", "acceptedBy": member.uid, "acceptedAt": member.created_at},
        )
        self._write_member(batch, member)
        if invite.team_id:
            from google.cloud import firestore

            team = (
                self.db.collection("organizations")
                .document(invite.organization_id)
                .collection("teams")
                .document(invite.team_id)
            )
            if team.get().exists:  # the team may have been deleted since the invite was sent
                batch.update(team, {"memberUids": firestore.ArrayUnion([member.uid])})
        self._write_audit(batch, audit)
        batch.commit()

    def add_member(self, member: Member, team_id: str | None) -> None:
        """A directly created account (no invite): member, user lookup and team in one batch. The change
        log entry is written by the audit module."""
        batch = self.db.batch()
        self._write_member(batch, member)
        if team_id:
            from google.cloud import firestore

            team = (
                self.db.collection("organizations")
                .document(member.organization_id)
                .collection("teams")
                .document(team_id)
            )
            if team.get().exists:
                batch.update(team, {"memberUids": firestore.ArrayUnion([member.uid])})
        batch.commit()

    def _write_member(self, batch, m: Member) -> None:
        org_ref = self.db.collection("organizations").document(m.organization_id)
        batch.set(
            org_ref.collection("members").document(m.uid),
            {
                "uid": m.uid,
                "organizationId": m.organization_id,
                "email": m.email,
                "displayName": m.display_name,
                "role": m.role,
                "createdAt": m.created_at,
                "updatedAt": m.created_at,
            },
        )
        batch.set(
            self.db.collection("users").document(m.uid),
            {"organizationId": m.organization_id, "role": m.role, "updatedAt": m.created_at},
        )

    def _write_audit(self, batch, a: AuditEntry) -> None:
        ref = (
            self.db.collection("organizations").document(a.organization_id).collection("auditLogs").document()
        )
        batch.set(
            ref,
            {
                "organizationId": a.organization_id,
                "action": a.action,
                "actorUid": a.actor_uid,
                "at": a.at,
                "data": a.data,
            },
        )


def _camel(d: dict) -> dict:
    def conv(k: str) -> str:
        head, *rest = k.split("_")
        return head + "".join(p.title() for p in rest)

    return {conv(k): v for k, v in d.items()}


def _invite(code: str, d: dict) -> Invite:
    return Invite(
        code=code,
        organization_id=d["organizationId"],
        organization_name=d["organizationName"],
        email=d["email"],
        role=d["role"],
        invited_by_uid=d["invitedByUid"],
        invited_by_name=d["invitedByName"],
        created_at=d["createdAt"],
        expires_at=d["expiresAt"],
        team_name=d.get("teamName"),
        status=d.get("status", "pending"),
        team_id=d.get("teamId"),
        accepted_by=d.get("acceptedBy"),
    )
