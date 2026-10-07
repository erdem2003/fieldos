from datetime import datetime
from typing import Annotated, Literal

from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel

from app.core.security import CurrentPrincipal
from app.modules.dashboard.service import (
    Approvals,
    Dashboard,
    DashboardError,
    DashboardService,
    PendingItem,
    TeamCard,
)
from app.modules.workorders.domain import WorkOrder

router = APIRouter(prefix="/v1", tags=["dashboard"])
_service: DashboardService | None = None


def set_dashboard_service(service: DashboardService) -> None:
    global _service
    _service = service


def get_service() -> DashboardService:
    if _service is None:
        raise RuntimeError("DashboardService not configured")
    return _service


Service = Annotated[DashboardService, Depends(get_service)]
_STATUS = {"forbidden": 403, "invalid": 422}


class WorkRef(BaseModel):
    id: str
    number: str
    title: str
    status: str
    priority: str
    region: str | None
    address: str
    sla_due_at: datetime
    version: int
    team_id: str | None = None

    @classmethod
    def of(cls, w: WorkOrder) -> "WorkRef":
        return cls(
            id=w.id,
            number=w.number,
            title=w.title,
            status=w.status.value,
            priority=w.priority.value,
            region=w.location.region,
            address=w.location.address,
            sla_due_at=w.sla_due_at,
            version=w.version,
            team_id=w.team_id,
        )


class TeamRef(BaseModel):
    id: str
    name: str
    region: str | None
    leader_uid: str | None = None
    member_uids: list[str]
    active_work_orders: int


class TeamCardOut(BaseModel):
    team: TeamRef
    state: str
    current: WorkRef | None
    done_today: int
    planned_today: int

    @classmethod
    def of(cls, c: TeamCard) -> "TeamCardOut":
        t = c.team
        return cls(
            team=TeamRef(
                id=t.id,
                name=t.name,
                region=t.region,
                leader_uid=t.leader_uid,
                member_uids=t.member_uids,
                active_work_orders=t.active_work_orders,
            ),
            state=c.state,
            current=WorkRef.of(c.current) if c.current else None,
            done_today=c.done_today,
            planned_today=c.planned_today,
        )


class PendingOut(BaseModel):
    kind: str
    work_order: WorkRef
    reason: str | None
    suggested_team: TeamRef | None
    reason_by: str | None = None
    since: datetime | None = None
    resume_to: str | None = None

    @classmethod
    def of(cls, p: PendingItem) -> "PendingOut":
        t = p.suggested_team
        return cls(
            kind=p.kind,
            work_order=WorkRef.of(p.work_order),
            reason=p.reason,
            suggested_team=TeamRef(
                id=t.id,
                name=t.name,
                region=t.region,
                leader_uid=t.leader_uid,
                member_uids=t.member_uids,
                active_work_orders=t.active_work_orders,
            )
            if t
            else None,
            reason_by=p.reason_by,
            since=p.since,
            resume_to=p.resume_to.value if p.resume_to else None,
        )


class UpkeepOut(BaseModel):
    assets_overdue: int
    assets_due: int
    vehicles_overdue: int
    vehicles_due: int


class DashboardOut(BaseModel):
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
    teams: list[TeamCardOut]
    pending: list[PendingOut]
    upkeep: UpkeepOut

    @classmethod
    def of(cls, d: Dashboard) -> "DashboardOut":
        return cls(
            **{k: getattr(d, k) for k in cls.model_fields if k not in ("teams", "pending", "upkeep")},
            teams=[TeamCardOut.of(c) for c in d.teams],
            pending=[PendingOut.of(p) for p in d.pending],
            upkeep=UpkeepOut(**d.upkeep.__dict__),
        )


@router.get("/dashboard", response_model=DashboardOut)
def get_dashboard(
    principal: CurrentPrincipal, service: Service, period: Literal["today", "7d", "30d"] = "today"
):
    """KPIs for the period, team cards (least loaded first) and decisions waiting for a supervisor."""
    try:
        return DashboardOut.of(service.dashboard(principal, period))
    except DashboardError as e:
        raise HTTPException(_STATUS.get(e.code, 400), {"code": e.code, "message": str(e)}) from e


class ApprovalsOut(BaseModel):
    counts: dict[str, int]
    items: list[PendingOut]

    @classmethod
    def of(cls, a: Approvals) -> "ApprovalsOut":
        return cls(counts=a.counts, items=[PendingOut.of(p) for p in a.items])


@router.get("/approvals", response_model=ApprovalsOut)
def get_approvals(principal: CurrentPrincipal, service: Service):
    """Every decision waiting for a supervisor (review, blocked, unassigned, rejected), most urgent first."""
    try:
        return ApprovalsOut.of(service.approvals(principal))
    except DashboardError as e:
        raise HTTPException(_STATUS.get(e.code, 400), {"code": e.code, "message": str(e)}) from e
