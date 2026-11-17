"""Change log for roles, role assignments, accounts and invites (Figma: Ayarlar · Değişiklik kaydı).

Entries are append-only: nothing in the product edits or deletes them. They live next to the older
organization audit entries in organizations/{orgId}/auditLogs.
"""

from __future__ import annotations

import csv
import io
import threading
from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import UTC, datetime, timedelta
from typing import Protocol

from app.core.security import Principal

KINDS = ("role", "assignment", "account", "invite", "profile")
# Older entries only have an action; this gives them a kind for filtering.
_KIND_OF_ACTION = {
    "invite.created": "invite",
    "invite.accepted": "invite",
    "invite.cancelled": "invite",
    "organization.created": "account",
}
MAX_PAGE = 100


class AuditError(Exception):
    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code


@dataclass
class AuditRecord:
    id: str
    organization_id: str
    at: datetime
    action: str  # role.created | role.updated | role.deleted | user.role | user.frozen | ...
    kind: str
    actor_uid: str
    actor_name: str
    target: str = ""  # role or person name at the time of the change
    details: dict = field(default_factory=dict)


class AuditRepository(Protocol):
    def add(self, record: AuditRecord) -> None: ...

    def list(
        self, org_id: str, *, since: datetime | None, before: datetime | None, limit: int
    ) -> list[AuditRecord]: ...


class InMemoryAuditRepository:
    def __init__(self) -> None:
        self.items: dict[str, list[AuditRecord]] = {}
        self._lock = threading.Lock()

    def add(self, record: AuditRecord) -> None:
        with self._lock:
            self.items.setdefault(record.organization_id, []).append(record)

    def list(self, org_id, *, since, before, limit):
        rows = sorted(self.items.get(org_id, []), key=lambda r: r.at, reverse=True)
        rows = [r for r in rows if (since is None or r.at >= since) and (before is None or r.at < before)]
        return rows[:limit]


class FirestoreAuditRepository:
    def __init__(self, db) -> None:
        self.db = db

    def _col(self, org_id: str):
        return self.db.collection("organizations").document(org_id).collection("auditLogs")

    def add(self, record: AuditRecord) -> None:
        self._col(record.organization_id).document(record.id).set(
            {
                "organizationId": record.organization_id,
                "at": record.at,
                "action": record.action,
                "kind": record.kind,
                "actorUid": record.actor_uid,
                "actorName": record.actor_name,
                "target": record.target,
                "data": record.details,
            }
        )

    def list(self, org_id, *, since, before, limit):
        from google.cloud.firestore_v1.base_query import FieldFilter

        q = self._col(org_id)
        if since is not None:
            q = q.where(filter=FieldFilter("at", ">=", since))
        if before is not None:
            q = q.where(filter=FieldFilter("at", "<", before))
        out = []
        for d in q.order_by("at", direction="DESCENDING").limit(limit).stream():
            v = d.to_dict()
            action = v.get("action", "")
            out.append(
                AuditRecord(
                    id=d.id,
                    organization_id=org_id,
                    at=v["at"],
                    action=action,
                    kind=v.get("kind") or _KIND_OF_ACTION.get(action, "account"),
                    actor_uid=v.get("actorUid", ""),
                    actor_name=v.get("actorName", ""),
                    target=v.get("target", ""),
                    details=v.get("data") or {},
                )
            )
        return out


class AuditService:
    def __init__(
        self,
        repo: AuditRepository,
        names: Callable[[str], dict[str, str]],
        now: Callable[[], datetime] = lambda: datetime.now(UTC),
    ) -> None:
        self.repo = repo
        self.names = names  # org id -> {uid: display name}
        self.now = now

    def record(
        self,
        principal: Principal,
        action: str,
        kind: str,
        *,
        target: str = "",
        details: dict | None = None,
    ) -> AuditRecord:
        import uuid

        org_id = principal.require_organization()
        actor = self.names(org_id).get(principal.uid) or principal.email or principal.uid
        record = AuditRecord(
            uuid.uuid4().hex, org_id, self.now(), action, kind, principal.uid, actor, target, details or {}
        )
        self.repo.add(record)
        return record

    def list(
        self,
        principal: Principal,
        *,
        kind: str | None = None,
        actor_uid: str | None = None,
        days: int = 30,
        before: datetime | None = None,
        limit: int = 50,
    ) -> list[AuditRecord]:
        org_id = principal.require_organization()
        if not principal.can("audit.view"):
            raise AuditError("forbidden", "Role cannot view the change log")
        if kind is not None and kind not in KINDS:
            raise AuditError("invalid", "Unknown kind")
        limit = max(1, min(limit, MAX_PAGE))
        since = self.now() - timedelta(days=max(1, min(days, 366)))
        rows: list[AuditRecord] = []
        cursor = before
        # Filters run in memory (the log is small per company); read a few pages to fill one.
        for _ in range(5):
            page = self.repo.list(org_id, since=since, before=cursor, limit=MAX_PAGE)
            rows += [
                r
                for r in page
                if (kind is None or r.kind == kind) and (actor_uid is None or r.actor_uid == actor_uid)
            ]
            if len(rows) >= limit or len(page) < MAX_PAGE:
                break
            cursor = page[-1].at
        # The organizations module still writes its own short entry (no actor name) next to the full
        # one for some actions (invite.created): show only the full one.
        full = [r for r in rows if r.actor_name]
        rows = [
            r
            for r in rows
            if r.actor_name
            or not any(
                (r.action, r.actor_uid) == (o.action, o.actor_uid) and abs((o.at - r.at).total_seconds()) < 30
                for o in full
            )
        ]
        rows = rows[:limit]
        if any(not r.actor_name for r in rows):
            # Entries written before the change log kept no name: use the person's current name.
            names = self.names(org_id)
            for r in rows:
                if not r.actor_name:
                    r.actor_name = names.get(r.actor_uid, "")
        return rows

    def csv(self, principal: Principal, **filters) -> bytes:
        rows = self.list(principal, limit=MAX_PAGE, **filters)
        buf = io.StringIO()
        w = csv.writer(buf)
        w.writerow(["at", "kind", "action", "actor", "target", "details"])
        for r in rows:
            detail = "; ".join(f"{k}={v}" for k, v in r.details.items())
            w.writerow([r.at.isoformat(), r.kind, r.action, r.actor_name, r.target, detail])
        return ("﻿" + buf.getvalue()).encode("utf-8")
