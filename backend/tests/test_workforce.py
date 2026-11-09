from datetime import UTC, datetime, timedelta

import pytest

from app.modules.workforce.service import (
    ActiveWork,
    AvailabilityMode,
    MemberView,
    Presence,
    Shift,
    WorkSummary,
    on_shift,
    presence,
)
from tests.conftest import auth

TEAM = {
    "name": "Kadıköy-2",
    "region": "Kadıköy",
    "skills": ["Trafo"],
    "leader_uid": "u-tech-a",
    "member_uids": [],
}
WEEKDAYS = [Shift("08:00", "17:00")] * 5 + [Shift("09:00", "13:00"), None]


@pytest.fixture(autouse=True)
def skills(wf_repo):
    wf_repo.set_skills("org-a", ["Kablo", "OG şebeke", "Trafo"])


def test_create_and_list_teams_ordered_by_load(client, wf_repo):
    a = client.post("/v1/teams", json=TEAM, headers=auth("ops-a"))
    assert a.status_code == 201
    assert a.json()["member_uids"] == ["u-tech-a"]  # leader is always a member
    b = client.post(
        "/v1/teams", json={**TEAM, "name": "Kadıköy-1", "leader_uid": None}, headers=auth("ops-a")
    )
    wf_repo.work = {"org-a": [ActiveWork(a.json()["id"], [], "ASSIGNED")] * 3}
    teams = client.get("/v1/teams", headers=auth("ops-a")).json()
    assert [t["name"] for t in teams] == ["Kadıköy-1", "Kadıköy-2"]
    assert teams[1]["active_work_orders"] == 3
    assert b.status_code == 201


def test_duplicate_team_name_conflicts(client):
    client.post("/v1/teams", json=TEAM, headers=auth("ops-a"))
    r = client.post("/v1/teams", json={**TEAM, "name": "kadıköy-2"}, headers=auth("ops-a"))
    assert r.status_code == 409


def test_team_members_must_belong_to_org(client):
    r = client.post("/v1/teams", json={**TEAM, "member_uids": ["u-admin-b"]}, headers=auth("ops-a"))
    assert r.status_code == 422


def test_team_skills_must_come_from_org_list(client):
    r = client.post("/v1/teams", json={**TEAM, "skills": ["Uçak bakımı"]}, headers=auth("ops-a"))
    assert r.status_code == 422


def test_selecting_member_moves_them_from_old_team(client):
    old = client.post("/v1/teams", json=TEAM, headers=auth("ops-a")).json()
    new = client.post(
        "/v1/teams",
        json={**TEAM, "name": "Üsküdar", "leader_uid": None, "member_uids": ["u-tech-a", "u-tech-a2"]},
        headers=auth("ops-a"),
    ).json()
    teams = {t["id"]: t for t in client.get("/v1/teams", headers=auth("ops-a")).json()}
    assert teams[old["id"]]["member_uids"] == []
    assert teams[old["id"]]["leader_uid"] is None  # the leader left
    assert teams[new["id"]]["member_uids"] == ["u-tech-a", "u-tech-a2"]


def test_update_team(client):
    t = client.post("/v1/teams", json=TEAM, headers=auth("ops-a")).json()
    r = client.put(
        f"/v1/teams/{t['id']}",
        json={**TEAM, "name": "Kadıköy Arıza", "skills": ["Kablo"]},
        headers=auth("ops-a"),
    )
    assert r.status_code == 200 and r.json()["name"] == "Kadıköy Arıza"
    assert client.put("/v1/teams/nope", json=TEAM, headers=auth("ops-a")).status_code == 404
    assert client.put(f"/v1/teams/{t['id']}", json=TEAM, headers=auth("tech-a")).status_code == 403


def test_technician_can_read_but_not_manage(client):
    assert client.post("/v1/teams", json=TEAM, headers=auth("tech-a")).status_code == 403
    assert client.get("/v1/members", headers=auth("tech-a")).status_code == 200
    assert client.get("/v1/members", headers=auth("customer-a")).status_code == 403
    assert client.put("/v1/skills", json={"skills": ["x"]}, headers=auth("tech-a")).status_code == 403
    assert (
        client.patch("/v1/members/u-tech-a", json={"skills": []}, headers=auth("tech-a")).status_code == 403
    )


def test_members_are_tenant_scoped(client):
    names = [m["display_name"] for m in client.get("/v1/members", headers=auth("ops-a")).json()]
    assert names == ["Can Şahin", "Elif Demir", "Murat Kaya", "Selin Kaya"]
    assert client.get("/v1/members", headers=auth("admin-b")).json() == []
    assert client.get("/v1/members/u-tech-a", headers=auth("admin-b")).status_code == 404


def test_skill_list_is_cleaned_and_sorted(client):
    r = client.put(
        "/v1/skills", json={"skills": [" Sayaç", "AG şebeke", "Sayaç", ""]}, headers=auth("admin-a")
    )
    assert r.json() == ["AG şebeke", "Sayaç"]
    assert client.get("/v1/skills", headers=auth("tech-a")).json() == ["AG şebeke", "Sayaç"]


def test_member_profile_update_and_presence(client, wf_repo):
    team = client.post("/v1/teams", json=TEAM, headers=auth("ops-a")).json()
    wf_repo.work = {"org-a": [ActiveWork(team["id"], ["u-tech-a"], "IN_PROGRESS")]}
    schedule = [{"start": "00:00", "end": "24:00"}] * 7  # always on shift, independent of test time
    r = client.patch(
        "/v1/members/u-tech-a", json={"skills": ["Trafo"], "schedule": schedule}, headers=auth("ops-a")
    )
    assert r.status_code == 200
    m = r.json()
    assert (m["skills"], m["team_id"], m["active_work_orders"], m["presence"]) == (
        ["Trafo"],
        team["id"],
        1,
        Presence.IN_FIELD,
    )
    until = (datetime.now(UTC) + timedelta(days=3)).isoformat()
    r = client.patch(
        "/v1/members/u-tech-a",
        json={"availability": "leave", "availability_until": until},
        headers=auth("ops-a"),
    )
    assert r.json()["presence"] == Presence.ON_LEAVE


@pytest.mark.parametrize(
    "body",
    [
        {"skills": ["Bilinmeyen"]},
        {"schedule": [{"start": "08:00", "end": "17:00"}]},  # must be 7 days
        {"schedule": [{"start": "25:00", "end": "17:00"}] * 7},
        {"availability": "vacation"},
    ],
)
def test_member_update_validation(client, body):
    assert client.patch("/v1/members/u-tech-a", json=body, headers=auth("ops-a")).status_code == 422


def test_member_detail_week_stats(client, wf_repo):
    now = datetime.now(UTC)
    done = WorkSummary(
        "w1", "WO-0001", "Trafo", "COMPLETED", now - timedelta(hours=3), now, now + timedelta(hours=1)
    )
    late = WorkSummary(
        "w2", "WO-0002", "Kablo", "COMPLETED", now - timedelta(hours=1), now, now - timedelta(minutes=5)
    )
    wf_repo.history = {("org-a", "u-tech-a"): [done, late]}
    d = client.get("/v1/members/u-tech-a", headers=auth("tech-a")).json()
    assert d["week"]["completed"] == 2
    assert d["week"]["avg_completion_minutes"] == 120
    assert d["week"]["sla_met_ratio"] == 0.5
    assert [h["number"] for h in d["history"]] == ["WO-0001", "WO-0002"]


def _local(day: int, hh: int, mm: int = 0) -> datetime:
    # 2026-10-05 is a Monday.
    return datetime(2026, 10, 5 + day, hh, mm)


def test_on_shift_rules():
    assert on_shift([], _local(6, 3))  # no schedule: always on shift
    assert on_shift(WEEKDAYS, _local(0, 9))
    assert not on_shift(WEEKDAYS, _local(0, 17))
    assert not on_shift(WEEKDAYS, _local(6, 10))  # Sunday off
    night = [Shift("22:00", "06:00")] + [None] * 6
    assert on_shift(night, _local(0, 23))
    assert on_shift(night, _local(1, 5))  # Tuesday morning: Monday's night shift
    assert not on_shift(night, _local(1, 7))


def test_leave_expires():
    m = MemberView("u", "U", None, "field_technician", availability=AvailabilityMode.SICK)
    m.availability_until = datetime(2026, 10, 6, tzinfo=UTC)
    assert presence(m, datetime(2026, 10, 5, 12, tzinfo=UTC), in_field=False) == Presence.SICK
    assert presence(m, datetime(2026, 10, 7, 12, tzinfo=UTC), in_field=False) == Presence.AVAILABLE


def test_delete_team_only_without_open_work(client, wf_repo):
    from app.modules.vehicles.api import get_service as vehicles
    from app.modules.vehicles.service import Vehicle

    team = client.post("/v1/teams", json=TEAM, headers=auth("ops-a")).json()
    vehicles().repo.save(Vehicle("v1", "org-a", "34 FOS 101", team_id=team["id"]))
    wf_repo.work = {"org-a": [ActiveWork(team["id"], [], "ASSIGNED")]}
    r = client.delete(f"/v1/teams/{team['id']}", headers=auth("ops-a"))
    assert r.status_code == 409
    wf_repo.work = {}
    assert client.delete(f"/v1/teams/{team['id']}", headers=auth("tech-a")).status_code == 403
    assert client.delete(f"/v1/teams/{team['id']}", headers=auth("ops-a")).status_code == 204
    assert client.get("/v1/teams", headers=auth("ops-a")).json() == []
    assert vehicles().repo.get("org-a", "v1").team_id is None
    assert client.delete(f"/v1/teams/{team['id']}", headers=auth("ops-a")).status_code == 404
