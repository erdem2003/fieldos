"""Firestore reads for reports (single-field range queries; no composite index needed)."""

from __future__ import annotations

from datetime import datetime

from app.modules.workorders.domain import WorkOrder


class FirestoreReportRepository:
    def __init__(self, client) -> None:
        self.db = client

    def _org(self, org_id: str):
        return self.db.collection("organizations").document(org_id)

    def _between(
        self, org_id: str, field: str, start: datetime, end: datetime, limit: int
    ) -> list[WorkOrder]:
        from google.cloud.firestore_v1.base_query import FieldFilter

        from app.modules.workorders.repository import _from_doc

        query = (
            self._org(org_id)
            .collection("workOrders")
            .where(filter=FieldFilter(field, ">=", start))
            .where(filter=FieldFilter(field, "<", end))
            .limit(limit)
        )
        return [_from_doc(d.id, d.to_dict()) for d in query.stream()]

    def created_between(self, org_id: str, start: datetime, end: datetime, limit: int) -> list[WorkOrder]:
        return self._between(org_id, "createdAt", start, end, limit)

    def completed_between(self, org_id: str, start: datetime, end: datetime, limit: int) -> list[WorkOrder]:
        return self._between(org_id, "completedAt", start, end, limit)

    def open_work(self, org_id: str, limit: int) -> list[WorkOrder]:
        from app.modules.dashboard.service import FirestoreDashboardRepository

        return FirestoreDashboardRepository(self.db).open_work(org_id, limit)

    def asset_names(self, org_id: str) -> dict[str, str]:
        docs = self._org(org_id).collection("assets").select(["name"]).stream()
        return {d.id: (d.to_dict() or {}).get("name", d.id) for d in docs}
