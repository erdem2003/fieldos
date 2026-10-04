"""End-to-end check of the work order lifecycle against real Firebase/Firestore.

Usage: PYTHONPATH=. uv run python scripts/e2e_work_orders.py <web-api-key> [api-base-url]
Creates an organization with an admin and a technician, runs a full work order lifecycle,
then deletes everything it created.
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


uids: list[str] = []
org_id = code = None
try:
    stamp = int(time.time())
    pw = secrets.token_urlsafe(12) + "1"
    admin = sign_up(f"e2e-wo-admin-{stamp}@example.com", pw)
    uids.append(admin["localId"])
    org_id = api(
        "POST",
        "/v1/organizations",
        admin["idToken"],
        json={
            "name": "E2E İş Emri A.Ş.",
            "sector": "Elektrik dağıtım",
            "team_size": "1-20",
            "time_zone": "Europe/Istanbul",
            "admin_name": "E2E Admin",
        },
    ).json()["organization_id"]
    admin_token = refresh(admin["refreshToken"])

    tech_email = f"e2e-wo-tech-{stamp}@example.com"
    code = api(
        "POST",
        f"/v1/organizations/{org_id}/invites",
        admin_token,
        json={"email": tech_email, "role": "field_technician"},
    ).json()["code"]
    tech = sign_up(tech_email, pw)
    uids.append(tech["localId"])
    api("POST", f"/v1/invites/{code}/accept", tech["idToken"])
    tech_token = refresh(tech["refreshToken"])
    step("setup org + admin + technician", True, org_id)

    body = {
        "title": "Trafo arızası — TM-14 Moda",
        "category": "Trafo",
        "priority": "CRITICAL",
        "location": {"address": "Caferağa Mah. Moda Cd. 112, Kadıköy", "region": "Kadıköy"},
        "assignee_ids": [tech["localId"]],
    }
    r = api("POST", "/v1/work-orders", admin_token, json=body)
    step("create work order", r.status_code == 201 and r.json()["number"] == "WO-0001", r.text[:200])
    wo = r.json()
    r2 = api("POST", "/v1/work-orders", admin_token, json={**body, "priority": "LOW", "assignee_ids": []})
    step("second work order gets next number", r2.json()["number"] == "WO-0002", r2.json()["number"])

    mine = api("GET", "/v1/work-orders", tech_token).json()["items"]
    step(
        "technician lists only own work (Firestore query)",
        [w["id"] for w in mine] == [wo["id"]],
        str(len(mine)),
    )
    all_open = api("GET", "/v1/work-orders?status=CREATED&status=ASSIGNED", admin_token).json()["items"]
    step("manager filtered list ordered by SLA", [w["number"] for w in all_open] == ["WO-0001", "WO-0002"])

    for to in ["ACCEPTED", "ON_THE_WAY", "IN_PROGRESS", "PENDING_REVIEW"]:
        r = api("POST", f"/v1/work-orders/{wo['id']}/transitions", tech_token, json={"to": to})
        step(f"technician → {to}", r.status_code == 200, r.text[:120])
    stale = api(
        "POST",
        f"/v1/work-orders/{wo['id']}/transitions",
        tech_token,
        json={"to": "BLOCKED", "expected_status": "ASSIGNED", "reason": "x"},
    )
    step("stale offline action conflicts", stale.status_code == 409)
    r = api("POST", f"/v1/work-orders/{wo['id']}/transitions", admin_token, json={"to": "COMPLETED"})
    step("manager completes", r.status_code == 200 and r.json()["version"] == 6, r.text[:120])
    hist = api("GET", f"/v1/work-orders/{wo['id']}/history", admin_token).json()
    step("history has 6 events", len(hist) == 6, str([h["to_status"] for h in hist]))
finally:
    from firebase_admin import auth

    ensure_firebase_app(PROJECT)
    db = firestore_client(PROJECT)
    for uid in uids:
        auth.delete_user(uid)
        db.collection("users").document(uid).delete()
    if code:
        db.collection("invites").document(code).delete()
    if org_id:
        db.recursive_delete(db.collection("organizations").document(org_id))
    print(f"cleanup: deleted {len(uids)} users and org {org_id}")
