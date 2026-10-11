from datetime import datetime
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel, Field

from app.core.security import CurrentPrincipal
from app.modules.assistant.service import AssistantError, AssistantService
from app.modules.workorders.api import WorkOrderOut

router = APIRouter(prefix="/v1/assistant", tags=["assistant"])
_service: AssistantService | None = None


def set_assistant_service(service: AssistantService) -> None:
    global _service
    _service = service


def get_service() -> AssistantService:
    if _service is None:
        raise RuntimeError("AssistantService not configured")
    return _service


Service = Annotated[AssistantService, Depends(get_service)]
_STATUS = {
    "forbidden": 403,
    "not_found": 404,
    "invalid": 422,
    "limit": 429,
    "unavailable": 503,
    "provider": 502,
}


def _fail(e: AssistantError) -> HTTPException:
    return HTTPException(_STATUS.get(e.code, 400), {"code": e.code, "message": str(e)})


class ChatMessage(BaseModel):
    role: str
    content: str = Field(max_length=8000)


class AskIn(BaseModel):
    messages: list[ChatMessage] = Field(min_length=1, max_length=40)


class AnswerOut(BaseModel):
    answer: str
    work_orders: list[WorkOrderOut]
    sources: list[str]  # work_orders | teams | people | assets | vehicles | performance
    as_of: datetime
    used: int
    limit: int


class StatusOut(BaseModel):
    configured: bool
    used: int
    limit: int


@router.get("/status", response_model=StatusOut)
def assistant_status(principal: CurrentPrincipal, service: Service):
    try:
        used, limit = service.status(principal)
    except AssistantError as e:
        raise _fail(e) from e
    return StatusOut(configured=service.configured, used=used, limit=limit)


@router.post("/ask", response_model=AnswerOut)
def ask(body: AskIn, principal: CurrentPrincipal, service: Service):
    """One question with the earlier turns of the conversation (kept by the client)."""
    try:
        a = service.ask(principal, [m.model_dump() for m in body.messages])
    except AssistantError as e:
        raise _fail(e) from e
    return AnswerOut(
        answer=a.text,
        work_orders=[WorkOrderOut.of(w) for w in a.work_orders],
        sources=a.sources,
        as_of=a.as_of,
        used=a.used,
        limit=a.limit,
    )


class SummaryOut(BaseModel):
    summary: str
    as_of: datetime
    used: int
    limit: int


@router.post("/work-orders/{work_order_id}/summary", response_model=SummaryOut)
def summarize(work_order_id: str, principal: CurrentPrincipal, service: Service, lang: str = "tr"):
    """AI summary of one work order (Figma: Web · İş emri detayı, "AI özeti"); one question of the
    daily limit, cached until the work order changes."""
    try:
        s = service.summarize(principal, work_order_id, lang)
    except AssistantError as e:
        raise _fail(e) from e
    return SummaryOut(summary=s.text, as_of=s.at, used=s.used, limit=s.limit)
