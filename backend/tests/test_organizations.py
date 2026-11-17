from datetime import UTC, datetime, timedelta

from app.modules.organizations.repository import Member, Organization
from tests.conftest import auth

ORG = {
    "name": "Boğaziçi Elektrik Dağıtım A.Ş.",
    "sector": "Elektrik dağıtım",
    "team_size": "21-100",
    "time_zone": "Europe/Istanbul",
    "admin_name": "Selin Kaya",
}


def seed_org_a(repo):
    now = datetime.now(UTC)
    repo.orgs["org-a"] = Organization(
        "org-a", "Org A", "Elektrik", "1-20", "Europe/Istanbul", "u-admin-a", now
    )
    repo._member(
        Member("u-admin-a", "org-a", "admin@bogazici-elektrik.com.tr", "Admin A", "company_admin", now)
    )
    repo._member(
        Member("u-tech-a", "org-a", "elif@bogazici-elektrik.com.tr", "Elif", "field_technician", now)
    )


# ---- create organization


def test_create_organization_makes_caller_admin(client, repo, claims):
    r = client.post("/v1/organizations", json=ORG, headers=auth("no-org"))
    assert r.status_code == 201
    org_id = r.json()["organization_id"]
    assert repo.orgs[org_id].name == ORG["name"]
    assert repo.members[(org_id, "u-new")].role == "company_admin"
    assert claims.claims["u-new"] == {"org": org_id, "role": "company_admin"}
    assert repo.audit[-1].action == "organization.created"


def test_cannot_create_second_organization(client):
    assert client.post("/v1/organizations", json=ORG, headers=auth("admin-a")).status_code == 409


def test_create_organization_validates_input(client):
    bad = {**ORG, "team_size": "huge"}
    assert client.post("/v1/organizations", json=bad, headers=auth("no-org")).status_code == 422


def test_create_organization_requires_auth(client):
    assert client.post("/v1/organizations", json=ORG).status_code == 401


# ---- invites


def test_admin_invites_and_invitee_joins(client, repo, claims):
    seed_org_a(repo)
    r = client.post(
        "/v1/organizations/org-a/invites",
        json={
            "email": "Elif.Demir@bogazici-elektrik.com.tr",
            "role": "field_technician",
            "team_name": "Kadıköy-2",
        },
        headers=auth("admin-a"),
    )
    assert r.status_code == 201
    code = r.json()["code"]
    assert len(code) == 11 and code[3] == "-"

    preview = client.get(f"/v1/invites/{code.lower()}")
    assert preview.status_code == 200
    assert preview.json() == {
        "organization_name": "Org A",
        "team_name": "Kadıköy-2",
        "invited_by": "Admin A",
        "role": "field_technician",
        "role_name": "Saha Teknisyeni",
        "app": "field",
        "email": "elif.demir@bogazici-elektrik.com.tr",
    }

    assert client.post(f"/v1/invites/{code}/accept", headers=auth("invitee")).status_code == 204
    assert claims.claims["u-invitee"] == {"org": "org-a", "role": "field_technician"}
    assert repo.invites[code].status == "accepted"
    # single use
    assert client.get(f"/v1/invites/{code}").status_code == 404


def test_cross_tenant_invite_is_hidden(client, repo):
    seed_org_a(repo)
    r = client.post(
        "/v1/organizations/org-a/invites",
        json={"email": "x@anadolu-enerji.com.tr", "role": "field_technician"},
        headers=auth("admin-b"),
    )
    assert r.status_code == 404


def test_technician_cannot_invite(client, repo):
    seed_org_a(repo)
    r = client.post(
        "/v1/organizations/org-a/invites",
        json={"email": "x@bogazici-elektrik.com.tr", "role": "field_technician"},
        headers=auth("tech-a"),
    )
    assert r.status_code == 403


def test_super_admin_role_cannot_be_invited(client, repo):
    seed_org_a(repo)
    r = client.post(
        "/v1/organizations/org-a/invites",
        json={"email": "x@bogazici-elektrik.com.tr", "role": "super_admin"},
        headers=auth("admin-a"),
    )
    # Not a company role at all.
    assert r.status_code == 422


def test_invite_for_other_email_is_rejected(client, repo):
    seed_org_a(repo)
    code = client.post(
        "/v1/organizations/org-a/invites",
        json={"email": "someone@bogazici-elektrik.com.tr", "role": "team_leader"},
        headers=auth("admin-a"),
    ).json()["code"]
    assert client.post(f"/v1/invites/{code}/accept", headers=auth("invitee")).status_code == 404


def test_expired_invite_is_not_found(client, repo):
    seed_org_a(repo)
    code = client.post(
        "/v1/organizations/org-a/invites",
        json={"email": "elif.demir@bogazici-elektrik.com.tr", "role": "field_technician"},
        headers=auth("admin-a"),
    ).json()["code"]
    repo.invites[code].expires_at = datetime.now(UTC) - timedelta(minutes=1)
    assert client.get(f"/v1/invites/{code}").status_code == 404


def test_unknown_invite_is_not_found(client):
    assert client.get("/v1/invites/AAA-BBB-CCC").status_code == 404


def test_invite_to_team_lists_pending_and_joins_team(client, repo):
    seed_org_a(repo)
    repo.teams["org-a"] = {"t1": "Üsküdar Arıza"}
    body = {"email": "elif.demir@bogazici-elektrik.com.tr", "role": "field_technician", "team_id": "t1"}
    code = client.post("/v1/organizations/org-a/invites", json=body, headers=auth("admin-a")).json()["code"]
    pending = client.get("/v1/organizations/org-a/invites", headers=auth("admin-a")).json()
    assert [(p["code"], p["team_name"]) for p in pending] == [(code, "Üsküdar Arıza")]
    assert client.get("/v1/organizations/org-a/invites", headers=auth("tech-a")).status_code == 403
    assert client.get("/v1/organizations/org-a/invites", headers=auth("admin-b")).status_code == 404

    r = client.post(
        f"/v1/invites/{code}/accept", json={"display_name": "Elif Demir"}, headers=auth("invitee")
    )
    assert r.status_code == 204
    assert repo.members[("org-a", "u-invitee")].display_name == "Elif Demir"
    assert repo.team_members["t1"] == ["u-invitee"]
    assert client.get("/v1/organizations/org-a/invites", headers=auth("admin-a")).json() == []


def test_invite_to_unknown_team_is_rejected(client, repo):
    seed_org_a(repo)
    body = {"email": "elif.demir@bogazici-elektrik.com.tr", "role": "field_technician", "team_id": "nope"}
    assert (
        client.post("/v1/organizations/org-a/invites", json=body, headers=auth("admin-a")).status_code == 422
    )
