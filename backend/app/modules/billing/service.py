"""Subscriptions (Figma: Ayarlar · Abonelik) — Stripe in test mode, no real money.

Plans and their limits live here; Stripe only takes the money. The company admin picks a plan, pays on
Stripe Checkout (test card 4242 4242 4242 4242) and Stripe tells us through a signed webhook; the
plan on the organization changes only from that webhook (or from the platform owner), never from the
browser's redirect.

Limits: users (members without customers), assets, AI questions per day. Reaching one stops only that
action (invite, new asset, AI question). A company starts on a 14-day trial with Pro limits; after the
trial without a paid plan the company is read-only (every write except billing is refused with 402).

Firestore: `organizations/{orgId}` gains `stripeCustomerId`, `stripeSubscriptionId`,
`subscriptionStatus` (active | past_due | canceled | ...), `currentPeriodEnd`, `cancelAtPeriodEnd`.
"""

from __future__ import annotations

import time
from collections.abc import Callable
from dataclasses import dataclass
from datetime import UTC, datetime, timedelta
from typing import Protocol

from app.core.security import Principal, Role

TRIAL_DAYS = 14


@dataclass(frozen=True)
class Plan:
    id: str
    price_minor: int  # kuruş per month; 0 = not sold
    users: int | None  # None = unlimited
    assets: int | None
    ai_daily: int


PLANS: dict[str, Plan] = {
    "trial": Plan("trial", 0, 50, 500, 50),
    "starter": Plan("starter", 99_000, 10, 100, 20),
    "pro": Plan("pro", 249_000, 50, 500, 50),
    "enterprise": Plan("enterprise", 699_000, None, None, 200),
}
PAID = ("starter", "pro", "enterprise")
CURRENCY = "try"


class BillingError(Exception):
    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code


@dataclass
class Account:
    org_id: str
    plan: str = "trial"
    created_at: datetime | None = None
    customer_id: str | None = None
    subscription_id: str | None = None
    status: str | None = None
    period_end: datetime | None = None
    cancel_at_period_end: bool = False

    @property
    def trial_ends_at(self) -> datetime | None:
        return self.created_at + timedelta(days=TRIAL_DAYS) if self.created_at else None


@dataclass
class Overview:
    account: Account
    users: int
    assets: int
    ai_today: int
    read_only: bool
    configured: bool


class BillingRepository(Protocol):
    def account(self, org_id: str) -> Account | None: ...
    def org_for_customer(self, customer_id: str) -> str | None: ...
    def update(self, org_id: str, fields: dict) -> None: ...
    def counts(self, org_id: str) -> tuple[int, int]: ...  # (users without customers, assets)


class PaymentGateway(Protocol):
    def checkout(
        self, plan: Plan, org_id: str, email: str | None, customer_id: str | None, return_url: str
    ) -> str: ...
    def change_plan(self, subscription_id: str, plan: Plan) -> None: ...
    def portal(self, customer_id: str, return_url: str) -> str: ...
    def parse_event(self, payload: bytes, signature: str) -> dict: ...


class BillingService:
    def __init__(
        self,
        repo: BillingRepository,
        gateway: PaymentGateway | None,
        ai_used_today: Callable[[str], int] = lambda org: 0,
        app_url: str = "http://127.0.0.1:8090",
        now: Callable[[], datetime] = lambda: datetime.now(UTC),
        ttl_seconds: float = 60,
    ) -> None:
        self.repo = repo
        self.gateway = gateway
        self.ai_used_today = ai_used_today
        self.app_url = app_url.rstrip("/")
        self.now = now
        self.ttl = ttl_seconds
        self._cache: dict[str, tuple[float, Account | None]] = {}

    # --- limits, used by other modules -------------------------------------------------------------

    def plan_of(self, org_id: str) -> Plan:
        account = self._account(org_id)
        return PLANS.get(account.plan if account else "trial", PLANS["trial"])

    def can_add(self, org_id: str, kind: str) -> bool:
        """kind: users | assets. True while the plan has room for one more."""
        plan = self.plan_of(org_id)
        limit = plan.users if kind == "users" else plan.assets
        if limit is None:
            return True
        users, assets = self.repo.counts(org_id)
        return (users if kind == "users" else assets) < limit

    def ai_limit(self, org_id: str) -> int:
        return self.plan_of(org_id).ai_daily

    def read_only(self, org_id: str) -> bool:
        """Trial over without a paid plan. Cached per instance; a failing read never locks anyone out."""
        account = self._account(org_id)
        if account is None or account.plan != "trial" or account.trial_ends_at is None:
            return False
        return self.now() >= account.trial_ends_at

    # --- company admin ------------------------------------------------------------------------------

    def overview(self, principal: Principal) -> Overview:
        org_id = self._admin(principal)
        account = self.repo.account(org_id) or Account(org_id)
        users, assets = self.repo.counts(org_id)
        return Overview(
            account,
            users,
            assets,
            self.ai_used_today(org_id),
            self.read_only(org_id),
            self.gateway is not None,
        )

    def checkout(self, principal: Principal, plan_id: str) -> str | None:
        """Stripe Checkout URL for a first subscription; a running subscription is switched in place
        (returns None; the webhook confirms the new plan)."""
        org_id = self._admin(principal)
        plan = PLANS.get(plan_id)
        if plan is None or plan_id not in PAID:
            raise BillingError("invalid", "Unknown plan")
        gateway = self._gateway()
        account = self.repo.account(org_id) or Account(org_id)
        if account.plan == plan_id and account.status == "active":
            raise BillingError("conflict", "Already on this plan")
        if account.subscription_id and account.status in ("active", "trialing", "past_due"):
            gateway.change_plan(account.subscription_id, plan)
            return None
        return gateway.checkout(
            plan, org_id, principal.email, account.customer_id, f"{self.app_url}/#/settings/billing"
        )

    def portal(self, principal: Principal) -> str:
        org_id = self._admin(principal)
        gateway = self._gateway()
        account = self.repo.account(org_id)
        if account is None or not account.customer_id:
            raise BillingError("not_found", "No payment details yet")
        return gateway.portal(account.customer_id, f"{self.app_url}/#/settings/billing")

    # --- Stripe webhook -----------------------------------------------------------------------------

    def handle_webhook(self, payload: bytes, signature: str) -> None:
        event = self._gateway().parse_event(payload, signature)
        kind = event.get("type", "")
        obj = event.get("data", {}).get("object", {})
        if kind == "checkout.session.completed":
            org_id = (obj.get("metadata") or {}).get("org")
            plan = (obj.get("metadata") or {}).get("plan")
            if org_id and plan in PAID:
                self._update(
                    org_id,
                    {
                        "plan": plan,
                        "stripeCustomerId": obj.get("customer"),
                        "stripeSubscriptionId": obj.get("subscription"),
                        "subscriptionStatus": "active",
                    },
                )
        elif kind in ("customer.subscription.created", "customer.subscription.updated"):
            org_id = (obj.get("metadata") or {}).get("org") or self.repo.org_for_customer(
                obj.get("customer", "")
            )
            if not org_id:
                return
            fields = {
                "stripeSubscriptionId": obj.get("id"),
                "stripeCustomerId": obj.get("customer"),
                "subscriptionStatus": obj.get("status"),
                "cancelAtPeriodEnd": bool(obj.get("cancel_at_period_end")),
            }
            if obj.get("current_period_end") or _item_period_end(obj):
                end = obj.get("current_period_end") or _item_period_end(obj)
                fields["currentPeriodEnd"] = datetime.fromtimestamp(end, UTC)
            plan = (obj.get("metadata") or {}).get("plan")
            if plan in PAID and obj.get("status") in ("active", "trialing", "past_due"):
                fields["plan"] = plan
            self._update(org_id, fields)
        elif kind == "customer.subscription.deleted":
            org_id = (obj.get("metadata") or {}).get("org") or self.repo.org_for_customer(
                obj.get("customer", "")
            )
            if org_id:
                # Back to the (likely expired) trial: the company becomes read-only until it pays again.
                self._update(
                    org_id,
                    {"plan": "trial", "subscriptionStatus": "canceled", "stripeSubscriptionId": None},
                )

    # --- helpers ------------------------------------------------------------------------------------

    def _update(self, org_id: str, fields: dict) -> None:
        self.repo.update(org_id, fields)
        self._cache.pop(org_id, None)

    def _account(self, org_id: str) -> Account | None:
        now = time.monotonic()
        hit = self._cache.get(org_id)
        if hit and now - hit[0] < self.ttl:
            return hit[1]
        try:
            value = self.repo.account(org_id)
        except Exception:  # noqa: BLE001 - keep the last answer rather than fail every request
            value = hit[1] if hit else None
        self._cache[org_id] = (now, value)
        return value

    def _gateway(self) -> PaymentGateway:
        if self.gateway is None:
            raise BillingError("unavailable", "Payments are not configured")
        return self.gateway

    @staticmethod
    def _admin(principal: Principal) -> str:
        if principal.role != Role.COMPANY_ADMIN or not principal.organization_id:
            raise BillingError("forbidden", "Only the company admin manages the subscription")
        return principal.organization_id


def _item_period_end(sub: dict) -> int | None:
    # Newer Stripe API versions keep the period on the subscription item.
    items = (sub.get("items") or {}).get("data") or []
    return items[0].get("current_period_end") if items else None
