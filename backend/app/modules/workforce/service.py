"""Workforce: organization members and teams.

Firestore layout:
    organizations/{orgId}/members/{uid}     (written by the organizations module)
    organizations/{orgId}/teams/{teamId}    name, region, skills, leaderUid, memberUids, createdAt, updatedAt
"""

from __future__ import annotations

import uuid
from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import UTC, datetime
from typing import Protocol

from app.core.security import Principal, Role

ADMIN_ROLES = frozenset({Role.COMPANY_ADMIN, Role.OPERATIONS_MANAGER})
# Everyone working for the organization may see colleagues and teams (names shown on tasks).
VIEWER_ROLES = frozenset(
    {Role.COMPANY_ADMIN, Role.OPERATIONS_MANAGER, Role.TEAM_LEADER, Role.FIELD_TECHNICIAN}
)
# Work orders in these statuses count towards a team's current load.
ACTIVE_STATUSES = ("ASSIGNED", "ACCEPTED", "ON_THE_WAY", "IN_PROGRESS", "BLOCKED")


@dataclass
class MemberView:
    uid: str
    display_name: str
    email: str | None
    role: str


@dataclass
class Team:
    id: str
    organization_id: str
    name: str
    region: str | None
    skills: list[str]
    leader_uid: str | None
    member_uids: list[str]
    created_at: datetime
    updated_at: datetime
    active_work_orders: int = field(default=0)


class WorkforceError(Exception):
    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code


class WorkforceRepository(Protocol):
    def members(self, org_id: str) -> list[MemberView]: ...
    def teams(self, org_id: str) -> list[Team]: ...
    def create_team(self, team: Team) -> None: ...
    def active_load(self, org_id: str) -> dict[str, int]: ...


class FirestoreWorkforceRepository:
    def __init__(self, client) -> None:
        self.db = client

    def _org(self, org_id: str):
        return self.db.collection("organizations").document(org_id)

    def members(self, org_id: str) -> list[MemberView]:
        out = []
        for d in self._org(org_id).collection("members").stream():
            m = d.to_dict()
            out.append(MemberView(d.id, m.get("displayName", ""), m.get("email"), m["role"]))
        return sorted(out, key=lambda m: m.display_name.lower())

    def teams(self, org_id: str) -> list[Team]:
        out = []
        for d in self._org(org_id).collection("teams").stream():
            t = d.to_dict()
            out.append(
                Team(
                    id=d.id,
                    organization_id=org_id,
                    name=t["name"],
                    region=t.get("region"),
                    skills=list(t.get("skills") or []),
                    leader_uid=t.get("leaderUid"),
                    member_uids=list(t.get("memberUids") or []),
                    created_at=t["createdAt"],
                    updated_at=t["updatedAt"],
                )
            )
        return out

    def create_team(self, team: Team) -> None:
        self._org(team.organization_id).collection("teams").document(team.id).create(
            {
                "organizationId": team.organization_id,
                "name": team.name,
                "region": team.region,
                "skills": team.skills,
                "leaderUid": team.leader_uid,
                "memberUids": team.member_uids,
                "createdAt": team.created_at,
                "updatedAt": team.updated_at,
            }
        )

    def active_load(self, org_id: str) -> dict[str, int]:
        from google.cloud.firestore_v1.base_query import FieldFilter

        counts: dict[str, int] = {}
        query = (
            self._org(org_id)
            .collection("workOrders")
            .where(filter=FieldFilter("status", "in", list(ACTIVE_STATUSES)))
        )
        for d in query.select(["teamId"]).stream():
            team_id = d.to_dict().get("teamId")
            if team_id:
                counts[team_id] = counts.get(team_id, 0) + 1
        return counts


class WorkforceService:
    def __init__(
        self, repo: WorkforceRepository, now: Callable[[], datetime] = lambda: datetime.now(UTC)
    ) -> None:
        self.repo = repo
        self.now = now

    def members(self, principal: Principal) -> list[MemberView]:
        org_id = principal.require_organization()
        if principal.role not in VIEWER_ROLES:
            raise WorkforceError("forbidden", "Role cannot list members")
        return self.repo.members(org_id)

    def teams(self, principal: Principal) -> list[Team]:
        """Teams ordered by current load (least busy first) — basis for assignment suggestions."""
        org_id = principal.require_organization()
        if principal.role not in VIEWER_ROLES:
            raise WorkforceError("forbidden", "Role cannot list teams")
        load = self.repo.active_load(org_id)
        teams = self.repo.teams(org_id)
        for t in teams:
            t.active_work_orders = load.get(t.id, 0)
        return sorted(teams, key=lambda t: (t.active_work_orders, t.name.lower()))

    def create_team(
        self,
        principal: Principal,
        *,
        name: str,
        region: str | None,
        skills: list[str],
        leader_uid: str | None,
        member_uids: list[str],
    ) -> Team:
        org_id = principal.require_organization()
        if principal.role not in ADMIN_ROLES:
            raise WorkforceError("forbidden", "Role cannot create teams")
        known = {m.uid for m in self.repo.members(org_id)}
        uids = list(dict.fromkeys(member_uids + ([leader_uid] if leader_uid else [])))
        if not set(uids) <= known:
            raise WorkforceError("invalid", "Team members must belong to the organization")
        if any(t.name.lower() == name.strip().lower() for t in self.repo.teams(org_id)):
            raise WorkforceError("conflict", "A team with this name already exists")
        now = self.now()
        team = Team(uuid.uuid4().hex, org_id, name.strip(), region, skills, leader_uid, uids, now, now)
        self.repo.create_team(team)
        return team
