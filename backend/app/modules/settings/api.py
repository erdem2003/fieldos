from datetime import datetime
from typing import Annotated
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from fastapi import APIRouter, Depends, HTTPException, Request, Response, status
from pydantic import BaseModel, Field

from app.core.security import CurrentPrincipal
from app.modules.settings.service import (
    MAX_UPLOAD,
    OrgSettings,
    PendingInvite,
    Profile,
    SettingsError,
    SettingsService,
)

router = APIRouter(prefix="/v1", tags=["settings"])
_service: SettingsService | None = None


def set_settings_service(service: SettingsService) -> None:
    global _service
    _service = service


def get_service() -> SettingsService:
    if _service is None:
        raise RuntimeError("SettingsService not configured")
    return _service


Service = Annotated[SettingsService, Depends(get_service)]
_STATUS = {"forbidden": 403, "not_found": 404, "invalid": 422, "conflict": 409}
# Image URLs carry the version (?v=), so a response never changes and may be cached for a year.
_IMAGE_HEADERS = {"Cache-Control": "private, max-age=31536000, immutable"}


def _fail(e: SettingsError) -> HTTPException:
    return HTTPException(_STATUS.get(e.code, 400), {"code": e.code, "message": str(e)})


async def _image_body(request: Request) -> bytes:
    if not (request.headers.get("content-type") or "").startswith("image/"):
        raise HTTPException(415, {"code": "invalid", "message": "Send the image as image/jpeg or image/png"})
    data = await request.body()
    if not data or len(data) > MAX_UPLOAD:
        raise HTTPException(413, {"code": "invalid", "message": "Image must be 1 byte – 5 MB"})
    return data


class ProfileOut(BaseModel):
    uid: str
    display_name: str
    email: str | None
    role: str
    phone: str | None
    photo_version: int | None
    disabled: bool

    @classmethod
    def of(cls, p: Profile) -> "ProfileOut":
        return cls(**p.__dict__)


class ProfileIn(BaseModel):
    display_name: str = Field(min_length=2, max_length=80)
    phone: str | None = Field(default=None, max_length=30)


class OrgSettingsModel(BaseModel):
    name: str = Field(min_length=2, max_length=120)
    time_zone: str
    sla_hours: dict[str, int]
    location_interval_seconds: int
    location_retention_days: int
    logo_version: int | None = None
    # Read-only: the zone's current offset, so clients without a time-zone database show local times.
    utc_offset_minutes: int | None = None

    @classmethod
    def of(cls, s: OrgSettings) -> "OrgSettingsModel":
        try:
            offset = datetime.now(ZoneInfo(s.time_zone)).utcoffset()
        except (ZoneInfoNotFoundError, ValueError):
            offset = None
        return cls(**s.__dict__, utc_offset_minutes=int(offset.total_seconds() // 60) if offset else None)


class InviteOut(BaseModel):
    code: str
    email: str
    role: str
    expires_at: datetime

    @classmethod
    def of(cls, i: PendingInvite) -> "InviteOut":
        return cls(**i.__dict__)


class UsersOut(BaseModel):
    users: list[ProfileOut]
    invites: list[InviteOut]


class RoleIn(BaseModel):
    role: str = Field(min_length=1, max_length=64)  # company role id


class DisabledIn(BaseModel):
    disabled: bool
    reason: str | None = Field(default=None, max_length=200)


# ---- profile ------------------------------------------------------------------------------------


@router.get("/me/profile", response_model=ProfileOut)
def get_profile(principal: CurrentPrincipal, service: Service):
    try:
        return ProfileOut.of(service.me(principal))
    except SettingsError as e:
        raise _fail(e) from e


@router.put("/me/profile", response_model=ProfileOut)
def put_profile(body: ProfileIn, principal: CurrentPrincipal, service: Service):
    try:
        return ProfileOut.of(service.update_me(principal, body.display_name, body.phone))
    except SettingsError as e:
        raise _fail(e) from e


@router.put("/me/photo", response_model=ProfileOut)
async def put_photo(request: Request, principal: CurrentPrincipal, service: Service):
    """Raw image body (image/jpeg or image/png, ≤ 5 MB); stored as a 256 px square JPEG."""
    data = await _image_body(request)
    try:
        return ProfileOut.of(service.set_photo(principal, data))
    except SettingsError as e:
        raise _fail(e) from e


@router.delete("/me/photo", response_model=ProfileOut)
def delete_photo(principal: CurrentPrincipal, service: Service):
    try:
        return ProfileOut.of(service.remove_photo(principal))
    except SettingsError as e:
        raise _fail(e) from e


@router.get("/members/{uid}/photo")
def get_photo(uid: str, principal: CurrentPrincipal, service: Service):
    try:
        return Response(service.photo(principal, uid), media_type="image/jpeg", headers=_IMAGE_HEADERS)
    except SettingsError as e:
        raise _fail(e) from e


# ---- organization -------------------------------------------------------------------------------


@router.get("/organization/settings", response_model=OrgSettingsModel)
def get_org(principal: CurrentPrincipal, service: Service):
    try:
        return OrgSettingsModel.of(service.org(principal))
    except SettingsError as e:
        raise _fail(e) from e


@router.put("/organization/settings", response_model=OrgSettingsModel)
def put_org(body: OrgSettingsModel, principal: CurrentPrincipal, service: Service):
    s = OrgSettings(
        name=body.name,
        time_zone=body.time_zone,
        sla_hours=body.sla_hours,
        location_interval_seconds=body.location_interval_seconds,
        location_retention_days=body.location_retention_days,
    )
    try:
        return OrgSettingsModel.of(service.update_org(principal, s))
    except SettingsError as e:
        raise _fail(e) from e


@router.get("/organization/logo")
def get_logo(principal: CurrentPrincipal, service: Service):
    try:
        return Response(service.logo(principal), media_type="image/jpeg", headers=_IMAGE_HEADERS)
    except SettingsError as e:
        raise _fail(e) from e


@router.put("/organization/logo", response_model=OrgSettingsModel)
async def put_logo(request: Request, principal: CurrentPrincipal, service: Service):
    data = await _image_body(request)
    try:
        return OrgSettingsModel.of(service.set_logo(principal, data))
    except SettingsError as e:
        raise _fail(e) from e


@router.delete("/organization/logo", response_model=OrgSettingsModel)
def delete_logo(principal: CurrentPrincipal, service: Service):
    try:
        return OrgSettingsModel.of(service.remove_logo(principal))
    except SettingsError as e:
        raise _fail(e) from e


# ---- users and roles ----------------------------------------------------------------------------


@router.get("/admin/users", response_model=UsersOut)
def get_users(principal: CurrentPrincipal, service: Service):
    try:
        users, invites = service.users(principal)
        return UsersOut(users=[ProfileOut.of(u) for u in users], invites=[InviteOut.of(i) for i in invites])
    except SettingsError as e:
        raise _fail(e) from e


@router.put("/admin/users/{uid}/role", response_model=ProfileOut)
def put_role(uid: str, body: RoleIn, principal: CurrentPrincipal, service: Service):
    """Takes effect within minutes: the API re-reads the user's role every 5 minutes."""
    try:
        return ProfileOut.of(service.set_role(principal, uid, body.role))
    except SettingsError as e:
        raise _fail(e) from e


@router.put("/admin/users/{uid}/disabled", response_model=ProfileOut)
def put_disabled(uid: str, body: DisabledIn, principal: CurrentPrincipal, service: Service):
    try:
        return ProfileOut.of(service.set_disabled(principal, uid, body.disabled, body.reason))
    except SettingsError as e:
        raise _fail(e) from e


@router.delete("/admin/invites/{code}", status_code=status.HTTP_204_NO_CONTENT)
def delete_invite(code: str, principal: CurrentPrincipal, service: Service):
    try:
        service.cancel_invite(principal, code)
    except SettingsError as e:
        raise _fail(e) from e
