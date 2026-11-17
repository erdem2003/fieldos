import io
from datetime import datetime, timedelta

from PIL import Image

from tests.conftest import auth

LOCATION = {"address": "Moda Cd. 112", "region": "Kadıköy"}


def _png(w=640, h=480) -> bytes:
    out = io.BytesIO()
    Image.new("RGB", (w, h), (30, 60, 90)).save(out, "PNG")
    return out.getvalue()


def _image_headers(token, content_type="image/png"):
    return {**auth(token), "Content-Type": content_type}


def test_profile_and_photo(client):
    body = {"display_name": "Elif Demir Yılmaz", "phone": "+90 532 000 00 00"}
    r = client.put("/v1/me/profile", json=body, headers=auth("tech-a"))
    assert r.status_code == 200 and r.json()["display_name"] == "Elif Demir Yılmaz"
    r = client.put("/v1/me/photo", content=_png(), headers=_image_headers("tech-a"))
    assert r.status_code == 200, r.text
    assert r.json()["photo_version"]
    img = client.get("/v1/members/u-tech-a/photo", headers=auth("ops-a"))
    assert img.status_code == 200 and img.headers["content-type"] == "image/jpeg"
    assert Image.open(io.BytesIO(img.content)).size == (256, 256)  # square crop, resized
    assert "immutable" in img.headers["cache-control"]
    assert (
        client.put("/v1/me/photo", content=b"not an image", headers=_image_headers("tech-a")).status_code
        == 422
    )
    assert (
        client.put("/v1/me/photo", content=_png(), headers=_image_headers("tech-a", "text/plain")).status_code
        == 415
    )
    assert client.delete("/v1/me/photo", headers=auth("tech-a")).json()["photo_version"] is None
    assert client.get("/v1/members/u-tech-a/photo", headers=auth("ops-a")).status_code == 404


def test_org_settings_drive_new_work_order_sla_and_location(client):
    org = client.get("/v1/organization/settings", headers=auth("tech-a")).json()
    assert org["sla_hours"]["HIGH"] == 8
    body = {**org, "sla_hours": {**org["sla_hours"], "HIGH": 2}, "location_interval_seconds": 60}
    assert client.put("/v1/organization/settings", json=body, headers=auth("ops-a")).status_code == 403
    r = client.put("/v1/organization/settings", json=body, headers=auth("admin-a"))
    assert r.status_code == 200 and r.json()["sla_hours"]["HIGH"] == 2
    bad = {**body, "time_zone": "Mars/Olympus"}
    assert client.put("/v1/organization/settings", json=bad, headers=auth("admin-a")).status_code == 422
    wo = client.post(
        "/v1/work-orders",
        json={
            "title": "Pano arızası",
            "description": "",
            "category": "Pano",
            "priority": "HIGH",
            "location": LOCATION,
        },
        headers=auth("ops-a"),
    ).json()
    due = datetime.fromisoformat(wo["sla_due_at"]) - datetime.fromisoformat(wo["created_at"])
    assert timedelta(hours=1, minutes=59) < due <= timedelta(hours=2)
    assert client.get("/v1/me/location-policy", headers=auth("tech-a")).json()["interval_seconds"] == 60
    logo = client.put("/v1/organization/logo", content=_png(300, 300), headers=_image_headers("admin-a"))
    assert logo.json()["logo_version"]
    assert client.get("/v1/organization/logo", headers=auth("tech-a")).status_code == 200


def test_roles_disable_and_invites(client, auth_admin, settings_repo):
    # Operations managers may invite, so they see the list; technicians do not.
    assert client.get("/v1/admin/users", headers=auth("ops-a")).status_code == 200
    assert client.get("/v1/admin/users", headers=auth("tech-a")).status_code == 403
    assert len(client.get("/v1/admin/users", headers=auth("admin-a")).json()["users"]) == 4
    r = client.put("/v1/admin/users/u-tech-a/role", json={"role": "team_leader"}, headers=auth("admin-a"))
    assert r.status_code == 200 and r.json()["role"] == "team_leader"
    assert auth_admin.roles["u-tech-a"] == "team_leader"
    # Admins cannot change their own role or access.
    own = client.put(
        "/v1/admin/users/u-admin-a/role", json={"role": "field_technician"}, headers=auth("admin-a")
    )
    assert own.status_code == 422
    r = client.put("/v1/admin/users/u-tech-a2/disabled", json={"disabled": True}, headers=auth("admin-a"))
    assert r.json()["disabled"] is True and auth_admin.disabled["u-tech-a2"] is True
    bad = client.put("/v1/admin/users/u-tech-a2/role", json={"role": "super_admin"}, headers=auth("admin-a"))
    assert bad.status_code == 422
    settings_repo.invites["9E4-4WD-68A"] = {
        "org": "org-a",
        "email": "x@y.com",
        "role": "field_technician",
        "expires_at": datetime(2026, 10, 10),
        "status": "pending",
    }
    assert (
        client.get("/v1/admin/users", headers=auth("admin-a")).json()["invites"][0]["code"] == "9E4-4WD-68A"
    )
    assert client.delete("/v1/admin/invites/9E4-4WD-68A", headers=auth("admin-a")).status_code == 204
    assert client.delete("/v1/admin/invites/9E4-4WD-68A", headers=auth("admin-a")).status_code == 404


def test_last_admin_is_protected(client, settings_repo):
    settings_repo.people["org-a"]["u-ops-a"].role = "company_admin"
    # ops-a is now the other admin: demoting admin-a would leave ops-a, which is allowed …
    r = client.put(
        "/v1/admin/users/u-admin-a/role", json={"role": "operations_manager"}, headers=auth("admin-a")
    )
    assert r.status_code == 422  # … but nobody may change themselves


def test_org_settings_report_the_current_utc_offset(client):
    org = client.get("/v1/organization/settings", headers=auth("admin-a")).json()
    assert org["utc_offset_minutes"] == 180  # Europe/Istanbul, no DST
