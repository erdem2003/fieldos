"""Firestore reads for the platform owner: counts only, never company content (layout in service.py)."""

from __future__ import annotations

from datetime import UTC, datetime

from app.modules.platform.service import PLANS, OrgSummary

_OPEN = [
    "CREATED",
    "ASSIGNED",
    "ACCEPTED",
    "ON_THE_WAY",
    "IN_PROGRESS",
    "BLOCKED",
    "PENDING_REVIEW",
    "REJECTED",
]


class FirestorePlatformRepository:
    def __init__(self, client) -> None:
        self.db = client

    def _count(self, query) -> int:
        result = query.count().get()
        return int(result[0][0].value) if result and result[0] else 0

    def _summary(self, snap, detailed: bool) -> OrgSummary:
        from google.cloud.firestore_v1.base_query import FieldFilter

        d = snap.to_dict() or {}
        org = snap.reference
        admins = (
            org.collection("members")
            .where(filter=FieldFilter("role", "==", "company_admin"))
            .limit(1)
            .stream()
        )
        admin_email = next((a.to_dict().get("email") for a in admins), None)
        work = org.collection("workOrders")
        last = next(iter(work.order_by("updatedAt", direction="DESCENDING").limit(1).stream()), None)
        summary = OrgSummary(
            id=snap.id,
            name=d.get("name", snap.id),
            sector=d.get("sector"),
            team_size=d.get("teamSize"),
            created_at=d.get("createdAt"),
            admin_email=admin_email,
            # Companies created before plans existed say "free": that is the trial.
            plan=d.get("plan") if d.get("plan") in PLANS else "trial",
            suspended=bool(d.get("suspended")),
            users=self._count(org.collection("members")),
            open_work_orders=self._count(work.where(filter=FieldFilter("status", "in", _OPEN))),
            assets=self._count(org.collection("assets")),
            last_activity=(last.to_dict() or {}).get("updatedAt") if last else d.get("createdAt"),
        )
        if detailed:
            day = datetime.now(UTC).date().isoformat()
            usage = org.collection("aiUsage").document(day).get()
            summary.ai_questions_today = int((usage.to_dict() or {}).get("count", 0)) if usage.exists else 0
        return summary

    def organizations(self) -> list[OrgSummary]:
        return [self._summary(s, False) for s in self.db.collection("organizations").stream()]

    def organization(self, org_id: str) -> OrgSummary | None:
        snap = self.db.collection("organizations").document(org_id).get()
        return self._summary(snap, True) if snap.exists else None

    def set_suspended(self, org_id: str, suspended: bool) -> None:
        self.db.collection("organizations").document(org_id).update({"suspended": suspended})

    def set_plan(self, org_id: str, plan: str) -> None:
        self.db.collection("organizations").document(org_id).update({"plan": plan})

    def is_suspended(self, org_id: str) -> bool:
        snap = self.db.collection("organizations").document(org_id).get(field_paths=["suspended"])
        return bool((snap.to_dict() or {}).get("suspended")) if snap.exists else False

    def ping(self) -> None:
        next(iter(self.db.collection("organizations").limit(1).stream()), None)
