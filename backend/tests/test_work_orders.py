from tests.conftest import auth

WO = {
    "title": "Trafo arızası — TM-14 Moda",
    "description": "02:10’dan beri kesinti; 412 abone etkileniyor.",
    "category": "Trafo",
    "priority": "CRITICAL",
    "location": {
        "address": "Caferağa Mah. Moda Cd. 112, Kadıköy",
        "region": "Kadıköy",
        "lat": 40.98,
        "lng": 29.02,
    },
}


def create(client, token="ops-a", **overrides):
    r = client.post("/v1/work-orders", json={**WO, **overrides}, headers=auth(token))
    assert r.status_code == 201, r.text
    return r.json()


def move(client, wo, to, token="tech-a", **extra):
    return client.post(
        f"/v1/work-orders/{wo['id']}/transitions", json={"to": to, **extra}, headers=auth(token)
    )


# ---- create


def test_create_numbers_and_defaults_sla(client):
    wo = create(client)
    assert wo["number"] == "WO-0001"
    assert wo["status"] == "CREATED"
    assert wo["version"] == 1
    # critical → 4h SLA
    from datetime import datetime

    delta = datetime.fromisoformat(wo["sla_due_at"]) - datetime.fromisoformat(wo["created_at"])
    assert delta.total_seconds() == 4 * 3600
    assert create(client)["number"] == "WO-0002"


def test_create_with_assignee_starts_assigned(client):
    wo = create(client, assignee_ids=["u-tech-a"], team_id="team-k2")
    assert wo["status"] == "ASSIGNED"


def test_assignee_must_be_member(client):
    r = client.post("/v1/work-orders", json={**WO, "assignee_ids": ["u-stranger"]}, headers=auth("ops-a"))
    assert r.status_code == 422


def test_technician_and_customer_cannot_create(client):
    assert client.post("/v1/work-orders", json=WO, headers=auth("tech-a")).status_code == 403
    assert client.post("/v1/work-orders", json=WO, headers=auth("customer-a")).status_code == 403


def test_validation(client):
    bad = {**WO, "priority": "URGENT"}
    assert client.post("/v1/work-orders", json=bad, headers=auth("ops-a")).status_code == 422


# ---- full lifecycle


def test_happy_path_lifecycle_and_history(client):
    wo = create(client, assignee_ids=["u-tech-a"])
    for to in ["ACCEPTED", "ON_THE_WAY", "IN_PROGRESS", "PENDING_REVIEW"]:
        r = move(client, wo, to)
        assert r.status_code == 200, r.text
    r = move(client, wo, "COMPLETED", token="ops-a")
    assert r.status_code == 200 and r.json()["status"] == "COMPLETED"
    assert r.json()["version"] == 6
    hist = client.get(f"/v1/work-orders/{wo['id']}/history", headers=auth("ops-a")).json()
    assert [h["to_status"] for h in hist] == [
        "ASSIGNED",
        "ACCEPTED",
        "ON_THE_WAY",
        "IN_PROGRESS",
        "PENDING_REVIEW",
        "COMPLETED",
    ]
    assert hist[-1]["actor_uid"] == "u-ops-a"


def test_invalid_transition_is_rejected(client):
    wo = create(client, assignee_ids=["u-tech-a"])
    r = move(client, wo, "IN_PROGRESS")
    assert r.status_code == 409
    assert r.json()["detail"]["code"] == "invalid_transition"


def test_technician_cannot_complete_own_work(client):
    wo = create(client, assignee_ids=["u-tech-a"])
    for to in ["ACCEPTED", "ON_THE_WAY", "IN_PROGRESS", "PENDING_REVIEW"]:
        move(client, wo, to)
    assert move(client, wo, "COMPLETED").status_code == 403


def test_reason_required_for_reject_and_block(client):
    wo = create(client, assignee_ids=["u-tech-a"])
    assert move(client, wo, "REJECTED").status_code == 422
    assert move(client, wo, "REJECTED", reason="Aracım arızalı").status_code == 200


def test_stale_offline_transition_conflicts(client):
    wo = create(client, assignee_ids=["u-tech-a"])
    move(client, wo, "ACCEPTED")
    # A queued offline action still believes the order is ASSIGNED.
    r = move(client, wo, "ON_THE_WAY", expected_status="ASSIGNED")
    assert r.status_code == 409 and r.json()["detail"]["code"] == "conflict"


# ---- visibility and tenant isolation


def test_technician_sees_only_own_work(client):
    mine = create(client, assignee_ids=["u-tech-a"])
    create(client, assignee_ids=["u-tech-a2"])
    page = client.get("/v1/work-orders", headers=auth("tech-a")).json()
    assert [w["id"] for w in page["items"]] == [mine["id"]]
    other = create(client, assignee_ids=["u-tech-a2"])
    assert client.get(f"/v1/work-orders/{other['id']}", headers=auth("tech-a")).status_code == 404
    assert move(client, other, "ACCEPTED", token="tech-a").status_code == 404


def test_other_tenant_cannot_read_or_change(client):
    wo = create(client)
    assert client.get(f"/v1/work-orders/{wo['id']}", headers=auth("admin-b")).status_code == 404
    assert move(client, wo, "CANCELLED", token="admin-b", reason="x").status_code == 404
    assert client.get("/v1/work-orders", headers=auth("admin-b")).json()["items"] == []


def test_user_without_org_is_forbidden(client):
    assert client.get("/v1/work-orders", headers=auth("no-org")).status_code == 403


# ---- assignment, listing


def test_assign_and_reassign_with_version_check(client):
    wo = create(client)
    r = client.post(
        f"/v1/work-orders/{wo['id']}/assign",
        json={"assignee_ids": ["u-tech-a"], "team_id": "team-k2", "expected_version": 1},
        headers=auth("ops-a"),
    )
    assert r.status_code == 200 and r.json()["status"] == "ASSIGNED"
    stale = client.post(
        f"/v1/work-orders/{wo['id']}/assign",
        json={"assignee_ids": ["u-tech-a2"], "expected_version": 1},
        headers=auth("ops-a"),
    )
    assert stale.status_code == 409


def test_list_filters_and_paginates_by_sla(client):
    low = create(client, priority="LOW")
    crit = create(client, priority="CRITICAL")
    create(client, priority="HIGH")
    page1 = client.get("/v1/work-orders?limit=2", headers=auth("ops-a")).json()
    assert page1["items"][0]["id"] == crit["id"] and page1["next_cursor"]
    page2 = client.get(f"/v1/work-orders?limit=2&cursor={page1['next_cursor']}", headers=auth("ops-a")).json()
    assert [w["id"] for w in page2["items"]] == [low["id"]] and page2["next_cursor"] is None
    only_low = client.get("/v1/work-orders?priority=LOW", headers=auth("ops-a")).json()
    assert [w["id"] for w in only_low["items"]] == [low["id"]]


def test_summary_counts(client):
    create(client, priority="CRITICAL")  # due in 4h → not yet at risk
    create(client, priority="LOW", assignee_ids=["u-tech-a"])
    wo = create(client, priority="HIGH", sla_due_at="2020-01-01T00:00:00Z", assignee_ids=["u-tech-a"])
    for to in ["ACCEPTED", "ON_THE_WAY", "IN_PROGRESS", "PENDING_REVIEW"]:
        move(client, wo, to)
    s = client.get("/v1/work-orders/summary", headers=auth("ops-a")).json()
    assert s == {"open": 3, "sla_risk": 1, "unassigned": 1, "pending_review": 1}
    mine = client.get("/v1/work-orders/summary", headers=auth("tech-a")).json()
    assert mine["open"] == 2 and mine["unassigned"] == 0
