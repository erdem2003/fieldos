"""Stripe over its REST API (no SDK): prices, Checkout, subscription switch, billing portal, webhooks.

Prices are created on first use with lookup key `fieldos_<plan>_<amount>`, so a fresh Stripe test
account needs no dashboard setup. Only test keys (`sk_test_...`) are accepted.
"""

from __future__ import annotations

import hashlib
import hmac
import json
import time

import httpx

from app.modules.billing.service import CURRENCY, BillingError, Plan

API = "https://api.stripe.com/v1"
NAMES = {"starter": "FieldOS Başlangıç", "pro": "FieldOS Pro", "enterprise": "FieldOS Kurumsal"}
TOLERANCE_SECONDS = 300


class StripeGateway:
    def __init__(self, secret_key: str, webhook_secret: str, timeout: float = 20) -> None:
        if not secret_key.startswith("sk_test_"):
            raise ValueError("Only Stripe test keys (sk_test_...) are allowed")
        self.key = secret_key
        self.webhook_secret = webhook_secret
        self.timeout = timeout
        self._prices: dict[str, str] = {}

    def _call(self, method: str, path: str, data: dict | None = None, params: list | None = None) -> dict:
        try:
            r = httpx.request(
                method,
                f"{API}{path}",
                data=data,
                params=params,
                auth=(self.key, ""),
                timeout=self.timeout,
            )
        except httpx.HTTPError as e:
            raise BillingError("provider", "Stripe is unreachable") from e
        if r.status_code >= 400:
            message = (r.json().get("error") or {}).get("message", "") if r.content else ""
            raise BillingError("provider", f"Stripe error: {message[:200]}")
        return r.json()

    def _price(self, plan: Plan) -> str:
        key = f"fieldos_{plan.id}_{plan.price_minor}"
        if key in self._prices:
            return self._prices[key]
        found = self._call("GET", "/prices", params=[("lookup_keys[]", key), ("active", "true")])
        if found.get("data"):
            price_id = found["data"][0]["id"]
        else:
            price_id = self._call(
                "POST",
                "/prices",
                {
                    "currency": CURRENCY,
                    "unit_amount": plan.price_minor,
                    "recurring[interval]": "month",
                    "product_data[name]": NAMES.get(plan.id, plan.id),
                    "lookup_key": key,
                },
            )["id"]
        self._prices[key] = price_id
        return price_id

    def checkout(
        self, plan: Plan, org_id: str, email: str | None, customer_id: str | None, return_url: str
    ) -> str:
        data = {
            "mode": "subscription",
            "line_items[0][price]": self._price(plan),
            "line_items[0][quantity]": 1,
            "success_url": f"{return_url}?billing=success",
            "cancel_url": f"{return_url}?billing=cancel",
            "client_reference_id": org_id,
            "metadata[org]": org_id,
            "metadata[plan]": plan.id,
            "subscription_data[metadata][org]": org_id,
            "subscription_data[metadata][plan]": plan.id,
            "locale": "auto",
        }
        if customer_id:
            data["customer"] = customer_id
        elif email:
            data["customer_email"] = email
        return self._call("POST", "/checkout/sessions", data)["url"]

    def change_plan(self, subscription_id: str, plan: Plan) -> None:
        sub = self._call("GET", f"/subscriptions/{subscription_id}")
        item = sub["items"]["data"][0]["id"]
        self._call(
            "POST",
            f"/subscriptions/{subscription_id}",
            {
                "items[0][id]": item,
                "items[0][price]": self._price(plan),
                "metadata[plan]": plan.id,
                "proration_behavior": "create_prorations",
                "cancel_at_period_end": "false",
            },
        )

    def portal(self, customer_id: str, return_url: str) -> str:
        return self._call(
            "POST", "/billing_portal/sessions", {"customer": customer_id, "return_url": return_url}
        )["url"]

    def parse_event(self, payload: bytes, signature: str) -> dict:
        """Verifies the `Stripe-Signature` header (HMAC-SHA256 of "<t>.<payload>", 5 min tolerance)."""
        if not self.webhook_secret:
            raise BillingError("unavailable", "Webhook secret is not configured")
        parts = [p.split("=", 1) for p in signature.split(",") if "=" in p]
        stamp = next((v for k, v in parts if k == "t"), "")
        candidates = [v for k, v in parts if k == "v1"]
        if not stamp.isdigit() or abs(time.time() - int(stamp)) > TOLERANCE_SECONDS:
            raise BillingError("signature", "Invalid signature")
        expected = hmac.new(
            self.webhook_secret.encode(), f"{stamp}.".encode() + payload, hashlib.sha256
        ).hexdigest()
        if not any(hmac.compare_digest(expected, c) for c in candidates):
            raise BillingError("signature", "Invalid signature")
        return json.loads(payload)
