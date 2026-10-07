from datetime import datetime
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel

from app.core.security import CurrentPrincipal
from app.modules.platform.service import HealthCheck, OrgSummary, PlatformError, PlatformService

router = APIRouter(prefix="/v1/platform", tags=["platform"])
_service: PlatformService | None = None


def set_platform_service(service: PlatformService) -> None:
    global _service
    _service = service


def get_service() -> PlatformService:
    if _service is None:
        raise RuntimeError("PlatformService not configured")
    return _service


Service = Annotated[PlatformService, Depends(get_service)]
_STATUS = {"forbidden": 403, "not_found": 404, "invalid": 422}


def _fail(e: PlatformError) -> HTTPException:
    return HTTPException(_STATUS.get(e.code, 400), {"code": e.code, "message": str(e)})


class OrgOut(BaseModel):
    id: str
    name: str
    sector: str | None
    team_size: str | None
    created_at: datetime | None
    admin_email: str | None
    plan: str
    suspended: bool
    users: int
    open_work_orders: int
    assets: int
    last_activity: datetime | None
    ai_questions_today: int | None

    @classmethod
    def of(cls, o: OrgSummary) -> "OrgOut":
        return cls(**o.__dict__)


class SuspendIn(BaseModel):
    suspended: bool


class PlanIn(BaseModel):
    plan: str


class CheckOut(BaseModel):
    name: str
    ok: bool
    state: str
    detail: str

    @classmethod
    def of(cls, c: HealthCheck) -> "CheckOut":
        return cls(name=c.name, ok=c.ok, state=c.state, detail=c.detail)


@router.get("/organizations", response_model=list[OrgOut])
def organizations(principal: CurrentPrincipal, service: Service):
    try:
        return [OrgOut.of(o) for o in service.organizations(principal)]
    except PlatformError as e:
        raise _fail(e) from e


@router.get("/organizations/{org_id}", response_model=OrgOut)
def organization(org_id: str, principal: CurrentPrincipal, service: Service):
    try:
        return OrgOut.of(service.organization(principal, org_id))
    except PlatformError as e:
        raise _fail(e) from e


@router.put("/organizations/{org_id}/suspended", response_model=OrgOut)
def suspend(org_id: str, body: SuspendIn, principal: CurrentPrincipal, service: Service):
    """A suspended company's users are refused by the API (cached up to a minute per instance)."""
    try:
        return OrgOut.of(service.set_suspended(principal, org_id, body.suspended))
    except PlatformError as e:
        raise _fail(e) from e


@router.put("/organizations/{org_id}/plan", response_model=OrgOut)
def plan(org_id: str, body: PlanIn, principal: CurrentPrincipal, service: Service):
    try:
        return OrgOut.of(service.set_plan(principal, org_id, body.plan))
    except PlatformError as e:
        raise _fail(e) from e


@router.get("/health", response_model=list[CheckOut])
def health(principal: CurrentPrincipal, service: Service):
    try:
        return [CheckOut.of(c) for c in service.health(principal)]
    except PlatformError as e:
        raise _fail(e) from e
