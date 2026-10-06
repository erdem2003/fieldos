"""Firestore storage for settings (layout in service.py)."""

from __future__ import annotations

from datetime import UTC, datetime

from app.modules.settings.service import DEFAULT_SLA_HOURS, OrgSettings, PendingInvite, Profile


def _profile(uid: str, d: dict) -> Profile:
    return Profile(
        uid=uid,
        display_name=d.get("displayName", ""),
        email=d.get("email"),
        role=d.get("role", ""),
        phone=d.get("phone"),
        photo_version=d.get("photoVersion"),
        disabled=bool(d.get("disabled", False)),
    )


class FirestoreSettingsRepository:
    def __init__(self, client) -> None:
        self.db = client

    def _org(self, org_id: str):
        return self.db.collection("organizations").document(org_id)

    def profile(self, org_id: str, uid: str) -> Profile | None:
        snap = self._org(org_id).collection("members").document(uid).get()
        return _profile(uid, snap.to_dict()) if snap.exists else None

    def profiles(self, org_id: str) -> list[Profile]:
        return [_profile(d.id, d.to_dict()) for d in self._org(org_id).collection("members").stream()]

    def update_profile(self, org_id: str, uid: str, values: dict) -> None:
        self._org(org_id).collection("members").document(uid).update(values)

    def org(self, org_id: str) -> OrgSettings:
        d = self._org(org_id).get().to_dict() or {}
        return OrgSettings(
            name=d.get("name", ""),
            time_zone=d.get("timeZone") or "Europe/Istanbul",
            sla_hours={**DEFAULT_SLA_HOURS, **(d.get("slaHours") or {})},
            location_interval_seconds=int(d.get("locationIntervalSeconds") or 30),
            location_retention_days=int(d.get("locationRetentionDays") or 7),
            logo_version=d.get("logoVersion"),
        )

    def update_org(self, org_id: str, values: dict) -> None:
        self._org(org_id).update(values)

    def save_image(self, org_id: str, key: str, data: bytes, version: int) -> None:
        self._org(org_id).collection("images").document(key).set(
            {"data": data, "version": version, "updatedAt": datetime.now(UTC)}
        )

    def image(self, org_id: str, key: str) -> bytes | None:
        snap = self._org(org_id).collection("images").document(key).get()
        return bytes(snap.get("data")) if snap.exists else None

    def delete_image(self, org_id: str, key: str) -> None:
        self._org(org_id).collection("images").document(key).delete()

    def pending_invites(self, org_id: str) -> list[PendingInvite]:
        from google.cloud.firestore_v1.base_query import FieldFilter

        query = (
            self.db.collection("invites")
            .where(filter=FieldFilter("organizationId", "==", org_id))
            .where(filter=FieldFilter("status", "==", "pending"))
        )
        out = []
        for d in query.stream():
            v = d.to_dict()
            out.append(PendingInvite(d.id, v.get("email", ""), v.get("role", ""), v["expiresAt"]))
        return out

    def cancel_invite(self, org_id: str, code: str) -> bool:
        ref = self.db.collection("invites").document(code)
        snap = ref.get()
        if not snap.exists or snap.get("organizationId") != org_id or snap.get("status") != "pending":
            return False
        ref.update({"status": "cancelled", "cancelledAt": datetime.now(UTC)})
        return True
