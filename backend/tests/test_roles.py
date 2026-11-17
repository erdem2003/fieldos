"""Company roles and permissions (Figma: Ayarlar · Roller / Rol düzenle / Rol ata / Değişiklik kaydı)."""

import pytest

from app.core.permissions import CATALOG, covers, everything, normalize
from tests.conftest import TOKENS, auth

WAREHOUSE = {
    "name": "Depo Sorumlusu",
    "description": "Stok ve talepler",
    "color": "B45309",
    "app": "admin",
    "grants": {"workorders.view": "all", "assets.view": None, "assets.manage": None},
}


def as_role(monkeypatch, token: str, uid: str, role_id: str, org: str = "org-a") -> str:
    """A signed-in user whose `role` claim is [role_id] (a custom role)."""
    monkeypatch.setitem(TOKENS, token, {"uid": uid, "email": f"{uid}@x.com.tr", "org": org, "role": role_id})
    return token


def create(client, body=WAREHOUSE, who="admin-a"):
    return client.post("/v1/roles", json=body, headers=auth(who))


# ---- catalog and helpers -----------------------------------------------------------------------


def test_catalog_is_listed_with_groups_and_scopes(client):
    perms = client.get("/v1/permissions", headers=auth("admin-a")).json()
    assert len(perms) == len(CATALOG)
    by_key = {p["key"]: p for p in perms}
    assert by_key["workorders.view"]["scoped"] is True and by_key["workorders.create"]["scoped"] is False


def test_normalize_and_covers():
    g = normalize({"workorders.view": "bogus", "assets.view": "all", "nope": None})
    assert g == {"workorders.view": "all", "assets.view": None}
    assert covers(everything(), g)
    assert not covers({"workorders.view": "team"}, {"workorders.view": "all"})
    assert covers({"workorders.view": "all"}, {"workorders.view": "own"})


# ---- list / create / update / delete -----------------------------------------------------------


def test_owner_lists_roles_with_member_counts(client):
    roles = client.get("/v1/roles", headers=auth("admin-a")).json()
    assert roles[0]["id"] == "company_admin" and roles[0]["system"] is True
    counts = {r["id"]: r["members"] for r in roles}
    # Historic roles held by someone show up (stored on first listing) so they can be edited.
    assert counts["field_technician"] == 2 and counts["team_leader"] == 1 and counts["company_admin"] == 1
    assert client.get("/v1/roles", headers=auth("customer-a")).status_code == 403


def test_custom_role_controls_what_its_holders_can_do(client, monkeypatch):
    role = create(client).json()
    assert role["name"] == "Depo Sorumlusu" and role["grants"]["workorders.view"] == "all"
    tok = as_role(monkeypatch, "depo", "u-depo", role["id"])
    me = client.get("/v1/me", headers=auth(tok)).json()
    assert me["role"] == role["id"] and me["role_name"] == "Depo Sorumlusu" and me["app"] == "admin"
    assert client.get("/v1/work-orders", headers=auth(tok)).status_code == 200
    assert client.get("/v1/dashboard", headers=auth(tok)).status_code == 403
    # Taking a permission away applies at once.
    body = {**WAREHOUSE, "grants": {"assets.view": None}}
    assert client.put(f"/v1/roles/{role['id']}", json=body, headers=auth("admin-a")).status_code == 200
    assert client.get("/v1/work-orders", headers=auth(tok)).status_code == 403


def test_team_scope_limits_work_orders_like_a_leader(client, monkeypatch):
    role = create(
        client, {**WAREHOUSE, "name": "Bölge Sorumlusu", "grants": {"workorders.view": "team"}}
    ).json()
    tok = as_role(monkeypatch, "bolge", "u-bolge", role["id"])
    me = client.get("/v1/me", headers=auth(tok)).json()
    assert me["permissions"] == {"workorders.view": "team"}


def test_names_are_unique_and_validated(client):
    assert create(client).status_code == 201
    assert create(client).status_code == 409
    assert create(client, {**WAREHOUSE, "name": "Şirket sahibi"}).status_code == 409
    assert create(client, {**WAREHOUSE, "name": "X", "color": "zzzzzz"}).status_code == 422
    assert create(client, {**WAREHOUSE, "name": "Y", "app": "mars"}).status_code == 422


def test_customer_app_roles_carry_no_permissions(client):
    r = create(client, {**WAREHOUSE, "name": "Kurumsal Müşteri", "app": "customer"}).json()
    assert r["grants"] == {}


def test_owner_role_cannot_be_changed_or_deleted(client):
    body = {**WAREHOUSE, "name": "Patron"}
    assert client.put("/v1/roles/company_admin", json=body, headers=auth("admin-a")).status_code == 403
    assert client.delete("/v1/roles/company_admin", headers=auth("admin-a")).status_code == 403


def test_role_with_people_cannot_be_deleted(client):
    client.get("/v1/roles", headers=auth("admin-a"))
    assert client.delete("/v1/roles/field_technician", headers=auth("admin-a")).status_code == 409
    empty = create(client).json()
    assert client.delete(f"/v1/roles/{empty['id']}", headers=auth("admin-a")).status_code == 204
    assert client.delete(f"/v1/roles/{empty['id']}", headers=auth("admin-a")).status_code == 404


def test_only_role_managers_change_roles(client):
    assert create(client, who="ops-a").status_code == 403
    assert client.post("/v1/roles/examples", headers=auth("ops-a")).status_code == 403


def test_nobody_builds_a_role_stronger_than_their_own(client, monkeypatch):
    hr = create(
        client,
        {
            **WAREHOUSE,
            "name": "İnsan Kaynakları",
            "grants": {"roles.manage": None, "employees.view": "all", "employees.assign_role": None},
        },
    ).json()
    tok = as_role(monkeypatch, "ik", "u-ik", hr["id"])
    weaker = {**WAREHOUSE, "name": "Stajyer", "grants": {"employees.view": "team"}}
    assert create(client, weaker, who=tok).status_code == 201
    stronger = {**WAREHOUSE, "name": "Muhasebe", "grants": {"billing.manage": None}}
    assert create(client, stronger, who=tok).status_code == 403


def test_examples_are_added_once(client):
    added = client.post("/v1/roles/examples", headers=auth("admin-b")).json()
    assert [r["id"] for r in added] == ["operations_manager", "team_leader", "field_technician", "customer"]
    assert client.post("/v1/roles/examples", headers=auth("admin-b")).json() == []


def test_new_company_starts_with_the_owner_role_only(client):
    r = client.post(
        "/v1/organizations",
        json={
            "name": "Yeni Şirket",
            "sector": "Asansör",
            "team_size": "1-20",
            "time_zone": "Europe/Istanbul",
            "admin_name": "Yeni Yönetici",
        },
        headers=auth("no-org"),
    )
    assert r.status_code == 201
    TOKENS["no-org-owner"] = {**TOKENS["no-org"], "org": r.json()["organization_id"], "role": "company_admin"}
    try:
        roles = client.get("/v1/roles", headers=auth("no-org-owner")).json()
        assert [x["id"] for x in roles] == ["company_admin"]
    finally:
        TOKENS.pop("no-org-owner")


# ---- assignment, freezing, invites -------------------------------------------------------------


@pytest.fixture
def people(settings_repo):
    return settings_repo


def test_assigning_a_custom_role_and_its_limits(client, auth_admin, monkeypatch):
    role = create(client).json()
    r = client.put("/v1/admin/users/u-tech-a/role", json={"role": role["id"]}, headers=auth("admin-a"))
    assert r.status_code == 200 and auth_admin.roles["u-tech-a"] == role["id"]
    assert (
        client.put(
            "/v1/admin/users/u-tech-a/role", json={"role": "nope"}, headers=auth("admin-a")
        ).status_code
        == 422
    )
    # Someone who may assign roles, but not the owner role and nothing above their own permissions.
    hr = create(
        client,
        {**WAREHOUSE, "name": "İK", "grants": {"employees.assign_role": None, "workorders.view": "all"}},
    ).json()
    tok = as_role(monkeypatch, "ik2", "u-ik2", hr["id"])
    assert (
        client.put(
            "/v1/admin/users/u-tech-a2/role", json={"role": "company_admin"}, headers=auth(tok)
        ).status_code
        == 403
    )
    assert (
        client.put(
            "/v1/admin/users/u-tech-a2/role", json={"role": "operations_manager"}, headers=auth(tok)
        ).status_code
        == 403
    )


def test_freezing_needs_the_permission_and_is_logged_with_a_reason(client):
    assert (
        client.put(
            "/v1/admin/users/u-tech-a2/disabled", json={"disabled": True}, headers=auth("ops-a")
        ).status_code
        == 403
    )
    r = client.put(
        "/v1/admin/users/u-tech-a2/disabled",
        json={"disabled": True, "reason": "İşten ayrıldı"},
        headers=auth("admin-a"),
    )
    assert r.status_code == 200 and r.json()["disabled"] is True
    log = client.get("/v1/audit?kind=account", headers=auth("admin-a")).json()
    assert log[0]["action"] == "user.frozen" and log[0]["details"] == {"reason": "İşten ayrıldı"}


def test_invite_into_a_custom_role(client, repo, claims):
    from tests.test_organizations import seed_org_a

    seed_org_a(repo)
    role = create(client).json()
    r = client.post(
        "/v1/organizations/org-a/invites",
        json={"email": "elif.demir@bogazici-elektrik.com.tr", "role": role["id"]},
        headers=auth("admin-a"),
    )
    assert r.status_code == 201
    preview = client.get(f"/v1/invites/{r.json()['code']}").json()
    assert (
        preview["role"] == role["id"]
        and preview["role_name"] == "Depo Sorumlusu"
        and preview["app"] == "admin"
    )
    assert (
        client.post(f"/v1/invites/{r.json()['code']}/accept", json={}, headers=auth("invitee")).status_code
        == 204
    )
    assert claims.claims["u-invitee"] == {"org": "org-a", "role": role["id"]}


# ---- change log --------------------------------------------------------------------------------


def test_change_log_records_role_changes(client):
    role = create(client).json()
    client.put(
        f"/v1/roles/{role['id']}",
        json={**WAREHOUSE, "grants": {"assets.view": None, "vehicles.view": None}},
        headers=auth("admin-a"),
    )
    client.put("/v1/admin/users/u-tech-a/role", json={"role": role["id"]}, headers=auth("admin-a"))
    log = client.get("/v1/audit", headers=auth("admin-a")).json()
    actions = [e["action"] for e in log]
    assert actions[:3] == ["user.role", "role.updated", "role.created"]
    updated = log[1]["details"]
    assert updated["added"] == ["vehicles.view"] and set(updated["removed"]) == {
        "assets.manage",
        "workorders.view",
    }
    assert log[0]["details"] == {"from": "Saha Teknisyeni", "to": "Depo Sorumlusu"}
    assert [e["kind"] for e in client.get("/v1/audit?kind=role", headers=auth("admin-a")).json()] == [
        "role"
    ] * 2
    csv = client.get("/v1/audit.csv", headers=auth("admin-a"))
    assert csv.status_code == 200 and "role.created" in csv.text


def test_change_log_needs_the_permission(client):
    assert client.get("/v1/audit", headers=auth("ops-a")).status_code == 403
    assert client.get("/v1/audit?kind=bogus", headers=auth("admin-a")).status_code == 422


def test_older_entries_get_the_actor_name(client, audit_repo):
    from datetime import UTC, datetime

    from app.modules.audit.service import AuditRecord

    audit_repo.add(
        AuditRecord("x1", "org-a", datetime.now(UTC), "organization.created", "account", "u-admin-a", "")
    )
    log = client.get("/v1/audit", headers=auth("admin-a")).json()
    assert log[0]["actor_name"] == "Selin Kaya"
