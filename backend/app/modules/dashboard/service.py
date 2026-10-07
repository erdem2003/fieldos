"""Operations dashboard: one read model computed from work orders and teams (Figma: Dashboard).

Everything is derived on request; nothing is stored. Open work is read in one query (bounded by
MAX_OPEN), which keeps the page to a handful of Firestore reads for MVP-sized organizations.
"""

from __future__ import annotations

from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import UTC, datetime, timedelta
from typing import Protocol
from zoneinfo import ZoneInfo

from app.core.security import Principal, Role
from app.modules.workforce.service import Team, WorkforceRepository
from app.modules.workorders.domain import Priority, WorkOrder, WorkOrderEvent, WorkOrderStatus

S = WorkOrderStatus
VIEWER_ROLES = frozenset({Role.COMPANY_ADMIN, Role.OPERATIONS_MANAGER, Role.TEAM_LEADER})
OPEN_STATUSES = (
    S.CREATED,
    S.ASSIGNED,
    S.ACCEPTED,
    S.ON_THE_WAY,
    S.IN_PROGRESS,
    S.BLOCKED,
    S.PENDING_REVIEW,
    S.REJECTED,
)
ACTIVE_STATUSES = frozenset({S.ASSIGNED, S.ACCEPTED, S.ON_THE_WAY, S.IN_PROGRESS, S.BLOCKED})
FIELD_STATUSES = frozenset({S.ON_THE_WAY, S.IN_PROGRESS})
SLA_RISK_WINDOW = timedelta(hours=2)
MAX_OPEN = 500
MAX_PENDING = 6
PERIOD_DAYS = {"today": 0, "7d": 7, "30d": 30}
# Which of a team's jobs represents it on the dashboard card (most advanced first).
_CARD_ORDER = {S.BLOCKED: 0, S.IN_PROGRESS: 1, S.ON_THE_WAY: 2, S.ACCEPTED: 3, S.ASSIGNED: 4}
_PRIORITY_ORDER = {Priority.CRITICAL: 0, Priority.HIGH: 1, Priority.MEDIUM: 2, Priority.LOW: 3}


class DashboardError(Exception):
    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code


class DashboardRepository(Protocol):
    def open_work(self, org_id: str, limit: int) -> list[WorkOrder]: ...
    def completed_since(self, org_id: str, since: datetime) -> list[WorkOrder]: ...
    def accepted_since(self, org_id: str, since: datetime) -> list[WorkOrder]: ...
    def last_event(self, org_id: str, wo_id: str) -> WorkOrderEvent | None: ...


class FirestoreDashboardRepository:
    def __init__(self, client) -> None:
        self.db = client

    def _col(self, org_id: str):
        return self.db.collection("organizations").document(org_id).collection("workOrders")

    def open_work(self, org_id: str, limit: int) -> list[WorkOrder]:
        from google.cloud.firestore_v1.base_query import FieldFilter

        from app.modules.workorders.repository import _from_doc

        query = self._col(org_id).where(filter=FieldFilter("status", "in", [s.value for s in OPEN_STATUSES]))
        return [_from_doc(d.id, d.to_dict()) for d in query.limit(limit).stream()]

    def completed_since(self, org_id: str, since: datetime) -> list[WorkOrder]:
        from google.cloud.firestore_v1.base_query import FieldFilter

        from app.modules.workorders.repository import _from_doc

        query = self._col(org_id).where(filter=FieldFilter("completedAt", ">=", since))
        return [_from_doc(d.id, d.to_dict()) for d in query.stream()]

    def accepted_since(self, org_id: str, since: datetime) -> list[WorkOrder]:
        from google.cloud.firestore_v1.base_query import FieldFilter

        from app.modules.workorders.repository import _from_doc

        query = self._col(org_id).where(filter=FieldFilter("acceptedAt", ">=", since))
        return [_from_doc(d.id, d.to_dict()) for d in query.stream()]

    def last_event(self, org_id: str, wo_id: str) -> WorkOrderEvent | None:
        from google.cloud import firestore

        events = (
            self._col(org_id)
            .document(wo_id)
            .collection("events")
            .order_by("at", direction=firestore.Query.DESCENDING)
            .limit(1)
            .stream()
        )
        for d in events:
            e = d.to_dict()
            return WorkOrderEvent(
                work_order_id=wo_id,
                organization_id=org_id,
                type=e.get("type", ""),
                actor_uid=e.get("actorUid", ""),
                at=e["at"],
                from_status=WorkOrderStatus(e["fromStatus"]) if e.get("fromStatus") else None,
                to_status=WorkOrderStatus(e["toStatus"]) if e.get("toStatus") else None,
                reason=e.get("reason"),
            )
        return None


@dataclass
class TeamCard:
    team: Team
    state: str  # available | assigned | on_the_way | in_progress | blocked
    current: WorkOrder | None
    done_today: int
    planned_today: int  # done today + still active


@dataclass
class PendingItem:
    kind: str  # unassigned | rejected | blocked | review
    work_order: WorkOrder
    reason: str | None = None  # block / reject reason, or the technician's note on review
    suggested_team: Team | None = None
    reason_by: str | None = None  # uid who blocked / rejected / sent for review
    since: datetime | None = None  # when the decision started waiting
    resume_to: WorkOrderStatus | None = None  # blocked: the step to continue from


@dataclass
class Approvals:
    """Figma: Onay bekleyenler. Every open decision, most urgent first."""

    items: list[PendingItem]
    counts: dict[str, int]


@dataclass
class Upkeep:
    """Figma: Dashboard / Bakım ve belgeler — equipment maintenance and vehicle dates needing attention."""

    assets_overdue: int = 0
    assets_due: int = 0  # within 14 days
    vehicles_overdue: int = 0
    vehicles_due: int = 0  # within 30 days


@dataclass
class Dashboard:
    user_name: str
    period: str
    open: int
    sla_risk: int
    sla_risk_critical: int
    completed: int
    completed_today: int
    avg_response_minutes: int | None
    teams_in_field: int
    teams_total: int
    teams_available: int
    teams: list[TeamCard] = field(default_factory=list)
    pending: list[PendingItem] = field(default_factory=list)
    upkeep: Upkeep = field(default_factory=Upkeep)


class DashboardService:
    def __init__(
        self,
        repo: DashboardRepository,
        workforce: WorkforceRepository,
        now: Callable[[], datetime] = lambda: datetime.now(UTC),
    ) -> None:
        self.repo = repo
        self.workforce = workforce
        self.now = now
        # Set by the app once the asset and vehicle services exist; None = no upkeep card.
        self.upkeep: Callable[[Principal], Upkeep] | None = None
        # Work order read rules (team leaders: own teams + work without a team); set by the app.
        self.scope = None

    def _visible(self, principal: Principal, items: list[WorkOrder]) -> list[WorkOrder]:
        return [w for w in items if self.scope.visible_to(principal, w)] if self.scope else items

    def _own_teams(self, principal: Principal, teams: list[Team]) -> list[Team]:
        led = self.scope.led_teams(principal) if self.scope else None
        return teams if led is None else [t for t in teams if t.id in led]

    def dashboard(self, principal: Principal, period: str = "today") -> Dashboard:
        org_id = principal.require_organization()
        if principal.role not in VIEWER_ROLES:
            raise DashboardError("forbidden", "Role cannot view the dashboard")
        if period not in PERIOD_DAYS:
            raise DashboardError("invalid", "Unknown period")
        now = self.now()
        local = now.astimezone(ZoneInfo(self.workforce.time_zone(org_id)))
        midnight = local.replace(hour=0, minute=0, second=0, microsecond=0).astimezone(UTC)
        since = midnight - timedelta(days=PERIOD_DAYS[period])

        open_work = self._visible(principal, self.repo.open_work(org_id, MAX_OPEN))
        at_risk = [
            w for w in open_work if w.status != S.PENDING_REVIEW and w.sla_due_at < now + SLA_RISK_WINDOW
        ]
        completed = self._visible(principal, self.repo.completed_since(org_id, since))
        done_today = [w for w in completed if w.completed_at and w.completed_at >= midnight]
        accepted = [
            w for w in self._visible(principal, self.repo.accepted_since(org_id, since)) if w.accepted_at
        ]
        avg = (
            int(sum((w.accepted_at - w.created_at).total_seconds() for w in accepted) / len(accepted) // 60)
            if accepted
            else None
        )

        teams = self._own_teams(principal, self._teams(org_id, open_work))
        cards = [self._card(t, open_work, done_today) for t in teams]
        members = {m.uid: m for m in self.workforce.members(org_id)}
        me = members.get(principal.uid)
        return Dashboard(
            user_name=me.display_name if me else "",
            period=period,
            open=len(open_work),
            sla_risk=len(at_risk),
            sla_risk_critical=sum(1 for w in at_risk if w.priority == Priority.CRITICAL),
            completed=len(completed),
            completed_today=len(done_today),
            avg_response_minutes=avg,
            teams_in_field=len({w.team_id for w in open_work if w.team_id and w.status in FIELD_STATUSES}),
            teams_total=len(cards),
            teams_available=sum(1 for c in cards if c.state == "available"),
            teams=cards,
            pending=self._pending(org_id, open_work, teams),
            upkeep=self.upkeep(principal) if self.upkeep else Upkeep(),
        )

    def approvals(self, principal: Principal) -> Approvals:
        org_id = principal.require_organization()
        if principal.role not in VIEWER_ROLES:
            raise DashboardError("forbidden", "Role cannot review decisions")
        open_work = self._visible(principal, self.repo.open_work(org_id, MAX_OPEN))
        teams = self._own_teams(principal, self._teams(org_id, open_work))
        items = self._pending(org_id, open_work, teams, limit=None)
        counts = {"all": len(items), "review": 0, "blocked": 0, "unassigned": 0}
        for i in items:
            counts["unassigned" if i.kind == "rejected" else i.kind] += 1
        return Approvals(items, counts)

    def _teams(self, org_id: str, open_work: list[WorkOrder]) -> list[Team]:
        load: dict[str, int] = {}
        for w in open_work:
            if w.team_id and w.status in ACTIVE_STATUSES:
                load[w.team_id] = load.get(w.team_id, 0) + 1
        teams = self.workforce.teams(org_id)
        for t in teams:
            t.active_work_orders = load.get(t.id, 0)
        return sorted(teams, key=lambda t: (t.active_work_orders, t.name.lower()))

    @staticmethod
    def _card(team: Team, open_work: list[WorkOrder], done_today: list[WorkOrder]) -> TeamCard:
        mine = [w for w in open_work if w.team_id == team.id and w.status in ACTIVE_STATUSES]
        mine.sort(key=lambda w: (_CARD_ORDER[w.status], w.sla_due_at))
        current = mine[0] if mine else None
        state = (
            "available"
            if current is None
            else {
                S.BLOCKED: "blocked",
                S.IN_PROGRESS: "in_progress",
                S.ON_THE_WAY: "on_the_way",
            }.get(current.status, "assigned")
        )
        done = sum(1 for w in done_today if w.team_id == team.id)
        return TeamCard(team, state, current, done, done + len(mine))

    def _pending(
        self, org_id: str, open_work: list[WorkOrder], teams: list[Team], limit: int | None = MAX_PENDING
    ) -> list[PendingItem]:
        """Decisions waiting for a supervisor, most urgent first (Figma: “Senden bekleyenler”)."""

        def urgency(w: WorkOrder):
            return (_PRIORITY_ORDER[w.priority], w.sla_due_at)

        unassigned = sorted((w for w in open_work if w.status in (S.CREATED, S.REJECTED)), key=urgency)
        blocked = sorted((w for w in open_work if w.status == S.BLOCKED), key=urgency)
        review = sorted((w for w in open_work if w.status == S.PENDING_REVIEW), key=lambda w: w.updated_at)
        urgent = [w for w in unassigned if w.priority in (Priority.CRITICAL, Priority.HIGH)]
        rest = [w for w in unassigned if w.priority not in (Priority.CRITICAL, Priority.HIGH)]

        items: list[PendingItem] = []
        for w in urgent + blocked + review + rest:
            if limit is not None and len(items) >= limit:
                break
            if w.status == S.CREATED:
                suggested = self._suggest(w, teams)
                items.append(PendingItem("unassigned", w, suggested_team=suggested, since=w.created_at))
                continue
            event = self.repo.last_event(org_id, w.id)
            item = PendingItem(
                {S.REJECTED: "rejected", S.BLOCKED: "blocked"}.get(w.status, "review"),
                w,
                reason=event.reason if event else None,
                reason_by=event.actor_uid if event else None,
                since=event.at if event else w.updated_at,
            )
            if w.status == S.REJECTED:
                # The team that turned the job down is not suggested again.
                item.suggested_team = self._suggest(w, [t for t in teams if t.id != w.team_id])
            elif w.status == S.BLOCKED and event and event.to_status == S.BLOCKED:
                item.resume_to = event.from_status
            items.append(item)
        return items

    @staticmethod
    def _suggest(w: WorkOrder, teams: list[Team]) -> Team | None:
        """Least loaded team in the same region, else the least loaded team (teams are load-sorted)."""
        staffed = [t for t in teams if t.member_uids]
        region = (w.location.region or "").strip().lower()
        same = [t for t in staffed if region and (t.region or "").strip().lower() == region]
        return (same or staffed or [None])[0]


def upkeep(assets, vehicles, principal: Principal) -> Upkeep:
    """Counts from the asset and vehicle registers (same thresholds as their pages)."""
    a = [v.maintenance for v in assets.list(principal)]
    v = [x.due for x in vehicles.list(principal)]
    return Upkeep(a.count("overdue"), a.count("due"), v.count("overdue"), v.count("due"))
