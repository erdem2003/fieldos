from datetime import UTC, datetime, timedelta

from tests.conftest import auth

LOCATION = {"address": "Moda Cd. 112", "region": "Kadıköy"}


def _team(client, name, region, members):
    body = {"name": name, "region": region, "skills": [], "leader_uid": None, "member_uids": members}
    return client.post("/v1/teams", json=body, headers=auth("ops-a")).json()


def _wo(client, title, priority="MEDIUM", team=None, assignees=()):
    body = {
        "title": title,
        "description": "",
        "category": "Trafo",
        "priority": priority,
        "location": LOCATION,
    }
    if team:
        body["team_id"] = team
    body["assignee_ids"] = list(assignees)
    r = client.post("/v1/work-orders", json=body, headers=auth("ops-a"))
    assert r.status_code == 201, r.text
    return r.json()


def _move(client, wo_id, to, who="tech-a", reason=None):
    r = client.post(
        f"/v1/work-orders/{wo_id}/transitions", json={"to": to, "reason": reason}, headers=auth(who)
    )
    assert r.status_code == 200, r.text


def test_dashboard_kpis_cards_and_pending(client):
    busy = _team(client, "Kadıköy Arıza", "Kadıköy", ["u-tech-a"])
    idle = _team(client, "Kadıköy Bakım", "Kadıköy", ["u-tech-a2"])

    working = _wo(client, "Trafo arızası", "CRITICAL", busy["id"], ["u-tech-a"])
    for to in ("ACCEPTED", "ON_THE_WAY", "IN_PROGRESS"):
        _move(client, working["id"], to)
    stuck = _wo(client, "Pano", "HIGH", busy["id"], ["u-tech-a"])
    _move(client, stuck["id"], "ACCEPTED")
    _move(client, stuck["id"], "BLOCKED", reason="Bina kapalı")
    done = _wo(client, "Aydınlatma", "LOW", idle["id"], ["u-tech-a2"])
    for to in ("ACCEPTED", "ON_THE_WAY", "IN_PROGRESS", "PENDING_REVIEW"):
        _move(client, done["id"], to, who="tech-a2")
    assert (
        client.post(
            f"/v1/work-orders/{done['id']}/transitions", json={"to": "COMPLETED"}, headers=auth("ops-a")
        ).status_code
        == 200
    )
    unassigned = _wo(client, "Kesinti — 3 sokak", "CRITICAL")

    r = client.get("/v1/dashboard", headers=auth("ops-a"))
    assert r.status_code == 200, r.text
    d = r.json()
    assert (d["open"], d["completed"], d["teams_total"], d["teams_in_field"], d["teams_available"]) == (
        3,
        1,
        2,
        1,
        1,
    )
    assert d["completed_today"] == 1
    assert d["sla_risk"] == 0  # default SLAs (critical 4 h) are outside the 2 h risk window
    assert d["avg_response_minutes"] == 0

    cards = {c["team"]["name"]: c for c in d["teams"]}
    assert cards["Kadıköy Arıza"]["state"] == "blocked"  # a blocked job represents the team
    assert cards["Kadıköy Arıza"]["current"]["id"] == stuck["id"]
    assert (cards["Kadıköy Bakım"]["state"], cards["Kadıköy Bakım"]["done_today"]) == ("available", 1)
    assert [c["team"]["name"] for c in d["teams"]][0] == "Kadıköy Bakım"  # least loaded first

    kinds = [(p["kind"], p["work_order"]["id"]) for p in d["pending"]]
    assert kinds == [("unassigned", unassigned["id"]), ("blocked", stuck["id"])]
    assert d["pending"][0]["suggested_team"]["name"] == "Kadıköy Bakım"
    assert d["pending"][1]["reason"] == "Bina kapalı"


def test_dashboard_roles_and_period(client):
    assert client.get("/v1/dashboard", headers=auth("tech-a")).status_code == 403
    assert client.get("/v1/dashboard?period=1y", headers=auth("ops-a")).status_code == 422
    d = client.get("/v1/dashboard?period=7d", headers=auth("ops-a")).json()
    assert d["period"] == "7d" and d["open"] == 0 and d["avg_response_minutes"] is None
    assert d["user_name"] == ""  # ops-a is not in the workforce fixture


def test_accept_and_complete_timestamps(client, wo_repo):
    wo = _wo(client, "Sayaç", team=None, assignees=["u-tech-a"])
    _move(client, wo["id"], "ACCEPTED")
    stored = wo_repo.items[("org-a", wo["id"])]
    assert stored.accepted_at is not None and stored.completed_at is None
    assert datetime.now(UTC) - stored.accepted_at < timedelta(minutes=1)


def test_approvals_lists_every_decision_with_context(client):
    east = _team(client, "Ataşehir Sayaç", "Kadıköy", ["u-tech-a"])
    west = _team(client, "Kadıköy Bakım", "Kadıköy", ["u-tech-a2"])

    review = _wo(client, "Kablo arızası", "HIGH", west["id"], ["u-tech-a2"])
    for to in ("ACCEPTED", "ON_THE_WAY", "IN_PROGRESS"):
        _move(client, review["id"], to, who="tech-a2")
    _move(client, review["id"], "PENDING_REVIEW", who="tech-a2", reason="Sigorta değişti")
    blocked = _wo(client, "Trafo", "CRITICAL", west["id"], ["u-tech-a2"])
    _move(client, blocked["id"], "ACCEPTED", who="tech-a2")
    _move(client, blocked["id"], "ON_THE_WAY", who="tech-a2")
    _move(client, blocked["id"], "BLOCKED", who="tech-a2", reason="Parça yok")
    rejected = _wo(client, "Sayaç değişimi", "MEDIUM", east["id"], ["u-tech-a"])
    _move(client, rejected["id"], "REJECTED", reason="Bölge dışı")
    unassigned = _wo(client, "Kesinti", "LOW")

    r = client.get("/v1/approvals", headers=auth("ops-a"))
    assert r.status_code == 200, r.text
    a = r.json()
    assert a["counts"] == {"all": 4, "review": 1, "blocked": 1, "unassigned": 2}
    by_id = {i["work_order"]["id"]: i for i in a["items"]}
    assert by_id[review["id"]]["kind"] == "review" and by_id[review["id"]]["reason"] == "Sigorta değişti"
    assert by_id[review["id"]]["reason_by"] == "u-tech-a2" and by_id[review["id"]]["since"]
    assert (by_id[blocked["id"]]["kind"], by_id[blocked["id"]]["resume_to"]) == ("blocked", "ON_THE_WAY")
    rej = by_id[rejected["id"]]
    assert (rej["kind"], rej["reason"]) == ("rejected", "Bölge dışı")
    assert rej["suggested_team"]["name"] == "Kadıköy Bakım"  # the team that rejected is not suggested
    assert by_id[unassigned["id"]]["kind"] == "unassigned"
    # Most urgent first: unassigned/rejected critical-high, then blocked, then review, then the rest.
    assert [i["kind"] for i in a["items"]] == ["blocked", "review", "rejected", "unassigned"]

    assert client.get("/v1/approvals", headers=auth("tech-a")).status_code == 403


def test_blocked_work_resumes_where_it_stopped_and_send_back_needs_a_note(client):
    wo = _wo(client, "Pano", "HIGH", None, ["u-tech-a"])
    _move(client, wo["id"], "ACCEPTED")
    _move(client, wo["id"], "BLOCKED", reason="Bina kapalı")
    _move(client, wo["id"], "ACCEPTED", who="ops-a")
    for to in ("ON_THE_WAY", "IN_PROGRESS", "PENDING_REVIEW"):
        _move(client, wo["id"], to)
    r = client.post(
        f"/v1/work-orders/{wo['id']}/transitions", json={"to": "IN_PROGRESS"}, headers=auth("ops-a")
    )
    assert r.status_code == 422
    _move(client, wo["id"], "IN_PROGRESS", who="ops-a", reason="Fotoğraf eksik")


def test_upkeep_counts_assets_and_vehicles(client):
    from datetime import date, timedelta

    day = lambda n: str(date.today() + timedelta(days=n))  # noqa: E731
    asset = {"name": "Trafo", "category": "Trafo", "next_maintenance_at": day(-2)}
    assert client.post("/v1/assets", json=asset, headers=auth("ops-a")).status_code == 201
    asset = {**asset, "name": "Pano", "next_maintenance_at": day(5)}
    assert client.post("/v1/assets", json=asset, headers=auth("ops-a")).status_code == 201
    car = {"plate": "34 FOS 1", "insurance_until": day(-1)}
    assert client.post("/v1/vehicles", json=car, headers=auth("ops-a")).status_code == 201
    upkeep = client.get("/v1/dashboard", headers=auth("ops-a")).json()["upkeep"]
    assert upkeep == {"assets_overdue": 1, "assets_due": 1, "vehicles_overdue": 1, "vehicles_due": 0}
