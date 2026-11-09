"""Team and work order chats (Figma: Mesajlar).

Every team has one conversation (`team-{teamId}`) and every work order has one (`wo-{workOrderId}`);
both exist implicitly and their documents are created by the first message. Who may read and write
is derived from current data, not stored: company admins and operations managers see every
conversation; everybody else sees the chats of their teams and of work assigned to them or their
team. Work order changes are posted as system messages so the conversation reads as a timeline.

Firestore layout:
    organizations/{orgId}/conversations/{id}            kind, refId, seq, userSeq, lastText,
                                                        lastSenderUid, lastSystem, lastAt, updatedAt
    organizations/{orgId}/conversations/{id}/messages/{seq:08d}   seq, senderUid, text, system, at
    organizations/{orgId}/conversations/{id}/reads/{uid}          seq, userSeq, at

`seq` counts every message (read receipts compare against it); `userSeq` counts people's messages
only, so unread badges ignore system lines.
"""

from __future__ import annotations

import logging
import uuid
from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import UTC, datetime
from typing import Protocol

from app.core.realtime import Broker, NullBroker
from app.core.security import Principal, Role
from app.modules.notifications.events import WorkOrderChange
from app.modules.workforce.service import Team, WorkforceRepository
from app.modules.workorders.domain import WorkOrder, WorkOrderStatus
from app.modules.workorders.repository import WorkOrderQuery, WorkOrderRepository

logger = logging.getLogger(__name__)
S = WorkOrderStatus
SEE_ALL = frozenset({Role.COMPANY_ADMIN, Role.OPERATIONS_MANAGER})
CHAT_ROLES = SEE_ALL | {Role.TEAM_LEADER, Role.FIELD_TECHNICIAN}
OPEN = [S.ASSIGNED, S.ACCEPTED, S.ON_THE_WAY, S.IN_PROGRESS, S.BLOCKED, S.PENDING_REVIEW, S.REJECTED]
MAX_TEXT = 2000
RECENT_LIMIT = 50
# Turkish fallback for system lines; clients render them from `event` in the user's language.
STATUS_TR = {
    S.ACCEPTED: "Kabul edildi",
    S.REJECTED: "Reddedildi",
    S.ON_THE_WAY: "Yolda",
    S.IN_PROGRESS: "Çalışılıyor",
    S.PENDING_REVIEW: "Onay bekliyor",
    S.COMPLETED: "Tamamlandı",
    S.CANCELLED: "İptal edildi",
    S.BLOCKED: "Engellendi",
}


def photo_key(conv_id: str, photo_id: str) -> str:
    return f"msg-{conv_id}-{photo_id}"


class MessagingError(Exception):
    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code


@dataclass
class Conversation:
    id: str
    kind: str  # team | work_order
    ref_id: str
    seq: int = 0
    user_seq: int = 0
    last_text: str | None = None
    last_sender_uid: str | None = None
    last_system: bool = False
    last_at: datetime | None = None


@dataclass
class Message:
    seq: int
    sender_uid: str | None  # None for system lines
    text: str
    at: datetime
    event: dict = field(default_factory=dict)  # system lines: {type, status?, number, teamId?}
    # Sender's id for this message: a resend after a timeout returns the stored one, not a copy.
    client_id: str | None = None
    repeat: bool = False  # set by the repository when client_id was already stored
    # A photo message: bytes in the blob store under `msg-{conversation}-{photo_id}`; text = caption.
    photo_id: str | None = None


@dataclass
class Read:
    uid: str
    seq: int
    user_seq: int


class MessagingRepository(Protocol):
    def get(self, org_id: str, conv_id: str) -> Conversation | None: ...
    def get_many(self, org_id: str, ids: list[str]) -> dict[str, Conversation]: ...
    def recent(self, org_id: str, limit: int) -> list[Conversation]: ...
    def append(
        self, org_id: str, conv_id: str, kind: str, ref_id: str, message: Message
    ) -> tuple[Conversation, Message]:
        """Atomically assigns the next seq, stores the message and updates the conversation; a
        person's own message also moves their read marker. A known `client_id` returns the stored
        message instead (its seq tells the caller it was a repeat)."""
        ...

    def messages(self, org_id: str, conv_id: str, before: int | None, limit: int) -> list[Message]: ...
    def reads(self, org_id: str, conv_id: str) -> list[Read]: ...
    def reads_of(self, org_id: str, uid: str, conv_ids: list[str]) -> dict[str, Read]: ...
    def mark_read(self, org_id: str, conv_id: str, read: Read, at: datetime) -> None: ...


class People(Protocol):
    """Display names, roles and phone push (provided by the notification module)."""

    def names(self, org_id: str) -> dict[str, str]: ...
    def push_message(self, org_id: str, uids: list[str], title: str, body: str, conv_id: str) -> None: ...


class NotificationPeople:
    """`People` backed by the workforce (names) and the notification module (push, preferences)."""

    def __init__(self, workforce: WorkforceRepository, notifications) -> None:
        self.workforce = workforce
        self.notifications = notifications

    def names(self, org_id: str) -> dict[str, str]:
        return {m.uid: m.display_name for m in self.workforce.members(org_id)}

    def photos(self, org_id: str) -> dict[str, int]:
        return {m.uid: m.photo_version for m in self.workforce.members(org_id) if m.photo_version}

    def push_message(self, org_id: str, uids: list[str], title: str, body: str, conv_id: str) -> None:
        self.notifications.push_message(org_id, uids, title, body, conv_id)


@dataclass
class ConversationView:
    conversation: Conversation
    title: str
    participants: list[str]
    unread: int
    team: Team | None = None
    work_order: WorkOrder | None = None
    last_sender_name: str | None = None


@dataclass
class Thread:
    view: ConversationView
    messages: list[Message]
    reads: list[Read]
    names: dict[str, str]  # display names of participants, senders and readers
    photos: dict[str, int] = field(default_factory=dict)  # uid → photo version (Settings)


class MessagingService:
    def __init__(
        self,
        repo: MessagingRepository,
        workforce: WorkforceRepository,
        work_orders: WorkOrderRepository,
        people: People,
        broker: Broker | None = None,
        now: Callable[[], datetime] = lambda: datetime.now(UTC),
    ) -> None:
        self.repo = repo
        from app.core.blobs import MemoryBlobStore

        # Photo bytes; Firestore in the app (main.py), memory in tests.
        self.blobs = MemoryBlobStore()
        self.workforce = workforce
        self.work_orders = work_orders
        self.people = people
        self.broker = broker or NullBroker()
        self.now = now

    # ---- queries ------------------------------------------------------------------------------

    def conversations(self, principal: Principal) -> list[ConversationView]:
        """The caller's chats, most recent activity first; team chats are listed even when empty."""
        org_id = self._org(principal)
        teams = {t.id: t for t in self.workforce.teams(org_id)}
        if principal.role in SEE_ALL:
            my_teams = list(teams.values())
            recent = self.repo.recent(org_id, RECENT_LIMIT)
            wo_ids = [c.ref_id for c in recent if c.kind == "work_order"]
            work = {i: w for i in wo_ids if (w := self.work_orders.get(org_id, i))}
        else:
            my_teams = [t for t in teams.values() if self._in_team(principal.uid, t)]
            team_ids = {t.id for t in my_teams}
            mine, _ = self.work_orders.list(
                org_id, WorkOrderQuery(statuses=OPEN, assignee_id=principal.uid, limit=50)
            )
            work = {w.id: w for w in mine}
            for tid in team_ids:
                team_work, _ = self.work_orders.list(
                    org_id, WorkOrderQuery(statuses=OPEN, team_id=tid, limit=50)
                )
                work.update({w.id: w for w in team_work})
        ids = [f"team-{t.id}" for t in my_teams] + [f"wo-{i}" for i in work]
        stored = self.repo.get_many(org_id, ids)
        reads = self.repo.reads_of(org_id, principal.uid, list(stored))
        views = []
        for t in my_teams:
            conv = stored.get(f"team-{t.id}") or Conversation(f"team-{t.id}", "team", t.id)
            views.append(self._view(conv, reads.get(conv.id), team=t))
        for w in work.values():
            conv = stored.get(f"wo-{w.id}") or Conversation(f"wo-{w.id}", "work_order", w.id)
            views.append(self._view(conv, reads.get(conv.id), work_order=w, team=teams.get(w.team_id or "")))
        names = self.people.names(org_id)
        for v in views:
            v.last_sender_name = names.get(v.conversation.last_sender_uid or "")
        epoch = datetime.min.replace(tzinfo=UTC)
        views.sort(key=lambda v: v.conversation.last_at or epoch, reverse=True)
        return views

    def thread(
        self, principal: Principal, conv_id: str, before: int | None = None, limit: int = 50
    ) -> Thread:
        org_id = self._org(principal)
        view = self._resolve(principal, org_id, conv_id)
        msgs = self.repo.messages(org_id, conv_id, before, max(1, min(limit, 100)))
        reads = self.repo.reads(org_id, conv_id)
        uids = set(view.participants) | {m.sender_uid for m in msgs if m.sender_uid} | {r.uid for r in reads}
        names = self.people.names(org_id)
        photos = getattr(self.people, "photos", lambda _org: {})(org_id)
        return Thread(
            view,
            msgs,
            reads,
            {u: names[u] for u in uids if u in names},
            {u: photos[u] for u in uids if u in photos},
        )

    # ---- commands -----------------------------------------------------------------------------

    def post_photo(
        self, principal: Principal, conv_id: str, data: bytes, caption: str = "", client_id: str | None = None
    ) -> Message:
        """Photo with an optional caption; shrunk to JPEG (EXIF location dropped)."""
        from app.modules.inspections.service import InspectionError, fit_jpeg

        org_id = self._org(principal)
        caption = (caption or "").strip()
        if len(caption) > MAX_TEXT:
            raise MessagingError("invalid", f"Caption must be at most {MAX_TEXT} characters")
        view = self._resolve(principal, org_id, conv_id)
        try:
            jpeg = fit_jpeg(data)
        except InspectionError as e:
            raise MessagingError("invalid", str(e)) from e
        photo_id = uuid.uuid4().hex[:16]
        self.blobs.put(org_id, photo_key(view.conversation.id, photo_id), jpeg, "image/jpeg")
        return self.post(principal, conv_id, caption, client_id, photo_id=photo_id)

    def photo(self, principal: Principal, conv_id: str, photo_id: str) -> bytes:
        org_id = self._org(principal)
        view = self._resolve(principal, org_id, conv_id)
        blob = self.blobs.get(org_id, photo_key(view.conversation.id, photo_id))
        if blob is None:
            raise MessagingError("not_found", "Photo not found")
        return blob[0]

    def post(
        self,
        principal: Principal,
        conv_id: str,
        text: str,
        client_id: str | None = None,
        photo_id: str | None = None,
    ) -> Message:
        org_id = self._org(principal)
        text = (text or "").strip()
        if (not text and not photo_id) or len(text) > MAX_TEXT:
            raise MessagingError("invalid", f"Message must be 1–{MAX_TEXT} characters")
        view = self._resolve(principal, org_id, conv_id)
        conv = view.conversation
        saved_conv, msg = self.repo.append(
            org_id,
            conv.id,
            conv.kind,
            conv.ref_id,
            Message(0, principal.uid, text, self.now(), client_id=client_id, photo_id=photo_id),
        )
        if msg.repeat:
            return msg  # an earlier request with this client_id already published and pushed it
        self.broker.publish(org_id, {"type": "message", "conversation_id": conv.id})
        try:
            names = self.people.names(org_id)
            sender = names.get(principal.uid, "")
            # Participants plus supervisors who have taken part in this conversation.
            readers = {r.uid for r in self.repo.reads(org_id, conv.id)}
            targets = [u for u in set(view.participants) | readers if u != principal.uid]
            shown = text or ("📷 Fotoğraf" if photo_id else "")
            body = f"{sender.split(' ')[0]}: {shown}" if sender else shown
            self.people.push_message(org_id, targets, view.title, body[:180], conv.id)
        except Exception:  # noqa: BLE001 - a failed push must not fail the message
            logger.exception("Message push failed")
        return msg

    def mark_read(self, principal: Principal, conv_id: str) -> None:
        org_id = self._org(principal)
        view = self._resolve(principal, org_id, conv_id)
        conv = view.conversation
        self.repo.mark_read(org_id, conv.id, Read(principal.uid, conv.seq, conv.user_seq), self.now())
        self.broker.publish(org_id, {"type": "message_read", "conversation_id": conv.id})

    # ---- events -------------------------------------------------------------------------------

    def on_work_order(self, change: WorkOrderChange) -> None:
        """WorkOrderListener: posts the change as a system line (never raises into the request)."""
        try:
            self._on_work_order(change)
        except Exception:  # noqa: BLE001
            logger.exception("Chat timeline update failed")

    def _on_work_order(self, c: WorkOrderChange) -> None:
        wo = c.work_order
        org_id = wo.organization_id
        if c.kind == "created":
            event, text = {"type": "created"}, f"{wo.number} oluşturuldu"
        elif c.kind == "assigned":
            team = next((t for t in self.workforce.teams(org_id) if t.id == wo.team_id), None)
            event = {"type": "assigned", "teamId": wo.team_id or ""}
            text = f"{wo.number} atandı" + (f" · {team.name}" if team else "")
        else:
            event = {"type": "status", "status": wo.status.value}
            text = f"{wo.number} · {STATUS_TR.get(wo.status, wo.status.value)}"
        event.update({"number": wo.number, "workOrderId": wo.id})
        targets = [(f"wo-{wo.id}", "work_order", wo.id)]
        if wo.team_id and c.kind != "created":
            targets.append((f"team-{wo.team_id}", "team", wo.team_id))
        for conv_id, kind, ref in targets:
            self.repo.append(org_id, conv_id, kind, ref, Message(0, None, text, self.now(), event))
            self.broker.publish(org_id, {"type": "message", "conversation_id": conv_id})

    # ---- helpers ------------------------------------------------------------------------------

    @staticmethod
    def _org(principal: Principal) -> str:
        org_id = principal.require_organization()
        if principal.role not in CHAT_ROLES:
            raise MessagingError("forbidden", "Role cannot use messages")
        return org_id

    @staticmethod
    def _in_team(uid: str, team: Team) -> bool:
        return uid in team.member_uids or uid == team.leader_uid

    def _resolve(self, principal: Principal, org_id: str, conv_id: str) -> ConversationView:
        """Conversation the caller may access; 404 when it does not exist or is not theirs."""
        kind, _, ref = conv_id.partition("-")
        teams = {t.id: t for t in self.workforce.teams(org_id)}
        see_all = principal.role in SEE_ALL
        team = wo = None
        if kind == "team" and ref in teams:
            team = teams[ref]
            allowed = see_all or self._in_team(principal.uid, team)
        elif kind == "wo" and (wo := self.work_orders.get(org_id, ref)):
            team = teams.get(wo.team_id or "")
            allowed = (
                see_all
                or principal.uid in wo.assignee_ids
                or bool(team and self._in_team(principal.uid, team))
            )
        else:
            allowed = False
        if not allowed:
            raise MessagingError("not_found", "Conversation not found")
        conv = self.repo.get(org_id, conv_id) or Conversation(
            conv_id, "team" if team and not wo else "work_order", ref
        )
        read = self.repo.reads_of(org_id, principal.uid, [conv_id]).get(conv_id)
        return self._view(conv, read, team=team, work_order=wo)

    @staticmethod
    def _view(
        conv: Conversation, read: Read | None, team: Team | None = None, work_order: WorkOrder | None = None
    ):
        if work_order:
            title = f"{work_order.number} · {work_order.title}"
            people = set(work_order.assignee_ids) | (set(team.member_uids) if team else set())
        else:
            title = team.name if team else conv.ref_id
            people = (
                set(team.member_uids) | ({team.leader_uid} if team and team.leader_uid else set())
                if team
                else set()
            )
        unread = max(0, conv.user_seq - (read.user_seq if read else 0))
        return ConversationView(conv, title, sorted(people), unread, team=team, work_order=work_order)
