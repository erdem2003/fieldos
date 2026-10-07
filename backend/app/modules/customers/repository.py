"""Firestore storage for customer requests (layout in service.py)."""

from __future__ import annotations

from datetime import UTC, datetime

from app.modules.customers.service import SOURCE, RequestExtras
from app.modules.workorders.domain import WorkOrder


class FirestoreCustomerRepository:
    def __init__(self, client) -> None:
        self.db = client

    def _org(self, org_id: str):
        return self.db.collection("organizations").document(org_id)

    def extras(self, org_id: str, wo_id: str) -> RequestExtras | None:
        snap = self._org(org_id).collection("customerRequests").document(wo_id).get()
        if not snap.exists:
            return None
        d = snap.to_dict()
        return RequestExtras(
            work_order_id=wo_id,
            customer_uid=d.get("customerUid", ""),
            urgent=bool(d.get("urgent")),
            photo_ids=list(d.get("photoIds") or []),
            rating=d.get("rating"),
            comment=d.get("comment"),
            rated_at=d.get("ratedAt"),
        )

    def save_extras(self, org_id: str, e: RequestExtras) -> None:
        self._org(org_id).collection("customerRequests").document(e.work_order_id).set(
            {
                "customerUid": e.customer_uid,
                "urgent": e.urgent,
                "photoIds": e.photo_ids,
                "rating": e.rating,
                "comment": e.comment,
                "ratedAt": e.rated_at,
            }
        )

    def requests_of(self, org_id: str, uid: str) -> list[WorkOrder]:
        from google.cloud.firestore_v1.base_query import FieldFilter

        from app.modules.workorders.repository import _from_doc

        query = (
            self._org(org_id)
            .collection("workOrders")
            .where(filter=FieldFilter("createdBy", "==", uid))
            .where(filter=FieldFilter("source", "==", SOURCE))
            .limit(200)
        )
        return [_from_doc(d.id, d.to_dict()) for d in query.stream()]

    def save_photo(self, org_id: str, key: str, data: bytes) -> None:
        self._org(org_id).collection("images").document(key).set(
            {"data": data, "version": 1, "updatedAt": datetime.now(UTC)}
        )

    def photo(self, org_id: str, key: str) -> bytes | None:
        snap = self._org(org_id).collection("images").document(key).get()
        return bytes(snap.get("data")) if snap.exists else None
