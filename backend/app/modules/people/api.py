from datetime import date, datetime
from typing import Annotated
from urllib.parse import quote

from fastapi import APIRouter, Depends, HTTPException, Query, Request, Response, status
from pydantic import BaseModel, Field

from app.core.security import CurrentPrincipal
from app.modules.people.service import (
    MAX_DOCUMENT,
    Card,
    CreatedLink,
    DocumentView,
    PeopleError,
    PeopleService,
)

router = APIRouter(prefix="/v1", tags=["people"])
_service: PeopleService | None = None


def set_people_service(service: PeopleService) -> None:
    global _service
    _service = service


def get_service() -> PeopleService:
    if _service is None:
        raise RuntimeError("PeopleService not configured")
    return _service


Service = Annotated[PeopleService, Depends(get_service)]
_STATUS = {
    "forbidden": 403,
    "not_found": 404,
    "invalid": 422,
    "conflict": 409,
    "email_taken": 409,
    "plan_limit": 402,
    "gone": 410,
    "weak_password": 422,
    "unsupported": 415,
    "too_large": 413,
    "not_configured": 503,
}


def _fail(e: PeopleError) -> HTTPException:
    return HTTPException(_STATUS.get(e.code, 400), {"code": e.code, "message": str(e)})


class DocumentOut(BaseModel):
    id: str
    title: str
    expires_on: date | None
    content_type: str
    size: int
    uploaded_at: datetime
    status: str  # valid | expiring | expired | none


class CardOut(BaseModel):
    uid: str
    display_name: str
    email: str | None
    role: str
    work: dict
    contact: dict | None
    emergency: dict | None
    sensitive: dict | None
    documents: list[DocumentOut] | None
    documents_total: int
    documents_expired: int
    documents_expiring: int
    can: dict[str, bool]


def _doc(v: DocumentView) -> DocumentOut:
    d = v.doc
    return DocumentOut(
        id=d.id,
        title=d.title,
        expires_on=d.expires_on,
        content_type=d.content_type,
        size=d.size,
        uploaded_at=d.uploaded_at,
        status=v.status,
    )


def _card(c: Card) -> CardOut:
    p = c.profile
    return CardOut(
        uid=c.uid,
        display_name=c.display_name,
        email=c.email,
        role=c.role,
        work={
            "position": p.position,
            "department": p.department,
            "employee_no": p.employee_no,
            "start_date": p.start_date.isoformat() if p.start_date else None,
            "employment_type": p.employment_type,
            "manager_uid": p.manager_uid,
            "manager_name": c.manager_name,
        },
        contact={"mobile": p.mobile, "personal_email": p.personal_email, "address": p.address}
        if c.show_contact
        else None,
        emergency={"name": p.emergency_name, "relation": p.emergency_relation, "phone": p.emergency_phone}
        if c.show_contact
        else None,
        sensitive={
            "has_national_id": p.national_id_last3 is not None,
            "national_id_last3": p.national_id_last3,
            "birth_date": p.birth_date.isoformat() if p.birth_date else None,
            "license_class": p.license_class,
        }
        if c.show_sensitive
        else None,
        documents=[_doc(v) for v in c.documents] if c.documents is not None else None,
        documents_total=c.total,
        documents_expired=c.expired,
        documents_expiring=c.expiring,
        can=c.can,
    )


class CardIn(BaseModel):
    """Only the sections sent are changed; each replaces that whole section."""

    work: dict | None = None
    contact: dict | None = None
    emergency: dict | None = None
    sensitive: dict | None = None


@router.get("/people/{uid}", response_model=CardOut)
def get_card(uid: str, principal: CurrentPrincipal, service: Service) -> CardOut:
    try:
        return _card(service.card(principal, uid))
    except PeopleError as e:
        raise _fail(e) from e


@router.put("/people/{uid}", response_model=CardOut)
def put_card(uid: str, body: CardIn, principal: CurrentPrincipal, service: Service) -> CardOut:
    try:
        return _card(service.update(principal, uid, body.model_dump(exclude_none=True)))
    except PeopleError as e:
        raise _fail(e) from e


class NationalIdOut(BaseModel):
    national_id: str | None


@router.post("/people/{uid}/national-id", response_model=NationalIdOut)
def reveal_national_id(uid: str, principal: CurrentPrincipal, service: Service) -> NationalIdOut:
    try:
        return NationalIdOut(national_id=service.reveal_national_id(principal, uid))
    except PeopleError as e:
        raise _fail(e) from e


@router.post("/people/{uid}/documents", response_model=DocumentOut, status_code=status.HTTP_201_CREATED)
async def add_document(
    uid: str,
    request: Request,
    principal: CurrentPrincipal,
    service: Service,
    title: Annotated[str, Query(min_length=1, max_length=80)],
    expires_on: date | None = None,
) -> DocumentOut:
    """The file is the raw request body (Content-Type: application/pdf, image/jpeg, ...)."""
    data = await request.body()
    if len(data) > MAX_DOCUMENT:
        raise HTTPException(413, {"code": "too_large", "message": "File must be at most 5 MB"})
    content_type = (request.headers.get("content-type") or "").split(";")[0].strip().lower()
    try:
        doc = service.add_document(
            principal, uid, title=title, expires_on=expires_on, data=data, content_type=content_type
        )
    except PeopleError as e:
        raise _fail(e) from e
    from app.modules.people.service import document_status

    return _doc(DocumentView(doc, document_status(doc.expires_on, service.now().date())))


@router.get("/people/{uid}/documents/{doc_id}")
def open_document(uid: str, doc_id: str, principal: CurrentPrincipal, service: Service) -> Response:
    try:
        data, content_type, title = service.open_document(principal, uid, doc_id)
    except PeopleError as e:
        raise _fail(e) from e
    return Response(
        data,
        media_type=content_type,
        headers={
            "Content-Disposition": f"inline; filename*=UTF-8''{quote(title)}",
            "Cache-Control": "private, no-store",
            "X-Content-Type-Options": "nosniff",
        },
    )


@router.delete("/people/{uid}/documents/{doc_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_document(uid: str, doc_id: str, principal: CurrentPrincipal, service: Service) -> Response:
    try:
        service.delete_document(principal, uid, doc_id)
    except PeopleError as e:
        raise _fail(e) from e
    return Response(status_code=status.HTTP_204_NO_CONTENT)


# ---- accounts ------------------------------------------------------------------------------------


class AccountIn(BaseModel):
    display_name: str = Field(min_length=1, max_length=80)
    email: str = Field(min_length=3, max_length=200)
    role: str = Field(min_length=1, max_length=60)
    phone: str | None = Field(default=None, max_length=20)
    team_id: str | None = None
    position: str | None = Field(default=None, max_length=80)
    department: str | None = Field(default=None, max_length=80)
    send_email: bool = False


class LinkOut(BaseModel):
    uid: str
    link: str
    expires_at: datetime
    emailed: bool


def _link(c: CreatedLink) -> LinkOut:
    return LinkOut(uid=c.uid, link=c.link, expires_at=c.expires_at, emailed=c.emailed)


@router.post(
    "/organizations/{organization_id}/accounts", response_model=LinkOut, status_code=status.HTTP_201_CREATED
)
def create_account(
    organization_id: str, body: AccountIn, principal: CurrentPrincipal, service: Service
) -> LinkOut:
    try:
        return _link(service.create_account(principal, organization_id, **body.model_dump()))
    except PeopleError as e:
        raise _fail(e) from e


class LinkIn(BaseModel):
    send_email: bool = False


@router.post("/people/{uid}/password-link", response_model=LinkOut, status_code=status.HTTP_201_CREATED)
def password_link(uid: str, body: LinkIn, principal: CurrentPrincipal, service: Service) -> LinkOut:
    try:
        return _link(service.password_link(principal, uid, body.send_email))
    except PeopleError as e:
        raise _fail(e) from e


# ---- password set-up (no sign-in: the link is the credential) --------------------------------------


class SetupOut(BaseModel):
    email: str
    display_name: str
    organization_name: str
    expires_at: datetime


class SetupIn(BaseModel):
    password: str = Field(min_length=1, max_length=200)


class SetupDone(BaseModel):
    email: str


@router.get("/password-setup/{token}", response_model=SetupOut)
def setup_info(token: str, service: Service) -> SetupOut:
    try:
        i = service.setup_info(token)
    except PeopleError as e:
        raise _fail(e) from e
    return SetupOut(
        email=i.email,
        display_name=i.display_name,
        organization_name=i.organization_name,
        expires_at=i.expires_at,
    )


@router.post("/password-setup/{token}", response_model=SetupDone)
def complete_setup(token: str, body: SetupIn, service: Service) -> SetupDone:
    try:
        return SetupDone(email=service.complete_setup(token, body.password))
    except PeopleError as e:
        raise _fail(e) from e
