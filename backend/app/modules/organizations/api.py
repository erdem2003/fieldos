from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, status
from pydantic import BaseModel, EmailStr, Field

from app.core.security import CurrentPrincipal, Principal, ensure_same_tenant, require_permission
from app.modules.organizations.service import OrganizationError, OrganizationService

router = APIRouter(prefix="/v1", tags=["organizations"])

_service: OrganizationService | None = None


def set_organization_service(service: OrganizationService) -> None:
    global _service
    _service = service


def get_service() -> OrganizationService:
    if _service is None:
        raise RuntimeError("OrganizationService not configured")
    return _service


Service = Annotated[OrganizationService, Depends(get_service)]

_STATUS = {"plan_limit": 402, "conflict": 409, "forbidden": 403, "not_found": 404, "invalid": 422}


def _raise(err: OrganizationError) -> None:
    raise HTTPException(_STATUS.get(err.code, 400), str(err)) from err


class CreateOrganizationRequest(BaseModel):
    name: str = Field(min_length=2, max_length=120)
    sector: str = Field(min_length=2, max_length=80)
    team_size: str = Field(pattern=r"^(1-20|21-100|101-500|500\+)$")
    time_zone: str = Field(min_length=3, max_length=64)
    admin_name: str = Field(min_length=2, max_length=120)


class CreateOrganizationResponse(BaseModel):
    organization_id: str


@router.post("/organizations", status_code=status.HTTP_201_CREATED, response_model=CreateOrganizationResponse)
def create_organization(body: CreateOrganizationRequest, principal: CurrentPrincipal, service: Service):
    """Self-service sign-up: the caller becomes the company admin of a new organization."""
    try:
        org = service.create_organization(principal, **body.model_dump())
    except OrganizationError as e:
        _raise(e)
    return CreateOrganizationResponse(organization_id=org.id)


class CreateInviteRequest(BaseModel):
    email: EmailStr
    role: str = Field(min_length=1, max_length=64)  # company role id
    team_name: str | None = Field(default=None, max_length=80)
    team_id: str | None = Field(default=None, max_length=64)


class CreateInviteResponse(BaseModel):
    code: str
    expires_at: str


InviterPrincipal = Annotated[Principal, Depends(require_permission("employees.invite"))]


@router.post(
    "/organizations/{organization_id}/invites",
    status_code=status.HTTP_201_CREATED,
    response_model=CreateInviteResponse,
)
def create_invite(
    organization_id: str, body: CreateInviteRequest, principal: InviterPrincipal, service: Service
):
    ensure_same_tenant(principal, organization_id)
    try:
        invite = service.create_invite(
            principal,
            organization_id,
            email=body.email,
            role=body.role,
            team_name=body.team_name,
            team_id=body.team_id,
        )
    except OrganizationError as e:
        _raise(e)
    return CreateInviteResponse(code=invite.code, expires_at=invite.expires_at.isoformat())


class PendingInviteResponse(BaseModel):
    code: str
    email: str
    role: str
    role_name: str
    team_name: str | None
    expires_at: str


@router.get("/organizations/{organization_id}/invites", response_model=list[PendingInviteResponse])
def list_invites(organization_id: str, principal: InviterPrincipal, service: Service):
    ensure_same_tenant(principal, organization_id)
    try:
        invites = service.pending_invites(principal, organization_id)
    except OrganizationError as e:
        _raise(e)
    return [
        PendingInviteResponse(
            code=i.code,
            email=i.email,
            role=i.role,
            role_name=service.role_name(organization_id, i.role),
            team_name=i.team_name,
            expires_at=i.expires_at.isoformat(),
        )
        for i in invites
    ]


class InvitePreviewResponse(BaseModel):
    organization_name: str
    team_name: str | None
    invited_by: str
    role: str
    role_name: str
    app: str
    email: str


@router.get("/invites/{code}", response_model=InvitePreviewResponse)
def preview_invite(code: str, service: Service):
    """Public: shown before the invitee has an account. Codes are random (~45 bits) and expire in 7 days."""
    try:
        invite = service.get_valid_invite(code)
    except OrganizationError as e:
        _raise(e)
    return InvitePreviewResponse(
        organization_name=invite.organization_name,
        team_name=invite.team_name,
        invited_by=invite.invited_by_name,
        role=invite.role,
        role_name=service.role_name(invite.organization_id, invite.role),
        app=service.role_app(invite.organization_id, invite.role),
        email=invite.email,
    )


class AcceptInviteRequest(BaseModel):
    display_name: str | None = Field(default=None, max_length=120)


@router.post("/invites/{code}/accept", status_code=status.HTTP_204_NO_CONTENT)
def accept_invite(
    code: str, principal: CurrentPrincipal, service: Service, body: AcceptInviteRequest | None = None
):
    try:
        service.accept_invite(principal, code, body.display_name if body else None)
    except OrganizationError as e:
        _raise(e)
