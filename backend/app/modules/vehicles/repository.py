"""Firestore storage for vehicles (layout in service.py)."""

from __future__ import annotations

from datetime import date

from app.modules.vehicles.service import Vehicle

_DATES = ("inspection_until", "insurance_until", "last_service_at", "next_service_at")
_FIELDS = {
    "plate": "plate",
    "type": "type",
    "status": "status",
    "make_model": "makeModel",
    "year": "year",
    "team_id": "teamId",
    "inspection_until": "inspectionUntil",
    "insurance_until": "insuranceUntil",
    "last_service_at": "lastServiceAt",
    "next_service_at": "nextServiceAt",
    "created_at": "createdAt",
    "updated_at": "updatedAt",
}


def _to_doc(v: Vehicle) -> dict:
    out = {}
    for attr, key in _FIELDS.items():
        value = getattr(v, attr)
        # Dates are stored as ISO strings.
        out[key] = value.isoformat() if attr in _DATES and value is not None else value
    return out


def _from_doc(org_id: str, doc_id: str, d: dict) -> Vehicle:
    kw = {attr: d.get(key) for attr, key in _FIELDS.items()}
    for attr in _DATES:
        kw[attr] = date.fromisoformat(kw[attr]) if kw[attr] else None
    kw["type"] = kw["type"] or "other"
    kw["status"] = kw["status"] or "active"
    return Vehicle(id=doc_id, organization_id=org_id, **kw)


class FirestoreVehicleRepository:
    def __init__(self, client) -> None:
        self.db = client

    def _col(self, org_id: str):
        return self.db.collection("organizations").document(org_id).collection("vehicles")

    def list(self, org_id: str) -> list[Vehicle]:
        return [_from_doc(org_id, d.id, d.to_dict()) for d in self._col(org_id).stream()]

    def get(self, org_id: str, vehicle_id: str) -> Vehicle | None:
        snap = self._col(org_id).document(vehicle_id).get()
        return _from_doc(org_id, snap.id, snap.to_dict()) if snap.exists else None

    def save(self, vehicle: Vehicle) -> None:
        # merge: keep the alerts already sent (dateAlerts); a changed date gets new alerts anyway.
        self._col(vehicle.organization_id).document(vehicle.id).set(_to_doc(vehicle), merge=True)

    def all_with_alerts(self) -> list[tuple[Vehicle, dict[str, str]]]:
        out = []
        for snap in self.db.collection_group("vehicles").stream():
            org_id = snap.reference.parent.parent.id
            d = snap.to_dict() or {}
            out.append((_from_doc(org_id, snap.id, d), dict(d.get("dateAlerts") or {})))
        return out

    def mark_alert(self, org_id: str, vehicle_id: str, kind: str, marker: str) -> None:
        self._col(org_id).document(vehicle_id).set({"dateAlerts": {kind: marker}}, merge=True)
