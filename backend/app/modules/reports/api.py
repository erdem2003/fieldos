from datetime import date, datetime
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, Query
from pydantic import BaseModel

from app.core.security import CurrentPrincipal
from app.modules.reports.service import Performance, Report, ReportError, ReportService, Summary

router = APIRouter(prefix="/v1", tags=["reports"])
_service: ReportService | None = None


def set_report_service(service: ReportService) -> None:
    global _service
    _service = service


def get_service() -> ReportService:
    if _service is None:
        raise RuntimeError("ReportService not configured")
    return _service


Service = Annotated[ReportService, Depends(get_service)]
_STATUS = {"forbidden": 403, "invalid": 422}


class SummaryOut(BaseModel):
    opened: int
    completed: int
    sla_met_pct: int | None
    avg_response_minutes: int | None
    avg_completion_minutes: int | None

    @classmethod
    def of(cls, s: Summary) -> "SummaryOut":
        return cls(**s.__dict__)


class DayOut(BaseModel):
    date: date
    opened: int
    completed: int


class PerformanceOut(BaseModel):
    id: str
    name: str
    completed: int
    sla_met_pct: int | None
    avg_completion_minutes: int | None
    blocked: int

    @classmethod
    def of(cls, p: Performance) -> "PerformanceOut":
        return cls(**p.__dict__)


class CountOut(BaseModel):
    id: str | None = None
    name: str
    count: int


class OverdueOut(BaseModel):
    id: str
    number: str
    title: str
    status: str
    priority: str
    team_id: str | None
    sla_due_at: datetime


class ReportOut(BaseModel):
    start: date
    end: date
    summary: SummaryOut
    previous: SummaryOut
    daily: list[DayOut]
    teams: list[PerformanceOut]
    people: list[PerformanceOut]
    categories: list[CountOut]
    assets: list[CountOut]
    overdue: list[OverdueOut]

    @classmethod
    def of(cls, r: Report) -> "ReportOut":
        return cls(
            start=r.start,
            end=r.end,
            summary=SummaryOut.of(r.summary),
            previous=SummaryOut.of(r.previous),
            daily=[DayOut(date=d, opened=o, completed=c) for d, o, c in r.daily],
            teams=[PerformanceOut.of(p) for p in r.teams],
            people=[PerformanceOut.of(p) for p in r.people],
            categories=[CountOut(name=n, count=c) for n, c in r.categories],
            assets=[CountOut(id=i, name=n, count=c) for i, n, c in r.assets],
            overdue=[
                OverdueOut(
                    id=w.id,
                    number=w.number,
                    title=w.title,
                    status=w.status.value,
                    priority=w.priority.value,
                    team_id=w.team_id,
                    sla_due_at=w.sla_due_at,
                )
                for w in r.overdue
            ],
        )


@router.get("/reports", response_model=ReportOut)
def get_report(
    principal: CurrentPrincipal,
    service: Service,
    start: Annotated[date, Query(alias="from")],
    end: Annotated[date, Query(alias="to")],
    team_id: str | None = None,
    region: str | None = None,
):
    """Performance for [from, to] (inclusive days in the organization's time zone), optionally one
    team or region, with the same-length previous period for comparison."""
    try:
        return ReportOut.of(service.report(principal, start, end, team_id, region))
    except ReportError as e:
        raise HTTPException(_STATUS.get(e.code, 400), {"code": e.code, "message": str(e)}) from e


# --- scheduled e-mail reports (schedule.py) ------------------------------------------------------

from app.modules.reports.schedule import ReportScheduleService, Schedule, ScheduleError  # noqa: E402

_schedule: ReportScheduleService | None = None


def set_schedule_service(service: ReportScheduleService) -> None:
    global _schedule
    _schedule = service


def get_schedule() -> ReportScheduleService:
    if _schedule is None:
        raise RuntimeError("ReportScheduleService not configured")
    return _schedule


ScheduleSvc = Annotated[ReportScheduleService, Depends(get_schedule)]
_SCHEDULE_STATUS = {"forbidden": 403, "invalid": 422, "unavailable": 503, "provider": 502}


def _schedule_fail(e: ScheduleError) -> HTTPException:
    return HTTPException(_SCHEDULE_STATUS.get(e.code, 400), {"code": e.code, "message": str(e)})


class ScheduleIn(BaseModel):
    weekly: bool = False
    monthly: bool = False
    recipients: list[str] = []
    sections: list[str] = []


class ScheduleOut(BaseModel):
    weekly: bool
    monthly: bool
    recipients: list[str]
    sections: list[str]
    last_sent_at: datetime | None
    last_sent_count: int
    configured: bool

    @classmethod
    def of(cls, s: Schedule, configured: bool) -> "ScheduleOut":
        return cls(
            weekly=s.weekly,
            monthly=s.monthly,
            recipients=s.recipients,
            sections=s.sections,
            last_sent_at=s.last_sent_at,
            last_sent_count=s.last_sent_count,
            configured=configured,
        )


@router.get("/report-schedule", response_model=ScheduleOut)
def get_schedule_settings(principal: CurrentPrincipal, service: ScheduleSvc):
    try:
        return ScheduleOut.of(service.get(principal), service.mailer is not None)
    except ScheduleError as e:
        raise _schedule_fail(e) from e


@router.put("/report-schedule", response_model=ScheduleOut)
def put_schedule_settings(body: ScheduleIn, principal: CurrentPrincipal, service: ScheduleSvc):
    """sections: summary, teams, overdue, assets, csv."""
    try:
        s = service.set(principal, body.weekly, body.monthly, body.recipients, body.sections)
        return ScheduleOut.of(s, service.mailer is not None)
    except ScheduleError as e:
        raise _schedule_fail(e) from e


@router.post("/report-schedule/sample", response_model=ScheduleOut)
def send_sample(principal: CurrentPrincipal, service: ScheduleSvc):
    """Sends the last 7 days now to the saved recipients."""
    try:
        return ScheduleOut.of(service.send_sample(principal), service.mailer is not None)
    except ScheduleError as e:
        raise _schedule_fail(e) from e
