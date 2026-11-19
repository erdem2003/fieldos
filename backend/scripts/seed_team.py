"""Builds a 10-person test structure in an existing company through the API (in-process, real Firestore,
real Firebase accounts without passwords). Each person gets a one-time set-password link.

    PYTHONPATH=. uv run python scripts/seed_team.py <org_id> <owner_uid> <out_file>

Creates: stock permissions on the preset roles, two teams, ten accounts (set-password links), two vans
(vehicle warehouses), a main depot with six items and stock, transfers to the vans, nine work
orders in several states, materials used on one job and a pending material request.
"""

from __future__ import annotations

import sys

from fastapi.testclient import TestClient

from app.core.config import get_settings
from app.main import create_app

ORG, OWNER, OUT = sys.argv[1], sys.argv[2], sys.argv[3]
DOMAIN = "tpotc.example.com"
TOKENS: dict[str, dict] = {"owner": {"uid": OWNER, "email": "owner@" + DOMAIN, "org": ORG, "role": "company_admin"}}


class Verifier:
    def verify(self, token: str) -> dict:
        if token not in TOKENS:
            raise ValueError("unknown token")
        return dict(TOKENS[token])


def h(who: str) -> dict:
    return {"Authorization": f"Bearer {who}"}


def ok(r, what: str):
    if r.status_code >= 300:
        raise SystemExit(f"{what}: {r.status_code} {r.text[:300]}")
    print("  ok ", what, flush=True)
    return r.json() if r.content else None


settings = get_settings()
settings = settings.model_copy(update={"sla_check_seconds": 0})
app = create_app(settings, verifier=Verifier())
c = TestClient(app)

print("1. Roller: stok yetkileri")
roles = {r["id"]: r for r in ok(c.get("/v1/roles", headers=h("owner")), "roller")}
stock = {
    "operations_manager": {"stock.view": "all", "stock.manage": None, "stock.approve": None, "stock.count": None},
    "team_leader": {"stock.view": "team", "stock.request": None, "stock.use": None},
    "field_technician": {"stock.view": "own", "stock.request": None, "stock.use": None},
}
for rid, add in stock.items():
    r = roles.get(rid)
    if r and not any(k.startswith("stock.") for k in r["grants"]):
        body = {k: r[k] for k in ("name", "description", "color", "app")} | {"grants": {**r["grants"], **add}}
        ok(c.put(f"/v1/roles/{rid}", headers=h("owner"), json=body), f"{r['name']} + stok")
hr_role = next((rid for rid, r in roles.items() if r["name"] == "İnsan Kaynakları"), "operations_manager")

print("2. Ekipler")
team_k = ok(c.post("/v1/teams", headers=h("owner"), json={"name": "Kadıköy Arıza", "region": "Kadıköy", "skills": [], "leader_uid": None, "member_uids": []}), "Kadıköy Arıza")
team_u = ok(c.post("/v1/teams", headers=h("owner"), json={"name": "Üsküdar Bakım", "region": "Üsküdar", "skills": [], "leader_uid": None, "member_uids": []}), "Üsküdar Bakım")

print("3. Hesaplar")
people = [
    ("Selin Aydın", "selin.aydin", "operations_manager", None, "Operasyon müdürü", "Operasyon"),
    ("Deniz Yılmaz", "deniz.yilmaz", hr_role, None, "İK uzmanı", "İnsan Kaynakları"),
    ("Murat Kaya", "murat.kaya", "team_leader", team_k["id"], "Ekip lideri", "Arıza"),
    ("Onur Koç", "onur.koc", "field_technician", team_k["id"], "Kıdemli teknisyen", "Arıza"),
    ("Elif Demir", "elif.demir", "field_technician", team_k["id"], "Teknisyen", "Arıza"),
    ("Can Şahin", "can.sahin", "field_technician", team_k["id"], "Teknisyen", "Arıza"),
    ("Zeynep Arslan", "zeynep.arslan", "team_leader", team_u["id"], "Ekip lideri", "Bakım"),
    ("Gökhan Tekin", "gokhan.tekin", "field_technician", team_u["id"], "Kıdemli teknisyen", "Bakım"),
    ("Fatma Yıldız", "fatma.yildiz", "field_technician", team_u["id"], "Teknisyen", "Bakım"),
    ("Emre Çelik", "emre.celik", "field_technician", team_u["id"], "Teknisyen", "Bakım"),
]
made = []
for i, (name, local, role, team, pos, dep) in enumerate(people):
    email = f"{local}@{DOMAIN}"
    r = ok(
        c.post(
            f"/v1/organizations/{ORG}/accounts",
            headers=h("owner"),
            json={"display_name": name, "email": email, "role": role, "phone": f"0532 100 00 {i + 10:02d}",
                  "team_id": team, "position": pos, "department": dep},
        ),
        name,
    )
    TOKENS[r["uid"]] = {"uid": r["uid"], "email": email, "org": ORG, "role": role}
    made.append((name, email, roles.get(role, {}).get("name", role), team, r["uid"], r["link"], r["expires_at"]))
uid = {m[0]: m[4] for m in made}

print("4. Ekip liderleri ve üyeler")
for team, leader, members in (
    (team_k, "Murat Kaya", ["Onur Koç", "Elif Demir", "Can Şahin"]),
    (team_u, "Zeynep Arslan", ["Gökhan Tekin", "Fatma Yıldız", "Emre Çelik"]),
):
    ok(c.put(f"/v1/teams/{team['id']}", headers=h("owner"), json={"name": team["name"], "region": team["region"], "skills": [],
                                                                   "leader_uid": uid[leader], "member_uids": [uid[leader]] + [uid[m] for m in members]}), team["name"])

print("5. Araçlar")
ok(c.post("/v1/vehicles", headers=h("owner"), json={"plate": "34 TPO 101", "type": "van", "make_model": "Ford Transit Custom", "year": 2023, "team_id": team_k["id"]}), "34 TPO 101")
ok(c.post("/v1/vehicles", headers=h("owner"), json={"plate": "34 TPO 207", "type": "van", "make_model": "Fiat Doblo", "year": 2022, "team_id": team_u["id"]}), "34 TPO 207")

print("6. Depo ve stok")
whs = ok(c.get("/v1/stock/warehouses", headers=h("owner")), "depolar")
main = next((w for w in whs if w["kind"] == "main"), None) or ok(
    c.post("/v1/stock/warehouses", headers=h("owner"), json={"name": "Merkez Depo", "kind": "main", "location": "Kadıköy", "manager_uid": uid["Selin Aydın"]}), "Merkez Depo")
van_k = next(w for w in whs if w["kind"] == "vehicle" and w["team_id"] == team_k["id"])
van_u = next(w for w in whs if w["kind"] == "vehicle" and w["team_id"] == team_u["id"])
items_def = [
    ("KBL-0325", "NYY 3×2,5 kablo", "Kablo", "m", 42, 200, 500),
    ("KSC-016", "Kesici 16A C tipi", "Kesici", "adet", 185, 8, 20),
    ("SGR-025", "OG sigorta 25A", "Sigorta", "adet", 90, 10, 30),
    ("PBC-025", "Kablo pabucu 25 mm²", "Bağlantı", "adet", 12, 50, 150),
    ("BNT-019", "İzole bant", "Sarf", "rulo", 35, 20, 40),
    ("MHR-001", "Sayaç mührü", "Sarf", "adet", 5, 100, 400),
]
items = {}
for code, name, cat, unit, price, mn, _ in items_def:
    it = ok(c.post("/v1/stock/items", headers=h("owner"), json={"code": code, "name": name, "category": cat, "unit": unit, "unit_price": price,
                                                                   "min_levels": {main["id"]: mn, van_k["id"]: max(1, mn // 10), van_u["id"]: max(1, mn // 10)}}), name)
    items[code] = it["id"]
ok(c.post("/v1/stock/moves", headers=h("owner"), json={"kind": "receipt", "warehouse_id": main["id"], "doc_no": "İrsaliye 1001",
                                                        "lines": [{"item_id": items[d[0]], "qty": d[6], "unit_price": d[4]} for d in items_def]}), "stok girişi")
for van in (van_k, van_u):
    ok(c.post("/v1/stock/moves", headers=h("owner"), json={"kind": "transfer", "warehouse_id": main["id"], "to_warehouse_id": van["id"],
                                                            "lines": [{"item_id": items["KBL-0325"], "qty": 60}, {"item_id": items["KSC-016"], "qty": 4},
                                                                      {"item_id": items["PBC-025"], "qty": 20}, {"item_id": items["BNT-019"], "qty": 5}]}), f"transfer {van['name']}")

print("7. İş emirleri")
jobs = [
    ("Trafo merkezinde aşırı ısınma", "CRITICAL", team_k, "Onur Koç", "Moda Cd. 112, Kadıköy", "Kadıköy", ["ACCEPTED", "ON_THE_WAY", "IN_PROGRESS"]),
    ("Sokak aydınlatması arızası", "HIGH", team_k, "Elif Demir", "Bahariye Cd. 45, Kadıköy", "Kadıköy", ["ACCEPTED"]),
    ("Pano kesici değişimi", "MEDIUM", team_k, "Can Şahin", "Fenerbahçe Mh., Kadıköy", "Kadıköy", []),
    ("Kablo hattı kontrolü", "LOW", team_k, "Onur Koç", "Caferağa Mh., Kadıköy", "Kadıköy", []),
    ("OG hücre bakımı", "HIGH", team_u, "Gökhan Tekin", "Altunizade, Üsküdar", "Üsküdar", ["ACCEPTED", "ON_THE_WAY"]),
    ("Sayaç değişimi (12 adet)", "MEDIUM", team_u, "Fatma Yıldız", "Kuzguncuk, Üsküdar", "Üsküdar", ["ACCEPTED", "ON_THE_WAY", "IN_PROGRESS"]),
    ("Topraklama ölçümü", "LOW", team_u, "Emre Çelik", "Çengelköy, Üsküdar", "Üsküdar", []),
    ("Enerji kesintisi bildirimi", "CRITICAL", team_u, "Gökhan Tekin", "Bağlarbaşı, Üsküdar", "Üsküdar", []),
    ("Bina girişinde kaçak akım", "HIGH", None, None, "Acıbadem Cd. 20, Kadıköy", "Kadıköy", []),
]
first = None
for title, prio, team, who, addr, region, path in jobs:
    body = {"title": title, "description": "Test için oluşturuldu.", "category": "Elektrik", "priority": prio,
            "location": {"address": addr, "region": region}, "assignee_ids": [uid[who]] if who else []}
    if team:
        body["team_id"] = team["id"]
    wo = ok(c.post("/v1/work-orders", headers=h("owner"), json=body), title)
    for to in path:
        ok(c.post(f"/v1/work-orders/{wo['id']}/transitions", headers=h(uid[who]), json={"to": to, "reason": None}), f"  → {to}")
    if first is None:
        first = wo

print("8. Malzeme kullanımı ve talep")
ok(c.post(f"/v1/work-orders/{first['id']}/materials", headers=h(uid["Onur Koç"]),
          json={"lines": [{"item_id": items["KSC-016"], "qty": 2}, {"item_id": items["PBC-025"], "qty": 6}]}), "WO malzeme")
ok(c.post("/v1/stock/requests", headers=h(uid["Gökhan Tekin"]),
          json={"source_warehouse_id": main["id"], "lines": [{"item_id": items["SGR-025"], "qty": 4}, {"item_id": items["BNT-019"], "qty": 3}],
                "note": "Yarın sabah alırım"}), "malzeme talebi")

with open(OUT, "w", encoding="utf-8") as f:
    f.write("FieldOS · TP OTC test hesapları\n")
    f.write("Her bağlantı tek kullanımlık ve 72 saat geçerli. Bağlantıyı açıp şifreyi sen belirle, sonra e-posta ile giriş yap.\n\n")
    for name, email, role, team, _, link, exp in made:
        tname = {team_k["id"]: "Kadıköy Arıza", team_u["id"]: "Üsküdar Bakım"}.get(team, "—")
        f.write(f"{name}  ·  {role}  ·  {tname}\n  E-posta: {email}\n  Şifre belirleme: {link}\n  Son geçerlilik: {exp}\n\n")
print("Bitti ->", OUT)
