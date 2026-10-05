from datetime import UTC, datetime, timedelta

import pytest

from app.modules.location.service import Reason
from app.modules.workforce.service import ActiveWork, Shift
from tests.conftest import auth

ALWAYS = [Shift("00:00", "24:00")] * 7


@pytest.fixture
def on_duty(client, wf_repo):
    """tech-a is on shift with a job on the way."""
    for m in wf_repo._members["org-a"]:
        m.schedule = ALWAYS
    wf_repo.work = {"org-a": [ActiveWork("t1", ["u-tech-a"], "ON_THE_WAY")]}


def _fix(**kw):
    return {"lat": 40.987, "lng": 29.025, "accuracy_m": 12, **kw}


def test_policy_reasons(client, wf_repo, on_duty):
    assert client.get("/v1/me/location-policy", headers=auth("tech-a")).json()["reason"] == Reason.SHARING
    assert (
        client.get("/v1/me/location-policy", headers=auth("tech-a2")).json()["reason"]
        == Reason.NO_ACTIVE_WORK
    )
    assert (
        client.get("/v1/me/location-policy", headers=auth("ops-a")).json()["reason"] == Reason.NOT_FIELD_ROLE
    )

    wf_repo.work = {"org-a": [ActiveWork("t1", ["u-tech-a"], "ACCEPTED")]}  # accepted but not on the way yet
    assert (
        client.get("/v1/me/location-policy", headers=auth("tech-a")).json()["reason"] == Reason.NO_ACTIVE_WORK
    )

    wf_repo.work = {"org-a": [ActiveWork("t1", ["u-tech-a"], "IN_PROGRESS")]}
    for m in wf_repo._members["org-a"]:
        m.schedule = [None] * 7
    assert client.get("/v1/me/location-policy", headers=auth("tech-a")).json()["reason"] == Reason.OFF_SHIFT


def test_report_saves_fix_with_seven_day_ttl(client, loc_repo, on_duty):
    r = client.post("/v1/me/location", json=_fix(), headers=auth("tech-a"))
    assert r.status_code == 200 and r.json()["interval_seconds"] == 30
    org, uid, fix, expire = loc_repo.history[-1]
    assert (org, uid, fix.lat) == ("org-a", "u-tech-a", 40.987)
    assert expire - fix.at == timedelta(days=7)


def test_report_rejected_when_not_sharing(client, loc_repo):
    r = client.post("/v1/me/location", json=_fix(), headers=auth("tech-a2"))
    assert r.status_code == 409
    assert r.json()["detail"]["reason"] in (Reason.NO_ACTIVE_WORK, Reason.OFF_SHIFT)
    assert loc_repo.history == []


def test_pause_stops_sharing(client, on_duty):
    p = client.post("/v1/me/location/pause", json={"paused": True}, headers=auth("tech-a")).json()
    assert (p["should_share"], p["reason"]) == (False, Reason.PAUSED) and p["paused_at"]
    assert client.post("/v1/me/location", json=_fix(), headers=auth("tech-a")).status_code == 409
    p = client.post("/v1/me/location/pause", json={"paused": False}, headers=auth("tech-a")).json()
    assert p["should_share"] is True
    assert (
        client.post("/v1/me/location/pause", json={"paused": True}, headers=auth("ops-a")).status_code == 403
    )


@pytest.mark.parametrize(
    "body",
    [
        _fix(lat=91),
        _fix(at=(datetime.now(UTC) + timedelta(minutes=10)).isoformat()),
        _fix(at=(datetime.now(UTC) - timedelta(hours=1)).isoformat()),
    ],
)
def test_report_validation(client, on_duty, body):
    assert client.post("/v1/me/location", json=body, headers=auth("tech-a")).status_code == 422


def test_live_map(client, loc_repo, on_duty):
    client.post("/v1/me/location", json=_fix(), headers=auth("tech-a"))
    wo = client.post(
        "/v1/work-orders",
        json={
            "title": "Trafo",
            "description": "",
            "category": "Trafo",
            "priority": "HIGH",
            "location": {"address": "Moda Cd. 112", "region": "Kadıköy"},
            "assignee_ids": ["u-tech-a"],
        },
        headers=auth("ops-a"),
    ).json()
    for to in ("ACCEPTED", "ON_THE_WAY"):
        client.post(f"/v1/work-orders/{wo['id']}/transitions", json={"to": to}, headers=auth("tech-a"))

    live = client.get("/v1/live", headers=auth("ops-a")).json()
    [m] = live["members"]
    assert (m["uid"], m["display_name"], m["stale"], m["current_work_id"]) == (
        "u-tech-a",
        "Elif Demir",
        False,
        wo["id"],
    )
    [w] = live["work_orders"]
    assert (w["lat"], w["lng"]) == (40.98, 29.03)  # geocoded on creation
    assert client.get("/v1/live", headers=auth("tech-a")).status_code == 403
    assert client.get("/v1/live", headers=auth("admin-b")).json()["members"] == []

    loc_repo.state[("org-a", "u-tech-a")].last.at -= timedelta(minutes=6)
    assert client.get("/v1/live", headers=auth("ops-a")).json()["members"][0]["stale"] is True


def test_geocoding_failure_does_not_block_creation(client, geocoder):
    r = client.post(
        "/v1/work-orders",
        json={
            "title": "Sayaç",
            "description": "",
            "category": "Sayaç",
            "priority": "LOW",
            "location": {"address": "Bilinmeyen Sk. 1"},
        },
        headers=auth("ops-a"),
    )
    assert r.status_code == 201 and r.json()["location"]["lat"] is None
    assert geocoder.calls == ["Bilinmeyen Sk. 1"]
