from datetime import datetime, timedelta
from zoneinfo import ZoneInfo

from tests.conftest import auth

LOCATION = {"address": "Moda Cd. 112", "region": "Kadıköy"}


def _team(client, name, members):
    body = {"name": name, "region": "Kadıköy", "skills": [], "leader_uid": None, "member_uids": members}
    return client.post("/v1/teams", json=body, headers=auth("ops-a")).json()


def _wo(client, team, assignees, category="Trafo"):
    body = {
        "title": "Saha işi",
        "description": "",
        "category": category,
        "priority": "HIGH",
        "location": LOCATION,
        "team_id": team,
        "assignee_ids": assignees,
    }
    r = client.post("/v1/work-orders", json=body, headers=auth("ops-a"))
    assert r.status_code == 201, r.text
    return r.json()


def _move(client, wo_id, to, who="tech-a", reason=None):
    r = client.post(
        f"/v1/work-orders/{wo_id}/transitions", json={"to": to, "reason": reason}, headers=auth(who)
    )
    assert r.status_code == 200, r.text


def _today():
    return datetime.now(ZoneInfo("Europe/Istanbul")).date()


def test_report_summary_teams_people_and_overdue(client, wo_repo):
    team = _team(client, "Kadıköy Arıza", ["u-tech-a"])
    done = _wo(client, team["id"], ["u-tech-a"])
    for to in ("ACCEPTED", "ON_THE_WAY", "IN_PROGRESS"):
        _move(client, done["id"], to)
    _move(client, done["id"], "PENDING_REVIEW", reason="Tamam")
    _move(client, done["id"], "COMPLETED", who="ops-a")
    blocked = _wo(client, team["id"], ["u-tech-a"], category="Pano")
    _move(client, blocked["id"], "ACCEPTED")
    _move(client, blocked["id"], "BLOCKED", reason="Parça yok")
    late = _wo(client, None, [], category="Pano")
    wo_repo.items[("org-a", late["id"])].sla_due_at = datetime.now().astimezone() - timedelta(hours=2)

    day = _today().isoformat()
    r = client.get(f"/v1/reports?from={day}&to={day}", headers=auth("ops-a"))
    assert r.status_code == 200, r.text
    rep = r.json()
    s = rep["summary"]
    assert (s["opened"], s["completed"], s["sla_met_pct"]) == (3, 1, 100)
    assert s["avg_response_minutes"] == 0 and s["avg_completion_minutes"] == 0
    assert rep["previous"]["opened"] == 0
    assert rep["daily"] == [{"date": day, "opened": 3, "completed": 1}]
    assert rep["teams"][0] | {"avg_completion_minutes": None} == {
        "id": team["id"],
        "name": "Kadıköy Arıza",
        "completed": 1,
        "sla_met_pct": 100,
        "avg_completion_minutes": None,
        "blocked": 1,
    }
    assert [(p["name"], p["completed"]) for p in rep["people"]] == [("Elif Demir", 1)]
    assert rep["categories"][0] == {"id": None, "name": "Pano", "count": 2}
    assert [o["id"] for o in rep["overdue"]] == [late["id"]]

    only = client.get(f"/v1/reports?from={day}&to={day}&team_id={team['id']}", headers=auth("ops-a")).json()
    assert only["summary"]["opened"] == 2 and only["overdue"] == []


def test_report_validation_and_roles(client):
    day = _today()
    assert client.get(f"/v1/reports?from={day}&to={day}", headers=auth("tech-a")).status_code == 403
    assert (
        client.get(f"/v1/reports?from={day}&to={day - timedelta(days=1)}", headers=auth("ops-a")).status_code
        == 422
    )
    assert (
        client.get(
            f"/v1/reports?from={day - timedelta(days=400)}&to={day}", headers=auth("ops-a")
        ).status_code
        == 422
    )
    rep = client.get(f"/v1/reports?from={day - timedelta(days=6)}&to={day}", headers=auth("ops-a")).json()
    assert len(rep["daily"]) == 7 and rep["summary"]["sla_met_pct"] is None
