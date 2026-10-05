from datetime import datetime
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel, Field

from app.core.security import CurrentPrincipal
from app.modules.location.service import LocationError, LocationService, Policy

router = APIRouter(prefix="/v1", tags=["location"])
_service: LocationService | None = None


def set_location_service(service: LocationService) -> None:
    global _service
    _service = service


def get_service() -> LocationService:
    if _service is None:
        raise RuntimeError("LocationService not configured")
    return _service


Service = Annotated[LocationService, Depends(get_service)]
_STATUS = {"forbidden": 403, "invalid": 422, "not_sharing": 409}


def _raise(e: LocationError):
    detail = {"code": e.code, "message": str(e)}
    if e.reason:
        detail["reason"] = e.reason
    raise HTTPException(_STATUS.get(e.code, 400), detail) from e


class PolicyOut(BaseModel):
    should_share: bool
    reason: str
    interval_seconds: int
    paused_at: datetime | None

    @classmethod
    def of(cls, p: Policy) -> "PolicyOut":
        return cls(
            should_share=p.should_share,
            reason=p.reason,
            interval_seconds=p.interval_seconds,
            paused_at=p.paused_at,
        )


class FixIn(BaseModel):
    lat: float = Field(ge=-90, le=90)
    lng: float = Field(ge=-180, le=180)
    accuracy_m: float | None = Field(default=None, ge=0, le=10_000)
    at: datetime | None = None


class PauseIn(BaseModel):
    paused: bool


class LiveMemberOut(BaseModel):
    uid: str
    display_name: str
    team_id: str | None
    lat: float
    lng: float
    accuracy_m: float | None
    at: datetime
    stale: bool
    paused: bool
    current_work_id: str | None


class MapWorkOut(BaseModel):
    id: str
    number: str
    title: str
    status: str
    priority: str
    region: str | None
    address: str
    lat: float | None
    lng: float | None
    team_id: str | None
    assignee_ids: list[str]
    sla_due_at: datetime


class LiveOut(BaseModel):
    members: list[LiveMemberOut]
    work_orders: list[MapWorkOut]


@router.get("/me/location-policy", response_model=PolicyOut)
def location_policy(principal: CurrentPrincipal, service: Service):
    """Whether this phone should share its location now, and how often."""
    return PolicyOut.of(service.policy(principal))


@router.post("/me/location", response_model=PolicyOut)
def report_location(body: FixIn, principal: CurrentPrincipal, service: Service):
    """One position fix. 409 `not_sharing` (with `reason`) tells the phone to stop."""
    try:
        return PolicyOut.of(service.report(principal, body.lat, body.lng, body.accuracy_m, body.at))
    except LocationError as e:
        _raise(e)


@router.post("/me/location/pause", response_model=PolicyOut)
def pause_location(body: PauseIn, principal: CurrentPrincipal, service: Service):
    try:
        return PolicyOut.of(service.pause(principal, body.paused))
    except LocationError as e:
        _raise(e)


@router.get("/live", response_model=LiveOut)
def live(principal: CurrentPrincipal, service: Service):
    """Operations map: field staff positions (stale after 5 min or when paused) and open work orders."""
    try:
        members, work = service.live(principal)
    except LocationError as e:
        _raise(e)
    return LiveOut(
        members=[
            LiveMemberOut(
                uid=m.uid,
                display_name=m.display_name,
                team_id=m.team_id,
                lat=m.fix.lat,
                lng=m.fix.lng,
                accuracy_m=m.fix.accuracy_m,
                at=m.fix.at,
                stale=m.stale,
                paused=m.paused,
                current_work_id=m.current_work_id,
            )
            for m in members
        ],
        work_orders=[
            MapWorkOut(
                id=w.id,
                number=w.number,
                title=w.title,
                status=w.status.value,
                priority=w.priority.value,
                region=w.location.region,
                address=w.location.address,
                lat=w.location.lat,
                lng=w.location.lng,
                team_id=w.team_id,
                assignee_ids=w.assignee_ids,
                sla_due_at=w.sla_due_at,
            )
            for w in work
        ],
    )
