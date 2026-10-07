from datetime import datetime
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, Request, Response
from pydantic import BaseModel, Field

from app.core.security import CurrentPrincipal
from app.modules.inspections.service import (
    MAX_UPLOAD,
    InspectionError,
    InspectionService,
    Report,
    Template,
)
from app.modules.workorders.api import WorkOrderOut

router = APIRouter(prefix="/v1", tags=["inspections"])
_service: InspectionService | None = None


def set_inspection_service(service: InspectionService) -> None:
    global _service
    _service = service


def get_service() -> InspectionService:
    if _service is None:
        raise RuntimeError("InspectionService not configured")
    return _service


Service = Annotated[InspectionService, Depends(get_service)]
_STATUS = {"forbidden": 403, "not_found": 404, "invalid": 422, "conflict": 409, "invalid_transition": 409}
# Photo ids never change their content, so browsers may keep them.
_IMAGE_HEADERS = {"Cache-Control": "private, max-age=31536000, immutable"}


def _fail(e: InspectionError) -> HTTPException:
    return HTTPException(_STATUS.get(e.code, 400), {"code": e.code, "message": str(e)})


class TemplateModel(BaseModel):
    category: str = Field(min_length=1, max_length=60)
    items: list[str] = Field(max_length=30)
    min_photos: int = 0

    @classmethod
    def of(cls, t: Template) -> "TemplateModel":
        return cls(category=t.category, items=t.items, min_photos=t.min_photos)


class TemplatesModel(BaseModel):
    templates: list[TemplateModel] = Field(max_length=50)


class CheckItemOut(BaseModel):
    text: str
    done: bool


class ReportOut(BaseModel):
    template_category: str | None
    items: list[CheckItemOut]
    note: str
    photo_ids: list[str]
    updated_by: str | None
    updated_at: datetime | None
    submitted_by: str | None
    submitted_at: datetime | None

    @classmethod
    def of(cls, r: Report) -> "ReportOut":
        return cls(
            template_category=r.template_category,
            items=[CheckItemOut(text=i.text, done=i.done) for i in r.items],
            note=r.note,
            photo_ids=r.photo_ids,
            updated_by=r.updated_by,
            updated_at=r.updated_at,
            submitted_by=r.submitted_by,
            submitted_at=r.submitted_at,
        )


class ChecklistOut(BaseModel):
    template: TemplateModel | None
    report: ReportOut | None


class CompleteIn(BaseModel):
    checked: list[str] = Field(default_factory=list, max_length=30)
    note: str = Field(min_length=1, max_length=4000)


@router.get("/checklist-templates", response_model=TemplatesModel)
def get_templates(principal: CurrentPrincipal, service: Service):
    try:
        return TemplatesModel(templates=[TemplateModel.of(t) for t in service.templates(principal)])
    except InspectionError as e:
        raise _fail(e) from e


@router.put("/checklist-templates", response_model=TemplatesModel)
def put_templates(body: TemplatesModel, principal: CurrentPrincipal, service: Service):
    try:
        saved = service.set_templates(
            principal, [Template(t.category, t.items, t.min_photos) for t in body.templates]
        )
    except InspectionError as e:
        raise _fail(e) from e
    return TemplatesModel(templates=[TemplateModel.of(t) for t in saved])


@router.get("/work-orders/{wo_id}/checklist", response_model=ChecklistOut)
def get_checklist(wo_id: str, principal: CurrentPrincipal, service: Service):
    """The template that applies to this job (by category, else "Genel") and the report so far."""
    try:
        template, report = service.checklist(principal, wo_id)
    except InspectionError as e:
        raise _fail(e) from e
    return ChecklistOut(
        template=TemplateModel.of(template) if template else None,
        report=ReportOut.of(report) if report else None,
    )


@router.post("/work-orders/{wo_id}/photos", response_model=ReportOut)
async def add_photo(wo_id: str, request: Request, principal: CurrentPrincipal, service: Service):
    """Raw image body (image/jpeg or image/png, ≤ 8 MB); stored as a JPEG of at most 1280 px."""
    if not (request.headers.get("content-type") or "").startswith("image/"):
        raise HTTPException(415, {"code": "invalid", "message": "Send the photo as image/jpeg or image/png"})
    data = await request.body()
    if not data or len(data) > MAX_UPLOAD:
        raise HTTPException(413, {"code": "invalid", "message": "Photo must be 1 byte – 8 MB"})
    try:
        return ReportOut.of(service.add_photo(principal, wo_id, data))
    except InspectionError as e:
        raise _fail(e) from e


@router.delete("/work-orders/{wo_id}/photos/{photo_id}", response_model=ReportOut)
def remove_photo(wo_id: str, photo_id: str, principal: CurrentPrincipal, service: Service):
    try:
        return ReportOut.of(service.remove_photo(principal, wo_id, photo_id))
    except InspectionError as e:
        raise _fail(e) from e


@router.get("/work-orders/{wo_id}/photos/{photo_id}")
def get_photo(wo_id: str, photo_id: str, principal: CurrentPrincipal, service: Service):
    try:
        return Response(
            service.photo(principal, wo_id, photo_id), media_type="image/jpeg", headers=_IMAGE_HEADERS
        )
    except InspectionError as e:
        raise _fail(e) from e


@router.post("/work-orders/{wo_id}/complete", response_model=WorkOrderOut)
def complete(wo_id: str, body: CompleteIn, principal: CurrentPrincipal, service: Service):
    """Ticked items (their texts) and the note; the job then waits for review."""
    try:
        return WorkOrderOut.of(service.complete(principal, wo_id, body.checked, body.note))
    except InspectionError as e:
        raise _fail(e) from e
