from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, status
from pydantic import BaseModel, Field

from app.core.security import CurrentPrincipal
from app.modules.workforce.service import MemberView, Team, WorkforceError, WorkforceService

router = APIRouter(prefix="/v1", tags=["workforce"])
_service: WorkforceService | None = None


def set_workforce_service(service: WorkforceService) -> None:
    global _service
    _service = service


def get_service() -> WorkforceService:
    if _service is None:
        raise RuntimeError("WorkforceService not configured")
    return _service


Service = Annotated[WorkforceService, Depends(get_service)]
_STATUS = {"forbidden": 403, "invalid": 422, "conflict": 409, "not_found": 404}


def _raise(err: WorkforceError):
    raise HTTPException(_STATUS.get(err.code, 400), {"code": err.code, "message": str(err)}) from err


class MemberOut(BaseModel):
    uid: str
    display_name: str
    email: str | None
    role: str

    @classmethod
    def of(cls, m: MemberView) -> "MemberOut":
        return cls(uid=m.uid, display_name=m.display_name, email=m.email, role=m.role)


class TeamOut(BaseModel):
    id: str
    name: str
    region: str | None
    skills: list[str]
    leader_uid: str | None
    member_uids: list[str]
    active_work_orders: int

    @classmethod
    def of(cls, t: Team) -> "TeamOut":
        return cls(
            id=t.id,
            name=t.name,
            region=t.region,
            skills=t.skills,
            leader_uid=t.leader_uid,
            member_uids=t.member_uids,
            active_work_orders=t.active_work_orders,
        )


class CreateTeamIn(BaseModel):
    name: str = Field(min_length=2, max_length=60)
    region: str | None = Field(default=None, max_length=80)
    skills: list[str] = Field(default_factory=list, max_length=20)
    leader_uid: str | None = None
    member_uids: list[str] = Field(default_factory=list, max_length=50)


@router.get("/members", response_model=list[MemberOut])
def list_members(principal: CurrentPrincipal, service: Service):
    try:
        return [MemberOut.of(m) for m in service.members(principal)]
    except WorkforceError as e:
        _raise(e)


@router.get("/teams", response_model=list[TeamOut])
def list_teams(principal: CurrentPrincipal, service: Service):
    """Teams with their active work order count, least busy first."""
    try:
        return [TeamOut.of(t) for t in service.teams(principal)]
    except WorkforceError as e:
        _raise(e)


@router.post("/teams", status_code=status.HTTP_201_CREATED, response_model=TeamOut)
def create_team(body: CreateTeamIn, principal: CurrentPrincipal, service: Service):
    try:
        return TeamOut.of(service.create_team(principal, **body.model_dump()))
    except WorkforceError as e:
        _raise(e)
