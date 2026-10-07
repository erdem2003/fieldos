from tests.conftest import auth


def test_only_the_platform_owner_sees_companies(client):
    r = client.get("/v1/platform/organizations", headers=auth("owner"))
    assert r.status_code == 200
    assert [o["name"] for o in r.json()] == ["Anadolu Enerji", "Boğaziçi Elektrik"]
    for who in ("admin-a", "ops-a", "tech-a", "customer-a"):
        assert client.get("/v1/platform/organizations", headers=auth(who)).status_code == 403


def test_suspended_company_is_locked_out_until_reopened(client):
    assert client.get("/v1/work-orders", headers=auth("ops-a")).status_code == 200
    r = client.put(
        "/v1/platform/organizations/org-a/suspended", json={"suspended": True}, headers=auth("owner")
    )
    assert r.status_code == 200 and r.json()["suspended"] is True
    blocked = client.get("/v1/work-orders", headers=auth("ops-a"))
    assert blocked.status_code == 403 and blocked.json()["detail"]["code"] == "suspended"
    assert (
        client.get("/v1/work-orders", headers=auth("admin-b")).status_code == 200
    )  # other company unaffected
    client.put("/v1/platform/organizations/org-a/suspended", json={"suspended": False}, headers=auth("owner"))
    assert client.get("/v1/work-orders", headers=auth("ops-a")).status_code == 200


def test_plan_and_health(client):
    assert (
        client.put(
            "/v1/platform/organizations/org-a/plan", json={"plan": "gold"}, headers=auth("owner")
        ).status_code
        == 422
    )
    r = client.put("/v1/platform/organizations/org-a/plan", json={"plan": "pro"}, headers=auth("owner"))
    assert r.json()["plan"] == "pro"
    assert client.get("/v1/platform/organizations/nope", headers=auth("owner")).status_code == 404
    names = [c["name"] for c in client.get("/v1/platform/health", headers=auth("owner")).json()]
    assert names[0] == "api"
