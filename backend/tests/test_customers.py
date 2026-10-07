import io

from PIL import Image

from tests.conftest import auth

REQUEST = {
    "title": "Sokak lambası yanmıyor",
    "description": "Dünden beri",
    "address": "Moda Cd. 112, Kadıköy",
}


def _create(client, **over):
    r = client.post("/v1/customer/requests", json={**REQUEST, **over}, headers=auth("customer-a"))
    assert r.status_code == 201, r.text
    return r.json()


def _move(client, wo_id, *steps, who="tech-a"):
    for to in steps:
        r = client.post(f"/v1/work-orders/{wo_id}/transitions", json={"to": to}, headers=auth(who))
        assert r.status_code == 200, r.text


def test_request_becomes_unassigned_work_order(client):
    req = _create(client, urgent=True)
    assert req["step"] == "received" and req["urgent"] is True
    assert [s["step"] for s in req["steps"]] == ["received"]
    wo = client.get(f"/v1/work-orders/{req['id']}", headers=auth("ops-a")).json()
    assert (wo["status"], wo["priority"], wo["source"]) == ("CREATED", "CRITICAL", "customer")
    extras = client.get(f"/v1/work-orders/{req['id']}/customer", headers=auth("ops-a")).json()
    assert extras["urgent"] is True
    # The customer cannot use the operations endpoints.
    assert client.get(f"/v1/work-orders/{req['id']}", headers=auth("customer-a")).status_code == 404


def test_steps_follow_the_job_and_rating_after_completion(client):
    req = _create(client)
    r = client.post(
        f"/v1/work-orders/{req['id']}/assign",
        json={"team_id": None, "assignee_ids": ["u-tech-a"], "expected_version": 1},
        headers=auth("ops-a"),
    )
    assert r.status_code == 200, r.text
    assert (
        client.post(
            f"/v1/customer/requests/{req['id']}/rating", json={"stars": 5}, headers=auth("customer-a")
        ).status_code
        == 409
    )
    _move(client, req["id"], "ACCEPTED", "ON_THE_WAY", "IN_PROGRESS")
    mid = client.get(f"/v1/customer/requests/{req['id']}", headers=auth("customer-a")).json()
    assert [s["step"] for s in mid["steps"]] == ["received", "assigned", "on_the_way", "in_progress"]
    _move(client, req["id"], "PENDING_REVIEW")
    _move(client, req["id"], "COMPLETED", who="ops-a")
    rated = client.post(
        f"/v1/customer/requests/{req['id']}/rating",
        json={"stars": 4, "comment": "Hızlı geldiler"},
        headers=auth("customer-a"),
    )
    assert rated.status_code == 200 and rated.json()["rating"] == 4 and rated.json()["step"] == "completed"
    again = client.post(
        f"/v1/customer/requests/{req['id']}/rating", json={"stars": 1}, headers=auth("customer-a")
    )
    assert again.status_code == 409  # one rating per request


def test_customers_see_only_their_own_requests(client):
    req = _create(client)
    assert [r["id"] for r in client.get("/v1/customer/requests", headers=auth("customer-a")).json()] == [
        req["id"]
    ]
    assert client.get("/v1/customer/requests", headers=auth("ops-a")).status_code == 403
    assert client.get(f"/v1/customer/requests/{req['id']}", headers=auth("admin-b")).status_code == 403


def test_photos_until_the_team_leaves(client):
    req = _create(client)
    b = io.BytesIO()
    Image.new("RGB", (800, 600), (10, 20, 30)).save(b, "JPEG")
    headers = {**auth("customer-a"), "Content-Type": "image/jpeg"}
    r = client.post(f"/v1/customer/requests/{req['id']}/photos", content=b.getvalue(), headers=headers)
    assert r.status_code == 200
    [photo] = r.json()["photo_ids"]
    assert client.get(f"/v1/customer-photos/{req['id']}/{photo}", headers=auth("ops-a")).status_code == 200
    assert (
        client.get(f"/v1/customer-photos/{req['id']}/{photo}", headers=auth("customer-a")).status_code == 200
    )


def test_customer_hears_about_their_request(client, notif_repo):
    notif_repo.members["org-a"]["u-cust-a"] = "customer"
    req = _create(client)
    r = client.post(
        f"/v1/work-orders/{req['id']}/assign",
        json={"team_id": None, "assignee_ids": ["u-tech-a"], "expected_version": 1},
        headers=auth("ops-a"),
    )
    assert r.status_code == 200
    mine = [n for n in notif_repo.items if n.uid == "u-cust-a"]
    assert [n.title for n in mine] == ["Talebinize ekip atandı"]
