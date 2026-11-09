import asyncio
import contextlib
import json
from datetime import datetime
from typing import Annotated

from fastapi import APIRouter, Depends, Request, status
from fastapi.responses import StreamingResponse
from pydantic import BaseModel, Field

from app.core.realtime import Broker
from app.core.security import CurrentPrincipal
from app.modules.notifications.service import Group, Notification, NotificationService

router = APIRouter(prefix="/v1", tags=["notifications"])
_service: NotificationService | None = None
_broker: Broker | None = None
KEEPALIVE_SECONDS = 15


def set_notification_service(service: NotificationService, broker: Broker) -> None:
    global _service, _broker
    _service, _broker = service, broker


def get_service() -> NotificationService:
    if _service is None:
        raise RuntimeError("NotificationService not configured")
    return _service


Service = Annotated[NotificationService, Depends(get_service)]


class NotificationOut(BaseModel):
    id: str
    type: str
    title: str
    body: str
    work_order_id: str | None
    high_priority: bool
    created_at: datetime
    read: bool

    @classmethod
    def of(cls, n: Notification) -> "NotificationOut":
        return cls(
            id=n.id,
            type=n.type,
            title=n.title,
            body=n.body,
            work_order_id=n.work_order_id,
            high_priority=n.high_priority,
            created_at=n.created_at,
            read=n.read_at is not None,
        )


class NotificationsOut(BaseModel):
    items: list[NotificationOut]
    unread: int


class ReadIn(BaseModel):
    """`ids` null = mark everything read."""

    ids: list[str] | None = Field(default=None, max_length=200)


class PrefsModel(BaseModel):
    assigned: bool = True
    sla: bool = True
    blocked_review: bool = True
    critical_unassigned: bool = True
    returned: bool = True
    messages: bool = True
    upkeep: bool = True


class DeviceIn(BaseModel):
    token: str = Field(min_length=20, max_length=4096)
    # App language on this phone ("tr" / "en"); the user's notifications are written in it.
    language: str | None = Field(default=None, max_length=8)


@router.get("/notifications", response_model=NotificationsOut)
def list_notifications(principal: CurrentPrincipal, service: Service, limit: int = 50):
    items, unread = service.list(principal, min(max(limit, 1), 100))
    return NotificationsOut(items=[NotificationOut.of(n) for n in items], unread=unread)


@router.post("/notifications/read", status_code=status.HTTP_204_NO_CONTENT)
def mark_read(body: ReadIn, principal: CurrentPrincipal, service: Service):
    service.mark_read(principal, body.ids)


@router.get("/me/notification-prefs", response_model=PrefsModel)
def get_prefs(principal: CurrentPrincipal, service: Service):
    return PrefsModel(**service.prefs(principal))


@router.put("/me/notification-prefs", response_model=PrefsModel)
def put_prefs(body: PrefsModel, principal: CurrentPrincipal, service: Service):
    return PrefsModel(**service.set_prefs(principal, body.model_dump()))


@router.post("/me/devices", status_code=status.HTTP_204_NO_CONTENT)
def register_device(body: DeviceIn, principal: CurrentPrincipal, service: Service):
    """FCM registration token of this phone (called on start and when Firebase rotates it)."""
    service.register_device(principal, body.token, body.language)


@router.post("/me/devices/remove", status_code=status.HTTP_204_NO_CONTENT)
def unregister_device(body: DeviceIn, principal: CurrentPrincipal, service: Service):
    """Called on sign-out so the phone stops receiving this user's notifications."""
    service.unregister_device(principal, body.token)


@router.get("/stream")
async def stream(request: Request, principal: CurrentPrincipal):
    """Server-Sent Events: change hints for the caller's organization.

    Events: `work_order` {id}, `location`, `notifications` {uid} (only the caller's own). Clients
    re-read what they display. A comment line every 15 s keeps proxies from closing the stream.
    """
    org_id = principal.require_organization()
    broker = _broker
    assert broker is not None

    async def events():
        yield "retry: 3000\n\n"
        source = broker.subscribe(org_id).__aiter__()
        pending = asyncio.ensure_future(source.__anext__())
        try:
            while not await request.is_disconnected():
                done, _ = await asyncio.wait({pending}, timeout=KEEPALIVE_SECONDS)
                if not done:
                    yield ": keepalive\n\n"
                    continue
                event = pending.result()
                pending = asyncio.ensure_future(source.__anext__())
                if not event or (event.get("type") == "notifications" and event.get("uid") != principal.uid):
                    continue
                yield f"event: {event['type']}\ndata: {json.dumps(event)}\n\n"
        finally:
            # Let the cancelled read finish before closing the subscription; closing a generator
            # that is still running raised "aclose(): asynchronous generator is already running".
            pending.cancel()
            with contextlib.suppress(asyncio.CancelledError, StopAsyncIteration, Exception):
                await pending
            await source.aclose()

    return StreamingResponse(
        events(),
        media_type="text/event-stream",
        headers={"Cache-Control": "no-cache", "X-Accel-Buffering": "no"},
    )


__all__ = ["Group", "router", "set_notification_service"]
