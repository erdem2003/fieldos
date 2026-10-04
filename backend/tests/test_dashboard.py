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
