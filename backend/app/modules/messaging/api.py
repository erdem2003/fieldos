from datetime import datetime
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, Query, Request, Response, status
from pydantic import BaseModel, Field

from app.core.security import CurrentPrincipal
from app.modules.messaging.service import ConversationView, Message, MessagingError, MessagingService, Thread

router = APIRouter(prefix="/v1", tags=["messaging"])
_service: MessagingService | None = None


def set_messaging_service(service: MessagingService) -> None:
    global _service
    _service = service


def get_service() -> MessagingService:
    if _service is None:
        raise RuntimeError("MessagingService not configured")
    return _service


Service = Annotated[MessagingService, Depends(get_service)]
_STATUS = {"forbidden": 403, "not_found": 404, "invalid": 422}


def _fail(e: MessagingError) -> HTTPException:
    return HTTPException(_STATUS.get(e.code, 400), {"code": e.code, "message": str(e)})


class WorkOrderRef(BaseModel):
    id: str
    number: str
    title: str
    status: str
    priority: str
    sla_due_at: datetime
    team_id: str | None


class ConversationOut(BaseModel):
    id: str
    kind: str
    title: str
    team_id: str | None
    team_name: str | None
    work_order: WorkOrderRef | None
    participants: list[str]
    unread: int
    seq: int
    last_text: str | None
    last_sender_uid: str | None
    last_sender_name: str | None
    last_system: bool
    last_at: datetime | None

    @classmethod
    def of(cls, v: ConversationView) -> "ConversationOut":
        c, w = v.conversation, v.work_order
        return cls(
            id=c.id,
            kind=c.kind,
            title=v.title,
            team_id=v.team.id if v.team else None,
            team_name=v.team.name if v.team else None,
            work_order=WorkOrderRef(
                id=w.id,
                number=w.number,
                title=w.title,
                status=w.status.value,
                priority=w.priority.value,
                sla_due_at=w.sla_due_at,
                team_id=w.team_id,
            )
            if w
            else None,
            participants=v.participants,
            unread=v.unread,
            seq=c.seq,
            last_text=c.last_text,
            last_sender_uid=c.last_sender_uid,
            last_sender_name=v.last_sender_name,
            last_system=c.last_system,
            last_at=c.last_at,
        )


class MessageOut(BaseModel):
    seq: int
    sender_uid: str | None
    text: str
    at: datetime
    event: dict
    photo_id: str | None = None

    @classmethod
    def of(cls, m: Message) -> "MessageOut":
        return cls(
            seq=m.seq, sender_uid=m.sender_uid, text=m.text, at=m.at, event=m.event, photo_id=m.photo_id
        )


class ReadOut(BaseModel):
    uid: str
    seq: int


class ThreadOut(BaseModel):
    conversation: ConversationOut
    messages: list[MessageOut]
    reads: list[ReadOut]
    names: dict[str, str]
    photos: dict[str, int] = {}

    @classmethod
    def of(cls, t: Thread) -> "ThreadOut":
        return cls(
            conversation=ConversationOut.of(t.view),
            messages=[MessageOut.of(m) for m in t.messages],
            reads=[ReadOut(uid=r.uid, seq=r.seq) for r in t.reads],
            names=t.names,
            photos=t.photos,
        )


class MessageIn(BaseModel):
    text: str = Field(min_length=1, max_length=2000)
    client_id: str | None = Field(default=None, max_length=64, pattern=r"^[A-Za-z0-9_-]+$")


@router.get("/conversations", response_model=list[ConversationOut])
def list_conversations(principal: CurrentPrincipal, service: Service):
    """The caller's team and work order chats, most recent activity first (team chats always listed)."""
    try:
        return [ConversationOut.of(v) for v in service.conversations(principal)]
    except MessagingError as e:
        raise _fail(e) from e


@router.get("/conversations/{conv_id}/messages", response_model=ThreadOut)
def get_messages(
    conv_id: str,
    principal: CurrentPrincipal,
    service: Service,
    before: int | None = None,
    limit: Annotated[int, Query(ge=1, le=100)] = 50,
):
    """Messages (oldest first) before `before` (seq), plus everyone's read marker for receipts."""
    try:
        return ThreadOut.of(service.thread(principal, conv_id, before, limit))
    except MessagingError as e:
        raise _fail(e) from e


@router.post(
    "/conversations/{conv_id}/messages", response_model=MessageOut, status_code=status.HTTP_201_CREATED
)
def post_message(conv_id: str, body: MessageIn, principal: CurrentPrincipal, service: Service):
    try:
        return MessageOut.of(service.post(principal, conv_id, body.text, body.client_id))
    except MessagingError as e:
        raise _fail(e) from e


@router.post(
    "/conversations/{conv_id}/photos", response_model=MessageOut, status_code=status.HTTP_201_CREATED
)
async def post_photo(
    conv_id: str,
    request: Request,
    principal: CurrentPrincipal,
    service: Service,
    caption: str = "",
    client_id: str | None = None,
):
    """Raw image/jpeg or image/png body (≤ 8 MB); `caption` optional."""
    content_type = request.headers.get("content-type", "").split(";")[0].strip().lower()
    if content_type not in ("image/jpeg", "image/png"):
        raise HTTPException(415, {"code": "invalid", "message": "Send the photo as image/jpeg or image/png"})
    data = await request.body()
    try:
        return MessageOut.of(service.post_photo(principal, conv_id, data, caption, client_id))
    except MessagingError as e:
        raise _fail(e) from e


@router.get("/conversations/{conv_id}/photos/{photo_id}")
def get_photo(conv_id: str, photo_id: str, principal: CurrentPrincipal, service: Service):
    try:
        data = service.photo(principal, conv_id, photo_id)
    except MessagingError as e:
        raise _fail(e) from e
    return Response(data, media_type="image/jpeg", headers={"Cache-Control": "private, max-age=86400"})


@router.post("/conversations/{conv_id}/read", status_code=status.HTTP_204_NO_CONTENT)
def mark_read(conv_id: str, principal: CurrentPrincipal, service: Service):
    try:
        service.mark_read(principal, conv_id)
    except MessagingError as e:
        raise _fail(e) from e
