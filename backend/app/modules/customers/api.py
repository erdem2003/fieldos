from datetime import datetime
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, Request, Response, status
from pydantic import BaseModel, Field

from app.core.security import CurrentPrincipal
from app.modules.customers.service import CustomerError, CustomerRequest, CustomerService, RequestExtras
from app.modules.inspections.service import MAX_UPLOAD

router = APIRouter(prefix="/v1", tags=["customers"])
_service: CustomerService | None = None


def set_customer_service(service: CustomerService) -> None:
    global _service
    _service = service


def get_service() -> CustomerService:
    if _service is None:
        raise RuntimeError("CustomerService not configured")
    return _service


Service = Annotated[CustomerService, Depends(get_service)]
_STATUS = {"forbidden": 403, "not_found": 404, "invalid": 422, "conflict": 409}
_IMAGE_HEADERS = {"Cache-Control": "private, max-age=31536000, immutable"}


def _fail(e: CustomerError) -> HTTPException:
    return HTTPException(_STATUS.get(e.code, 400), {"code": e.code, "message": str(e)})


class RequestIn(BaseModel):
    title: str = Field(min_length=3, max_length=120)
    description: str = Field(default="", max_length=2000)
    address: str = Field(min_length=3, max_length=300)
    urgent: bool = False


class StepOut(BaseModel):
    step: str  # received | assigned | on_the_way | in_progress | completed | cancelled
    at: datetime | None


class RequestOut(BaseModel):
    id: str
    number: str
    title: str
    description: str
    address: str
    urgent: bool
    step: str
    steps: list[StepOut]
    due_at: datetime
    created_at: datetime
    team_name: str | None
    completion_note: str | None
    photo_ids: list[str]
    rating: int | None
    comment: str | None

    @classmethod
    def of(cls, r: CustomerRequest) -> "RequestOut":
        wo = r.work_order
        return cls(
            id=wo.id,
            number=wo.number,
            title=wo.title,
            description=wo.description,
            address=wo.location.address,
            urgent=r.extras.urgent,
            step=r.step,
            steps=[StepOut(step=s, at=at) for s, at in r.steps],
            due_at=wo.sla_due_at,
            created_at=wo.created_at,
            team_name=r.team_name,
            completion_note=r.completion_note,
            photo_ids=r.extras.photo_ids,
            rating=r.extras.rating,
            comment=r.extras.comment,
        )


class RatingIn(BaseModel):
    stars: int = Field(ge=1, le=5)
    comment: str | None = Field(default=None, max_length=1000)


class ExtrasOut(BaseModel):
    urgent: bool
    photo_ids: list[str]
    rating: int | None
    comment: str | None
    rated_at: datetime | None

    @classmethod
    def of(cls, e: RequestExtras) -> "ExtrasOut":
        return cls(
            urgent=e.urgent, photo_ids=e.photo_ids, rating=e.rating, comment=e.comment, rated_at=e.rated_at
        )


@router.post("/customer/requests", response_model=RequestOut, status_code=status.HTTP_201_CREATED)
def create_request(body: RequestIn, principal: CurrentPrincipal, service: Service):
    try:
        return RequestOut.of(
            service.create(principal, body.title, body.description, body.address, body.urgent)
        )
    except CustomerError as e:
        raise _fail(e) from e


@router.get("/customer/requests", response_model=list[RequestOut])
def my_requests(principal: CurrentPrincipal, service: Service):
    try:
        return [RequestOut.of(r) for r in service.mine(principal)]
    except CustomerError as e:
        raise _fail(e) from e


@router.get("/customer/requests/{wo_id}", response_model=RequestOut)
def get_request(wo_id: str, principal: CurrentPrincipal, service: Service):
    try:
        return RequestOut.of(service.get(principal, wo_id))
    except CustomerError as e:
        raise _fail(e) from e


@router.post("/customer/requests/{wo_id}/photos", response_model=RequestOut)
async def add_photo(wo_id: str, request: Request, principal: CurrentPrincipal, service: Service):
    if not (request.headers.get("content-type") or "").startswith("image/"):
        raise HTTPException(415, {"code": "invalid", "message": "Send the photo as image/jpeg or image/png"})
    data = await request.body()
    if not data or len(data) > MAX_UPLOAD:
        raise HTTPException(413, {"code": "invalid", "message": "Photo must be 1 byte – 8 MB"})
    try:
        return RequestOut.of(service.add_photo(principal, wo_id, data))
    except CustomerError as e:
        raise _fail(e) from e


@router.post("/customer/requests/{wo_id}/rating", response_model=RequestOut)
def rate(wo_id: str, body: RatingIn, principal: CurrentPrincipal, service: Service):
    try:
        return RequestOut.of(service.rate(principal, wo_id, body.stars, body.comment))
    except CustomerError as e:
        raise _fail(e) from e


@router.get("/work-orders/{wo_id}/customer", response_model=ExtrasOut | None)
def request_extras(wo_id: str, principal: CurrentPrincipal, service: Service):
    """Urgency, photos and rating of a customer request (null for other work orders)."""
    try:
        extras = service.extras_for(principal, wo_id)
    except CustomerError as e:
        raise _fail(e) from e
    return ExtrasOut.of(extras) if extras else None


@router.get("/customer-photos/{wo_id}/{photo_id}")
def request_photo(wo_id: str, photo_id: str, principal: CurrentPrincipal, service: Service):
    try:
        return Response(
            service.photo(principal, wo_id, photo_id), media_type="image/jpeg", headers=_IMAGE_HEADERS
        )
    except CustomerError as e:
        raise _fail(e) from e
