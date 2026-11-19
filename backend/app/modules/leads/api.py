from datetime import datetime
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, Query, Request, status
from pydantic import BaseModel, Field

from app.core.security import CurrentPrincipal
from app.modules.leads.service import LeadError, LeadService

router = APIRouter(prefix="/v1", tags=["leads"])
_service: LeadService | None = None


def set_lead_service(service: LeadService) -> None:
    global _service
    _service = service


def get_service() -> LeadService:
    if _service is None:
        raise RuntimeError("LeadService not configured")
    return _service


Service = Annotated[LeadService, Depends(get_service)]
_STATUS = {"invalid": 422, "rate_limited": 429, "forbidden": 403}


class DemoIn(BaseModel):
    name: str = Field(default="", max_length=200)
    company: str = Field(default="", max_length=200)
    email: str = Field(default="", max_length=200)
    phone: str = Field(default="", max_length=40)
    team_size: str = Field(default="", max_length=20)
    sector: str = Field(default="other", max_length=20)
    message: str = Field(default="", max_length=2000)
    consent: bool = False
    website: str = Field(default="", max_length=200)  # honeypot: people leave it empty


class Accepted(BaseModel):
    ok: bool = True


class DemoOut(BaseModel):
    id: str
    name: str
    company: str
    email: str
    phone: str
    team_size: str
    sector: str
    message: str
    created_at: datetime
    status: str


def _address(request: Request) -> str:
    # Cloud Run puts the caller first in X-Forwarded-For.
    fwd = request.headers.get("x-forwarded-for", "")
    return fwd.split(",")[0].strip() or (request.client.host if request.client else "?")


@router.post("/public/demo-requests", response_model=Accepted, status_code=status.HTTP_201_CREATED)
def submit(body: DemoIn, request: Request, service: Service) -> Accepted:
    try:
        service.submit(body.model_dump(), _address(request))
    except LeadError as e:
        raise HTTPException(_STATUS.get(e.code, 400), {"code": e.code, "message": str(e)}) from e
    return Accepted()


@router.get("/platform/demo-requests", response_model=list[DemoOut])
def list_requests(
    principal: CurrentPrincipal, service: Service, limit: Annotated[int, Query(ge=1, le=500)] = 100
) -> list[DemoOut]:
    try:
        return [DemoOut(**r.__dict__) for r in service.list(principal, limit)]
    except LeadError as e:
        raise HTTPException(_STATUS.get(e.code, 400), {"code": e.code, "message": str(e)}) from e
