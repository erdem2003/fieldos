"""Team leaders see their own teams' work plus work without a team, and change only their own."""

import pytest

from tests.conftest import auth
from tests.test_work_orders import create


def _team(client, name, leader, members):
    body = {"name": name, "region": "Kadıköy", "skills": [], "leader_uid": leader, "member_uids": members}
    r = client.post("/v1/teams", json=body, headers=auth("ops-a"))
    assert r.status_code == 201, r.text
    return r.json()["id"]


@pytest.fixture
def setup(client):
    mine = _team(client, "Kadıköy-1", "u-lead-a", ["u-tech-a"])
    other = _team(client, "Üsküdar-1", None, ["u-tech-a2"])
    own = create(client, team_id=mine)
    foreign = create(client, team_id=other)
    loose = create(client)
    return {"mine": mine, "other": other, "own": own["id"], "foreign": foreign["id"], "loose": loose["id"]}


def test_lists_and_details_are_scoped(client, setup):
    listed = {w["id"] for w in client.get("/v1/work-orders", headers=auth("lead-a")).json()["items"]}
    assert listed == {setup["own"], setup["loose"]}
    assert client.get(f"/v1/work-orders/{setup['foreign']}", headers=auth("lead-a")).status_code == 404
    assert client.get("/v1/work-orders/summary", headers=auth("lead-a")).json()["open"] == 2
    # Managers still see everything.
    everything = client.get("/v1/work-orders", headers=auth("ops-a")).json()["items"]
    assert len(everything) == 3


def test_leader_assigns_only_into_own_team(client, setup):
    def assign(team):
        return client.post(
            f"/v1/work-orders/{setup['loose']}/assign",
            json={"team_id": team, "assignee_ids": [], "expected_version": 1},
            headers=auth("lead-a"),
        )

    assert assign(setup["other"]).status_code == 403
    assert assign(setup["mine"]).status_code == 200
    cancel = {"to": "CANCELLED", "reason": "Yanlış kayıt"}
    r = client.post(f"/v1/work-orders/{setup['foreign']}/transitions", json=cancel, headers=auth("lead-a"))
    assert r.status_code == 404


def test_dashboard_and_reports_are_scoped(client, setup):
    dash = client.get("/v1/dashboard", headers=auth("lead-a")).json()
    assert [c["team"]["id"] for c in dash["teams"]] == [setup["mine"]]
    assert dash["open"] == 2
    r = client.get(
        f"/v1/reports?from=2026-01-01&to=2026-01-31&team_id={setup['other']}", headers=auth("lead-a")
    )
    assert r.status_code == 403
