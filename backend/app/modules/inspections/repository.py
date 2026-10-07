"""Firestore storage for checklist templates, completion reports and their photos (layout in service.py)."""

from __future__ import annotations

from datetime import UTC, datetime

from app.modules.inspections.service import CheckItem, Report, Template


class FirestoreInspectionRepository:
    def __init__(self, client) -> None:
        self.db = client

    def _org(self, org_id: str):
        return self.db.collection("organizations").document(org_id)

    def _report(self, org_id: str, wo_id: str):
        return (
            self._org(org_id)
            .collection("workOrders")
            .document(wo_id)
            .collection("inspection")
            .document("report")
        )

    def templates(self, org_id: str) -> list[Template] | None:
        snap = self._org(org_id).get()
        raw = (snap.to_dict() or {}).get("checklistTemplates") if snap.exists else None
        if raw is None:
            return None
        return [
            Template(t["category"], list(t.get("items") or []), int(t.get("minPhotos") or 0)) for t in raw
        ]

    def set_templates(self, org_id: str, templates: list[Template]) -> None:
        self._org(org_id).update(
            {
                "checklistTemplates": [
                    {"category": t.category, "items": t.items, "minPhotos": t.min_photos} for t in templates
                ]
            }
        )

    def report(self, org_id: str, wo_id: str) -> Report | None:
        snap = self._report(org_id, wo_id).get()
        if not snap.exists:
            return None
        d = snap.to_dict()
        return Report(
            work_order_id=wo_id,
            template_category=d.get("templateCategory"),
            items=[CheckItem(i["text"], bool(i.get("done"))) for i in d.get("items") or []],
            note=d.get("note") or "",
            photo_ids=list(d.get("photoIds") or []),
            updated_by=d.get("updatedBy"),
            updated_at=d.get("updatedAt"),
            submitted_by=d.get("submittedBy"),
            submitted_at=d.get("submittedAt"),
        )

    def save_report(self, org_id: str, report: Report) -> None:
        self._report(org_id, report.work_order_id).set(
            {
                "templateCategory": report.template_category,
                "items": [{"text": i.text, "done": i.done} for i in report.items],
                "note": report.note,
                "photoIds": report.photo_ids,
                "updatedBy": report.updated_by,
                "updatedAt": report.updated_at,
                "submittedBy": report.submitted_by,
                "submittedAt": report.submitted_at,
            }
        )

    def save_photo(self, org_id: str, key: str, data: bytes) -> None:
        self._org(org_id).collection("images").document(key).set(
            {"data": data, "version": 1, "updatedAt": datetime.now(UTC)}
        )

    def photo(self, org_id: str, key: str) -> bytes | None:
        snap = self._org(org_id).collection("images").document(key).get()
        return bytes(snap.get("data")) if snap.exists else None

    def delete_photo(self, org_id: str, key: str) -> None:
        self._org(org_id).collection("images").document(key).delete()
