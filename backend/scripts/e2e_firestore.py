"""End-to-end check against the real Firestore project with several users working at the same time.

    PYTHONPATH=. uv run python scripts/e2e_firestore.py

Runs the API in-process with every real Firestore repository, but with a test-only token verifier
(no Firebase Auth accounts, no passwords), no push, no SMTP (mails are kept in memory) and no claims
writes. It creates a throwaway company "E2E <time>", lets seven people use it in parallel (admin,
operations manager, team leader, two technicians, a customer, the platform owner), checks the
results, then deletes everything it created. The demo company is never touched.
"""

from __future__ import annotations

import io
import sys
import time
import traceback
import uuid
from concurrent.futures import ThreadPoolExecutor
from datetime import date, timedelta

from fastapi.testclient import TestClient
from PIL import Image

from app.core.config import Settings, get_settings
from app.core.firebase import firestore_client
from app.core.mail import MemoryMailer
from app.main import create_app
from app.modules.notifications.repository import FirestoreNotificationRepository
from app.modules.notifications.service import NoPush, NotificationService
from app.modules.organizations.repository import FirestoreOrganizationRepository
from app.modules.organizations.service import OrganizationService
from app.modules.reports.repository import FirestoreReportRepository
from app.modules.reports.schedule import FirestoreScheduleRepository, ReportScheduleService
from app.modules.reports.service import ReportService
from app.modules.workforce.service import FirestoreWorkforceRepository

RUN = uuid.uuid4().hex[:6]
TOKENS: dict[str, dict] = {}
RESULTS: list[tuple[str, bool, str]] = []


class TestVerifier:
    """Token = uid; claims follow what the API itself grants (org created, invite accepted)."""

    def verify(self, id_token: str) -> dict:
        if id_token not in TOKENS:
            raise ValueError("unknown test token")
        return dict(TOKENS[id_token])


class TestAccounts:
    """Directly created accounts become test users (no Firebase Auth account, no real password)."""

    def __init__(self) -> None:
        self.passwords: dict[str, str] = {}
        self.made = 0

    def create_user(self, email: str, display_name: str) -> str:
        self.made += 1
        uid = person(f"acc{self.made}")
        TOKENS[uid]["email"] = email
        return uid

    def set_password(self, uid: str, password: str) -> None:
        self.passwords[uid] = password

    def delete_user(self, uid: str) -> None:
        TOKENS.pop(uid, None)


ACCOUNTS = TestAccounts()
# Throwaway key: identity numbers written by this run are deleted with the company.
PII_KEY = "q0f8pT6m9wT4mJ0eQqgH1m3s0W1w5o6Zk2xY8nB7c4E="


class TestClaims:
    def set_claims(self, uid, organization_id, role) -> None:
        TOKENS[uid].update(org=organization_id, role=getattr(role, "value", role))


def person(key: str, role: str | None = None) -> str:
    uid = f"e2e-{RUN}-{key}"
    TOKENS[uid] = {
        "uid": uid,
        "email": f"{key}.{RUN}@e2e-fieldos-test.com",
        **({"role": role} if role else {}),
    }
    return uid


def h(uid: str, **extra) -> dict:
    return {"Authorization": f"Bearer {uid}", **extra}


def check(name: str, ok: bool, detail: str = "") -> None:
    RESULTS.append((name, bool(ok), detail))
    print(
        ("  OK  " if ok else "  FAIL") + f"  {name}" + (f"  ({detail})" if detail and not ok else ""),
        flush=True,
    )


def jpeg() -> bytes:
    out = io.BytesIO()
    Image.new("RGB", (64, 48), (30, 120, 200)).save(out, "JPEG")
    return out.getvalue()


def build_app():
    settings = get_settings()
    settings = Settings(
        **{**settings.model_dump(), "sla_check_seconds": 0, "pii_key": PII_KEY, "app_url": "https://e2e.test"}
    )
    db = firestore_client(settings.firebase_project_id)
    wf = FirestoreWorkforceRepository(db)
    reports = ReportService(FirestoreReportRepository(db), wf)
    mailer = MemoryMailer()
    app = create_app(
        settings,
        verifier=TestVerifier(),
        organization_service=OrganizationService(FirestoreOrganizationRepository(db), TestClaims()),
        notification_service=NotificationService(FirestoreNotificationRepository(db), NoPush()),
        report_service=reports,
        schedule_service=ReportScheduleService(
            FirestoreScheduleRepository(db), reports, mailer, time_zone=wf.time_zone, org_name=lambda o: "E2E"
        ),
        accounts=ACCOUNTS,
        mailer=mailer,
    )
    return app, db, mailer


def sweep(db) -> None:
    """Removes companies left by an earlier run that stopped before cleaning up (test users only)."""
    from google.cloud.firestore_v1.base_query import FieldFilter
    from google.cloud.firestore_v1.field_path import FieldPath

    stale = db.collection("users").where(
        filter=FieldFilter(FieldPath.document_id(), ">=", db.collection("users").document("e2e-"))
    )
    stale = stale.where(
        filter=FieldFilter(FieldPath.document_id(), "<", db.collection("users").document("e2e."))
    )
    orgs = set()
    for snap in stale.stream():
        org = (snap.to_dict() or {}).get("organizationId")
        if org:
            orgs.add(org)
        snap.reference.delete()
    for org in orgs:
        cleanup(db, org)


def main() -> int:
    app, db, mailer = build_app()
    sweep(db)
    admin, ops, lead, tech1, tech2, cust = (
        person(k) for k in ("admin", "ops", "lead", "tech1", "tech2", "cust")
    )
    owner = person("owner", role="super_admin")
    clients = {u: TestClient(app) for u in (admin, ops, lead, tech1, tech2, cust, owner)}
    c = clients[admin]
    org_id = None
    started = time.monotonic()
    try:
        # 1. Company and invites
        print("1. Şirket, davetler")
        r = c.post(
            "/v1/organizations",
            headers=h(admin),
            json={
                "name": f"E2E {RUN}",
                "sector": "Elektrik dağıtım",
                "team_size": "1-20",
                "time_zone": "Europe/Istanbul",
                "admin_name": "E2E Yönetici",
            },
        )
        check("Şirket oluşturuldu", r.status_code == 201, r.text[:200])
        org_id = r.json()["organization_id"]
        roles = {
            ops: "operations_manager",
            lead: "team_leader",
            tech1: "field_technician",
            tech2: "field_technician",
            cust: "customer",
        }

        def invite_and_join(uid: str) -> bool:
            inv = c.post(
                f"/v1/organizations/{org_id}/invites",
                headers=h(admin),
                json={"email": TOKENS[uid]["email"], "role": roles[uid]},
            )
            if inv.status_code != 201:
                print("    davet:", inv.status_code, inv.text[:200])
                return False
            code = inv.json()["code"]
            ok = clients[uid].post(
                f"/v1/invites/{code}/accept", headers=h(uid), json={"display_name": uid.split("-")[-1]}
            )
            return ok.status_code == 204

        with ThreadPoolExecutor(5) as pool:
            joined = list(pool.map(invite_and_join, roles))
        check("5 kişi aynı anda davetle katıldı", all(joined), str(joined))
        members = c.get("/v1/members", headers=h(admin)).json()
        check(
            "Çalışanlar listesi 5 kişi (müşteri hariç)",
            len([m for m in members if m["role"] != "customer"]) == 5,
            str(len(members)),
        )

        # 2. Team, equipment, vehicle, templates
        print("2. Ekip, ekipman, araç")
        team = clients[ops].post(
            "/v1/teams",
            headers=h(ops),
            json={
                "name": "E2E Ekibi",
                "region": "Kadıköy",
                "skills": [],
                "leader_uid": lead,
                "member_uids": [tech1, tech2],
            },
        )
        check("Ekip kuruldu", team.status_code == 201, team.text[:200])
        team = team.json()
        asset = clients[ops].post(
            "/v1/assets",
            headers=h(ops),
            json={"name": "E2E Trafo", "category": "Trafo", "address": "Moda Cd. 1", "region": "Kadıköy"},
        )
        check("Ekipman eklendi", asset.status_code == 201, asset.text[:200])
        asset = asset.json()
        veh = clients[ops].post(
            "/v1/vehicles",
            headers=h(ops),
            json={
                "plate": f"34 E2E {RUN[:3].upper()}",
                "team_id": team["id"],
                "inspection_until": (date.today() + timedelta(days=5)).isoformat(),
            },
        )
        check("Araç eklendi ve ekibe atandı", veh.status_code == 201, veh.text[:200])
        tv = clients[tech1].get("/v1/vehicles", headers=h(tech1)).json()
        check("Teknisyen ekip aracını görüyor", any(v["team_id"] == team["id"] for v in tv))

        # 3. Work orders created at the same time
        print("3. Aynı anda iş emirleri ve müşteri talebi")
        wo_body = lambda i: {  # noqa: E731
            "title": f"E2E arıza {i} trafo",
            "description": "test",
            "category": "Trafo",
            "priority": "HIGH",
            "location": {"address": f"Moda Cd. {i}", "region": "Kadıköy"},
            "team_id": team["id"],
            "assignee_ids": [tech1 if i % 2 else tech2],
            "asset_id": asset["id"],
        }
        with ThreadPoolExecutor(6) as pool:
            created = list(
                pool.map(
                    lambda i: clients[ops].post("/v1/work-orders", headers=h(ops), json=wo_body(i)),
                    range(1, 6),
                )
            )
            req_f = pool.submit(
                lambda: clients[cust].post(
                    "/v1/customer/requests",
                    headers=h(cust),
                    json={
                        "title": "E2E sokak lambası",
                        "description": "yanmıyor",
                        "address": "Moda Cd. 9",
                        "urgent": True,
                    },
                )
            )
        check(
            "5 iş emri paralel açıldı",
            all(x.status_code == 201 for x in created),
            str([x.status_code for x in created]),
        )
        numbers = [x.json()["number"] for x in created]
        check("İş emri numaraları benzersiz", len(set(numbers)) == 5, str(numbers))
        req = req_f.result()
        check("Müşteri arıza bildirdi", req.status_code == 201, req.text[:200])
        req = req.json()
        fault = clients[tech1].post(
            f"/v1/assets/{asset['id']}/faults",
            headers=h(tech1),
            json={"description": "E2E kapak açık", "urgent": False},
        )
        check(
            "Teknisyen ekipmandan arıza bildirdi (kaynak: Saha)",
            fault.status_code == 201 and fault.json().get("source") == "field",
            fault.text[:200],
        )

        # 4. Search
        print("4. Arama")
        found = c.get("/v1/work-orders", headers=h(admin), params={"q": "e2e trafo"}).json()["items"]
        check(
            "Sunucu araması 5 iş + sahadan bildirilen trafo arızasını buldu", len(found) == 6, str(len(found))
        )
        folded = c.get("/v1/work-orders", headers=h(admin), params={"q": "kadikoy ariza"}).json()["items"]
        check("Türkçe harfsiz arama çalışıyor", len(folded) >= 5, str(len(folded)))
        mine = clients[tech1].get("/v1/work-orders", headers=h(tech1), params={"q": "e2e"}).json()["items"]
        check(
            "Teknisyen yalnız kendi işlerini buluyor",
            mine and all(tech1 in w["assignee_ids"] for w in mine),
            str(len(mine)),
        )

        # 5. Technicians work in parallel
        print("5. Teknisyenler aynı anda çalışıyor")
        jobs = [x.json() for x in created]

        def work(wo: dict) -> str:
            who = wo["assignee_ids"][0]
            cl = clients[who]
            for to in ("ACCEPTED", "ON_THE_WAY", "IN_PROGRESS"):
                r = cl.post(f"/v1/work-orders/{wo['id']}/transitions", headers=h(who), json={"to": to})
                if r.status_code != 200:
                    return f"{to}:{r.status_code}"
            if (
                cl.post(
                    f"/v1/work-orders/{wo['id']}/photos",
                    headers=h(who, **{"Content-Type": "image/jpeg"}),
                    content=jpeg(),
                ).status_code
                != 200
            ):
                return "photo"
            tpl = cl.get(f"/v1/work-orders/{wo['id']}/checklist", headers=h(who)).json()["template"]
            done = cl.post(
                f"/v1/work-orders/{wo['id']}/complete",
                headers=h(who),
                json={"checked": tpl["items"], "note": "E2E tamam"},
            )
            return (
                "ok"
                if done.status_code == 200 and done.json()["status"] == "PENDING_REVIEW"
                else f"complete:{done.status_code}:{done.text[:120]}"
            )

        with ThreadPoolExecutor(5) as pool:
            outcomes = list(pool.map(work, jobs))
        check(
            "5 iş: kabul → yolda → çalışılıyor → fotoğraf → tamamlama formu",
            all(o == "ok" for o in outcomes),
            str(outcomes),
        )
        appr = clients[lead].get("/v1/approvals", headers=h(lead))
        check("Ekip lideri onay listesini görüyor", appr.status_code == 200, appr.text[:200])
        a = clients[lead].post(
            f"/v1/work-orders/{jobs[0]['id']}/transitions", headers=h(lead), json={"to": "COMPLETED"}
        )
        check("Ekip lideri bir işi onayladı", a.status_code == 200, a.text[:200])
        b = clients[ops].post(
            f"/v1/work-orders/{jobs[1]['id']}/transitions",
            headers=h(ops),
            json={"to": "IN_PROGRESS", "reason": "Fotoğraf net değil"},
        )
        check("Operasyon müdürü bir işi geri gönderdi", b.status_code == 200, b.text[:200])
        stale = clients[ops].post(
            f"/v1/work-orders/{jobs[0]['id']}/transitions",
            headers=h(ops),
            json={"to": "IN_PROGRESS", "reason": "x"},
        )
        check(
            "Kapanmış işe geçersiz geçiş reddedildi", stale.status_code in (409, 422), str(stale.status_code)
        )

        # 6. Customer request flow
        print("6. Müşteri talebi")
        asg = clients[ops].post(
            f"/v1/work-orders/{req['id']}/assign",
            headers=h(ops),
            json={"team_id": team["id"], "assignee_ids": [tech2], "expected_version": 1},
        )
        check("Müşteri talebi ekibe atandı", asg.status_code == 200, asg.text[:200])
        clients[tech2].post(
            f"/v1/work-orders/{req['id']}/transitions", headers=h(tech2), json={"to": "ACCEPTED"}
        )
        clients[tech2].post(
            f"/v1/work-orders/{req['id']}/transitions", headers=h(tech2), json={"to": "ON_THE_WAY"}
        )
        mine = clients[cust].get(f"/v1/customer/requests/{req['id']}", headers=h(cust)).json()
        check("Müşteri adımları görüyor (Yolda)", mine.get("step") == "on_the_way", str(mine.get("step")))
        check(
            "Müşteri başka şirketin işini göremiyor",
            clients[cust].get(f"/v1/work-orders/{jobs[0]['id']}", headers=h(cust)).status_code in (403, 404),
        )

        # 7. Chat at the same time
        print("7. Ekip sohbeti")
        conv = f"team-{team['id']}"
        with ThreadPoolExecutor(4) as pool:
            sent = list(
                pool.map(
                    lambda u: (
                        clients[u]
                        .post(
                            f"/v1/conversations/{conv}/messages",
                            headers=h(u),
                            json={"text": f"merhaba {u[-5:]}"},
                        )
                        .status_code
                    ),
                    (ops, lead, tech1, tech2),
                )
            )
        check("4 kişi aynı anda yazdı", all(s == 201 for s in sent), str(sent))
        ph = clients[tech1].post(
            f"/v1/conversations/{conv}/photos",
            headers=h(tech1, **{"Content-Type": "image/jpeg"}),
            params={"caption": "pano"},
            content=jpeg(),
        )
        check("Sohbete fotoğraf gönderildi", ph.status_code == 201, ph.text[:200])
        thread = clients[ops].get(f"/v1/conversations/{conv}/messages", headers=h(ops)).json()
        seqs = [m["seq"] for m in thread["messages"]]
        check(
            "Mesaj sıra numaraları çakışmadı",
            len(seqs) == len(set(seqs)) and len([m for m in thread["messages"] if m["sender_uid"]]) >= 5,
            str(seqs),
        )
        if ph.status_code == 201:
            img = clients[lead].get(
                f"/v1/conversations/{conv}/photos/{ph.json()['photo_id']}", headers=h(lead)
            )
            check(
                "Fotoğraf Firestore'dan geri okundu",
                img.status_code == 200 and img.content[:2] == b"\xff\xd8",
            )

        # 8. Equipment files
        print("8. Ekipman dosyaları")
        f1 = clients[tech1].post(
            f"/v1/assets/{asset['id']}/files",
            headers=h(tech1, **{"Content-Type": "image/jpeg"}),
            content=jpeg(),
        )
        big_pdf = b"%PDF-1.4\n" + b"0" * 2_500_000  # spans several 900 KB chunks
        f2 = clients[ops].post(
            f"/v1/assets/{asset['id']}/files",
            headers=h(ops, **{"Content-Type": "application/pdf"}),
            params={"name": "talimat"},
            content=big_pdf,
        )
        check(
            "Teknisyen fotoğraf, müdür 2,5 MB PDF ekledi",
            f1.status_code == 201 and f2.status_code == 201,
            f"{f1.status_code} {f2.status_code} {f2.text[:120]}",
        )
        if f2.status_code == 201:
            back = clients[tech2].get(f"/v1/assets/{asset['id']}/files/{f2.json()['id']}", headers=h(tech2))
            check(
                "Parçalı PDF eksiksiz geri okundu",
                back.content == big_pdf,
                f"{len(back.content)} / {len(big_pdf)}",
            )

        # 9. Everyone's views
        print("9. Ekranların verileri")
        for name, who, path in [
            ("Dashboard (yönetici)", admin, "/v1/dashboard"),
            ("Canlı harita", ops, "/v1/live"),
            ("Raporlar", ops, f"/v1/reports?from={date.today() - timedelta(days=7)}&to={date.today()}"),
            ("Organizasyon ayarları", admin, "/v1/organization/settings"),
            ("Abonelik", admin, "/v1/billing"),
            ("AI durumu", lead, "/v1/assistant/status"),
            ("Profil (teknisyen)", tech1, "/v1/me/profile"),
            ("Konum politikası", tech1, "/v1/me/location-policy"),
            ("Sohbet listesi", tech2, "/v1/conversations"),
        ]:
            r = clients[who].get(path, headers=h(who))
            check(name, r.status_code == 200, f"{r.status_code} {r.text[:150]}")
        notes = {
            u: clients[u].get("/v1/notifications", headers=h(u)).json()["items"]
            for u in (tech1, tech2, ops, cust)
        }
        check(
            "Teknisyenlere 'yeni görev' bildirimi düştü",
            all(any(n["type"] == "assigned" for n in notes[u]) for u in (tech1, tech2)),
        )
        check(
            "Onay bekleyen işler yöneticilere bildirildi",
            any(n["type"] == "pending_review" for n in notes[ops]),
        )
        check(
            "Müşteriye talep güncellemesi bildirildi",
            any(n["type"] == "request_update" for n in notes[cust]),
            str([n["type"] for n in notes[cust]]),
        )

        # 9b. Company roles, permissions and the change log (stored in Firestore)
        print("9b. Roller, yetkiler, değişiklik kaydı")
        listed = c.get("/v1/roles", headers=h(admin)).json()
        check(
            "Roller listelendi (sahip + kullanılan hazır roller)",
            listed[0]["id"] == "company_admin"
            and {"operations_manager", "field_technician"} <= {x["id"] for x in listed},
            str([x["id"] for x in listed]),
        )
        ex = c.post("/v1/roles/examples", headers=h(admin))
        check("Örnek roller eklendi (eksik olanlar)", ex.status_code == 200, ex.text[:200])
        hr_body = {
            "name": "İnsan Kaynakları",
            "description": "Hesaplar ve roller",
            "color": "9333EA",
            "app": "admin",
            "grants": {
                "employees.view": "all",
                "employees.invite": None,
                "employees.freeze": None,
                "employees.assign_role": None,
                "audit.view": None,
            },
        }
        with ThreadPoolExecutor(3) as pool:
            made = list(
                pool.map(
                    lambda n: c.post("/v1/roles", headers=h(admin), json={**hr_body, "name": n}),
                    ["İnsan Kaynakları", "Muhasebe", "Depo Sorumlusu"],
                )
            )
        check(
            "3 rol aynı anda oluşturuldu",
            all(m.status_code == 201 for m in made),
            str([m.status_code for m in made]),
        )
        hr_role = made[0].json()["id"]
        hr = person("hr")
        clients[hr] = TestClient(app)
        inv = c.post(
            f"/v1/organizations/{org_id}/invites",
            headers=h(admin),
            json={"email": TOKENS[hr]["email"], "role": hr_role},
        ).json()
        acc = clients[hr].post(
            f"/v1/invites/{inv['code']}/accept", headers=h(hr), json={"display_name": "İK Uzmanı"}
        )
        me = clients[hr].get("/v1/me", headers=h(hr)).json()
        check(
            "Özel role davetle katıldı, yetkileri doğru",
            acc.status_code == 204
            and me["role"] == hr_role
            and me["role_name"] == "İnsan Kaynakları"
            and me["permissions"].get("employees.view") == "all"
            and "workorders.view" not in me["permissions"],
            str(me)[:200],
        )
        check(
            "İK iş emirlerini göremiyor (403)",
            clients[hr].get("/v1/work-orders", headers=h(hr)).status_code == 403,
        )
        check(
            "İK kullanıcı listesini görüyor",
            clients[hr].get("/v1/admin/users", headers=h(hr)).status_code == 200,
        )
        check(
            "İK birini şirket sahibi yapamıyor (403)",
            clients[hr]
            .put(f"/v1/admin/users/{tech2}/role", headers=h(hr), json={"role": "company_admin"})
            .status_code
            == 403,
        )
        check(
            "İK kendinden güçlü rol oluşturamıyor (403)",
            clients[hr].post("/v1/roles", headers=h(hr), json={**hr_body, "name": "Süper"}).status_code
            == 403,
        )
        check(
            "İK şirket sahibini donduramıyor (403)",
            clients[hr]
            .put(f"/v1/admin/users/{admin}/disabled", headers=h(hr), json={"disabled": True})
            .status_code
            == 403,
        )
        dep = made[2].json()["id"]
        upd = c.put(
            f"/v1/roles/{dep}",
            headers=h(admin),
            json={
                **hr_body,
                "name": "Depo Sorumlusu",
                "grants": {"assets.view": None, "assets.manage": None},
            },
        )
        check("Rol yetkileri güncellendi", upd.status_code == 200, upd.text[:200])
        check(
            "Çalışanı olan rol silinemedi (409)",
            c.delete(f"/v1/roles/{hr_role}", headers=h(admin)).status_code == 409,
        )
        check(
            "Boş rol silindi",
            c.delete(f"/v1/roles/{made[1].json()['id']}", headers=h(admin)).status_code == 204,
        )
        log = clients[hr].get("/v1/audit?kind=role", headers=h(hr)).json()
        actions = {e["action"] for e in log}
        check(
            "Değişiklik kaydı Firestore'da (oluşturma, güncelleme, silme)",
            {"role.created", "role.updated", "role.deleted"} <= actions,
            str(sorted(actions)),
        )
        upd_entry = next((e for e in log if e["action"] == "role.updated"), {})
        check(
            "Güncelleme kaydında eklenen ve çıkan yetkiler var",
            "assets.manage" in upd_entry.get("details", {}).get("added", [])
            and "audit.view" in upd_entry.get("details", {}).get("removed", []),
            str(upd_entry.get("details")),
        )
        csv = clients[hr].get("/v1/audit.csv", headers=h(hr))
        check("Değişiklik kaydı CSV indirildi", csv.status_code == 200 and "role.created" in csv.text)
        check(
            "Teknisyen değişiklik kaydını göremiyor (403)",
            clients[tech1].get("/v1/audit", headers=h(tech1)).status_code == 403,
        )

        # 9c. Employee card, documents, direct accounts (stored in Firestore)
        print("9c. Çalışan kartı, belgeler, doğrudan hesap")
        nid = "10000000146"
        card = c.put(
            f"/v1/people/{tech1}",
            headers=h(admin),
            json={
                "work": {"position": "Kıdemli teknisyen", "department": "Elektrik", "manager_uid": lead},
                "contact": {"mobile": "0532 418 27 90", "address": "Kadıköy"},
                "emergency": {"name": "Ayşe", "relation": "Annesi", "phone": "0533 702 11 48"},
                "sensitive": {"national_id": nid, "license_class": "B"},
            },
        )
        check("Çalışan kartı kaydedildi", card.status_code == 200, card.text[:200])
        stored = db.collection("organizations").document(org_id).collection("profiles").document(tech1).get()
        enc = ((stored.to_dict() or {}).get("sensitive") or {}).get("nationalIdEnc") or ""
        check("TC kimlik no Firestore'da şifreli", bool(enc) and nid not in enc)
        shown = c.post(f"/v1/people/{tech1}/national-id", headers=h(admin)).json()
        check("TC kimlik no gösterildi (yetkili)", shown.get("national_id") == nid, str(shown))
        lead_card = clients[lead].get(f"/v1/people/{tech1}", headers=h(lead)).json()
        check(
            "Ekip lideri iletişimi görüyor, kimliği görmüyor",
            (lead_card.get("contact") or {}).get("mobile") == "0532 418 27 90"
            and lead_card.get("sensitive") is None,
            str(lead_card)[:200],
        )
        own = clients[tech1].put(
            f"/v1/people/{tech1}", headers=h(tech1), json={"contact": {"mobile": "0544 111 22 33"}}
        )
        check("Çalışan kendi telefonunu değiştirdi", own.status_code == 200, own.text[:200])
        bad = clients[tech1].put(f"/v1/people/{tech1}", headers=h(tech1), json={"work": {"position": "X"}})
        check("Çalışan kendi pozisyonunu değiştiremiyor (403)", bad.status_code == 403)
        expired = (date.today() - timedelta(days=1)).isoformat()
        up = c.post(
            f"/v1/people/{tech1}/documents",
            params={"title": "İSG sertifikası", "expires_on": expired},
            content=b"%PDF-1.4 e2e",
            headers=h(admin, **{"Content-Type": "application/pdf"}),
        )
        check("Belge yüklendi (Firestore blob)", up.status_code == 201, up.text[:200])
        doc_id = up.json().get("id", "")
        got = clients[tech1].get(f"/v1/people/{tech1}/documents/{doc_id}", headers=h(tech1))
        check("Çalışan kendi belgesini açtı", got.status_code == 200 and got.content == b"%PDF-1.4 e2e")
        denied = clients[lead].get(f"/v1/people/{tech1}/documents/{doc_id}", headers=h(lead))
        check("Ekip lideri belgeyi açamıyor (403)", denied.status_code == 403)
        from app.modules.people.api import get_service as people_service

        alerts = []
        people_service().check_documents(lambda d, st: alerts.append((d.title, st)))
        check(
            "Süresi dolan belge uyarısı üretildi", ("İSG sertifikası", "overdue") in alerts, str(alerts)[:200]
        )
        acc = c.post(
            f"/v1/organizations/{org_id}/accounts",
            headers=h(admin),
            json={
                "display_name": "Onur Koç",
                "email": f"onur.{RUN}@e2e-fieldos-test.com",
                "role": "field_technician",
                "team_id": team["id"],
                "position": "Teknisyen",
                "send_email": True,
            },
        )
        check("Doğrudan hesap oluşturuldu", acc.status_code == 201, acc.text[:200])
        link = acc.json().get("link", "")
        token = link.rsplit("/", 1)[-1]
        check(
            "Şifre bağlantısı e-postayla gönderildi",
            acc.json().get("emailed") is True and link in mailer.sent[-1].text,
        )
        info = c.get(f"/v1/password-setup/{token}")
        check(
            "Şifre bağlantısı açıldı",
            info.status_code == 200 and info.json().get("organization_name") == f"E2E {RUN}",
            info.text[:200],
        )

        def set_pw(pw: str) -> int:
            return TestClient(app).post(f"/v1/password-setup/{token}", json={"password": pw}).status_code

        with ThreadPoolExecutor(2) as pool:
            tries = list(pool.map(set_pw, ["Saha2026!", "Saha2026!"]))
        again = set_pw("Baska2026!")
        check("Şifre belirlendi, bağlantı tek kullanımlık", 200 in tries and again == 410, str(tries))
        new_uid = acc.json().get("uid", "")
        clients[new_uid] = TestClient(app)
        me = clients[new_uid].get("/v1/me", headers=h(new_uid)).json()
        check("Yeni hesap şirkete bağlı", me.get("organization_id") == org_id, str(me)[:200])
        acts = {e["action"] for e in c.get("/v1/audit", headers=h(admin)).json()}
        check(
            "Kart ve hesap değişiklikleri kayıtta",
            {"profile.updated", "profile.national_id_viewed", "profile.document_added", "account.created"}
            <= acts,
            str(sorted(acts)),
        )

        # 9d. Warehouses and stock (Firestore transactions)
        print("9d. Depo, stok, talep ve iş emrinde malzeme")
        ops_c = clients[ops]
        main_wh = ops_c.post(
            "/v1/stock/warehouses", headers=h(ops), json={"name": "E2E Merkez", "kind": "main"}
        )
        check("Depo oluşturuldu", main_wh.status_code == 201, main_wh.text[:200])
        main_wh = main_wh.json()
        whs = ops_c.get("/v1/stock/warehouses", headers=h(ops)).json()
        van_wh = next((w for w in whs if w["kind"] == "vehicle" and w["team_id"] == team["id"]), None)
        check("Araç deposu otomatik açıldı", van_wh is not None, str([w["name"] for w in whs]))
        item = ops_c.post(
            "/v1/stock/items",
            headers=h(ops),
            json={
                "code": f"E2E-{RUN[:4].upper()}",
                "name": "E2E Kesici",
                "unit": "adet",
                "unit_price": 185,
                "min_levels": {van_wh["id"]: 2},
            },
        )
        check("Malzeme oluşturuldu", item.status_code == 201, item.text[:200])
        item = item.json()
        rec = ops_c.post(
            "/v1/stock/moves",
            headers=h(ops),
            json={
                "kind": "receipt",
                "warehouse_id": main_wh["id"],
                "lines": [{"item_id": item["id"], "qty": 10}],
            },
        )
        check("Stok girişi yapıldı", rec.status_code == 201, rec.text[:200])

        def issue(_):
            return (
                TestClient(app)
                .post(
                    "/v1/stock/moves",
                    headers=h(ops),
                    json={
                        "kind": "issue",
                        "warehouse_id": main_wh["id"],
                        "lines": [{"item_id": item["id"], "qty": 3}],
                    },
                )
                .status_code
            )

        with ThreadPoolExecutor(5) as pool:
            codes = list(pool.map(issue, range(5)))
        left = ops_c.get("/v1/stock/items", headers=h(ops)).json()
        qty = next(i for i in left if i["id"] == item["id"])["levels"].get(main_wh["id"])
        check(
            "Aynı anda 5 çıkış: stok eksiye düşmedi (transaction)",
            codes.count(201) == 3 and qty == 1,
            f"{codes} kalan={qty}",
        )
        ops_c.post(
            "/v1/stock/moves",
            headers=h(ops),
            json={
                "kind": "receipt",
                "warehouse_id": main_wh["id"],
                "lines": [{"item_id": item["id"], "qty": 9}],
            },
        )
        wos = [x.json() for x in created if x.status_code == 201]
        my_wo = next((w for w in wos if tech1 in w.get("assignee_ids", [])), wos[0])
        req = clients[tech1].post(
            "/v1/stock/requests",
            headers=h(tech1),
            json={
                "source_warehouse_id": main_wh["id"],
                "work_order_id": my_wo["id"],
                "lines": [{"item_id": item["id"], "qty": 4}],
            },
        )
        check("Teknisyen malzeme talep etti", req.status_code == 201, req.text[:200])
        req = req.json()
        dec = ops_c.post(
            f"/v1/stock/requests/{req['id']}/decision",
            headers=h(ops),
            json={"approve": True, "deliver": True, "lines": [{"item_id": item["id"], "qty": 3}]},
        )
        check(
            "Kısmen onaylanıp araca teslim edildi",
            dec.status_code == 200 and dec.json()["status"] == "delivered",
            dec.text[:200],
        )
        used = clients[tech1].post(
            f"/v1/work-orders/{my_wo['id']}/materials",
            headers=h(tech1),
            json={"lines": [{"item_id": item["id"], "qty": 2}]},
        )
        check("İş emrinde malzeme kullanıldı", used.status_code == 201, used.text[:200])
        lv = next(i for i in ops_c.get("/v1/stock/items", headers=h(ops)).json() if i["id"] == item["id"])[
            "levels"
        ]
        check("Araç stoğu düştü (3 − 2 = 1)", lv.get(van_wh["id"]) == 1, str(lv))
        over = clients[tech1].post(
            f"/v1/work-orders/{my_wo['id']}/materials",
            headers=h(tech1),
            json={"lines": [{"item_id": item["id"], "qty": 5}]},
        )
        check("Araçta olmayan miktar reddedildi (409)", over.status_code == 409)
        cons = ops_c.get("/v1/stock/consumption", headers=h(ops)).json()
        check(
            "Aylık tüketim raporu",
            any(r["key"] == item["id"] and r["value"] == 370 for r in cons),
            str(cons)[:200],
        )

        # 10. Reports by e-mail, team deletion, platform owner
        print("10. E-posta raporu, ekip silme, süper admin")
        s = c.put(
            "/v1/report-schedule",
            headers=h(admin),
            json={
                "weekly": True,
                "recipients": ["rapor@e2e-fieldos-test.com"],
                "sections": ["summary", "teams", "csv"],
            },
        )
        smp = c.post("/v1/report-schedule/sample", headers=h(admin))
        check(
            "Örnek rapor e-postası oluştu (CSV ekli)",
            s.status_code == 200 and smp.status_code == 200 and mailer.sent and mailer.sent[-1].attachments,
            smp.text[:200],
        )
        blocked = c.delete(f"/v1/teams/{team['id']}", headers=h(admin))
        check("Açık işi olan ekip silinemedi", blocked.status_code == 409, str(blocked.status_code))
        empty = (
            clients[ops]
            .post(
                "/v1/teams",
                headers=h(ops),
                json={"name": "E2E Boş", "region": None, "skills": [], "leader_uid": None, "member_uids": []},
            )
            .json()
        )
        check("Boş ekip silindi", c.delete(f"/v1/teams/{empty['id']}", headers=h(admin)).status_code == 204)
        plat = clients[owner].get("/v1/platform/organizations", headers=h(owner))
        check(
            "Süper admin şirketi listede görüyor",
            plat.status_code == 200 and any(o["id"] == org_id for o in plat.json()),
        )
        check(
            "Teknisyen platform paneline giremiyor",
            clients[tech1].get("/v1/platform/organizations", headers=h(tech1)).status_code == 403,
        )
        sus = clients[owner].put(
            f"/v1/platform/organizations/{org_id}/suspended", headers=h(owner), json={"suspended": True}
        )
        time.sleep(0.5)
        locked = clients[tech1].get("/v1/work-orders", headers=h(tech1)).status_code
        clients[owner].put(
            f"/v1/platform/organizations/{org_id}/suspended", headers=h(owner), json={"suspended": False}
        )
        check("Askıya alınan şirkete erişim kesildi", sus.status_code == 200 and locked == 403, str(locked))
    except Exception:  # noqa: BLE001
        traceback.print_exc()
        check("Senaryo hatasız bitti", False, "exception")
    finally:
        print("Temizlik…")
        if org_id:
            cleanup(db, org_id)
        for cl in clients.values():
            cl.close()
    failed = [r for r in RESULTS if not r[1]]
    print(
        f"\n{len(RESULTS) - len(failed)}/{len(RESULTS)} kontrol geçti · {time.monotonic() - started:.0f} sn"
    )
    return 1 if failed else 0


def cleanup(db, org_id: str) -> None:
    from google.cloud.firestore_v1.base_query import FieldFilter

    for snap in db.collection("invites").where(filter=FieldFilter("organizationId", "==", org_id)).stream():
        snap.reference.delete()
    setups = db.collection("passwordSetups").where(filter=FieldFilter("organizationId", "==", org_id))
    for snap in setups.stream():
        snap.reference.delete()
    for uid in TOKENS:
        db.collection("users").document(uid).delete()
    db.recursive_delete(db.collection("organizations").document(org_id))
    left = db.collection("organizations").document(org_id).get().exists
    print(f"  E2E şirketi silindi: {not left}")


if __name__ == "__main__":
    sys.exit(main())
