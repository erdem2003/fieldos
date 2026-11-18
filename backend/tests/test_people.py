"""Employee card, documents, direct accounts and password links (Figma: Çalışan kartı ve hesaplar)."""

from datetime import UTC, date, datetime, timedelta

import pytest

from app.modules.organizations.repository import Organization
from app.modules.people.service import password_problem, valid_national_id
from app.modules.workforce.service import Team
from tests.conftest import TOKENS, auth

NID = "10000000146"  # passes the check digits; not a real person


@pytest.fixture
def org(repo, wf_repo):
    now = datetime.now(UTC)
    repo.orgs["org-a"] = Organization(
        "org-a", "Boğaziçi Elektrik", "energy", "10-50", "Europe/Istanbul", "u", now
    )
    repo.teams["org-a"] = {"t1": "Kadıköy Arıza"}
    wf_repo._teams["org-a"] = [
        Team("t1", "org-a", "Kadıköy Arıza", None, [], "u-lead-a", ["u-tech-a"], now, now),
    ]
    return "org-a"


def as_role(monkeypatch, token, uid, role_id):
    monkeypatch.setitem(
        TOKENS, token, {"uid": uid, "email": f"{uid}@x.com.tr", "org": "org-a", "role": role_id}
    )
    return token


def hr_role(client):
    body = {
        "name": "İnsan Kaynakları",
        "description": "",
        "color": "9333EA",
        "app": "admin",
        "grants": {
            "employees.view": "all",
            "employees.contact": "all",
            "employees.sensitive": None,
            "employees.position": None,
            "employees.invite": None,
        },
    }
    return client.post("/v1/roles", json=body, headers=auth("admin-a")).json()["id"]


def put(client, uid, who, **sections):
    return client.put(f"/v1/people/{uid}", json=sections, headers=auth(who))


# ---- rules -----------------------------------------------------------------------------------------


def test_national_id_and_password_rules():
    assert valid_national_id(NID)
    assert not valid_national_id("10000000147") and not valid_national_id("01234567890")
    assert password_problem("kısa1") == "too_short"
    assert password_problem("sadeceharf") == "letter_and_digit"
    assert password_problem("Saha2026!") is None


# ---- card visibility -------------------------------------------------------------------------------


def test_owner_fills_every_section_and_values_stay_out_of_the_log(client, org, audit_repo):
    r = put(
        client,
        "u-tech-a",
        "admin-a",
        work={
            "position": "Kıdemli teknisyen",
            "department": "Elektrik",
            "start_date": "2022-03-14",
            "employment_type": "full_time",
            "manager_uid": "u-lead-a",
        },
        contact={"mobile": "0532 418 27 90", "personal_email": "elif@gmail.com", "address": "Kadıköy"},
        emergency={"name": "Ayşe Demir", "relation": "Annesi", "phone": "0533 702 11 48"},
        sensitive={"national_id": NID, "birth_date": "1991-06-08", "license_class": "B"},
    )
    assert r.status_code == 200, r.text
    c = r.json()
    assert c["work"]["manager_name"] == "Murat Kaya"
    assert c["contact"]["mobile"] == "0532 418 27 90"
    assert c["sensitive"] == {
        "has_national_id": True,
        "national_id_last3": "146",
        "birth_date": "1991-06-08",
        "license_class": "B",
    }
    assert NID not in r.text
    log = [e for e in audit_repo.items["org-a"] if e.action == "profile.updated"]
    assert log and log[-1].details == {"sections": "work, contact, emergency, sensitive"}
    assert NID not in str(log[-1].details) and "0532" not in str(log[-1].details)


def test_identity_number_is_encrypted_and_revealing_it_is_logged(client, org, people_repo, audit_repo):
    put(client, "u-tech-a", "admin-a", sensitive={"national_id": NID})
    stored = people_repo.profiles[("org-a", "u-tech-a")]
    assert stored.national_id_enc and NID not in stored.national_id_enc
    r = client.post("/v1/people/u-tech-a/national-id", headers=auth("admin-a"))
    assert r.json() == {"national_id": NID}
    assert any(e.action == "profile.national_id_viewed" for e in audit_repo.items["org-a"])


def test_invalid_identity_number_is_refused(client, org):
    r = put(client, "u-tech-a", "admin-a", sensitive={"national_id": "12345678901"})
    assert r.status_code == 422


def test_team_leader_sees_own_team_contact_but_no_identity(client, org):
    put(client, "u-tech-a", "admin-a", contact={"mobile": "0532 418 27 90"}, sensitive={"license_class": "B"})
    put(client, "u-tech-a2", "admin-a", contact={"mobile": "0532 000 00 00"})
    mine = client.get("/v1/people/u-tech-a", headers=auth("lead-a")).json()
    assert mine["contact"]["mobile"] == "0532 418 27 90"
    assert mine["sensitive"] is None and mine["documents"] is None
    other = client.get("/v1/people/u-tech-a2", headers=auth("lead-a")).json()
    assert other["contact"] is None  # not in the leader's team
    assert client.post("/v1/people/u-tech-a/national-id", headers=auth("lead-a")).status_code == 403
    assert put(client, "u-tech-a", "lead-a", contact={"mobile": "0500 000 00 00"}).status_code == 403


def test_person_edits_own_contact_but_not_work_or_identity(client, org, people_repo):
    r = put(
        client,
        "u-tech-a",
        "tech-a",
        contact={"mobile": "0544 111 22 33"},
        emergency={"name": "Ali Demir", "relation": "Babası", "phone": "0544 999 88 77"},
    )
    assert r.status_code == 200 and r.json()["can"]["edit_contact"] is True
    assert people_repo.phones[("org-a", "u-tech-a")] == "0544 111 22 33"  # also the member's phone
    assert put(client, "u-tech-a", "tech-a", work={"position": "Müdür"}).status_code == 403
    assert put(client, "u-tech-a", "tech-a", sensitive={"license_class": "C"}).status_code == 403
    # A colleague (employees.view all, no contact permission) sees work fields only.
    other = client.get("/v1/people/u-tech-a", headers=auth("tech-a2")).json()
    assert other["contact"] is None and other["emergency"] is None


def test_custom_hr_role_sees_everything(client, org, monkeypatch):
    rid = hr_role(client)
    as_role(monkeypatch, "hr", "u-hr", rid)
    put(client, "u-tech-a", "admin-a", sensitive={"national_id": NID})
    assert client.post("/v1/people/u-tech-a/national-id", headers=auth("hr")).json()["national_id"] == NID


def test_unknown_person_and_other_company(client, org):
    assert client.get("/v1/people/u-nobody", headers=auth("admin-a")).status_code == 404
    assert client.get("/v1/people/u-tech-a", headers=auth("admin-b")).status_code == 404


# ---- documents -------------------------------------------------------------------------------------


def upload(
    client,
    who="admin-a",
    title="Sağlık raporu",
    expires="2026-12-02",
    body=b"%PDF-1.4 x",
    ct="application/pdf",
):
    params = {"title": title}
    if expires:
        params["expires_on"] = expires
    return client.post(
        "/v1/people/u-tech-a/documents",
        params=params,
        content=body,
        headers={**auth(who), "Content-Type": ct},
    )


def test_documents_upload_open_delete_and_log(client, org, audit_repo):
    r = upload(client)
    assert r.status_code == 201, r.text
    doc = r.json()
    card = client.get("/v1/people/u-tech-a", headers=auth("admin-a")).json()
    assert card["documents_total"] == 1 and card["documents"][0]["title"] == "Sağlık raporu"
    f = client.get(f"/v1/people/u-tech-a/documents/{doc['id']}", headers=auth("admin-a"))
    assert (
        f.status_code == 200
        and f.content == b"%PDF-1.4 x"
        and f.headers["cache-control"] == "private, no-store"
    )
    actions = [e.action for e in audit_repo.items["org-a"]]
    assert "profile.document_added" in actions and "profile.document_opened" in actions
    # The person sees and opens their own documents (not logged as someone else's access).
    own = client.get("/v1/people/u-tech-a", headers=auth("tech-a")).json()
    assert own["documents"][0]["id"] == doc["id"]
    n = len(audit_repo.items["org-a"])
    assert client.get(f"/v1/people/u-tech-a/documents/{doc['id']}", headers=auth("tech-a")).status_code == 200
    assert len(audit_repo.items["org-a"]) == n
    # Others only get the counts.
    lead = client.get("/v1/people/u-tech-a", headers=auth("lead-a")).json()
    assert lead["documents"] is None and lead["documents_total"] == 1
    assert client.get(f"/v1/people/u-tech-a/documents/{doc['id']}", headers=auth("lead-a")).status_code == 403
    assert upload(client, who="tech-a").status_code == 403
    d = client.delete(f"/v1/people/u-tech-a/documents/{doc['id']}", headers=auth("admin-a"))
    assert d.status_code == 204
    assert client.get("/v1/people/u-tech-a", headers=auth("admin-a")).json()["documents_total"] == 0


def test_document_type_and_size_limits(client, org):
    assert upload(client, ct="text/html", body=b"<script>").status_code == 415
    assert upload(client, body=b"x" * (5 * 1024 * 1024 + 1)).status_code == 413


def test_document_status_and_expiry_alerts(client, org, app, people_repo, notif_repo):
    from app.modules.people.api import get_service

    service = get_service()
    today = service.now().date()
    upload(client, title="İSG sertifikası", expires=(today - timedelta(days=1)).isoformat())
    upload(client, title="Sağlık raporu", expires=(today + timedelta(days=15)).isoformat())
    upload(client, title="Ehliyet", expires=(today + timedelta(days=900)).isoformat())
    card = client.get("/v1/people/u-tech-a", headers=auth("admin-a")).json()
    assert {d["title"]: d["status"] for d in card["documents"]} == {
        "İSG sertifikası": "expired",
        "Sağlık raporu": "expiring",
        "Ehliyet": "valid",
    }
    assert card["documents_expired"] == 1 and card["documents_expiring"] == 1
    sent = []
    assert service.check_documents(lambda d, s: sent.append((d.title, s))) == 2
    assert sorted(sent) == [("Sağlık raporu", "30"), ("İSG sertifikası", "overdue")]
    assert service.check_documents(lambda d, s: sent.append(1)) == 0  # once per stage


# ---- direct accounts and password links ------------------------------------------------------------


def create_account(client, who="admin-a", **over):
    body = {
        "display_name": "Onur Koç",
        "email": "Onur.Koc@bogazici.com.tr",
        "role": "field_technician",
        "phone": "0532 418 27 90",
        "team_id": "t1",
        "position": "Teknisyen",
        "department": "Elektrik",
        "send_email": True,
        **over,
    }
    return client.post("/v1/organizations/org-a/accounts", json=body, headers=auth(who))


def token_of(link: str) -> str:
    return link.rsplit("/", 1)[1]


def test_create_account_then_set_password(
    client, org, repo, claims, accounts, mailer, people_repo, audit_repo
):
    r = create_account(client)
    assert r.status_code == 201, r.text
    out = r.json()
    uid = out["uid"]
    assert out["link"].startswith("https://app.test/sifre/") and out["emailed"] is True
    assert repo.members[("org-a", uid)].email == "onur.koc@bogazici.com.tr"
    assert uid in repo.team_members["t1"]
    assert claims.claims[uid] == {"org": "org-a", "role": "field_technician"}
    assert people_repo.profiles[("org-a", uid)].position == "Teknisyen"
    assert mailer.sent[-1].to == ["onur.koc@bogazici.com.tr"] and out["link"] in mailer.sent[-1].text
    assert any(e.action == "account.created" for e in audit_repo.items["org-a"])
    token = token_of(out["link"])
    info = client.get(f"/v1/password-setup/{token}")
    assert info.status_code == 200
    assert (
        info.json()["organization_name"] == "Boğaziçi Elektrik"
        and info.json()["email"] == "onur.koc@bogazici.com.tr"
    )
    weak = client.post(f"/v1/password-setup/{token}", json={"password": "kısa"})
    assert weak.status_code == 422 and weak.json()["detail"]["code"] == "weak_password"
    done = client.post(f"/v1/password-setup/{token}", json={"password": "Saha2026!"})
    assert done.status_code == 200 and done.json() == {"email": "onur.koc@bogazici.com.tr"}
    assert accounts.passwords[uid] == "Saha2026!"
    # One use only.
    assert client.post(f"/v1/password-setup/{token}", json={"password": "Baska2026!"}).status_code == 410
    assert client.get(f"/v1/password-setup/{token}").status_code == 410


def test_new_link_revokes_the_old_one_and_links_expire(client, org, wf_repo, people_repo):
    first = token_of(create_account(client).json()["link"])
    uid = next(iter(people_repo.setups.values())).uid
    from app.modules.workforce.service import MemberView

    wf_repo._members["org-a"].append(
        MemberView(uid, "Onur Koç", "onur.koc@bogazici.com.tr", "field_technician")
    )
    r = client.post(f"/v1/people/{uid}/password-link", json={}, headers=auth("admin-a"))
    assert r.status_code == 201 and r.json()["emailed"] is False
    assert client.get(f"/v1/password-setup/{first}").status_code == 410
    second = token_of(r.json()["link"])
    for s in people_repo.setups.values():
        s.expires_at = datetime.now(UTC) - timedelta(minutes=1)
    assert client.get(f"/v1/password-setup/{second}").status_code == 410
    assert client.get("/v1/password-setup/not-a-token").status_code == 410


def test_account_rules(client, org, monkeypatch, accounts):
    assert create_account(client, email="elif@bogazici-elektrik.com.tr").status_code == 409  # already exists
    assert create_account(client, role="no_such_role").status_code == 422
    assert create_account(client, role="customer").status_code == 422  # customers use invite codes
    assert create_account(client, who="tech-a").status_code == 403
    assert create_account(client, who="admin-b").status_code == 403  # another company
    assert create_account(client, team_id="nope").status_code == 422
    # Someone with employees.invite cannot create an account stronger than their own role.
    assert create_account(client, who="ops-a", role="company_admin").status_code == 403
    junior = client.post(
        "/v1/roles",
        json={
            "name": "Stajyer",
            "description": "",
            "color": "475569",
            "app": "field",
            "grants": {"workorders.view": "own", "workorders.work": None},
        },
        headers=auth("admin-a"),
    ).json()["id"]
    assert create_account(client, who="ops-a", email="yeni@bogazici.com.tr", role=junior).status_code == 201
    # The person themselves / a technician cannot make password links.
    assert (
        client.post("/v1/people/u-tech-a/password-link", json={}, headers=auth("tech-a")).status_code == 403
    )
    assert not accounts.deleted


def test_failed_member_write_removes_the_firebase_account(client, org, repo, accounts, monkeypatch):
    def boom(*a, **k):
        raise RuntimeError("firestore down")

    monkeypatch.setattr(repo, "add_member", boom)
    assert create_account(client).status_code == 500
    assert accounts.deleted == ["u-new-1"]


def test_plan_seat_limit_applies(client, org, billing, monkeypatch):
    from app.modules.people.api import get_service

    monkeypatch.setattr(get_service().organizations, "seats", lambda org: False)
    assert create_account(client).status_code == 402


def test_date_helpers_on_card(client, org):
    r = put(client, "u-tech-a", "admin-a", work={"start_date": "14.03.2022"})
    assert r.status_code == 422
    r = put(
        client,
        "u-tech-a",
        "admin-a",
        sensitive={"birth_date": (date.today() + timedelta(days=2)).isoformat()},
    )
    assert r.status_code == 422


def test_change_log_hides_the_short_duplicate_of_an_invite():
    from app.core.security import Principal
    from app.modules.audit.service import AuditRecord, AuditService, InMemoryAuditRepository

    repo = InMemoryAuditRepository()
    at = datetime.now(UTC)
    owner = Principal("u-admin-a", "a@x.com", "org-a", None, role_id="company_admin")
    svc = AuditService(repo, names=lambda org: {"u-admin-a": "Selin Kaya"}, now=lambda: at)
    svc.record(owner, "invite.created", "invite", target="yeni@x.com")
    repo.add(AuditRecord("legacy", "org-a", at, "invite.created", "invite", "u-admin-a", ""))  # same moment
    repo.add(AuditRecord("old", "org-a", at - timedelta(days=3), "invite.created", "invite", "u-admin-a", ""))
    rows = svc.list(owner)
    assert [r.id for r in rows if r.id in ("legacy", "old")] == ["old"]
    assert len(rows) == 2 and rows[1].actor_name == "Selin Kaya"  # old entry gets the current name


def test_operations_manager_can_add_field_technicians(client, org):
    """Sharing one's own location is a duty, not a power: it does not block handing out the role."""
    r = create_account(client, who="ops-a", email="teknisyen@bogazici.com.tr", role="field_technician")
    assert r.status_code == 201, r.text
    from app.core.permissions import PRESETS, covers

    assert covers(
        PRESETS["operations_manager"].grants, PRESETS["team_leader"].grants
    )  # invites use the same rule
