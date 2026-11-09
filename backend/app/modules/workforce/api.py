from datetime import datetime
from typing import Annotated, Literal

from fastapi import APIRouter, Depends, HTTPException, status
from pydantic import BaseModel, Field

from app.core.security import CurrentPrincipal
from app.modules.workforce.service import (
    MemberDetail,
    MemberView,
    Shift,
    Team,
    WorkforceError,
    WorkforceService,
    WorkSummary,
)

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


class ShiftModel(BaseModel):
    start: str = Field(pattern=r"^\d{2}:\d{2}$")
    end: str = Field(pattern=r"^\d{2}:\d{2}$")


class MemberOut(BaseModel):
    uid: str
    display_name: str
    email: str | None
    role: str
    skills: list[str]
    schedule: list[ShiftModel | None]
    availability: str
    availability_until: datetime | None
    team_id: str | None
    active_work_orders: int
    presence: str
    phone: str | None = None
    photo_version: int | None = None

    @classmethod
    def of(cls, m: MemberView) -> "MemberOut":
        return cls(
            uid=m.uid,
            display_name=m.display_name,
            email=m.email,
            role=m.role,
            skills=m.skills,
            schedule=[ShiftModel(start=s.start, end=s.end) if s else None for s in m.schedule],
            availability=m.availability,
            availability_until=m.availability_until,
            team_id=m.team_id,
            active_work_orders=m.active_work_orders,
            presence=m.presence,
            phone=m.phone,
            photo_version=m.photo_version,
        )


class WorkSummaryOut(BaseModel):
    id: str
    number: str
    title: str
    status: str
    updated_at: datetime

    @classmethod
    def of(cls, w: WorkSummary) -> "WorkSummaryOut":
        return cls(id=w.id, number=w.number, title=w.title, status=w.status, updated_at=w.updated_at)


class WeekOut(BaseModel):
    completed: int
    active: int
    avg_completion_minutes: int | None
    sla_met_ratio: float | None


class MemberDetailOut(BaseModel):
    member: MemberOut
    week: WeekOut
    history: list[WorkSummaryOut]

    @classmethod
    def of(cls, d: MemberDetail) -> "MemberDetailOut":
        avg = d.week.avg_completion
        return cls(
            member=MemberOut.of(d.member),
            week=WeekOut(
                completed=d.week.completed,
                active=d.week.active,
                avg_completion_minutes=int(avg.total_seconds() // 60) if avg is not None else None,
                sla_met_ratio=d.week.sla_met_ratio,
            ),
            history=[WorkSummaryOut.of(w) for w in d.history],
        )


class UpdateMemberIn(BaseModel):
    skills: list[str] | None = Field(default=None, max_length=20)
    schedule: list[ShiftModel | None] | None = Field(default=None, max_length=7)
    availability: Literal["schedule", "leave", "sick"] | None = None
    availability_until: datetime | None = None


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


class TeamIn(BaseModel):
    name: str = Field(min_length=2, max_length=60)
    region: str | None = Field(default=None, max_length=80)
    skills: list[str] = Field(default_factory=list, max_length=20)
    leader_uid: str | None = None
    member_uids: list[str] = Field(default_factory=list, max_length=50)


class SkillsIn(BaseModel):
    skills: list[str] = Field(max_length=50)


@router.get("/members", response_model=list[MemberOut])
def list_members(principal: CurrentPrincipal, service: Service):
    """Members with team, current load and computed presence (in field / available / off shift / leave)."""
    try:
        return [MemberOut.of(m) for m in service.members(principal)]
    except WorkforceError as e:
        _raise(e)


@router.get("/members/{uid}", response_model=MemberDetailOut)
def get_member(uid: str, principal: CurrentPrincipal, service: Service):
    try:
        return MemberDetailOut.of(service.member_detail(principal, uid))
    except WorkforceError as e:
        _raise(e)


@router.patch("/members/{uid}", response_model=MemberOut)
def update_member(uid: str, body: UpdateMemberIn, principal: CurrentPrincipal, service: Service):
    try:
        schedule = (
            [Shift(s.start, s.end) if s else None for s in body.schedule]
            if body.schedule is not None
            else None
        )
        return MemberOut.of(
            service.update_member(
                principal,
                uid,
                skills=body.skills,
                schedule=schedule,
                availability=body.availability,
                availability_until=body.availability_until,
            )
        )
    except WorkforceError as e:
        _raise(e)


@router.get("/skills", response_model=list[str])
def list_skills(principal: CurrentPrincipal, service: Service):
    try:
        return service.skills(principal)
    except WorkforceError as e:
        _raise(e)


@router.put("/skills", response_model=list[str])
def set_skills(body: SkillsIn, principal: CurrentPrincipal, service: Service):
    try:
        return service.set_skills(principal, body.skills)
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
def create_team(body: TeamIn, principal: CurrentPrincipal, service: Service):
    try:
        return TeamOut.of(service.create_team(principal, **body.model_dump()))
    except WorkforceError as e:
        _raise(e)


@router.delete("/teams/{team_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_team(team_id: str, principal: CurrentPrincipal, service: Service):
    """Company admins and operations managers; 409 while the team has open work orders."""
    try:
        service.delete_team(principal, team_id)
    except WorkforceError as e:
        _raise(e)


@router.put("/teams/{team_id}", response_model=TeamOut)
def update_team(team_id: str, body: TeamIn, principal: CurrentPrincipal, service: Service):
    """Replaces the team. Members selected here leave their previous team (one team per person)."""
    try:
        return TeamOut.of(service.update_team(principal, team_id, **body.model_dump()))
    except WorkforceError as e:
        _raise(e)
