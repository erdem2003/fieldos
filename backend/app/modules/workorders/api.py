from datetime import datetime
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, Query, status
from pydantic import BaseModel, Field

from app.core.security import CurrentPrincipal
from app.modules.workorders.domain import Location, Priority, WorkOrder, WorkOrderEvent, WorkOrderStatus
from app.modules.workorders.repository import WorkOrderQuery
from app.modules.workorders.service import WorkOrderError, WorkOrderService

router = APIRouter(prefix="/v1/work-orders", tags=["work-orders"])

_service: WorkOrderService | None = None


def set_work_order_service(service: WorkOrderService) -> None:
    global _service
    _service = service


def get_service() -> WorkOrderService:
    if _service is None:
        raise RuntimeError("WorkOrderService not configured")
    return _service


Service = Annotated[WorkOrderService, Depends(get_service)]
_STATUS = {"not_found": 404, "forbidden": 403, "conflict": 409, "invalid": 422, "invalid_transition": 409}


def _raise(err: WorkOrderError):
    raise HTTPException(_STATUS.get(err.code, 400), {"code": err.code, "message": str(err)}) from err


# ---- schemas


class LocationIn(BaseModel):
    address: str = Field(min_length=3, max_length=300)
    region: str | None = Field(default=None, max_length=80)
    lat: float | None = Field(default=None, ge=-90, le=90)
    lng: float | None = Field(default=None, ge=-180, le=180)


class WorkOrderOut(BaseModel):
    id: str
    number: str
    title: str
    description: str
    category: str
    priority: Priority
    status: WorkOrderStatus
    location: LocationIn
    sla_due_at: datetime
    created_at: datetime
    created_by: str
    updated_at: datetime
    source: str
    asset_id: str | None
    team_id: str | None
    assignee_ids: list[str]
    version: int

    @classmethod
    def of(cls, wo: WorkOrder) -> "WorkOrderOut":
        return cls(
            id=wo.id,
            number=wo.number,
            title=wo.title,
            description=wo.description,
            category=wo.category,
            priority=wo.priority,
            status=wo.status,
            location=LocationIn(
                address=wo.location.address,
                region=wo.location.region,
                lat=wo.location.lat,
                lng=wo.location.lng,
            ),
            sla_due_at=wo.sla_due_at,
            created_at=wo.created_at,
            created_by=wo.created_by,
            updated_at=wo.updated_at,
            source=wo.source,
            asset_id=wo.asset_id,
            team_id=wo.team_id,
            assignee_ids=wo.assignee_ids,
            version=wo.version,
        )


class WorkOrderPage(BaseModel):
    items: list[WorkOrderOut]
    next_cursor: str | None


class CreateWorkOrderIn(BaseModel):
    title: str = Field(min_length=3, max_length=140)
    description: str = Field(default="", max_length=4000)
    category: str = Field(min_length=2, max_length=60)
    priority: Priority
    location: LocationIn
    sla_due_at: datetime | None = None
    asset_id: str | None = None
    team_id: str | None = None
    assignee_ids: list[str] = Field(default_factory=list, max_length=20)


class AssignIn(BaseModel):
    team_id: str | None = None
    assignee_ids: list[str] = Field(default_factory=list, max_length=20)
    expected_version: int


class TransitionIn(BaseModel):
    to: WorkOrderStatus
    expected_status: WorkOrderStatus | None = None
    # Reason for reject/block/cancel, or the technician's note when sending for review.
    reason: str | None = Field(default=None, max_length=2000)


class EventOut(BaseModel):
    type: str
    actor_uid: str
    at: datetime
    from_status: WorkOrderStatus | None
    to_status: WorkOrderStatus | None
    reason: str | None

    @classmethod
    def of(cls, e: WorkOrderEvent) -> "EventOut":
        return cls(
            type=e.type,
            actor_uid=e.actor_uid,
            at=e.at,
            from_status=e.from_status,
            to_status=e.to_status,
            reason=e.reason,
        )


# ---- routes


@router.get("", response_model=WorkOrderPage)
def list_work_orders(
    principal: CurrentPrincipal,
    service: Service,
    status_: Annotated[list[WorkOrderStatus] | None, Query(alias="status", max_length=10)] = None,
    priority: Priority | None = None,
    team_id: str | None = None,
    limit: Annotated[int, Query(ge=1, le=100)] = 50,
    cursor: str | None = None,
    q: Annotated[str | None, Query(max_length=100)] = None,
):
    """Open work for the caller's organization, earliest SLA first. Technicians see only their own.
    `q` searches number, title, category, address and region (one page of results, no cursor)."""
    try:
        items, nxt = service.list(
            principal,
            WorkOrderQuery(
                statuses=status_, priority=priority, team_id=team_id, limit=limit, cursor=cursor, text=q
            ),
        )
    except WorkOrderError as e:
        _raise(e)
    return WorkOrderPage(items=[WorkOrderOut.of(w) for w in items], next_cursor=nxt)


class SummaryOut(BaseModel):
    open: int
    sla_risk: int
    unassigned: int
    pending_review: int


@router.get("/summary", response_model=SummaryOut)
def work_order_summary(principal: CurrentPrincipal, service: Service):
    """Tab counts for the work order list (Firestore count aggregations)."""
    try:
        return SummaryOut(**service.summary(principal))
    except WorkOrderError as e:
        _raise(e)


@router.post("", status_code=status.HTTP_201_CREATED, response_model=WorkOrderOut)
def create_work_order(body: CreateWorkOrderIn, principal: CurrentPrincipal, service: Service):
    try:
        wo = service.create(
            principal,
            title=body.title,
            description=body.description,
            category=body.category,
            priority=body.priority,
            location=Location(**body.location.model_dump()),
            sla_due_at=body.sla_due_at,
            asset_id=body.asset_id,
            team_id=body.team_id,
            assignee_ids=body.assignee_ids,
        )
    except WorkOrderError as e:
        _raise(e)
    return WorkOrderOut.of(wo)


@router.get("/{wo_id}", response_model=WorkOrderOut)
def get_work_order(wo_id: str, principal: CurrentPrincipal, service: Service):
    try:
        return WorkOrderOut.of(service.get(principal, wo_id))
    except WorkOrderError as e:
        _raise(e)


@router.get("/{wo_id}/history", response_model=list[EventOut])
def work_order_history(wo_id: str, principal: CurrentPrincipal, service: Service):
    try:
        return [EventOut.of(e) for e in service.history(principal, wo_id)]
    except WorkOrderError as e:
        _raise(e)


@router.post("/{wo_id}/assign", response_model=WorkOrderOut)
def assign_work_order(wo_id: str, body: AssignIn, principal: CurrentPrincipal, service: Service):
    try:
        wo = service.assign(
            principal,
            wo_id,
            team_id=body.team_id,
            assignee_ids=body.assignee_ids,
            expected_version=body.expected_version,
        )
    except WorkOrderError as e:
        _raise(e)
    return WorkOrderOut.of(wo)


@router.post("/{wo_id}/transitions", response_model=WorkOrderOut)
def transition_work_order(wo_id: str, body: TransitionIn, principal: CurrentPrincipal, service: Service):
    """Move a work order along its lifecycle. 409 when `expected_status` no longer matches (offline sync)."""
    try:
        wo = service.transition(
            principal, wo_id, to=body.to, expected_status=body.expected_status, reason=body.reason
        )
    except WorkOrderError as e:
        _raise(e)
    return WorkOrderOut.of(wo)
