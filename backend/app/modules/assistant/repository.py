"""Firestore daily question counter (layout in service.py)."""

from __future__ import annotations


class FirestoreUsageRepository:
    def __init__(self, client) -> None:
        self.db = client

    def _doc(self, org_id: str, day: str):
        return self.db.collection("organizations").document(org_id).collection("aiUsage").document(day)

    def used(self, org_id: str, day: str) -> int:
        snap = self._doc(org_id, day).get()
        return int((snap.to_dict() or {}).get("count", 0)) if snap.exists else 0

    def add(self, org_id: str, day: str) -> int:
        from google.cloud import firestore

        ref = self._doc(org_id, day)
        ref.set({"count": firestore.Increment(1)}, merge=True)
        return self.used(org_id, day)
