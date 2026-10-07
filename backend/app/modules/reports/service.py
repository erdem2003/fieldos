"""Reports (Figma: Raporlar): performance for a date range, derived from work orders on request.

Inputs are the work orders created in the range (opened, categories, assets), the work orders
completed in the range (completion, SLA, team and people performance) and current open work
(overdue list, blocked count). Days are counted in the organization's time zone. Nothing is
stored; ranges are capped so a request stays a handful of Firestore queries.
"""

from __future__ import annotations

from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import UTC, date, datetime, time, timedelta
from typing import Protocol
from zoneinfo import ZoneInfo

from app.core.security import Principal, Role
from app.modules.workforce.service import Team, WorkforceRepository
from app.modules.workorders.domain import WorkOrder, WorkOrderStatus

S = WorkOrderStatus
VIEWERS = frozenset({Role.COMPANY_ADMIN, Role.OPERATIONS_MANAGER, Role.TEAM_LEADER})
MAX_DAYS = 366
MAX_ROWS = 5000
MAINTENANCE_CATEGORY = "Bakım"


class ReportError(Exception):
    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code


class ReportRepository(Protocol):
    def created_between(self, org_id: str, start: datetime, end: datetime, limit: int) -> list[WorkOrder]: ...
    def completed_between(
        self, org_id: str, start: datetime, end: datetime, limit: int
    ) -> list[WorkOrder]: ...
    def open_work(self, org_id: str, limit: int) -> list[WorkOrder]: ...
    def asset_names(self, org_id: str) -> dict[str, str]: ...


@dataclass
class Summary:
    opened: int = 0
    completed: int = 0
    sla_met_pct: int | None = None  # completed on time / completed
    avg_response_minutes: int | None = None  # created → accepted
    avg_completion_minutes: int | None = None  # accepted → completed


@dataclass
class Performance:
    id: str
    name: str
    completed: int = 0
    sla_met_pct: int | None = None
    avg_completion_minutes: int | None = None
    blocked: int = 0  # open work blocked right now


@dataclass
class Report:
    start: date
    end: date
    summary: Summary
    previous: Summary  # the same number of days just before
    daily: list[tuple[date, int, int]] = field(default_factory=list)  # (day, opened, completed)
    teams: list[Performance] = field(default_factory=list)
    people: list[Performance] = field(default_factory=list)
    categories: list[tuple[str, int]] = field(default_factory=list)
    assets: list[tuple[str, str, int]] = field(
        default_factory=list
    )  # (id, name, work orders excl. maintenance)
    overdue: list[WorkOrder] = field(default_factory=list)


def _minutes(values: list[timedelta]) -> int | None:
    return int(sum(v.total_seconds() for v in values) / len(values) // 60) if values else None


def _pct(part: int, whole: int) -> int | None:
    return round(100 * part / whole) if whole else None


def _on_time(w: WorkOrder) -> bool:
    return w.completed_at is not None and w.completed_at <= w.sla_due_at


class ReportService:
    def __init__(
        self,
        repo: ReportRepository,
        workforce: WorkforceRepository,
        now: Callable[[], datetime] = lambda: datetime.now(UTC),
    ) -> None:
        self.repo = repo
        self.workforce = workforce
        self.now = now
        # Work order read rules (team leaders: own teams + work without a team); set by the app.
        self.scope = None

    def report(
        self,
        principal: Principal,
        start: date,
        end: date,
        team_id: str | None = None,
        region: str | None = None,
    ) -> Report:
        org_id = principal.require_organization()
        if principal.role not in VIEWERS:
            raise ReportError("forbidden", "Role cannot view reports")
        if end < start:
            raise ReportError("invalid", "End date is before start date")
        days = (end - start).days + 1
        if days > MAX_DAYS:
            raise ReportError("invalid", f"Range is limited to {MAX_DAYS} days")
        tz = ZoneInfo(self.workforce.time_zone(org_id))

        def bounds(d0: date, d1: date) -> tuple[datetime, datetime]:
            return (
                datetime.combine(d0, time.min, tz).astimezone(UTC),
                datetime.combine(d1 + timedelta(days=1), time.min, tz).astimezone(UTC),
            )

        region_key = (region or "").strip().lower()
        # Team leaders report on their own teams only.
        led = self.scope.led_teams(principal) if self.scope else None
        if led is not None and team_id and team_id not in led:
            raise ReportError("forbidden", "Team leaders see their own team's report")

        def keep(w: WorkOrder) -> bool:
            return (
                (not team_id or w.team_id == team_id)
                and (led is None or w.team_id in led)
                and (not region_key or (w.location.region or "").strip().lower() == region_key)
            )

        lo, hi = bounds(start, end)
        opened = [w for w in self.repo.created_between(org_id, lo, hi, MAX_ROWS) if keep(w)]
        completed = [
            w
            for w in self.repo.completed_between(org_id, lo, hi, MAX_ROWS)
            if keep(w) and w.status == S.COMPLETED
        ]
        prev_lo, prev_hi = bounds(start - timedelta(days=days), start - timedelta(days=1))
        prev_opened = [w for w in self.repo.created_between(org_id, prev_lo, prev_hi, MAX_ROWS) if keep(w)]
        prev_completed = [
            w
            for w in self.repo.completed_between(org_id, prev_lo, prev_hi, MAX_ROWS)
            if keep(w) and w.status == S.COMPLETED
        ]
        open_work = [w for w in self.repo.open_work(org_id, MAX_ROWS) if keep(w)]

        teams = {t.id: t for t in self.workforce.teams(org_id)}
        names = {m.uid: m.display_name for m in self.workforce.members(org_id)}
        now = self.now()
        return Report(
            start=start,
            end=end,
            summary=self._summary(opened, completed),
            previous=self._summary(prev_opened, prev_completed),
            daily=self._daily(start, days, tz, opened, completed),
            teams=self._teams(teams, completed, open_work, team_id),
            people=self._people(names, completed),
            categories=self._count(w.category or "—" for w in opened),
            assets=self._assets(org_id, opened),
            overdue=sorted((w for w in open_work if w.sla_due_at < now), key=lambda w: w.sla_due_at),
        )

    @staticmethod
    def _summary(opened: list[WorkOrder], completed: list[WorkOrder]) -> Summary:
        response = [w.accepted_at - w.created_at for w in opened if w.accepted_at]
        work = [w.completed_at - w.accepted_at for w in completed if w.accepted_at and w.completed_at]
        return Summary(
            opened=len(opened),
            completed=len(completed),
            sla_met_pct=_pct(sum(1 for w in completed if _on_time(w)), len(completed)),
            avg_response_minutes=_minutes(response),
            avg_completion_minutes=_minutes(work),
        )

    @staticmethod
    def _daily(start: date, days: int, tz: ZoneInfo, opened: list[WorkOrder], completed: list[WorkOrder]):
        o: dict[date, int] = {}
        c: dict[date, int] = {}
        for w in opened:
            d = w.created_at.astimezone(tz).date()
            o[d] = o.get(d, 0) + 1
        for w in completed:
            d = w.completed_at.astimezone(tz).date()
            c[d] = c.get(d, 0) + 1
        return [
            (
                start + timedelta(days=i),
                o.get(start + timedelta(days=i), 0),
                c.get(start + timedelta(days=i), 0),
            )
            for i in range(days)
        ]

    @staticmethod
    def _perf(pid: str, name: str, done: list[WorkOrder], blocked: int = 0) -> Performance:
        work = [w.completed_at - w.accepted_at for w in done if w.accepted_at and w.completed_at]
        return Performance(
            pid,
            name,
            len(done),
            _pct(sum(1 for w in done if _on_time(w)), len(done)),
            _minutes(work),
            blocked,
        )

    def _teams(self, teams: dict[str, Team], completed, open_work, only: str | None) -> list[Performance]:
        out = []
        for t in teams.values():
            if only and t.id != only:
                continue
            done = [w for w in completed if w.team_id == t.id]
            blocked = sum(1 for w in open_work if w.team_id == t.id and w.status == S.BLOCKED)
            if done or blocked or t.member_uids:
                out.append(self._perf(t.id, t.name, done, blocked))
        return sorted(out, key=lambda p: (-p.completed, p.name.lower()))

    def _people(self, names: dict[str, str], completed: list[WorkOrder]) -> list[Performance]:
        by: dict[str, list[WorkOrder]] = {}
        for w in completed:
            for uid in w.assignee_ids:
                by.setdefault(uid, []).append(w)
        out = [self._perf(uid, names.get(uid, uid), done) for uid, done in by.items()]
        return sorted(out, key=lambda p: (-p.completed, p.name.lower()))

    @staticmethod
    def _count(values) -> list[tuple[str, int]]:
        counts: dict[str, int] = {}
        for v in values:
            counts[v] = counts.get(v, 0) + 1
        return sorted(counts.items(), key=lambda kv: (-kv[1], kv[0].lower()))

    def _assets(self, org_id: str, opened: list[WorkOrder]) -> list[tuple[str, str, int]]:
        counts = self._count(w.asset_id for w in opened if w.asset_id and w.category != MAINTENANCE_CATEGORY)
        if not counts:
            return []
        names = self.repo.asset_names(org_id)
        return [(aid, names.get(aid, aid), n) for aid, n in counts[:10]]
