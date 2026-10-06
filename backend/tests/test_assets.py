from datetime import date

from app.modules.assets.service import add_months
from tests.conftest import auth

ASSET = {
    "name": "Trafo TM-14 Moda",
    "category": "Trafo",
    "serial": "SN 4471-2290",
    "address": "Moda Cd. 112",
    "region": "Kadıköy",
    "installed_at": "2019-03-12",
    "maintenance_interval_months": 6,
    "next_maintenance_at": "2026-11-14",
}


def _create(client, **over):
    r = client.post("/v1/assets", json={**ASSET, **over}, headers=auth("ops-a"))
    assert r.status_code == 201, r.text
    return r.json()


def _move(client, wo_id, to, who="ops-a", reason=None):
    r = client.post(
        f"/v1/work-orders/{wo_id}/transitions", json={"to": to, "reason": reason}, headers=auth(who)
    )
    assert r.status_code == 200, r.text


def test_create_list_and_scan_by_code(client):
    a = _create(client)
    assert a["code"].startswith("A-") and len(a["code"]) == 7 and a["status"] == "active"
    listed = client.get("/v1/assets", headers=auth("tech-a")).json()
    assert [x["name"] for x in listed] == ["Trafo TM-14 Moda"]
    for code in (a["code"], a["code"].lower(), f"fieldos:asset:{a['code']}"):
        r = client.get(f"/v1/assets/by-code/{code}", headers=auth("tech-a"))
        assert r.status_code == 200 and r.json()["asset"]["id"] == a["id"]
    assert client.get("/v1/assets/by-code/A-ZZZZZ", headers=auth("tech-a")).status_code == 404
    assert client.get("/v1/assets", headers=auth("admin-b")).json() == []  # other organization


def test_only_managers_edit_and_validation(client):
    assert client.post("/v1/assets", json=ASSET, headers=auth("tech-a")).status_code == 403
    assert (
        client.post("/v1/assets", json={**ASSET, "status": "broken"}, headers=auth("ops-a")).status_code
        == 422
    )
    assert (
        client.post(
            "/v1/assets", json={**ASSET, "maintenance_interval_months": 0}, headers=auth("ops-a")
        ).status_code
        == 422
    )
    a = _create(client, next_maintenance_at=None, installed_at="2026-01-31", maintenance_interval_months=1)
    assert a["next_maintenance_at"] == "2026-02-28"  # derived from installation, end of month clamped
    r = client.put(f"/v1/assets/{a['id']}", json={**ASSET, "status": "inactive"}, headers=auth("ops-a"))
    assert r.status_code == 200 and r.json()["status"] == "inactive" and r.json()["code"] == a["code"]
    cats = client.put(
        "/v1/asset-categories", json={"categories": [" Trafo", "Pano", "Trafo", ""]}, headers=auth("ops-a")
    )
    assert cats.json()["categories"] == ["Trafo", "Pano"]
    assert client.get("/v1/asset-categories", headers=auth("tech-a")).json()["categories"] == [
        "Trafo",
        "Pano",
    ]


def test_completing_maintenance_moves_the_next_date(client):
    a = _create(client)
    r = client.post(f"/v1/assets/{a['id']}/maintenance", headers=auth("ops-a"))
    assert r.status_code == 201, r.text
    wo = r.json()
    assert wo["asset_id"] == a["id"] and wo["status"] == "CREATED" and wo["category"] == "Bakım"
    assert (
        client.post(f"/v1/assets/{a['id']}/maintenance", headers=auth("ops-a")).status_code == 409
    )  # one at a time

    r = client.post(
        f"/v1/work-orders/{wo['id']}/assign",
        json={"team_id": None, "assignee_ids": ["u-tech-a"], "expected_version": wo["version"]},
        headers=auth("ops-a"),
    )
    assert r.status_code == 200, r.text
    for to in ("ACCEPTED", "ON_THE_WAY", "IN_PROGRESS"):
        _move(client, wo["id"], to, who="tech-a")
    _move(client, wo["id"], "PENDING_REVIEW", who="tech-a", reason="Bakım yapıldı")
    _move(client, wo["id"], "COMPLETED")

    detail = client.get(f"/v1/assets/{a['id']}", headers=auth("ops-a")).json()
    today = date.today()
    assert detail["asset"]["last_maintenance_at"] == today.isoformat()
    assert detail["asset"]["next_maintenance_at"] == add_months(today, 6).isoformat()
    assert detail["asset"]["pending_maintenance_work_order_id"] is None
    assert [w["id"] for w in detail["work_orders"]] == [wo["id"]]


def test_technician_reports_a_fault(client):
    a = _create(client)
    r = client.post(
        f"/v1/assets/{a['id']}/faults",
        json={"description": "Yanık kokusu", "urgent": True},
        headers=auth("tech-a"),
    )
    assert r.status_code == 201, r.text
    wo = r.json()
    assert (wo["status"], wo["priority"], wo["asset_id"], wo["assignee_ids"]) == (
        "CREATED",
        "CRITICAL",
        a["id"],
        [],
    )
    detail = client.get(f"/v1/assets/{a['id']}", headers=auth("tech-a")).json()
    assert detail["asset"]["status"] == "faulty" and detail["asset"]["open_work_orders"] == 1
    # Field roles still cannot create ordinary work orders.
    body = {
        "title": "Pano arızası",
        "description": "",
        "category": "Trafo",
        "priority": "LOW",
        "location": {"address": "Moda Cd. 112", "region": "Kadıköy"},
    }
    assert client.post("/v1/work-orders", json=body, headers=auth("tech-a")).status_code == 403
    assert (
        client.post(
            f"/v1/assets/{a['id']}/faults", json={"description": " "}, headers=auth("tech-a")
        ).status_code
        == 422
    )
    assert client.get("/v1/assets", headers=auth("customer-a")).status_code == 403
