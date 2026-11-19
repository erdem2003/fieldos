"""Warehouses and stock (Figma: Depo ve stok)."""

from concurrent.futures import ThreadPoolExecutor

import pytest

from app.modules.stock.service import level_status
from tests.conftest import auth

LOCATION = {"address": "Moda Cd. 112", "region": "Kadıköy"}


@pytest.fixture
def setup(client):
    """Main depot, a team with Elif (tech-a), its van, two items with critical levels, a work order."""
    team = client.post(
        "/v1/teams",
        json={
            "name": "Kadıköy Arıza",
            "region": "Kadıköy",
            "skills": [],
            "leader_uid": "u-lead-a",
            "member_uids": ["u-tech-a"],
        },
        headers=auth("ops-a"),
    ).json()
    client.post("/v1/vehicles", json={"plate": "34 FOS 101", "team_id": team["id"]}, headers=auth("ops-a"))
    client.post("/v1/vehicles", json={"plate": "34 FOS 207"}, headers=auth("ops-a"))
    main = client.post(
        "/v1/stock/warehouses",
        json={"name": "Merkez Depo", "kind": "main", "manager_uid": "u-admin-a"},
        headers=auth("ops-a"),
    )
    assert main.status_code == 201, main.text
    main = main.json()
    whs = client.get("/v1/stock/warehouses", headers=auth("ops-a")).json()
    van = next(w for w in whs if w["name"] == "34 FOS 101")
    other_van = next(w for w in whs if w["name"] == "34 FOS 207")
    kesici = client.post(
        "/v1/stock/items",
        json={
            "code": "ksc-016",
            "name": "Kesici 16A C tipi",
            "category": "Kesici",
            "unit": "adet",
            "unit_price": 185,
            "min_levels": {main["id"]: 8, van["id"]: 2},
        },
        headers=auth("ops-a"),
    )
    assert kesici.status_code == 201, kesici.text
    bant = client.post(
        "/v1/stock/items",
        json={"code": "BNT-019", "name": "İzole bant", "unit": "rulo", "unit_price": 35},
        headers=auth("ops-a"),
    ).json()
    r = client.post(
        "/v1/stock/moves",
        json={
            "kind": "receipt",
            "warehouse_id": main["id"],
            "doc_no": "İrsaliye 4471",
            "lines": [
                {"item_id": kesici.json()["id"], "qty": 20, "unit_price": 185},
                {"item_id": bant["id"], "qty": 25},
            ],
        },
        headers=auth("ops-a"),
    )
    assert r.status_code == 201, r.text
    wo = client.post(
        "/v1/work-orders",
        json={
            "title": "Kesici değişimi",
            "description": "",
            "category": "Trafo",
            "priority": "MEDIUM",
            "location": LOCATION,
            "team_id": team["id"],
            "assignee_ids": ["u-tech-a"],
        },
        headers=auth("ops-a"),
    ).json()
    return {
        "team": team,
        "main": main,
        "van": van,
        "other_van": other_van,
        "kesici": kesici.json(),
        "bant": bant,
        "wo": wo,
    }


def levels(client, who="ops-a"):
    return {i["code"]: i for i in client.get("/v1/stock/items", headers=auth(who)).json()}


def test_level_status_rules():
    assert level_status(0, 8) == "empty"
    assert level_status(6, 8) == "critical"
    assert level_status(9, 8) == "low"
    assert level_status(20, 8) == "ok"
    assert level_status(5, None) == "none"


def test_vehicle_warehouses_are_created_and_code_is_unique(client, setup):
    whs = client.get("/v1/stock/warehouses", headers=auth("ops-a")).json()
    kinds = sorted(w["kind"] for w in whs)
    assert kinds == ["main", "vehicle", "vehicle"]
    assert setup["kesici"]["code"] == "KSC-016"
    dup = client.post("/v1/stock/items", json={"code": "KSC-016", "name": "X"}, headers=auth("ops-a"))
    assert dup.status_code == 409
    main = next(w for w in whs if w["kind"] == "main")
    assert main["value"] == 20 * 185 + 25 * 35 and main["items"] == 2


def test_technician_sees_depot_and_own_van_only(client, setup):
    names = {w["name"] for w in client.get("/v1/stock/warehouses", headers=auth("tech-a")).json()}
    assert names == {"Merkez Depo", "34 FOS 101"}
    assert (
        client.post("/v1/stock/items", json={"code": "A1", "name": "A"}, headers=auth("tech-a")).status_code
        == 403
    )
    r = client.post(
        "/v1/stock/moves",
        json={
            "kind": "receipt",
            "warehouse_id": setup["main"]["id"],
            "lines": [{"item_id": setup["bant"]["id"], "qty": 1}],
        },
        headers=auth("tech-a"),
    )
    assert r.status_code == 403


def test_request_approve_deliver_then_use_on_work_order(client, setup, notif_repo):
    k, van = setup["kesici"], setup["van"]
    req = client.post(
        "/v1/stock/requests",
        json={
            "source_warehouse_id": setup["main"]["id"],
            "work_order_id": setup["wo"]["id"],
            "lines": [{"item_id": k["id"], "qty": 5}, {"item_id": setup["bant"]["id"], "qty": 3}],
        },
        headers=auth("tech-a"),
    )
    assert req.status_code == 201, req.text
    req = req.json()
    assert req["number"] == "T-0001" and req["target_wh"] == van["id"]
    # The technician sees only their own requests and cannot approve.
    assert len(client.get("/v1/stock/requests", headers=auth("tech-a")).json()) == 1
    assert (
        client.post(
            f"/v1/stock/requests/{req['id']}/decision", json={"approve": True}, headers=auth("tech-a")
        ).status_code
        == 403
    )
    # Partly approved and delivered: 4 of 5 kesici, all bant.
    d = client.post(
        f"/v1/stock/requests/{req['id']}/decision",
        json={"approve": True, "deliver": True, "lines": [{"item_id": k["id"], "qty": 4}]},
        headers=auth("ops-a"),
    )
    assert d.status_code == 200, d.text
    assert d.json()["status"] == "delivered"
    lv = levels(client)["KSC-016"]["levels"]
    assert lv[setup["main"]["id"]] == 16 and lv[van["id"]] == 4
    # Used on the job, out of the van.
    u = client.post(
        f"/v1/work-orders/{setup['wo']['id']}/materials",
        json={"lines": [{"item_id": k["id"], "qty": 3}]},
        headers=auth("tech-a"),
    )
    assert u.status_code == 201, u.text
    assert u.json() == [
        {
            "item_id": k["id"],
            "name": "Kesici 16A C tipi",
            "unit": "adet",
            "qty": 3,
            "unit_price": 185,
            "warehouse_id": van["id"],
        }
    ]
    assert levels(client)["KSC-016"]["levels"][van["id"]] == 1
    # Van fell below its critical level (2): the manager is told once.
    sent = [n for n in notif_repo.items if n.type == "stock_low"]
    assert sent and {n.uid for n in sent} >= {"u-admin-a"}
    client.post(
        f"/v1/work-orders/{setup['wo']['id']}/materials",
        json={"lines": [{"item_id": k["id"], "qty": 1}]},
        headers=auth("tech-a"),
    )
    assert len([n for n in notif_repo.items if n.type == "stock_low"]) == len(sent)
    # More than the van holds is refused.
    over = client.post(
        f"/v1/work-orders/{setup['wo']['id']}/materials",
        json={"lines": [{"item_id": k["id"], "qty": 1}]},
        headers=auth("tech-a"),
    )
    assert over.status_code == 409 and over.json()["detail"]["code"] == "insufficient"
    assert over.json()["detail"]["available"] == 0


def test_approver_corrects_used_amounts(client, setup):
    k, van, wo = setup["kesici"], setup["van"], setup["wo"]
    client.post(
        "/v1/stock/moves",
        json={
            "kind": "transfer",
            "warehouse_id": setup["main"]["id"],
            "to_warehouse_id": van["id"],
            "lines": [{"item_id": k["id"], "qty": 5}],
        },
        headers=auth("ops-a"),
    )
    client.post(
        f"/v1/work-orders/{wo['id']}/materials",
        json={"lines": [{"item_id": k["id"], "qty": 4}]},
        headers=auth("tech-a"),
    )
    assert (
        client.put(
            f"/v1/work-orders/{wo['id']}/materials", json={"lines": []}, headers=auth("tech-a")
        ).status_code
        == 403
    )
    r = client.put(
        f"/v1/work-orders/{wo['id']}/materials",
        json={"lines": [{"item_id": k["id"], "qty": 2}]},
        headers=auth("ops-a"),
    )
    assert r.status_code == 200 and r.json()[0]["qty"] == 2
    assert levels(client)["KSC-016"]["levels"][van["id"]] == 3  # 2 went back to the van


def test_count_transfer_and_validation(client, setup):
    main, k = setup["main"], setup["kesici"]
    c = client.post(
        "/v1/stock/moves",
        json={"kind": "count", "warehouse_id": main["id"], "lines": [{"item_id": k["id"], "qty": 18}]},
        headers=auth("ops-a"),
    )
    assert c.status_code == 201 and c.json()[0]["kind"] == "count" and c.json()[0]["qty"] == 2
    assert levels(client)["KSC-016"]["levels"][main["id"]] == 18
    bad = client.post(
        "/v1/stock/moves",
        json={
            "kind": "transfer",
            "warehouse_id": main["id"],
            "to_warehouse_id": main["id"],
            "lines": [{"item_id": k["id"], "qty": 1}],
        },
        headers=auth("ops-a"),
    )
    assert bad.status_code == 422
    big = client.post(
        "/v1/stock/moves",
        json={"kind": "issue", "warehouse_id": main["id"], "lines": [{"item_id": k["id"], "qty": 100}]},
        headers=auth("ops-a"),
    )
    assert big.status_code == 409
    assert (
        client.post(
            "/v1/stock/items", json={"code": "X1", "name": "X", "unit": "ton"}, headers=auth("ops-a")
        ).status_code
        == 422
    )


def test_parallel_takes_cannot_go_below_zero(client, setup):
    main, b = setup["main"], setup["bant"]

    def take(_):
        return client.post(
            "/v1/stock/moves",
            json={"kind": "issue", "warehouse_id": main["id"], "lines": [{"item_id": b["id"], "qty": 4}]},
            headers=auth("ops-a"),
        ).status_code

    with ThreadPoolExecutor(8) as pool:
        codes = list(pool.map(take, range(8)))
    assert codes.count(201) == 6 and codes.count(409) == 2  # 25 rulo: six takes of 4 fit
    assert levels(client)["BNT-019"]["levels"][main["id"]] == 1


def test_reject_cancel_and_summary_and_consumption(client, setup):
    k = setup["kesici"]
    def mk():
        return client.post(
            "/v1/stock/requests",
            json={"source_warehouse_id": setup["main"]["id"], "lines": [{"item_id": k["id"], "qty": 1}]},
            headers=auth("tech-a"),
        ).json()
    a, b = mk(), mk()
    assert b["number"] == "T-0002"
    assert (
        client.post(
            f"/v1/stock/requests/{a['id']}/decision",
            json={"approve": False, "note": "Stok yok"},
            headers=auth("ops-a"),
        ).json()["status"]
        == "rejected"
    )
    assert (
        client.post(f"/v1/stock/requests/{b['id']}/cancel", headers=auth("tech-a")).json()["status"]
        == "cancelled"
    )
    assert client.post(f"/v1/stock/requests/{b['id']}/cancel", headers=auth("tech-a")).status_code == 409
    client.post(
        "/v1/stock/moves",
        json={
            "kind": "transfer",
            "warehouse_id": setup["main"]["id"],
            "to_warehouse_id": setup["van"]["id"],
            "lines": [{"item_id": k["id"], "qty": 3}],
        },
        headers=auth("ops-a"),
    )
    client.post(
        f"/v1/work-orders/{setup['wo']['id']}/materials",
        json={"lines": [{"item_id": k["id"], "qty": 2}]},
        headers=auth("tech-a"),
    )
    s = client.get("/v1/stock/summary", headers=auth("ops-a")).json()
    assert s["month_consumption"] == 370 and s["pending_requests"] == 0
    rows = client.get("/v1/stock/consumption?group=team", headers=auth("ops-a")).json()
    assert rows[0]["label"] == "Kadıköy Arıza" and rows[0]["value"] == 370 and rows[0]["work_orders"] == 1
    csv = client.get("/v1/stock/consumption.csv", headers=auth("ops-a"))
    assert csv.status_code == 200 and "Kesici 16A C tipi" in csv.content.decode("utf-8-sig")
    assert client.get("/v1/stock/consumption", headers=auth("tech-a")).status_code == 403
    assert client.get("/v1/stock/summary", headers=auth("tech-a")).json()["month_consumption"] == 0


def test_other_company_and_customer_are_kept_out(client, setup):
    assert client.get("/v1/stock/items", headers=auth("admin-b")).json() == []
    assert client.get(f"/v1/stock/items/{setup['kesici']['id']}", headers=auth("admin-b")).status_code == 404
    assert client.get("/v1/stock/items", headers=auth("customer-a")).status_code == 403
