"""Removes the data left by the live UI test in a company (through the API, as the owner):
the TEST-* items are retired (their remaining stock issued out, then deactivated), the depot made
during the test gets a proper name and manager, and the owner's own card test values are cleared.

    PYTHONPATH=. uv run python scripts/cleanup_test_data.py <org_id> <owner_uid> [manager_uid]
"""

from __future__ import annotations

import sys

from fastapi.testclient import TestClient

from app.core.config import get_settings
from app.main import create_app

ORG, OWNER = sys.argv[1], sys.argv[2]
MANAGER = sys.argv[3] if len(sys.argv) > 3 else None
TOKENS = {"owner": {"uid": OWNER, "email": "owner@x.example.com", "org": ORG, "role": "company_admin"}}


class Verifier:
    def verify(self, token: str) -> dict:
        return dict(TOKENS[token])


def ok(r, what):
    if r.status_code >= 300:
        raise SystemExit(f"{what}: {r.status_code} {r.text[:300]}")
    print("  ok ", what, flush=True)
    return r.json() if r.content else None


H = {"Authorization": "Bearer owner"}
app = create_app(get_settings().model_copy(update={"sla_check_seconds": 0}), verifier=Verifier())
c = TestClient(app)

for it in ok(c.get("/v1/stock/items", headers=H), "malzemeler"):
    if not it["code"].startswith("TEST-"):
        continue
    for wh, qty in it["levels"].items():
        if qty > 0:
            ok(c.post("/v1/stock/moves", headers=H, json={"kind": "issue", "warehouse_id": wh, "note": "Test verisi temizliği",
                                                         "lines": [{"item_id": it["id"], "qty": qty}]}), f"{it['code']} stok çıkışı {qty}")
    body = {k: it[k] for k in ("code", "name", "category", "unit", "unit_price", "min_levels")} | {"active": False, "min_levels": {}}
    ok(c.put(f"/v1/stock/items/{it['id']}", headers=H, json=body), f"{it['code']} pasif")

if MANAGER is None:  # the operations manager of the test structure, when there is one
    MANAGER = next((m["uid"] for m in ok(c.get("/v1/members", headers=H), "çalışanlar") if m["role"] == "operations_manager"), None)
for w in ok(c.get("/v1/stock/warehouses", headers=H), "depolar"):
    if w["name"].startswith("Test "):
        ok(c.put(f"/v1/stock/warehouses/{w['id']}", headers=H,
                 json={"name": w["name"].removeprefix("Test "), "kind": w["kind"], "location": w["location"], "manager_uid": MANAGER}),
           f"{w['name']} -> {w['name'].removeprefix('Test ')}")

ok(c.put(f"/v1/people/{OWNER}", headers=H, json={
    "work": {"position": None, "department": None, "employee_no": None, "start_date": None, "employment_type": None, "manager_uid": None},
    "contact": {"mobile": None, "personal_email": None, "address": None},
    "emergency": {"name": None, "relation": None, "phone": None},
    "sensitive": {"national_id": "", "birth_date": None, "license_class": None},
}), "sahip kartı temizlendi")
print("Bitti")
