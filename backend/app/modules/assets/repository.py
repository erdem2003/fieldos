"""Firestore storage for assets (layout in service.py)."""

from __future__ import annotations

from datetime import date

from app.modules.assets.service import Asset
from app.modules.workorders.domain import WorkOrder

_DATES = ("installed_at", "warranty_until", "next_maintenance_at", "last_maintenance_at")
_FIELDS = {
    "code": "code",
    "name": "name",
    "category": "category",
    "status": "status",
    "serial": "serial",
    "model": "model",
    "address": "address",
    "region": "region",
    "installed_at": "installedAt",
    "warranty_until": "warrantyUntil",
    "maintenance_interval_months": "maintenanceIntervalMonths",
    "next_maintenance_at": "nextMaintenanceAt",
    "last_maintenance_at": "lastMaintenanceAt",
    "last_maintenance_work_order_id": "lastMaintenanceWorkOrderId",
    "pending_maintenance_work_order_id": "pendingMaintenanceWorkOrderId",
    "created_at": "createdAt",
    "updated_at": "updatedAt",
}


def _to_doc(a: Asset) -> dict:
    out = {}
    for attr, key in _FIELDS.items():
        v = getattr(a, attr)
        out[key] = v.isoformat() if attr in _DATES and v is not None else v  # dates as ISO strings
    return out


def _from_doc(org_id: str, doc_id: str, d: dict) -> Asset:
    kw = {attr: d.get(key) for attr, key in _FIELDS.items()}
    for attr in _DATES:
        kw[attr] = date.fromisoformat(kw[attr]) if kw[attr] else None
    kw["address"] = kw["address"] or ""
    kw["status"] = kw["status"] or "active"
    return Asset(id=doc_id, organization_id=org_id, **kw)


class FirestoreAssetRepository:
    def __init__(self, client) -> None:
        self.db = client

    def _org(self, org_id: str):
        return self.db.collection("organizations").document(org_id)

    def list(self, org_id: str) -> list[Asset]:
        return [_from_doc(org_id, d.id, d.to_dict()) for d in self._org(org_id).collection("assets").stream()]

    def get(self, org_id: str, asset_id: str) -> Asset | None:
        snap = self._org(org_id).collection("assets").document(asset_id).get()
        return _from_doc(org_id, snap.id, snap.to_dict()) if snap.exists else None

    def by_code(self, org_id: str, code: str) -> Asset | None:
        from google.cloud.firestore_v1.base_query import FieldFilter

        docs = (
            self._org(org_id)
            .collection("assets")
            .where(filter=FieldFilter("code", "==", code))
            .limit(1)
            .stream()
        )
        for d in docs:
            return _from_doc(org_id, d.id, d.to_dict())
        return None

    def save(self, asset: Asset) -> None:
        self._org(asset.organization_id).collection("assets").document(asset.id).set(_to_doc(asset))

    def work_orders(self, org_id: str, asset_id: str, limit: int) -> list[WorkOrder]:
        from google.cloud.firestore_v1.base_query import FieldFilter

        from app.modules.workorders.repository import _from_doc as wo_from_doc

        query = (
            self._org(org_id).collection("workOrders").where(filter=FieldFilter("assetId", "==", asset_id))
        )
        return [wo_from_doc(d.id, d.to_dict()) for d in query.limit(limit).stream()]

    def open_work(self, org_id: str) -> list[WorkOrder]:
        from app.modules.dashboard.service import MAX_OPEN, FirestoreDashboardRepository

        return FirestoreDashboardRepository(self.db).open_work(org_id, MAX_OPEN)

    def categories(self, org_id: str) -> list[str]:
        snap = self._org(org_id).get()
        return list((snap.to_dict() or {}).get("assetCategories") or []) if snap.exists else []

    def set_categories(self, org_id: str, categories: list[str]) -> None:
        self._org(org_id).update({"assetCategories": categories})
