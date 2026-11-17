from fastapi import APIRouter
from pydantic import BaseModel

from app.core.security import CurrentPrincipal, Role, role_name

router = APIRouter(prefix="/v1", tags=["identity"])


class MeResponse(BaseModel):
    uid: str
    email: str | None
    organization_id: str | None
    # Company role id: a historic id such as "field_technician", or a custom role's id.
    role: str | None
    role_name: str | None = None
    # admin (management panel) | field (field app) | customer (customer portal)
    app: str | None = None
    # permission key -> scope (all / team / own) for scoped permissions, null otherwise
    permissions: dict[str, str | None] = {}
    super_admin: bool = False


@router.get("/me", response_model=MeResponse)
def me(principal: CurrentPrincipal) -> MeResponse:
    """Who am I: identity plus tenant, role and permissions as the backend enforces them."""
    return MeResponse(
        uid=principal.uid,
        email=principal.email,
        organization_id=principal.organization_id,
        role=principal.role_id,
        role_name=role_name(principal),
        app=principal.app,
        permissions=dict(principal.grants or {}),
        super_admin=principal.role == Role.SUPER_ADMIN,
    )
