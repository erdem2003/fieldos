from __future__ import annotations

from datetime import datetime, timedelta

from app.modules.notifications.service import Notification, Recipient
from app.modules.workorders.domain import WorkOrder

# The SLA check only looks this far back for missed deadlines (older ones were alerted already or
# predate the feature).
SLA_LOOKBACK = timedelta(days=2)


class FirestoreNotificationRepository:
    def __init__(self, client) -> None:
        self.db = client

    def _org(self, org_id: str):
        return self.db.collection("organizations").document(org_id)

    def recipients(self, org_id: str) -> dict[str, Recipient]:
        teams: dict[str, set[str]] = {}
        for t in self._org(org_id).collection("teams").select(["memberUids", "leaderUid"]).stream():
            d = t.to_dict()
            for uid in list(d.get("memberUids") or []) + ([d["leaderUid"]] if d.get("leaderUid") else []):
                teams.setdefault(uid, set()).add(t.id)
        out = {}
        for m in (
            self._org(org_id)
            .collection("members")
            .select(["role", "notificationPrefs", "fcmTokens", "language"])
            .stream()
        ):
            d = m.to_dict()
            out[m.id] = Recipient(
                uid=m.id,
                role=d.get("role", ""),
                team_ids=teams.get(m.id, set()),
                prefs=dict(d.get("notificationPrefs") or {}),
                tokens=list(d.get("fcmTokens") or []),
                language=d.get("language"),
            )
        return out

    def save(self, items: list[Notification], expire_at: datetime) -> None:
        batch = self.db.batch()
        for n in items:
            batch.set(
                self._org(n.organization_id).collection("notifications").document(n.id),
                {
                    "uid": n.uid,
                    "organizationId": n.organization_id,
                    "type": n.type,
                    "title": n.title,
                    "body": n.body,
                    "workOrderId": n.work_order_id,
                    "highPriority": n.high_priority,
                    "createdAt": n.created_at,
                    "readAt": None,
                    "expireAt": expire_at,
                },
            )
        batch.commit()

    def _mine(self, org_id: str, uid: str):
        from google.cloud.firestore_v1.base_query import FieldFilter

        return self._org(org_id).collection("notifications").where(filter=FieldFilter("uid", "==", uid))

    def list(self, org_id: str, uid: str, limit: int) -> list[Notification]:
        from google.cloud import firestore

        query = (
            self._mine(org_id, uid).order_by("createdAt", direction=firestore.Query.DESCENDING).limit(limit)
        )
        out = []
        for d in query.stream():
            n = d.to_dict()
            out.append(
                Notification(
                    d.id,
                    org_id,
                    uid,
                    n["type"],
                    n["title"],
                    n["body"],
                    n.get("workOrderId"),
                    n.get("highPriority", False),
                    n["createdAt"],
                    n.get("readAt"),
                )
            )
        return out

    def unread(self, org_id: str, uid: str) -> int:
        from google.cloud.firestore_v1.base_query import FieldFilter

        query = self._mine(org_id, uid).where(filter=FieldFilter("readAt", "==", None))
        return int(query.count().get()[0][0].value)

    def mark_read(self, org_id: str, uid: str, ids: list[str] | None, at: datetime) -> None:
        from google.cloud.firestore_v1.base_query import FieldFilter

        col = self._org(org_id).collection("notifications")
        if ids is None:
            refs = [
                d.reference
                for d in self._mine(org_id, uid).where(filter=FieldFilter("readAt", "==", None)).stream()
            ]
        else:
            refs = [col.document(i) for i in ids]
        batch = self.db.batch()
        count = 0
        for ref in refs:
            snap = ref.get() if ids is not None else None
            if snap is not None and (not snap.exists or snap.to_dict().get("uid") != uid):
                continue  # never touch someone else's notification
            batch.update(ref, {"readAt": at})
            count += 1
            if count % 400 == 0:
                batch.commit()
                batch = self.db.batch()
        batch.commit()

    def set_prefs(self, org_id: str, uid: str, prefs: dict[str, bool]) -> None:
        self._org(org_id).collection("members").document(uid).set({"notificationPrefs": prefs}, merge=True)

    def add_token(self, org_id: str, uid: str, token: str, language: str | None = None) -> None:
        from google.cloud import firestore

        values: dict = {"fcmTokens": firestore.ArrayUnion([token])}
        if language:
            values["language"] = language
        self._org(org_id).collection("members").document(uid).update(values)

    def remove_tokens(self, org_id: str, uid: str, tokens: list[str]) -> None:
        from google.cloud import firestore

        self._org(org_id).collection("members").document(uid).update(
            {"fcmTokens": firestore.ArrayRemove(tokens)}
        )

    def sla_candidates(self, before: datetime) -> list[tuple[WorkOrder, datetime | None, datetime | None]]:
        from google.cloud.firestore_v1.base_query import FieldFilter

        from app.modules.workorders.repository import _from_doc

        query = (
            self.db.collection_group("workOrders")
            .where(filter=FieldFilter("slaDueAt", "<=", before))
            .where(filter=FieldFilter("slaDueAt", ">=", before - SLA_LOOKBACK))
        )
        out = []
        for d in query.stream():
            data = d.to_dict()
            out.append((_from_doc(d.id, data), data.get("slaWarnedAt"), data.get("slaOverdueAt")))
        return out

    def mark_sla(self, org_id: str, wo_id: str, field_name: str, at: datetime) -> None:
        self._org(org_id).collection("workOrders").document(wo_id).update({field_name: at})
