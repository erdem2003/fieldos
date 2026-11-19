"""Demo requests from the marketing site."""

from tests.conftest import auth

GOOD = {
    "name": "Ayşe Yılmaz",
    "company": "Örnek Elektrik A.Ş.",
    "email": "Ayse@Ornek.com.tr",
    "phone": "0532 000 00 00",
    "team_size": "11-50",
    "sector": "electricity",
    "message": "Arıza ekiplerimiz için bakıyoruz.",
    "consent": True,
}


def post(client, body, ip="203.0.113.7"):
    return client.post("/v1/public/demo-requests", json=body, headers={"X-Forwarded-For": ip})


def test_demo_request_is_stored_without_sign_in(client, lead_repo):
    r = post(client, GOOD)
    assert r.status_code == 201 and r.json() == {"ok": True}
    saved = lead_repo.items[-1]
    assert (
        saved.email == "ayse@ornek.com.tr"
        and saved.company == "Örnek Elektrik A.Ş."
        and saved.status == "new"
    )


def test_validation_and_consent(client):
    assert post(client, {**GOOD, "consent": False}).status_code == 422
    assert post(client, {**GOOD, "email": "nope"}).status_code == 422
    assert post(client, {**GOOD, "team_size": "huge"}).status_code == 422
    assert post(client, {**GOOD, "name": "  "}).status_code == 422


def test_honeypot_looks_successful_but_stores_nothing(client, lead_repo):
    r = post(client, {**GOOD, "website": "http://spam.example"})
    assert r.status_code == 201 and lead_repo.items == []


def test_rate_limit_per_address(client):
    codes = [post(client, GOOD, ip="198.51.100.9").status_code for _ in range(7)]
    assert codes[:5] == [201] * 5 and codes[5:] == [429, 429]
    assert post(client, GOOD, ip="198.51.100.10").status_code == 201


def test_only_platform_owner_reads_requests(client):
    post(client, GOOD)
    assert client.get("/v1/platform/demo-requests", headers=auth("admin-a")).status_code == 403
    rows = client.get("/v1/platform/demo-requests", headers=auth("owner")).json()
    assert rows and rows[0]["company"] == "Örnek Elektrik A.Ş."
