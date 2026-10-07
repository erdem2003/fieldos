"""Firestore reads and writes for subscriptions (layout in service.py)."""

from __future__ import annotations

from app.modules.billing.service import PLANS, Account


class FirestoreBillingRepository:
    def __init__(self, client) -> None:
        self.db = client

    def _org(self, org_id: str):
        return self.db.collection("organizations").document(org_id)

    def account(self, org_id: str) -> Account | None:
        snap = self._org(org_id).get()
        if not snap.exists:
            return None
        d = snap.to_dict() or {}
        return Account(
            org_id=org_id,
            # Companies created before plans existed say "free": that is the trial.
            plan=d.get("plan") if d.get("plan") in PLANS else "trial",
            created_at=d.get("createdAt"),
            customer_id=d.get("stripeCustomerId"),
            subscription_id=d.get("stripeSubscriptionId"),
            status=d.get("subscriptionStatus"),
            period_end=d.get("currentPeriodEnd"),
            cancel_at_period_end=bool(d.get("cancelAtPeriodEnd")),
        )

    def org_for_customer(self, customer_id: str) -> str | None:
        from google.cloud.firestore_v1.base_query import FieldFilter

        if not customer_id:
            return None
        query = (
            self.db.collection("organizations")
            .where(filter=FieldFilter("stripeCustomerId", "==", customer_id))
            .limit(1)
        )
        return next((s.id for s in query.stream()), None)

    def update(self, org_id: str, fields: dict) -> None:
        self._org(org_id).update(fields)

    def counts(self, org_id: str) -> tuple[int, int]:
        from google.cloud.firestore_v1.base_query import FieldFilter

        org = self._org(org_id)

        def count(query) -> int:
            result = query.count().get()
            return int(result[0][0].value) if result and result[0] else 0

        users = count(org.collection("members").where(filter=FieldFilter("role", "!=", "customer")))
        return users, count(org.collection("assets"))
