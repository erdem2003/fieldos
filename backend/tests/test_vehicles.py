from datetime import date, timedelta

import pytest

from app.modules.vehicles.service import normalize_plate
from tests.conftest import auth

TODAY = date.today()


@pytest.fixture
def team_id(client, wf_repo):
    wf_repo.set_skills("org-a", ["Trafo"])
    r = client.post(
        "/v1/teams",
        json={
            "name": "Kadıköy Arıza",
            "region": "Kadıköy",
            "skills": [],
            "leader_uid": None,
            "member_uids": [],
        },
        headers=auth("ops-a"),
    )
    assert r.status_code == 201, r.text
    return r.json()["id"]


def _create(client, **body):
    r = client.post("/v1/vehicles", json={"plate": "34 FOS 101", **body}, headers=auth("ops-a"))
    assert r.status_code == 201, r.text
    return r.json()


def test_create_assign_team_and_list(client, team_id):
    v = _create(
        client, plate="34fos101", type="van", make_model="Ford Transit Custom", year=2023, team_id=team_id
    )
    assert v["plate"] == "34 FOS 101" and v["team_name"] == "Kadıköy Arıza" and v["due"] == "none"
    listed = client.get("/v1/vehicles", headers=auth("tech-a")).json()
    assert [x["plate"] for x in listed] == ["34 FOS 101"]
    assert client.get("/v1/vehicles", headers=auth("admin-b")).json() == []  # other organization
    r = client.put(
        f"/v1/vehicles/{v['id']}", json={"plate": "34 FOS 101", "team_id": None}, headers=auth("ops-a")
    )
    assert r.status_code == 200 and r.json()["team_id"] is None


def test_nearest_date_decides_the_warning(client):
    v = _create(
        client,
        inspection_until=str(TODAY + timedelta(days=200)),
        insurance_until=str(TODAY + timedelta(days=10)),
        next_service_at=str(TODAY + timedelta(days=90)),
    )
    assert (v["next_due_kind"], v["due"]) == ("insurance", "due")
    late = _create(client, plate="34 FOS 102", next_service_at=str(TODAY - timedelta(days=3)))
    assert (late["next_due_kind"], late["due"]) == ("service", "overdue")
    ok = _create(client, plate="34 FOS 103", inspection_until=str(TODAY + timedelta(days=31)))
    assert ok["due"] == "ok"
    off = _create(
        client, plate="34 FOS 104", status="inactive", inspection_until=str(TODAY - timedelta(days=1))
    )
    assert off["due"] == "none"  # retired vehicles are not flagged


def _post(client, body, who="ops-a"):
    return client.post("/v1/vehicles", json=body, headers=auth(who)).status_code


def test_validation_and_permissions(client):
    _create(client)
    assert _post(client, {"plate": "34-fos-101"}) == 409  # same plate, other spelling
    assert _post(client, {"plate": "34 FOS 1", "team_id": "nope"}) == 422
    assert _post(client, {"plate": "34 FOS 2", "type": "boat"}) == 422
    assert _post(client, {"plate": "34 FOS 3", "year": 1900}) == 422
    assert _post(client, {"plate": "34 FOS 4"}, who="tech-a") == 403
    missing = client.put("/v1/vehicles/missing", json={"plate": "34 FOS 5"}, headers=auth("ops-a"))
    assert missing.status_code == 404


def test_normalize_plate():
    assert normalize_plate("06 abc 1234") == "06 ABC 1234"
    assert normalize_plate("34-fos-101") == "34 FOS 101"
    assert normalize_plate(" ab  12 ") == "AB 12"  # foreign plates are kept, only tidied
