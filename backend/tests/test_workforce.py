from tests.conftest import auth

TEAM = {
    "name": "Kadıköy-2",
    "region": "Kadıköy",
    "skills": ["Trafo"],
    "leader_uid": "u-tech-a",
    "member_uids": [],
}


def test_create_and_list_teams_ordered_by_load(client, wf_repo):
    a = client.post("/v1/teams", json=TEAM, headers=auth("ops-a"))
    assert a.status_code == 201
    assert a.json()["member_uids"] == ["u-tech-a"]  # leader is always a member
    b = client.post(
        "/v1/teams", json={**TEAM, "name": "Kadıköy-1", "leader_uid": None}, headers=auth("ops-a")
    )
    wf_repo.load = {"org-a": {a.json()["id"]: 3}}
    teams = client.get("/v1/teams", headers=auth("ops-a")).json()
    assert [t["name"] for t in teams] == ["Kadıköy-1", "Kadıköy-2"]
    assert teams[1]["active_work_orders"] == 3
    assert b.status_code == 201


def test_duplicate_team_name_conflicts(client):
    client.post("/v1/teams", json=TEAM, headers=auth("ops-a"))
    assert (
        client.post("/v1/teams", json={**TEAM, "name": "kadıköy-2"}, headers=auth("ops-a")).status_code == 409
    )


def test_team_members_must_belong_to_org(client):
    r = client.post("/v1/teams", json={**TEAM, "member_uids": ["u-admin-b"]}, headers=auth("ops-a"))
    assert r.status_code == 422


def test_technician_can_read_but_not_manage(client):
    assert client.post("/v1/teams", json=TEAM, headers=auth("tech-a")).status_code == 403
    assert client.get("/v1/members", headers=auth("tech-a")).status_code == 200
    assert client.get("/v1/members", headers=auth("customer-a")).status_code == 403


def test_members_are_tenant_scoped(client):
    names = [m["display_name"] for m in client.get("/v1/members", headers=auth("ops-a")).json()]
    assert names == ["Selin Kaya", "Elif Demir", "Can Şahin"]
    assert client.get("/v1/members", headers=auth("admin-b")).json() == []
