from datetime import date, datetime
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, status
from pydantic import BaseModel, Field

from app.core.security import CurrentPrincipal
from app.modules.vehicles.service import VehicleError, VehicleService, VehicleView

router = APIRouter(prefix="/v1", tags=["vehicles"])
_service: VehicleService | None = None


def set_vehicle_service(service: VehicleService) -> None:
    global _service
    _service = service


def get_service() -> VehicleService:
    if _service is None:
        raise RuntimeError("VehicleService not configured")
    return _service


Service = Annotated[VehicleService, Depends(get_service)]
_STATUS = {"forbidden": 403, "not_found": 404, "invalid": 422, "conflict": 409}


def _fail(e: VehicleError) -> HTTPException:
    return HTTPException(_STATUS.get(e.code, 400), {"code": e.code, "message": str(e)})


class VehicleIn(BaseModel):
    plate: str = Field(min_length=1, max_length=20)
    type: str = "van"
    status: str = "active"
    make_model: str | None = Field(default=None, max_length=120)
    year: int | None = None
    team_id: str | None = None
    inspection_until: date | None = None
    insurance_until: date | None = None
    last_service_at: date | None = None
    next_service_at: date | None = None


class VehicleOut(BaseModel):
    id: str
    plate: str
    type: str
    status: str
    make_model: str | None
    year: int | None
    team_id: str | None
    team_name: str | None
    inspection_until: date | None
    insurance_until: date | None
    last_service_at: date | None
    next_service_at: date | None
    next_due_kind: str | None  # inspection | insurance | service
    next_due_at: date | None
    due: str  # ok | due (within 30 days) | overdue | none
    updated_at: datetime | None

    @classmethod
    def of(cls, view: VehicleView) -> "VehicleOut":
        v = view.vehicle
        fields = {k: getattr(v, k) for k in cls.model_fields if hasattr(v, k)}
        return cls(
            **fields,
            team_name=view.team_name,
            next_due_kind=view.next_due_kind,
            next_due_at=view.next_due_at,
            due=view.due,
        )


@router.get("/vehicles", response_model=list[VehicleOut])
def list_vehicles(principal: CurrentPrincipal, service: Service):
    """Every vehicle with its team and nearest inspection / insurance / service date (clients filter)."""
    try:
        return [VehicleOut.of(v) for v in service.list(principal)]
    except VehicleError as e:
        raise _fail(e) from e


@router.post("/vehicles", response_model=VehicleOut, status_code=status.HTTP_201_CREATED)
def create_vehicle(body: VehicleIn, principal: CurrentPrincipal, service: Service):
    try:
        return VehicleOut.of(service.create(principal, body.model_dump()))
    except VehicleError as e:
        raise _fail(e) from e


@router.put("/vehicles/{vehicle_id}", response_model=VehicleOut)
def update_vehicle(vehicle_id: str, body: VehicleIn, principal: CurrentPrincipal, service: Service):
    try:
        return VehicleOut.of(service.update(principal, vehicle_id, body.model_dump()))
    except VehicleError as e:
        raise _fail(e) from e
