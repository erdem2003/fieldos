"""Workforce: organization members (profile, schedule, availability), teams and the skill list.

Firestore layout:
    organizations/{orgId}                   skills: [str]  (organization skill list)
    organizations/{orgId}/members/{uid}     written by the organizations module; this module adds
                                            skills, schedule, availability
    organizations/{orgId}/teams/{teamId}    name, region, skills, leaderUid, memberUids, createdAt, updatedAt
"""

from __future__ import annotations

import re
import uuid
from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import UTC, datetime, timedelta
from typing import Protocol
from zoneinfo import ZoneInfo

from app.core.security import Principal, Role

ADMIN_ROLES = frozenset({Role.COMPANY_ADMIN, Role.OPERATIONS_MANAGER})
# Everyone working for the organization may see colleagues and teams (names shown on tasks).
VIEWER_ROLES = frozenset(
    {Role.COMPANY_ADMIN, Role.OPERATIONS_MANAGER, Role.TEAM_LEADER, Role.FIELD_TECHNICIAN}
)
# Work orders in these statuses count towards current load.
ACTIVE_STATUSES = ("ASSIGNED", "ACCEPTED", "ON_THE_WAY", "IN_PROGRESS", "BLOCKED")
# A member working on one of these is shown as "in the field".
FIELD_STATUSES = frozenset({"ON_THE_WAY", "IN_PROGRESS"})
MAX_SKILLS = 50
_HHMM = re.compile(r"^([01]\d|2[0-3]):[0-5]\d$|^24:00$")


class AvailabilityMode:
    SCHEDULE = "schedule"  # follow the weekly working hours
    LEAVE = "leave"
    SICK = "sick"
    ALL = frozenset({SCHEDULE, LEAVE, SICK})


class Presence:
    """Computed status shown in lists (never stored)."""

    IN_FIELD = "in_field"
    AVAILABLE = "available"
    OFF_SHIFT = "off_shift"
    ON_LEAVE = "on_leave"
    SICK = "sick"


@dataclass
class Shift:
    start: str  # "HH:MM"
    end: str  # "HH:MM"; end <= start means the shift ends after midnight


@dataclass
class MemberView:
    uid: str
    display_name: str
    email: str | None
    role: str
    skills: list[str] = field(default_factory=list)
    # Monday..Sunday; None = not working that day. Empty list = no schedule set (always on shift).
    schedule: list[Shift | None] = field(default_factory=list)
    availability: str = AvailabilityMode.SCHEDULE
    availability_until: datetime | None = None
    phone: str | None = None
    photo_version: int | None = None  # set when the member uploaded a photo (Settings)
    # Filled by the service:
    team_id: str | None = None
    active_work_orders: int = 0
    presence: str = Presence.AVAILABLE


@dataclass
class ActiveWork:
    team_id: str | None
    assignee_ids: list[str]
    status: str


@dataclass
class WorkSummary:
    id: str
    number: str
    title: str
    status: str
    created_at: datetime
    updated_at: datetime
    sla_due_at: datetime


@dataclass
class WeekStats:
    completed: int
    active: int
    avg_completion: timedelta | None
    sla_met_ratio: float | None


@dataclass
class MemberDetail:
    member: MemberView
    week: WeekStats
    history: list[WorkSummary]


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
    def update_member(self, org_id: str, member: MemberView, at: datetime) -> None: ...
    def teams(self, org_id: str) -> list[Team]: ...
    def save_teams(self, teams: list[Team], create: Team | None = None) -> None: ...
    def delete_team(self, org_id: str, team_id: str) -> None: ...
    def active_work(self, org_id: str) -> list[ActiveWork]: ...
    def assignee_work(
        self, org_id: str, uid: str, since: datetime | None, limit: int
    ) -> list[WorkSummary]: ...
    def skills(self, org_id: str) -> list[str]: ...
    def set_skills(self, org_id: str, skills: list[str]) -> None: ...
    def time_zone(self, org_id: str) -> str: ...


class FirestoreWorkforceRepository:
    def __init__(self, client) -> None:
        self.db = client

    def _org(self, org_id: str):
        return self.db.collection("organizations").document(org_id)

    def members(self, org_id: str) -> list[MemberView]:
        out = []
        for d in self._org(org_id).collection("members").stream():
            m = d.to_dict()
            out.append(
                MemberView(
                    uid=d.id,
                    display_name=m.get("displayName", ""),
                    email=m.get("email"),
                    role=m["role"],
                    skills=list(m.get("skills") or []),
                    schedule=[Shift(s["start"], s["end"]) if s else None for s in (m.get("schedule") or [])],
                    availability=m.get("availability", AvailabilityMode.SCHEDULE),
                    availability_until=m.get("availabilityUntil"),
                    phone=m.get("phone"),
                    photo_version=m.get("photoVersion"),
                )
            )
        return out

    def update_member(self, org_id: str, member: MemberView, at: datetime) -> None:
        self._org(org_id).collection("members").document(member.uid).update(
            {
                "skills": member.skills,
                "schedule": [{"start": s.start, "end": s.end} if s else None for s in member.schedule],
                "availability": member.availability,
                "availabilityUntil": member.availability_until,
                "updatedAt": at,
            }
        )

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

    def save_teams(self, teams: list[Team], create: Team | None = None) -> None:
        """Writes the changed teams atomically (a member move touches two teams)."""
        batch = self.db.batch()
        for t in teams:
            ref = self._org(t.organization_id).collection("teams").document(t.id)
            doc = {
                "organizationId": t.organization_id,
                "name": t.name,
                "region": t.region,
                "skills": t.skills,
                "leaderUid": t.leader_uid,
                "memberUids": t.member_uids,
                "createdAt": t.created_at,
                "updatedAt": t.updated_at,
            }
            if create is not None and t.id == create.id:
                batch.create(ref, doc)
            else:
                batch.set(ref, doc)
        batch.commit()

    def delete_team(self, org_id: str, team_id: str) -> None:
        self._org(org_id).collection("teams").document(team_id).delete()

    def active_work(self, org_id: str) -> list[ActiveWork]:
        from google.cloud.firestore_v1.base_query import FieldFilter

        query = (
            self._org(org_id)
            .collection("workOrders")
            .where(filter=FieldFilter("status", "in", list(ACTIVE_STATUSES)))
            .select(["teamId", "assigneeIds", "status"])
        )
        out = []
        for d in query.stream():
            w = d.to_dict()
            out.append(ActiveWork(w.get("teamId"), list(w.get("assigneeIds") or []), w["status"]))
        return out

    def assignee_work(self, org_id: str, uid: str, since: datetime | None, limit: int) -> list[WorkSummary]:
        from google.cloud import firestore
        from google.cloud.firestore_v1.base_query import FieldFilter

        query = (
            self._org(org_id)
            .collection("workOrders")
            .where(filter=FieldFilter("assigneeIds", "array_contains", uid))
        )
        if since is not None:
            query = query.where(filter=FieldFilter("updatedAt", ">=", since))
        query = query.order_by("updatedAt", direction=firestore.Query.DESCENDING).limit(limit)
        out = []
        for d in query.stream():
            w = d.to_dict()
            out.append(
                WorkSummary(
                    d.id, w["number"], w["title"], w["status"], w["createdAt"], w["updatedAt"], w["slaDueAt"]
                )
            )
        return out

    def skills(self, org_id: str) -> list[str]:
        snap = self._org(org_id).get()
        return list((snap.to_dict() or {}).get("skills") or []) if snap.exists else []

    def set_skills(self, org_id: str, skills: list[str]) -> None:
        self._org(org_id).update({"skills": skills})

    def time_zone(self, org_id: str) -> str:
        snap = self._org(org_id).get()
        return (snap.to_dict() or {}).get("timeZone") or "Europe/Istanbul"


def _minutes(hhmm: str) -> int:
    h, m = hhmm.split(":")
    return int(h) * 60 + int(m)


def on_shift(schedule: list[Shift | None], local: datetime) -> bool:
    """True when [local] falls in the member's working hours. No schedule = always on shift."""
    if not schedule:
        return True
    now = local.hour * 60 + local.minute
    today = schedule[local.weekday()]
    if today is not None:
        start, end = _minutes(today.start), _minutes(today.end)
        if start < end and start <= now < end:
            return True
        if end <= start and now >= start:  # overnight shift, evening part
            return True
    yesterday = schedule[(local.weekday() - 1) % 7]
    if yesterday is not None:
        start, end = _minutes(yesterday.start), _minutes(yesterday.end)
        if end <= start and now < end:  # overnight shift, morning part
            return True
    return False


def presence(member: MemberView, local: datetime, in_field: bool) -> str:
    leave_active = member.availability != AvailabilityMode.SCHEDULE and (
        member.availability_until is None or member.availability_until > local
    )
    if leave_active:
        return Presence.SICK if member.availability == AvailabilityMode.SICK else Presence.ON_LEAVE
    if in_field:
        return Presence.IN_FIELD
    return Presence.AVAILABLE if on_shift(member.schedule, local) else Presence.OFF_SHIFT


def _clean_skills(skills: list[str]) -> list[str]:
    return list(dict.fromkeys(s.strip() for s in skills if s.strip()))


class WorkforceService:
    def __init__(
        self, repo: WorkforceRepository, now: Callable[[], datetime] = lambda: datetime.now(UTC)
    ) -> None:
        self.repo = repo
        # (org id, team id) callbacks after a team is deleted (vehicles drop the team).
        self.team_deleted: list[Callable[[str, str], None]] = []
        self.now = now

    # --- access -------------------------------------------------------------------------------

    @staticmethod
    def _viewer(principal: Principal) -> str:
        org_id = principal.require_organization()
        if principal.role not in VIEWER_ROLES:
            raise WorkforceError("forbidden", "Role cannot view the workforce")
        return org_id

    @staticmethod
    def _admin(principal: Principal) -> str:
        org_id = principal.require_organization()
        if principal.role not in ADMIN_ROLES:
            raise WorkforceError("forbidden", "Role cannot manage the workforce")
        return org_id

    def _local_now(self, org_id: str) -> datetime:
        return self.now().astimezone(ZoneInfo(self.repo.time_zone(org_id)))

    # --- members ------------------------------------------------------------------------------

    def members(self, principal: Principal) -> list[MemberView]:
        org_id = self._viewer(principal)
        return self._members(org_id)

    def _members(self, org_id: str) -> list[MemberView]:
        work = self.repo.active_work(org_id)
        team_of = {uid: t.id for t in self.repo.teams(org_id) for uid in t.member_uids}
        local = self._local_now(org_id)
        members = self.repo.members(org_id)
        for m in members:
            mine = [w for w in work if m.uid in w.assignee_ids]
            m.team_id = team_of.get(m.uid)
            m.active_work_orders = len(mine)
            m.presence = presence(m, local, any(w.status in FIELD_STATUSES for w in mine))
        return sorted(members, key=lambda m: m.display_name.lower())

    def member_detail(self, principal: Principal, uid: str) -> MemberDetail:
        org_id = self._viewer(principal)
        member = next((m for m in self._members(org_id) if m.uid == uid), None)
        if member is None:
            raise WorkforceError("not_found", "Member not found")
        local = self._local_now(org_id)
        week_start = (local - timedelta(days=local.weekday())).replace(
            hour=0, minute=0, second=0, microsecond=0
        )
        week = self.repo.assignee_work(org_id, uid, since=week_start, limit=200)
        done = [w for w in week if w.status == "COMPLETED"]
        avg = sum((w.updated_at - w.created_at for w in done), timedelta()) / len(done) if done else None
        sla = sum(1 for w in done if w.updated_at <= w.sla_due_at) / len(done) if done else None
        stats = WeekStats(len(done), member.active_work_orders, avg, sla)
        history = self.repo.assignee_work(org_id, uid, since=None, limit=10)
        return MemberDetail(member, stats, history)

    def update_member(
        self,
        principal: Principal,
        uid: str,
        *,
        skills: list[str] | None = None,
        schedule: list[Shift | None] | None = None,
        availability: str | None = None,
        availability_until: datetime | None = None,
    ) -> MemberView:
        org_id = self._admin(principal)
        member = next((m for m in self.repo.members(org_id) if m.uid == uid), None)
        if member is None:
            raise WorkforceError("not_found", "Member not found")
        if skills is not None:
            member.skills = self._validated_skills(org_id, skills)
        if schedule is not None:
            if len(schedule) not in (0, 7):
                raise WorkforceError("invalid", "Schedule must have 7 days (Monday first) or be empty")
            for s in schedule:
                if s and not (_HHMM.match(s.start) and _HHMM.match(s.end) and s.start != s.end):
                    raise WorkforceError("invalid", "Shift times must be HH:MM and differ")
            member.schedule = schedule
        if availability is not None:
            if availability not in AvailabilityMode.ALL:
                raise WorkforceError("invalid", "Unknown availability")
            member.availability = availability
            member.availability_until = (
                None if availability == AvailabilityMode.SCHEDULE else availability_until
            )
        self.repo.update_member(org_id, member, self.now())
        return next(m for m in self._members(org_id) if m.uid == uid)

    # --- skills -------------------------------------------------------------------------------

    def skills(self, principal: Principal) -> list[str]:
        return self.repo.skills(self._viewer(principal))

    def set_skills(self, principal: Principal, skills: list[str]) -> list[str]:
        org_id = self._admin(principal)
        cleaned = _clean_skills(skills)
        if len(cleaned) > MAX_SKILLS or any(len(s) > 40 for s in cleaned):
            raise WorkforceError("invalid", "Too many or too long skills")
        self.repo.set_skills(org_id, sorted(cleaned, key=str.lower))
        return self.repo.skills(org_id)

    def _validated_skills(self, org_id: str, skills: list[str]) -> list[str]:
        cleaned = _clean_skills(skills)
        unknown = set(cleaned) - set(self.repo.skills(org_id))
        if unknown:
            raise WorkforceError("invalid", f"Unknown skills: {', '.join(sorted(unknown))}")
        return cleaned

    # --- teams --------------------------------------------------------------------------------

    def teams(self, principal: Principal) -> list[Team]:
        """Teams ordered by current load (least busy first) — basis for assignment suggestions."""
        org_id = self._viewer(principal)
        load: dict[str, int] = {}
        for w in self.repo.active_work(org_id):
            if w.team_id:
                load[w.team_id] = load.get(w.team_id, 0) + 1
        teams = self.repo.teams(org_id)
        for t in teams:
            t.active_work_orders = load.get(t.id, 0)
        return sorted(teams, key=lambda t: (t.active_work_orders, t.name.lower()))

    def delete_team(self, principal: Principal, team_id: str) -> None:
        """Figma: Web · Ekip detayı · Ekibi sil. Only a team without open work; its members become
        team-less, its vehicles lose the team (team_deleted listeners) and its chat is no longer listed.
        Closed work keeps the team id, so history and reports still show it."""
        org_id = self._admin(principal)
        team = next((t for t in self.repo.teams(org_id) if t.id == team_id), None)
        if team is None:
            raise WorkforceError("not_found", "Team not found")
        open_work = sum(1 for w in self.repo.active_work(org_id) if w.team_id == team_id)
        if open_work:
            raise WorkforceError(
                "conflict", f"The team has {open_work} open work orders; reassign them first"
            )
        self.repo.delete_team(org_id, team_id)
        for listener in self.team_deleted:
            listener(org_id, team_id)

    def create_team(self, principal: Principal, **fields) -> Team:
        return self._save_team(principal, None, **fields)

    def update_team(self, principal: Principal, team_id: str, **fields) -> Team:
        return self._save_team(principal, team_id, **fields)

    def _save_team(
        self,
        principal: Principal,
        team_id: str | None,
        *,
        name: str,
        region: str | None,
        skills: list[str],
        leader_uid: str | None,
        member_uids: list[str],
    ) -> Team:
        org_id = self._admin(principal)
        known = {m.uid for m in self.repo.members(org_id)}
        uids = list(dict.fromkeys(member_uids + ([leader_uid] if leader_uid else [])))
        if not set(uids) <= known:
            raise WorkforceError("invalid", "Team members must belong to the organization")
        teams = self.repo.teams(org_id)
        existing = next((t for t in teams if t.id == team_id), None) if team_id else None
        if team_id and existing is None:
            raise WorkforceError("not_found", "Team not found")
        if any(t.name.lower() == name.strip().lower() and t.id != team_id for t in teams):
            raise WorkforceError("conflict", "A team with this name already exists")
        now = self.now()
        team = Team(
            id=team_id or uuid.uuid4().hex,
            organization_id=org_id,
            name=name.strip(),
            region=region.strip() if region else None,
            skills=self._validated_skills(org_id, skills),
            leader_uid=leader_uid,
            member_uids=uids,
            created_at=existing.created_at if existing else now,
            updated_at=now,
        )
        # A person belongs to one team: selecting them here moves them out of their old team.
        changed = [team]
        for other in teams:
            if other.id == team.id:
                continue
            moved = [u for u in other.member_uids if u in uids]
            if moved:
                other.member_uids = [u for u in other.member_uids if u not in uids]
                if other.leader_uid in moved:
                    other.leader_uid = None
                other.updated_at = now
                changed.append(other)
        self.repo.save_teams(changed, create=None if existing else team)
        return team
