"""Work order persistence.

Firestore layout:
    organizations/{orgId}/workOrders/{woId}                 the work order (fields below, camelCase)
    organizations/{orgId}/workOrders/{woId}/events/{auto}   history / audit entries
    organizations/{orgId}/counters/workOrders               {next: int} for WO-0001 numbering
"""

from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime
from typing import Protocol

from app.modules.workorders.domain import (
    Location,
    Priority,
    WorkOrder,
    WorkOrderEvent,
    WorkOrderStatus,
)
from app.modules.workorders.search import MAX_RESULTS_SCANNED, matches, query_words, search_tokens


@dataclass
class WorkOrderQuery:
    statuses: list[WorkOrderStatus] | None = None
    priority: Priority | None = None
    team_id: str | None = None
    assignee_id: str | None = None
    limit: int = 50
    cursor: str | None = None  # id of the last item of the previous page
    # Free text (number, title, address...). Search results come in one page, without a cursor.
    text: str | None = None


def filter_search(found: list[WorkOrder], q: WorkOrderQuery, typed: list[str]) -> list[WorkOrder]:
    rows = [
        w
        for w in found
        if (not q.statuses or w.status in q.statuses)
        and (not q.priority or w.priority == q.priority)
        and (not q.team_id or w.team_id == q.team_id)
        and (not q.assignee_id or q.assignee_id in w.assignee_ids)
        and matches(w, typed)
    ]
    return sorted(rows, key=lambda w: w.sla_due_at)[: q.limit]


class ConcurrentModificationError(Exception):
    """The work order changed since the caller read it (status or version mismatch)."""


class WorkOrderRepository(Protocol):
    def next_number(self, org_id: str) -> str: ...
    def create(self, wo: WorkOrder, event: WorkOrderEvent) -> None: ...
    def get(self, org_id: str, wo_id: str) -> WorkOrder | None: ...
    def list(self, org_id: str, query: WorkOrderQuery) -> tuple[list[WorkOrder], str | None]: ...
    def update(self, wo: WorkOrder, expected_version: int, event: WorkOrderEvent) -> None: ...
    def events(self, org_id: str, wo_id: str) -> list[WorkOrderEvent]: ...
    def member_ids(self, org_id: str, uids: list[str]) -> set[str]: ...
    def count(
        self,
        org_id: str,
        statuses: list[WorkOrderStatus],
        due_before: datetime | None = None,
        assignee_id: str | None = None,
    ) -> int: ...


def _to_doc(wo: WorkOrder) -> dict:
    return {
        "organizationId": wo.organization_id,
        "number": wo.number,
        "title": wo.title,
        "description": wo.description,
        "category": wo.category,
        "priority": wo.priority.value,
        "status": wo.status.value,
        "location": {
            "address": wo.location.address,
            "region": wo.location.region,
            "lat": wo.location.lat,
            "lng": wo.location.lng,
        },
        "slaDueAt": wo.sla_due_at,
        "createdAt": wo.created_at,
        "createdBy": wo.created_by,
        "updatedAt": wo.updated_at,
        "source": wo.source,
        "assetId": wo.asset_id,
        "teamId": wo.team_id,
        "assigneeIds": wo.assignee_ids,
        "version": wo.version,
        "acceptedAt": wo.accepted_at,
        "completedAt": wo.completed_at,
        "searchTokens": search_tokens(wo),
    }


def _from_doc(wo_id: str, d: dict) -> WorkOrder:
    loc = d.get("location") or {}
    return WorkOrder(
        id=wo_id,
        organization_id=d["organizationId"],
        number=d["number"],
        title=d["title"],
        description=d.get("description", ""),
        category=d.get("category", ""),
        priority=Priority(d["priority"]),
        status=WorkOrderStatus(d["status"]),
        location=Location(loc.get("address", ""), loc.get("region"), loc.get("lat"), loc.get("lng")),
        sla_due_at=d["slaDueAt"],
        created_at=d["createdAt"],
        created_by=d["createdBy"],
        updated_at=d["updatedAt"],
        source=d.get("source", "operations"),
        asset_id=d.get("assetId"),
        team_id=d.get("teamId"),
        assignee_ids=list(d.get("assigneeIds") or []),
        version=d.get("version", 1),
        accepted_at=d.get("acceptedAt"),
        completed_at=d.get("completedAt"),
    )


def _event_doc(e: WorkOrderEvent) -> dict:
    return {
        "workOrderId": e.work_order_id,
        "organizationId": e.organization_id,
        "type": e.type,
        "actorUid": e.actor_uid,
        "at": e.at,
        "fromStatus": e.from_status.value if e.from_status else None,
        "toStatus": e.to_status.value if e.to_status else None,
        "reason": e.reason,
        "data": e.data,
    }


class FirestoreWorkOrderRepository:
    def __init__(self, client) -> None:
        self.db = client

    def _col(self, org_id: str):
        return self.db.collection("organizations").document(org_id).collection("workOrders")

    def next_number(self, org_id: str) -> str:
        from google.cloud import firestore

        ref = (
            self.db.collection("organizations").document(org_id).collection("counters").document("workOrders")
        )

        @firestore.transactional
        def bump(tx) -> int:
            snap = ref.get(transaction=tx)
            n = (snap.to_dict() or {}).get("next", 1) if snap.exists else 1
            tx.set(ref, {"next": n + 1})
            return n

        return f"WO-{bump(self.db.transaction()):04d}"

    def create(self, wo: WorkOrder, event: WorkOrderEvent) -> None:
        ref = self._col(wo.organization_id).document(wo.id)
        batch = self.db.batch()
        batch.create(ref, _to_doc(wo))
        batch.set(ref.collection("events").document(), _event_doc(event))
        batch.commit()

    def get(self, org_id: str, wo_id: str) -> WorkOrder | None:
        snap = self._col(org_id).document(wo_id).get()
        return _from_doc(snap.id, snap.to_dict()) if snap.exists else None

    def list(self, org_id: str, q: WorkOrderQuery) -> tuple[list[WorkOrder], str | None]:
        from google.cloud.firestore_v1.base_query import FieldFilter

        if q.text and (typed := query_words(q.text)):
            return self._search(org_id, q, typed), None
        query = self._col(org_id)
        if q.statuses:
            query = query.where(filter=FieldFilter("status", "in", [s.value for s in q.statuses]))
        if q.priority:
            query = query.where(filter=FieldFilter("priority", "==", q.priority.value))
        if q.team_id:
            query = query.where(filter=FieldFilter("teamId", "==", q.team_id))
        if q.assignee_id:
            query = query.where(filter=FieldFilter("assigneeIds", "array_contains", q.assignee_id))
        query = query.order_by("slaDueAt").limit(q.limit + 1)
        if q.cursor:
            last = self._col(org_id).document(q.cursor).get()
            if last.exists:
                query = query.start_after(last)
        docs = list(query.stream())
        items = [_from_doc(d.id, d.to_dict()) for d in docs[: q.limit]]
        return items, (items[-1].id if len(docs) > q.limit else None)

    def _search(self, org_id: str, q: WorkOrderQuery, typed: list[str]) -> list[WorkOrder]:
        """Narrow by the most selective word (single-field query, no composite index), then apply the
        other words and filters in memory."""
        from google.cloud.firestore_v1.base_query import FieldFilter

        docs = (
            self._col(org_id)
            .where(filter=FieldFilter("searchTokens", "array_contains", typed[0]))
            .limit(MAX_RESULTS_SCANNED)
            .stream()
        )
        found = [_from_doc(d.id, d.to_dict()) for d in docs]
        return filter_search(found, q, typed)

    def update(self, wo: WorkOrder, expected_version: int, event: WorkOrderEvent) -> None:
        from google.cloud import firestore

        ref = self._col(wo.organization_id).document(wo.id)

        @firestore.transactional
        def write(tx) -> None:
            snap = ref.get(transaction=tx)
            if not snap.exists or snap.to_dict().get("version", 1) != expected_version:
                raise ConcurrentModificationError(wo.id)
            tx.set(ref, _to_doc(wo), merge=True)  # keep fields other modules own (SLA alert flags)
            tx.set(ref.collection("events").document(), _event_doc(event))

        write(self.db.transaction())

    def events(self, org_id: str, wo_id: str) -> list[WorkOrderEvent]:
        out = []
        for d in self._col(org_id).document(wo_id).collection("events").order_by("at").stream():
            e = d.to_dict()
            out.append(
                WorkOrderEvent(
                    work_order_id=e["workOrderId"],
                    organization_id=e["organizationId"],
                    type=e["type"],
                    actor_uid=e["actorUid"],
                    at=e["at"],
                    from_status=WorkOrderStatus(e["fromStatus"]) if e.get("fromStatus") else None,
                    to_status=WorkOrderStatus(e["toStatus"]) if e.get("toStatus") else None,
                    reason=e.get("reason"),
                    data=e.get("data") or {},
                )
            )
        return out

    def count(self, org_id, statuses, due_before=None, assignee_id=None) -> int:
        from google.cloud.firestore_v1.base_query import FieldFilter

        query = self._col(org_id).where(filter=FieldFilter("status", "in", [s.value for s in statuses]))
        if due_before is not None:
            query = query.where(filter=FieldFilter("slaDueAt", "<", due_before))
        if assignee_id:
            query = query.where(filter=FieldFilter("assigneeIds", "array_contains", assignee_id))
        return int(query.count().get()[0][0].value)

    def member_ids(self, org_id: str, uids: list[str]) -> set[str]:
        members = self.db.collection("organizations").document(org_id).collection("members")
        return {uid for uid in uids if members.document(uid).get().exists}


__all__ = [
    "ConcurrentModificationError",
    "FirestoreWorkOrderRepository",
    "WorkOrderQuery",
    "WorkOrderRepository",
]
