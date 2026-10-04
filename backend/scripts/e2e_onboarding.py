"""End-to-end check of sign-up → organization → invite → join against real Firebase.

Usage: uv run python scripts/e2e_onboarding.py <web-api-key> [api-base-url]
Creates two throwaway users and one organization, then deletes everything it created.
"""

import secrets
import sys
import time

import httpx

from app.core.firebase import ensure_firebase_app, firestore_client

KEY = sys.argv[1]
API = sys.argv[2] if len(sys.argv) > 2 else "http://127.0.0.1:8077"
PROJECT = "fieldos-saha"
IDT = "https://identitytoolkit.googleapis.com/v1"


def sign_up(email: str, password: str) -> dict:
    r = httpx.post(
        f"{IDT}/accounts:signUp?key={KEY}",
        json={"email": email, "password": password, "returnSecureToken": True},
    )
    r.raise_for_status()
    return r.json()


def refresh(refresh_token: str) -> str:
    r = httpx.post(
        f"https://securetoken.googleapis.com/v1/token?key={KEY}",
        data={"grant_type": "refresh_token", "refresh_token": refresh_token},
    )
    r.raise_for_status()
    return r.json()["id_token"]


def api(method: str, path: str, token: str | None = None, **kw) -> httpx.Response:
    headers = {"Authorization": f"Bearer {token}"} if token else {}
    return httpx.request(method, API + path, headers=headers, timeout=30, **kw)


def step(name: str, ok: bool, detail="") -> None:
    print(("PASS " if ok else "FAIL ") + name + (f" — {detail}" if detail else ""))
    if not ok:
        raise SystemExit(1)


created_uids: list[str] = []
org_id = code = None
try:
    stamp = int(time.time())
    admin_email = f"e2e-admin-{stamp}@example.com"
    invitee_email = f"e2e-tech-{stamp}@example.com"
    pw = secrets.token_urlsafe(12) + "1"

    admin = sign_up(admin_email, pw)
    created_uids.append(admin["localId"])
    me = api("GET", "/v1/me", admin["idToken"]).json()
    step("new user has no organization", me["organization_id"] is None, str(me))

    r = api(
        "POST",
        "/v1/organizations",
        admin["idToken"],
        json={
            "name": "E2E Test A.Ş.",
            "sector": "Elektrik dağıtım",
            "team_size": "1-20",
            "time_zone": "Europe/Istanbul",
            "admin_name": "E2E Admin",
        },
    )
    step("create organization", r.status_code == 201, r.text)
    org_id = r.json()["organization_id"]

    admin_token = refresh(admin["refreshToken"])
    me = api("GET", "/v1/me", admin_token).json()
    step("claims after refresh", me["organization_id"] == org_id and me["role"] == "company_admin", str(me))

    r = api(
        "POST",
        f"/v1/organizations/{org_id}/invites",
        admin_token,
        json={"email": invitee_email, "role": "field_technician", "team_name": "Kadıköy-2"},
    )
    step("create invite", r.status_code == 201, r.text)
    code = r.json()["code"]

    r = api("GET", f"/v1/invites/{code}")
    step("public invite preview", r.status_code == 200 and r.json()["email"] == invitee_email, r.text)

    tech = sign_up(invitee_email, pw)
    created_uids.append(tech["localId"])
    r = api("POST", f"/v1/invites/{code}/accept", tech["idToken"])
    step("accept invite", r.status_code == 204, r.text)
    me = api("GET", "/v1/me", refresh(tech["refreshToken"])).json()
    step(
        "invitee joined with role",
        me["organization_id"] == org_id and me["role"] == "field_technician",
        str(me),
    )

    r = api("GET", f"/v1/invites/{code}")
    step("invite is single use", r.status_code == 404)

    other = api(
        "POST",
        f"/v1/organizations/{org_id}/invites",
        tech["idToken"],
        json={"email": "x@example.com", "role": "field_technician"},
    )
    step("technician cannot invite", other.status_code in (401, 403), str(other.status_code))
finally:
    from firebase_admin import auth

    ensure_firebase_app(PROJECT)
    db = firestore_client(PROJECT)
    for uid in created_uids:
        auth.delete_user(uid)
        db.collection("users").document(uid).delete()
    if code:
        db.collection("invites").document(code).delete()
    if org_id:
        db.recursive_delete(db.collection("organizations").document(org_id))
    print(f"cleanup: deleted {len(created_uids)} users, org={org_id}, invite={code}")
