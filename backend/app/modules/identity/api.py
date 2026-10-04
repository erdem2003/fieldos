from fastapi import APIRouter
from pydantic import BaseModel

from app.core.security import CurrentPrincipal, Role

router = APIRouter(prefix="/v1", tags=["identity"])


class MeResponse(BaseModel):
    uid: str
    email: str | None
    organization_id: str | None
    role: Role | None


@router.get("/me", response_model=MeResponse)
def me(principal: CurrentPrincipal) -> MeResponse:
    """Who am I: identity plus tenant and role as seen by the backend."""
    return MeResponse(
        uid=principal.uid,
        email=principal.email,
        organization_id=principal.organization_id,
        role=principal.role,
    )
