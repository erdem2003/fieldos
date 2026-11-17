from typing import Annotated

import pytest
from fastapi import Depends, HTTPException

from app.core.security import Principal, Role, ensure_same_tenant, require_roles
from tests.conftest import auth


def test_healthz_is_public(client):
    r = client.get("/healthz")
    assert r.status_code == 200
    assert r.headers["X-Request-ID"]


def test_health_alias_for_cloud_run(client):
    assert client.get("/health").json() == {"status": "ok"}


def test_request_id_is_propagated(client):
    r = client.get("/healthz", headers={"X-Request-ID": "abc123"})
    assert r.headers["X-Request-ID"] == "abc123"


def test_me_requires_token(client):
    assert client.get("/v1/me").status_code == 401


def test_me_rejects_invalid_token(client):
    assert client.get("/v1/me", headers=auth("garbage")).status_code == 401


def test_me_returns_tenant_and_role(client):
    r = client.get("/v1/me", headers=auth("tech-a"))
    assert r.status_code == 200
    body = r.json()
    assert {k: body[k] for k in ("uid", "email", "organization_id", "role", "role_name", "app")} == {
        "uid": "u-tech-a",
        "email": "elif@bogazici-elektrik.com.tr",
        "organization_id": "org-a",
        "role": "field_technician",
        "role_name": "Saha Teknisyeni",
        "app": "field",
    }
    assert body["permissions"]["workorders.view"] == "own" and "workorders.approve" not in body["permissions"]
    assert body["super_admin"] is False


def test_unknown_role_claim_is_ignored(client):
    r = client.get("/v1/me", headers=auth("forged-role"))
    assert r.json()["role"] is None and r.json()["permissions"] == {}


def test_require_roles(app, client):
    @app.get("/test/admin-only")
    def admin_only(_: Annotated[Principal, Depends(require_roles(Role.COMPANY_ADMIN))]):
        return {"ok": True}

    assert client.get("/test/admin-only", headers=auth("admin-a")).status_code == 200
    assert client.get("/test/admin-only", headers=auth("tech-a")).status_code == 403
    assert client.get("/test/admin-only", headers=auth("no-org")).status_code == 403


def test_tenant_isolation_hides_other_tenants():
    a = Principal("u", None, "org-a", Role.COMPANY_ADMIN)
    ensure_same_tenant(a, "org-a")
    with pytest.raises(HTTPException) as exc:
        ensure_same_tenant(a, "org-b")
    assert exc.value.status_code == 404


def test_super_admin_crosses_tenants():
    ensure_same_tenant(Principal("u", None, None, Role.SUPER_ADMIN), "org-b")


def test_member_without_org_is_rejected():
    with pytest.raises(HTTPException) as exc:
        Principal("u", None, None, Role.FIELD_TECHNICIAN).require_organization()
    assert exc.value.status_code == 403


def test_unhandled_error_returns_json_with_request_id(app):
    from fastapi.testclient import TestClient

    @app.get("/test/boom")
    def boom():
        raise RuntimeError("secret internal detail")

    r = TestClient(app, raise_server_exceptions=False).get("/test/boom", headers={"X-Request-ID": "rid-1"})
    assert r.status_code == 500
    assert r.json() == {
        "detail": {"code": "internal_error", "message": "Unexpected error"},
        "request_id": "rid-1",
    }
    assert "secret" not in r.text
