from datetime import datetime
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, Query, Response, status
from pydantic import BaseModel, Field

from app.core.security import CurrentPrincipal
from app.modules.audit.service import AuditError, AuditRecord, AuditService
from app.modules.roles.service import CompanyRole, RoleError, RoleService, RoleView

router = APIRouter(prefix="/v1", tags=["roles"])
_service: RoleService | None = None
_audit: AuditService | None = None


def set_role_service(service: RoleService, audit: AuditService) -> None:
    global _service, _audit
    _service, _audit = service, audit


def get_service() -> RoleService:
    if _service is None:
        raise RuntimeError("RoleService not configured")
    return _service


def get_audit() -> AuditService:
    if _audit is None:
        raise RuntimeError("AuditService not configured")
    return _audit


Service = Annotated[RoleService, Depends(get_service)]
Audit = Annotated[AuditService, Depends(get_audit)]
_STATUS = {"forbidden": 403, "not_found": 404, "invalid": 422, "conflict": 409}


def _fail(e: RoleError | AuditError) -> HTTPException:
    return HTTPException(_STATUS.get(e.code, 400), {"code": e.code, "message": str(e)})


class RoleIn(BaseModel):
    name: str = Field(min_length=1, max_length=60)
    description: str = Field(default="", max_length=200)
    color: str = Field(min_length=6, max_length=6)
    app: str
    # permission key -> scope ("all" | "team" | "own") for scoped permissions, null otherwise
    grants: dict[str, str | None] = {}


class RoleOut(BaseModel):
    id: str
    name: str
    description: str
    color: str
    app: str
    grants: dict[str, str | None]
    system: bool
    members: int

    @classmethod
    def of(cls, r: CompanyRole, members: int = 0) -> "RoleOut":
        return cls(
            id=r.id,
            name=r.name,
            description=r.description,
            color=r.color,
            app=r.app,
            grants=r.grants,
            system=r.system,
            members=members,
        )


class PermissionOut(BaseModel):
    key: str
    group: str
    scoped: bool


@router.get("/permissions", response_model=list[PermissionOut])
def permissions(principal: CurrentPrincipal, service: Service):
    """The permission catalog; labels and descriptions live in the clients (TR / EN)."""
    principal.require_organization()
    return [PermissionOut(**p) for p in service.catalog()]


@router.get("/roles", response_model=list[RoleOut])
def list_roles(principal: CurrentPrincipal, service: Service):
    try:
        views: list[RoleView] = service.list(principal)
    except RoleError as e:
        raise _fail(e) from e
    return [RoleOut.of(v.role, v.members) for v in views]


@router.post("/roles", response_model=RoleOut, status_code=status.HTTP_201_CREATED)
def create_role(body: RoleIn, principal: CurrentPrincipal, service: Service):
    try:
        return RoleOut.of(service.create(principal, **body.model_dump()))
    except RoleError as e:
        raise _fail(e) from e


@router.post("/roles/examples", response_model=list[RoleOut])
def add_examples(principal: CurrentPrincipal, service: Service):
    """ "Örnek rollerle başla": adds the built-in example roles the company does not have yet."""
    try:
        return [RoleOut.of(r) for r in service.add_examples(principal)]
    except RoleError as e:
        raise _fail(e) from e


@router.put("/roles/{role_id}", response_model=RoleOut)
def update_role(role_id: str, body: RoleIn, principal: CurrentPrincipal, service: Service):
    """Takes effect for everyone in the role within about 30 seconds."""
    try:
        return RoleOut.of(service.update(principal, role_id, **body.model_dump()))
    except RoleError as e:
        raise _fail(e) from e


@router.delete("/roles/{role_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_role(role_id: str, principal: CurrentPrincipal, service: Service):
    try:
        service.delete(principal, role_id)
    except RoleError as e:
        raise _fail(e) from e
    return Response(status_code=status.HTTP_204_NO_CONTENT)


# ---- change log ---------------------------------------------------------------------------------


class AuditOut(BaseModel):
    id: str
    at: datetime
    action: str
    kind: str
    actor_uid: str
    actor_name: str
    target: str
    details: dict

    @classmethod
    def of(cls, r: AuditRecord) -> "AuditOut":
        return cls(
            id=r.id,
            at=r.at,
            action=r.action,
            kind=r.kind,
            actor_uid=r.actor_uid,
            actor_name=r.actor_name,
            target=r.target,
            details=r.details,
        )


@router.get("/audit", response_model=list[AuditOut])
def audit_log(
    principal: CurrentPrincipal,
    audit: Audit,
    kind: str | None = None,
    actor: str | None = None,
    days: int = Query(default=30, ge=1, le=366),
    before: datetime | None = None,
    limit: int = Query(default=50, ge=1, le=100),
):
    try:
        rows = audit.list(principal, kind=kind, actor_uid=actor, days=days, before=before, limit=limit)
    except AuditError as e:
        raise _fail(e) from e
    return [AuditOut.of(r) for r in rows]


@router.get("/audit.csv")
def audit_csv(
    principal: CurrentPrincipal,
    audit: Audit,
    kind: str | None = None,
    actor: str | None = None,
    days: int = Query(default=30, ge=1, le=366),
):
    try:
        data = audit.csv(principal, kind=kind, actor_uid=actor, days=days)
    except AuditError as e:
        raise _fail(e) from e
    return Response(
        data,
        media_type="text/csv; charset=utf-8",
        headers={"Content-Disposition": 'attachment; filename="degisiklik-kaydi.csv"'},
    )
