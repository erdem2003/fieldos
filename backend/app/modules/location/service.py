"""Live location of field staff (Figma: Canlı konum).

Policy (user decision 2026-10-04): a person shares their position only while on shift, not on leave,
not paused, and while they have a work order that is on the way or in progress. The phone asks
`policy()` and posts a fix every 30 s while allowed; the server re-checks every fix.

Firestore layout:
    organizations/{orgId}/members/{uid}          lastLocation {lat, lng, accuracyM, at}, locationPausedAt
    organizations/{orgId}/locations/{autoId}     uid, lat, lng, accuracyM, at, expireAt  (TTL: 7 days)
"""

from __future__ import annotations

import logging
from collections.abc import Callable
from dataclasses import dataclass
from datetime import UTC, datetime, timedelta
from typing import Protocol
from zoneinfo import ZoneInfo

from app.core.realtime import Broker, NullBroker
from app.core.security import Principal, Role
from app.modules.workforce.service import AvailabilityMode, WorkforceRepository, on_shift
from app.modules.workorders.domain import WorkOrder, WorkOrderStatus

S = WorkOrderStatus
SHARER_ROLES = frozenset({Role.FIELD_TECHNICIAN, Role.TEAM_LEADER})
VIEWER_ROLES = frozenset({Role.COMPANY_ADMIN, Role.OPERATIONS_MANAGER, Role.TEAM_LEADER})
SHARE_STATUSES = frozenset({"ON_THE_WAY", "IN_PROGRESS"})
logger = logging.getLogger(__name__)
INTERVAL_SECONDS = 30
HISTORY_TTL = timedelta(days=7)
# A fix older than this is shown faded on the map and no longer counts as "live".
STALE_AFTER = timedelta(minutes=5)
MAX_CLOCK_SKEW = timedelta(minutes=2)
MAX_FIX_AGE = timedelta(minutes=10)


class Reason:
    SHARING = "sharing"
    PAUSED = "paused"
    OFF_SHIFT = "off_shift"
    ON_LEAVE = "on_leave"
    NO_ACTIVE_WORK = "no_active_work"
    NOT_FIELD_ROLE = "not_field_role"


@dataclass
class Fix:
    lat: float
    lng: float
    accuracy_m: float | None
    at: datetime


@dataclass
class LiveState:
    uid: str
    last: Fix | None
    paused_at: datetime | None


@dataclass
class Policy:
    should_share: bool
    reason: str
    interval_seconds: int
    paused_at: datetime | None


@dataclass
class LiveMember:
    uid: str
    display_name: str
    team_id: str | None
    fix: Fix
    stale: bool
    paused: bool
    current_work_id: str | None


class LocationError(Exception):
    def __init__(self, code: str, message: str, reason: str | None = None) -> None:
        super().__init__(message)
        self.code = code
        self.reason = reason


class LocationRepository(Protocol):
    def states(self, org_id: str) -> dict[str, LiveState]: ...
    def save_fix(self, org_id: str, uid: str, fix: Fix, expire_at: datetime) -> None: ...
    def set_paused(self, org_id: str, uid: str, paused_at: datetime | None) -> None: ...


class OpenWorkSource(Protocol):
    def open_work(self, org_id: str, limit: int) -> list[WorkOrder]: ...


class FirestoreLocationRepository:
    def __init__(self, client) -> None:
        self.db = client

    def _org(self, org_id: str):
        return self.db.collection("organizations").document(org_id)

    def states(self, org_id: str) -> dict[str, LiveState]:
        out = {}
        for d in (
            self._org(org_id).collection("members").select(["lastLocation", "locationPausedAt"]).stream()
        ):
            m = d.to_dict()
            loc = m.get("lastLocation")
            fix = Fix(loc["lat"], loc["lng"], loc.get("accuracyM"), loc["at"]) if loc else None
            out[d.id] = LiveState(d.id, fix, m.get("locationPausedAt"))
        return out

    def save_fix(self, org_id: str, uid: str, fix: Fix, expire_at: datetime) -> None:
        batch = self.db.batch()
        point = {"lat": fix.lat, "lng": fix.lng, "accuracyM": fix.accuracy_m, "at": fix.at}
        batch.update(self._org(org_id).collection("members").document(uid), {"lastLocation": point})
        batch.set(
            self._org(org_id).collection("locations").document(),
            {**point, "uid": uid, "organizationId": org_id, "expireAt": expire_at},
        )
        batch.commit()

    def set_paused(self, org_id: str, uid: str, paused_at: datetime | None) -> None:
        self._org(org_id).collection("members").document(uid).update({"locationPausedAt": paused_at})


class LocationService:
    def __init__(
        self,
        repo: LocationRepository,
        workforce: WorkforceRepository,
        work: OpenWorkSource,
        broker: Broker | None = None,
        now: Callable[[], datetime] = lambda: datetime.now(UTC),
    ) -> None:
        # Organization's (interval seconds, retention days) from Settings; built-in defaults when unset.
        self.org_policy: Callable[[str], tuple[int, int]] | None = None
        self.repo = repo
        self.workforce = workforce
        self.work = work
        self.now = now
        # Work order read rules (team leaders: own teams + work without a team); set by the app.
        self.scope = None
        self.broker = broker or NullBroker()

    # ---- phone side ----------------------------------------------------------------------------

    def policy(self, principal: Principal) -> Policy:
        org_id = principal.require_organization()
        state = self.repo.states(org_id).get(principal.uid)
        paused_at = state.paused_at if state else None
        reason = self._reason(org_id, principal, paused_at)
        return Policy(reason == Reason.SHARING, reason, self._settings(org_id)[0], paused_at)

    def _reason(self, org_id: str, principal: Principal, paused_at: datetime | None) -> str:
        if principal.role not in SHARER_ROLES:
            return Reason.NOT_FIELD_ROLE
        member = next((m for m in self.workforce.members(org_id) if m.uid == principal.uid), None)
        if member is None:
            return Reason.NOT_FIELD_ROLE
        now = self.now()
        local = now.astimezone(ZoneInfo(self.workforce.time_zone(org_id)))
        if member.availability != AvailabilityMode.SCHEDULE and (
            member.availability_until is None or member.availability_until > now
        ):
            return Reason.ON_LEAVE
        if not on_shift(member.schedule, local):
            return Reason.OFF_SHIFT
        if not any(
            principal.uid in w.assignee_ids and w.status in SHARE_STATUSES
            for w in self.workforce.active_work(org_id)
        ):
            return Reason.NO_ACTIVE_WORK
        if paused_at is not None:
            return Reason.PAUSED
        return Reason.SHARING

    def report(
        self, principal: Principal, lat: float, lng: float, accuracy_m: float | None, at: datetime | None
    ) -> Policy:
        policy = self.policy(principal)
        if not policy.should_share:
            # The phone stops its updates when it sees this.
            raise LocationError("not_sharing", "Location sharing is not active", policy.reason)
        now = self.now()
        at = at or now
        if at > now + MAX_CLOCK_SKEW or at < now - MAX_FIX_AGE:
            raise LocationError("invalid", "Location time is out of range")
        org_id = principal.require_organization()
        self.repo.save_fix(
            org_id,
            principal.uid,
            Fix(lat, lng, accuracy_m, at),
            at + timedelta(days=self._settings(org_id)[1]),
        )
        self.broker.publish(org_id, {"type": "location", "uid": principal.uid})
        return policy

    def pause(self, principal: Principal, paused: bool) -> Policy:
        org_id = principal.require_organization()
        if principal.role not in SHARER_ROLES:
            raise LocationError("forbidden", "Only field staff share their location")
        self.repo.set_paused(org_id, principal.uid, self.now() if paused else None)
        self.broker.publish(org_id, {"type": "location", "uid": principal.uid})
        return self.policy(principal)

    # ---- map side ------------------------------------------------------------------------------

    def live(self, principal: Principal) -> tuple[list[LiveMember], list[WorkOrder]]:
        """Field staff with a known position (fresh or stale) and open work orders for the map."""
        org_id = principal.require_organization()
        if principal.role not in VIEWER_ROLES:
            raise LocationError("forbidden", "Role cannot view the operations map")
        now = self.now()
        open_work = self.work.open_work(org_id, 500)
        team_of = {uid: t.id for t in self.workforce.teams(org_id) for uid in t.member_uids}
        led = self.scope.led_teams(principal) if self.scope else None
        if led is not None:
            # Team leaders see their own teams' people and the work they may see.
            open_work = [w for w in open_work if self.scope.visible_to(principal, w)]
        names = {m.uid: m.display_name for m in self.workforce.members(org_id)}
        field = {S.ON_THE_WAY: 0, S.IN_PROGRESS: 1}
        members = []
        for uid, state in self.repo.states(org_id).items():
            if state.last is None or uid not in names or now - state.last.at > HISTORY_TTL:
                continue
            if led is not None and team_of.get(uid) not in led and uid != principal.uid:
                continue
            mine = sorted(
                (w for w in open_work if uid in w.assignee_ids and w.status in field),
                key=lambda w: field[w.status],
            )
            members.append(
                LiveMember(
                    uid=uid,
                    display_name=names[uid],
                    team_id=team_of.get(uid),
                    fix=state.last,
                    stale=now - state.last.at > STALE_AFTER or state.paused_at is not None,
                    paused=state.paused_at is not None,
                    current_work_id=mine[0].id if mine else None,
                )
            )
        return members, open_work

    def _settings(self, org_id: str) -> tuple[int, int]:
        try:
            if self.org_policy:
                return self.org_policy(org_id)
        except Exception:  # noqa: BLE001 - settings unreadable: built-in defaults
            logger.warning("Organization settings unavailable; using default location policy")
        return INTERVAL_SECONDS, HISTORY_TTL.days
