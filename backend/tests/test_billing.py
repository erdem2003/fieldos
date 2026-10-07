import hashlib
import hmac
import json
import time
from datetime import UTC, datetime, timedelta

import pytest

from app.modules.billing.service import Account, BillingError
from app.modules.billing.stripe import StripeGateway
from tests.conftest import auth
from tests.test_organizations import seed_org_a


def event(kind: str, obj: dict) -> bytes:
    return json.dumps({"type": kind, "data": {"object": obj}}).encode()


def test_only_the_company_admin_sees_the_subscription(client):
    r = client.get("/v1/billing", headers=auth("admin-a"))
    assert r.status_code == 200
    body = r.json()
    assert body["plan"] == "trial" and body["test_mode"] and body["configured"]
    assert [p["id"] for p in body["plans"]] == ["starter", "pro", "enterprise"]
    assert body["plans"][2]["users"] is None
    for who in ("ops-a", "tech-a", "customer-a", "owner"):
        assert client.get("/v1/billing", headers=auth(who)).status_code == 403


def test_checkout_then_webhook_sets_the_plan(client, billing):
    assert (
        client.post("/v1/billing/checkout", json={"plan": "gold"}, headers=auth("admin-a")).status_code == 422
    )
    r = client.post("/v1/billing/checkout", json={"plan": "pro"}, headers=auth("admin-a"))
    assert r.json()["url"] == "https://checkout.stripe.test/org-a/pro"
    # The redirect alone changes nothing; only the signed webhook does.
    assert client.get("/v1/billing", headers=auth("admin-a")).json()["plan"] == "trial"
    paid = event(
        "checkout.session.completed",
        {"metadata": {"org": "org-a", "plan": "pro"}, "customer": "cus_1", "subscription": "sub_1"},
    )
    bad = client.post("/v1/billing/webhook", content=paid, headers={"Stripe-Signature": "forged"})
    assert bad.status_code == 400
    assert (
        client.post("/v1/billing/webhook", content=paid, headers={"Stripe-Signature": "good"}).status_code
        == 204
    )
    body = client.get("/v1/billing", headers=auth("admin-a")).json()
    assert (body["plan"], body["status"], body["has_payment_method"]) == ("pro", "active", True)
    assert body["limits"]["users"] == 50
    # A second plan switches the running subscription in place.
    r = client.post("/v1/billing/checkout", json={"plan": "enterprise"}, headers=auth("admin-a"))
    assert r.json()["url"] is None and billing.gateway.changed == [("sub_1", "enterprise")]
    assert client.post("/v1/billing/portal", headers=auth("admin-a")).json()["url"].endswith("cus_1")


def test_subscription_events(client, billing):
    billing.repo.update("org-a", {"plan": "pro", "stripeCustomerId": "cus_1", "subscriptionStatus": "active"})
    end = int(datetime(2026, 11, 4, tzinfo=UTC).timestamp())
    updated = event(
        "customer.subscription.updated",
        {
            "id": "sub_1",
            "customer": "cus_1",
            "status": "active",
            "metadata": {"plan": "enterprise"},
            "items": {"data": [{"current_period_end": end}]},
        },
    )
    client.post("/v1/billing/webhook", content=updated, headers={"Stripe-Signature": "good"})
    a = billing.repo.account("org-a")
    assert (a.plan, a.period_end.day) == ("enterprise", 4)
    deleted = event("customer.subscription.deleted", {"id": "sub_1", "customer": "cus_1", "metadata": {}})
    client.post("/v1/billing/webhook", content=deleted, headers={"Stripe-Signature": "good"})
    assert (billing.repo.account("org-a").plan, billing.repo.account("org-a").status) == ("trial", "canceled")


def test_plan_limits_stop_invites_and_assets(client, billing, repo):
    seed_org_a(repo)
    billing.repo.update("org-a", {"plan": "starter"})
    billing.repo.usage["org-a"] = (10, 100)
    r = client.post(
        "/v1/organizations/org-a/invites",
        json={"email": "yeni@bogazici-elektrik.com.tr", "role": "field_technician"},
        headers=auth("admin-a"),
    )
    assert r.status_code == 402
    customer = client.post(
        "/v1/organizations/org-a/invites",
        json={"email": "abone@ornek.com.tr", "role": "customer"},
        headers=auth("admin-a"),
    )
    assert customer.status_code == 201  # customers do not take a seat
    r = client.post("/v1/assets", json={"name": "Trafo", "category": "transformer"}, headers=auth("ops-a"))
    assert r.status_code == 402 and r.json()["detail"]["code"] == "plan_limit"
    billing.repo.update("org-a", {"plan": "enterprise"})
    r = client.post("/v1/assets", json={"name": "Trafo", "category": "transformer"}, headers=auth("ops-a"))
    assert r.status_code == 201


def test_expired_trial_is_read_only_except_billing(client, billing):
    billing.repo.accounts["org-a"] = Account("org-a", created_at=datetime.now(UTC) - timedelta(days=15))
    assert client.get("/v1/work-orders", headers=auth("ops-a")).status_code == 200
    r = client.post("/v1/assets", json={"name": "Trafo", "category": "transformer"}, headers=auth("ops-a"))
    assert r.status_code == 402 and r.json()["detail"]["code"] == "read_only"
    assert client.get("/v1/billing", headers=auth("admin-a")).json()["read_only"] is True
    assert (
        client.post("/v1/billing/checkout", json={"plan": "pro"}, headers=auth("admin-a")).status_code == 200
    )
    # Other company unaffected; a paid plan lifts it.
    r = client.post("/v1/assets", json={"name": "Trafo", "category": "transformer"}, headers=auth("admin-b"))
    assert r.status_code == 201
    billing.repo.update("org-a", {"plan": "pro"})
    r = client.post("/v1/assets", json={"name": "Trafo", "category": "transformer"}, headers=auth("ops-a"))
    assert r.status_code == 201


def test_stripe_signature_and_test_keys_only():
    with pytest.raises(ValueError):
        StripeGateway("sk_live_x", "whsec_x")
    gw = StripeGateway("sk_test_x", "whsec_abc")
    payload = b'{"type": "ping"}'
    t = str(int(time.time()))
    sig = hmac.new(b"whsec_abc", f"{t}.".encode() + payload, hashlib.sha256).hexdigest()
    assert gw.parse_event(payload, f"t={t},v1={sig}") == {"type": "ping"}
    with pytest.raises(BillingError):
        gw.parse_event(payload, f"t={t},v1={'0' * 64}")
    old = str(int(time.time()) - 600)
    old_sig = hmac.new(b"whsec_abc", f"{old}.".encode() + payload, hashlib.sha256).hexdigest()
    with pytest.raises(BillingError):
        gw.parse_event(payload, f"t={old},v1={old_sig}")
