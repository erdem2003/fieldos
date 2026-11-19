"""Notifications (Figma: Bildirimler): who hears about what, stored for 30 days, pushed via FCM.

Work order changes arrive through `WorkOrderListener`; the SLA check runs periodically.

Firestore layout:
    organizations/{orgId}/notifications/{id}   uid, type, title, body, workOrderId, priority, createdAt,
                                               readAt, expireAt (TTL 30 days)
    organizations/{orgId}/members/{uid}        notificationPrefs {group: bool}, fcmTokens [str]
    organizations/{orgId}/workOrders/{id}      slaWarnedAt, slaOverdueAt (one alert each)
"""

from __future__ import annotations

import logging
import uuid
from collections.abc import Callable, Mapping
from dataclasses import dataclass, field
from datetime import UTC, datetime, timedelta
from typing import Protocol

from app.core.realtime import Broker, NullBroker
from app.core.security import Principal
from app.modules.notifications.events import WorkOrderChange
from app.modules.notifications.texts import LANGUAGES, text
from app.modules.workorders.domain import Priority, WorkOrder, WorkOrderStatus

logger = logging.getLogger(__name__)
S = WorkOrderStatus
RETENTION = timedelta(days=30)
SLA_WARNING = timedelta(minutes=30)
OPEN = frozenset({S.CREATED, S.ASSIGNED, S.ACCEPTED, S.ON_THE_WAY, S.IN_PROGRESS, S.BLOCKED})


class Group:
    """Preference groups (one toggle each in “Bildirim tercihleri”)."""

    ASSIGNED = "assigned"
    SLA = "sla"
    BLOCKED_REVIEW = "blocked_review"
    CRITICAL_UNASSIGNED = "critical_unassigned"
    RETURNED = "returned"
    MESSAGES = "messages"  # chat messages: phone push only, never listed in the notification center
    UPKEEP = "upkeep"  # vehicle inspection / insurance / service dates
    ALL = (ASSIGNED, SLA, BLOCKED_REVIEW, CRITICAL_UNASSIGNED, RETURNED, MESSAGES, UPKEEP)


# type → preference group
TYPES = {
    "assigned": Group.ASSIGNED,
    "sla_warning": Group.SLA,
    "sla_overdue": Group.SLA,
    "blocked": Group.BLOCKED_REVIEW,
    "pending_review": Group.BLOCKED_REVIEW,
    "critical_unassigned": Group.CRITICAL_UNASSIGNED,
    "returned": Group.RETURNED,
    "cancelled": Group.RETURNED,
    "approved": Group.RETURNED,
    "request_update": Group.ASSIGNED,
    "vehicle_due": Group.UPKEEP,
    "document_due": Group.UPKEEP,
    "stock_low": Group.UPKEEP,
}


@dataclass
class Notification:
    id: str
    organization_id: str
    uid: str
    type: str
    title: str
    body: str
    work_order_id: str | None
    high_priority: bool
    created_at: datetime
    read_at: datetime | None = None


@dataclass
class Recipient:
    uid: str
    role: str
    team_ids: set[str] = field(default_factory=set)
    prefs: dict[str, bool] = field(default_factory=dict)
    tokens: list[str] = field(default_factory=list)
    language: str | None = None  # "tr" / "en" from the phone; None = Turkish


Text = Callable[[str | None], str]  # recipient language -> text


class NotificationRepository(Protocol):
    def recipients(self, org_id: str) -> dict[str, Recipient]: ...
    def save(self, items: list[Notification], expire_at: datetime) -> None: ...
    def list(self, org_id: str, uid: str, limit: int) -> list[Notification]: ...
    def unread(self, org_id: str, uid: str) -> int: ...
    def mark_read(self, org_id: str, uid: str, ids: list[str] | None, at: datetime) -> None: ...
    def set_prefs(self, org_id: str, uid: str, prefs: dict[str, bool]) -> None: ...
    def add_token(self, org_id: str, uid: str, token: str, language: str | None = None) -> None: ...
    def remove_tokens(self, org_id: str, uid: str, tokens: list[str]) -> None: ...
    def sla_candidates(
        self, before: datetime
    ) -> list[tuple[WorkOrder, datetime | None, datetime | None]]: ...
    def mark_sla(self, org_id: str, wo_id: str, field_name: str, at: datetime) -> None: ...


class PushSender(Protocol):
    def send(self, tokens: list[str], title: str, body: str, data: dict[str, str], high: bool) -> list[str]:
        """Sends to the tokens; returns tokens that are no longer valid."""
        ...


class NoPush:
    def send(self, tokens, title, body, data, high) -> list[str]:
        return []


class FcmPush:
    def __init__(self) -> None:
        # Monotonic times of failed sends, for the platform health page.
        self.failures: list[float] = []

    def recent_failures(self, window_seconds: float = 3600) -> int:
        import time

        cutoff = time.monotonic() - window_seconds
        self.failures = [t for t in self.failures if t >= cutoff]
        return len(self.failures)

    def send(self, tokens: list[str], title: str, body: str, data: dict[str, str], high: bool) -> list[str]:
        if not tokens:
            return []
        from firebase_admin import messaging

        message = messaging.MulticastMessage(
            tokens=tokens,
            notification=messaging.Notification(title=title, body=body),
            data=data,
            android=messaging.AndroidConfig(
                priority="high" if high else "normal",
                notification=messaging.AndroidNotification(channel_id="work_critical" if high else "work"),
            ),
        )
        try:
            result = messaging.send_each_for_multicast(message)
        except Exception:  # noqa: BLE001 - push is best effort; the notification is stored anyway
            import time

            logger.warning("FCM send failed")
            self.failures.append(time.monotonic())
            return []
        dead = []
        failed = 0
        for token, r in zip(tokens, result.responses, strict=False):
            if r.success:
                continue
            failed += 1
            if r.exception is not None and r.exception.code in (
                "NOT_FOUND",
                "UNREGISTERED",
                "INVALID_ARGUMENT",
            ):
                dead.append(token)
        if failed:
            import time

            self.failures.extend([time.monotonic()] * failed)
            # Network and quota errors come back per token rather than as an exception.
            logger.warning(
                "FCM send failed for %d of %d devices (%d no longer registered)",
                failed,
                len(tokens),
                len(dead),
            )
        return dead


def _preset_grants(org_id: str, role_id: str) -> Mapping[str, str | None]:
    from app.core.permissions import PRESETS

    p = PRESETS.get(role_id)
    return p.grants if p else {}


class NotificationService:
    def __init__(
        self,
        repo: NotificationRepository,
        push: PushSender | None = None,
        broker: Broker | None = None,
        now: Callable[[], datetime] = lambda: datetime.now(UTC),
    ) -> None:
        self.repo = repo
        self.push = push or NoPush()
        self.broker = broker or NullBroker()
        self.now = now
        # (org id, role id) -> permissions of that company role; set by the app (roles module).
        self.grants_of: Callable[[str, str], Mapping[str, str | None]] = _preset_grants

    # ---- API ----------------------------------------------------------------------------------

    def list(self, principal: Principal, limit: int = 50) -> tuple[list[Notification], int]:
        org_id = principal.require_organization()
        return self.repo.list(org_id, principal.uid, limit), self.repo.unread(org_id, principal.uid)

    def mark_read(self, principal: Principal, ids: list[str] | None) -> None:
        org_id = principal.require_organization()
        self.repo.mark_read(org_id, principal.uid, ids, self.now())
        self.broker.publish(org_id, {"type": "notifications", "uid": principal.uid})

    def prefs(self, principal: Principal) -> dict[str, bool]:
        org_id = principal.require_organization()
        me = self.repo.recipients(org_id).get(principal.uid)
        return {g: (me.prefs.get(g, True) if me else True) for g in Group.ALL}

    def set_prefs(self, principal: Principal, prefs: dict[str, bool]) -> dict[str, bool]:
        org_id = principal.require_organization()
        self.repo.set_prefs(org_id, principal.uid, {g: bool(prefs[g]) for g in Group.ALL if g in prefs})
        return self.prefs(principal)

    def register_device(self, principal: Principal, token: str, language: str | None = None) -> None:
        lang = language if language in LANGUAGES else None
        self.repo.add_token(principal.require_organization(), principal.uid, token, lang)

    def unregister_device(self, principal: Principal, token: str) -> None:
        self.repo.remove_tokens(principal.require_organization(), principal.uid, [token])

    def push_message(self, org_id: str, uids: list[str], title: str, body: str, conv_id: str) -> None:
        """Chat message push (Group.MESSAGES); the notification center does not list messages."""
        people = self.repo.recipients(org_id)
        for uid in uids:
            person = people.get(uid)
            if person and person.tokens and person.prefs.get(Group.MESSAGES, True):
                dead = self.push.send(
                    person.tokens, title, body, {"type": "message", "conversationId": conv_id}, False
                )
                if dead:
                    self.repo.remove_tokens(org_id, uid, dead)

    # ---- events -------------------------------------------------------------------------------

    def on_work_order(self, change: WorkOrderChange) -> None:
        """WorkOrderListener: turns a change into notifications (never raises into the request)."""
        try:
            self._on_work_order(change)
        except Exception:  # noqa: BLE001
            logger.exception("Notification fan-out failed")

    def _on_work_order(self, c: WorkOrderChange) -> None:
        wo = c.work_order
        org_id = wo.organization_id
        self.broker.publish(org_id, {"type": "work_order", "id": wo.id})
        people = self.repo.recipients(org_id)
        critical = wo.priority == Priority.CRITICAL
        label = f"{wo.number} · {wo.title}"
        out: list[tuple[list[str], str, Text, Text]] = []  # (uids, type, title, body)

        def fixed(s: str) -> Text:
            return lambda lang: s

        def titled(key: str) -> Text:
            return lambda lang: text(key, lang, n=wo.number)

        new_assignees = [u for u in wo.assignee_ids if u not in c.previous_assignees]
        if c.kind in ("created", "assigned") and new_assignees:
            key = "assigned_critical" if critical else "assigned"
            out.append(
                (new_assignees, "assigned", titled(key), lambda lang: f"{label} · SLA {self._sla(wo, lang)}")
            )
        if c.kind == "created" and critical and not wo.team_id and not wo.assignee_ids:
            out.append(
                (
                    self._supervisors(people, wo),
                    "critical_unassigned",
                    titled("critical_unassigned"),
                    lambda lang: f"{label}. SLA {self._sla(wo, lang)}.",
                )
            )
        if c.kind == "status":
            reason_or_title = fixed(c.reason or wo.title)
            if wo.status == S.BLOCKED:
                out.append((self._supervisors(people, wo), "blocked", titled("blocked"), reason_or_title))
            elif wo.status == S.PENDING_REVIEW:
                body = fixed(f"{wo.title} · {c.reason}" if c.reason else wo.title)
                out.append((self._supervisors(people, wo), "pending_review", titled("pending_review"), body))
            elif wo.status == S.IN_PROGRESS and c.before == S.PENDING_REVIEW:
                out.append((wo.assignee_ids, "returned", titled("returned"), reason_or_title))
            elif wo.status == S.CANCELLED:
                out.append((wo.assignee_ids, "cancelled", titled("cancelled"), reason_or_title))
            elif wo.status == S.COMPLETED:
                out.append((wo.assignee_ids, "approved", titled("approved"), fixed(wo.title)))

        if wo.source == "customer" and wo.created_by in people:
            key = {
                "assigned": "request_assigned",
                S.ON_THE_WAY: "request_on_the_way",
                S.COMPLETED: "request_completed",
                S.CANCELLED: "request_cancelled",
            }.get("assigned" if c.kind == "assigned" else wo.status if c.kind == "status" else None)
            if key:
                out.append(
                    ([wo.created_by], "request_update", titled(key), fixed(f"{wo.number} · {wo.title}"))
                )

        for uids, kind, title, body in out:
            self._deliver(
                org_id,
                people,
                [u for u in dict.fromkeys(uids) if u != c.actor_uid],
                kind,
                title,
                body,
                wo.id,
                critical,
            )

    def check_sla(self) -> int:
        """Periodic: one warning 30 min before the SLA and one when it is missed. Returns alerts sent."""
        now = self.now()
        sent = 0
        for wo, warned_at, overdue_at in self.repo.sla_candidates(now + SLA_WARNING):
            if wo.status not in OPEN:
                continue
            people = None
            if wo.sla_due_at <= now and overdue_at is None:
                kind, field_name = "sla_overdue", "slaOverdueAt"
            elif wo.sla_due_at > now and warned_at is None:
                kind, field_name = "sla_warning", "slaWarnedAt"
            else:
                continue
            people = self.repo.recipients(wo.organization_id)
            uids = list(dict.fromkeys(self._supervisors(people, wo) + wo.assignee_ids))
            self.repo.mark_sla(wo.organization_id, wo.id, field_name, now)
            label = f"{wo.number} · {wo.title}"
            self._deliver(
                wo.organization_id,
                people,
                uids,
                kind,
                lambda lang, kind=kind, n=wo.number: text(kind, lang, n=n),
                lambda lang, label=label: label,
                wo.id,
                True,
            )
            sent += 1
        return sent

    def notify_vehicle_date(
        self, org_id: str, team_id: str | None, plate: str, kind: str, stage: str, due
    ) -> None:
        """Vehicle date alert (Figma: Mobile · Bugün · Ekip aracı): admins, operations managers and the
        leader of the vehicle's team."""
        people = self.repo.recipients(org_id)
        uids = [p.uid for p in people.values() if self._supervises(org_id, p, team_id, "vehicles.manage")]
        key = "vehicle_overdue" if stage == "overdue" else "vehicle_due"
        days = (due - self.now().date()).days

        def title(lang, key=key):
            return text(key, lang, p=plate, what=text(f"vehicle_{kind}", lang), days=days)

        self._deliver(
            org_id,
            people,
            uids,
            "vehicle_due",
            title,
            lambda lang: text("vehicle_body", lang, d=due.strftime("%d.%m.%Y")),
            None,
            stage == "overdue",
        )

    def notify_stock_low(self, org_id: str, uids: list[str], item: str, warehouse: str, qty, minimum) -> None:
        """Figma: Depo · Kritik stok: the warehouse manager and everyone with stock.manage."""
        people = self.repo.recipients(org_id)

        def num(x) -> str:
            return f"{x:g}"

        self._deliver(
            org_id,
            people,
            uids,
            "stock_low",
            lambda lang: text("stock_low", lang, i=item),
            lambda lang: text("stock_low_body", lang, w=warehouse, q=num(qty), m=num(minimum)),
            None,
            qty <= 0,
        )

    def notify_document_date(self, org_id: str, uid: str, person: str, title_: str, stage: str, due) -> None:
        """Employee document expiry (Figma: Çalışan kartı · Belgeler): the person and everyone who may
        see identity documents (employees.sensitive)."""
        people = self.repo.recipients(org_id)
        uids = [
            p.uid
            for p in people.values()
            if p.uid == uid or "employees.sensitive" in self.grants_of(org_id, p.role)
        ]
        key = "document_expired" if stage == "overdue" else "document_due"
        days = (due - self.now().date()).days

        def title(lang, key=key):
            return text(key, lang, p=person, what=title_, days=days)

        self._deliver(
            org_id,
            people,
            uids,
            "document_due",
            title,
            lambda lang: text("vehicle_body", lang, d=due.strftime("%d.%m.%Y")),
            None,
            stage == "overdue",
        )

    # ---- helpers ------------------------------------------------------------------------------

    def _supervisors(self, people: dict[str, Recipient], wo: WorkOrder) -> list[str]:
        """Everyone who approves work company-wide, and the team-scoped approvers of the work order's team."""
        return [
            p.uid
            for p in people.values()
            if self._supervises(wo.organization_id, p, wo.team_id, "workorders.approve")
        ]

    def _supervises(self, org_id: str, p: Recipient, team_id: str | None, permission: str) -> bool:
        """[p] holds [permission] and sees the whole company, or sees its own teams and is in [team_id]."""
        grants = self.grants_of(org_id, p.role)
        if permission not in grants:
            return False
        scope = grants.get("workorders.view")
        if "workorders.view" not in grants:
            return False
        if (scope or "all") == "all":
            return True
        return scope == "team" and bool(team_id) and team_id in p.team_ids

    def _sla(self, wo: WorkOrder, lang: str | None) -> str:
        left = wo.sla_due_at - self.now()
        if left.total_seconds() <= 0:
            return text("sla_missed", lang)
        hours, minutes = int(left.total_seconds() // 3600), int(left.total_seconds() % 3600 // 60)
        return text("sla_hours", lang, h=hours, m=minutes) if hours else text("sla_minutes", lang, m=minutes)

    def _deliver(self, org_id, people, uids, kind, title: Text, body: Text, wo_id, high) -> None:
        """Stores one notification per recipient, written in that recipient's language, and pushes it."""
        if not uids:
            return
        now = self.now()
        items = []
        for uid in uids:
            if uid in people:
                lang = people[uid].language
                items.append(
                    Notification(
                        uuid.uuid4().hex, org_id, uid, kind, title(lang), body(lang), wo_id, high, now
                    )
                )
        if not items:
            return
        self.repo.save(items, now + RETENTION)
        group = TYPES[kind]
        for n in items:
            self.broker.publish(org_id, {"type": "notifications", "uid": n.uid})
            person = people[n.uid]
            if person.tokens and person.prefs.get(group, True):
                dead = self.push.send(
                    person.tokens,
                    n.title,
                    n.body,
                    {"type": kind, "workOrderId": wo_id or "", "notificationId": n.id},
                    high,
                )
                if dead:
                    self.repo.remove_tokens(org_id, n.uid, dead)
