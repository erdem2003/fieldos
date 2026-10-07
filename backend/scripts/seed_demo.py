# ruff: noqa: S311  (demo positions use non-cryptographic randomness on purpose)
"""Electric-distribution demo organization (teams, people, skills, schedules, work orders).

Usage (from backend/):
    PYTHONPATH=. uv run python scripts/seed_demo.py create   # writes .demo-credentials.json
    PYTHONPATH=. uv run python scripts/seed_demo.py simulate # live positions for the map (Ctrl+C)
    PYTHONPATH=. uv run python scripts/seed_demo.py delete   # removes everything the last `create` made

Users are created with the Firebase Admin SDK and go through the same services as the API, so
custom claims, audit logs and work order events look exactly like real usage. Sign-in details are
written to backend/.demo-credentials.json (git-ignored), never printed.
"""

from __future__ import annotations

import json
import secrets
import sys
from datetime import UTC, datetime, timedelta
from pathlib import Path

from firebase_admin import auth

from app.core.firebase import ensure_firebase_app, firestore_client
from app.core.security import Principal, Role
from app.modules.organizations.repository import FirestoreOrganizationRepository
from app.modules.organizations.service import FirebaseClaimsWriter, OrganizationService
from app.modules.workforce.service import (
    AvailabilityMode,
    FirestoreWorkforceRepository,
    Shift,
    WorkforceService,
)
from app.modules.workorders.domain import Location, Priority, WorkOrderStatus
from app.modules.workorders.repository import FirestoreWorkOrderRepository
from app.modules.workorders.service import WorkOrderService

PROJECT = "fieldos-saha"
STATE = Path(__file__).resolve().parents[1] / ".demo-credentials.json"
DOMAIN = "bogazici-demo.com.tr"

SKILLS = ["AG şebeke", "Aydınlatma", "Kablo", "Kesici", "OG şebeke", "Sayaç", "Trafo"]
DAY = Shift("08:00", "17:00")
WEEK = [DAY] * 5 + [Shift("09:00", "13:00"), None]
EVENING = [Shift("16:00", "24:00")] * 5 + [None, None]

# (key, name, role, skills, schedule)
PEOPLE = [
    ("emre", "Emre Demir", Role.TEAM_LEADER, ["Trafo", "OG şebeke"], WEEK),
    ("onur", "Onur Koç", Role.FIELD_TECHNICIAN, ["Trafo"], WEEK),
    ("hakan", "Hakan Şahin", Role.FIELD_TECHNICIAN, ["Kesici"], WEEK),
    ("fatma", "Fatma Yıldız", Role.FIELD_TECHNICIAN, ["OG şebeke", "Kesici"], WEEK),
    ("zeynep", "Zeynep Arslan", Role.TEAM_LEADER, ["OG şebeke", "Kablo"], WEEK),
    ("burak", "Burak Kılınç", Role.FIELD_TECHNICIAN, ["Kablo"], WEEK),
    ("cem", "Cem Toprak", Role.FIELD_TECHNICIAN, ["Kablo"], WEEK),
    ("murat", "Murat Kaya", Role.TEAM_LEADER, ["AG şebeke", "Aydınlatma"], WEEK),
    ("ayse", "Ayşe Yalçın", Role.FIELD_TECHNICIAN, ["Aydınlatma"], WEEK),
    ("gokhan", "Gökhan Tekin", Role.FIELD_TECHNICIAN, ["Sayaç"], EVENING),
    ("nur", "Nur Bayram", Role.FIELD_TECHNICIAN, ["Sayaç"], WEEK),
    ("mert", "Mert Aksoy", Role.OPERATIONS_MANAGER, [], WEEK),
]

# (name, region, leader, members, skills)
TEAMS = [
    ("Kadıköy Arıza Ekibi", "Kadıköy", "emre", ["onur", "hakan", "fatma"], ["Trafo", "OG şebeke", "Kesici"]),
    ("Üsküdar Arıza Ekibi", "Üsküdar", "zeynep", ["burak", "cem"], ["OG şebeke", "Kablo"]),
    ("Kadıköy Bakım Ekibi", "Kadıköy", "murat", ["ayse"], ["AG şebeke", "Aydınlatma"]),
    ("Ataşehir Sayaç Ekibi", "Ataşehir", None, ["gokhan", "nur"], ["Sayaç"]),
]

S = WorkOrderStatus
# Approximate coordinates of the demo addresses (seeding does not call the geocoder).
COORDS = {
    "Caferağa Mah. Moda Cd. 112": (40.9869, 29.0262),
    "Fikirtepe Mah. Mandıra Cd. 4": (40.993, 29.048),
    "Göztepe Mah. Fahrettin Kerim Gökay Cd. 210": (40.979, 29.061),
    "Bostancı Mah. Emin Ali Paşa Cd. 87": (40.953, 29.095),
    "Moda Mah. Şair Nefi Sk. 9": (40.984, 29.027),
    "Acıbadem Cd. 190": (41.004, 29.045),
    "Altunizade Mah. Kısıklı Cd. 41": (41.021, 29.045),
    "Kuzguncuk Mah. İcadiye Cd. 18": (41.035, 29.029),
    "Bahariye Cd. 45": (40.989, 29.029),
    "Atatürk Mah. Ataşehir Blv. 32": (40.992, 29.124),
    "İçerenköy Mah. Değirmen Yolu Cd. 7": (40.975, 29.108),
    "Kayışdağı Cd. 160": (40.98, 29.145),
    "Feneryolu Mah. Bağdat Cd. 120": (40.978, 29.046),
    "Suadiye Mah. Bağdat Cd. 400": (40.961, 29.081),
    "Fenerbahçe Mah. Kalamış Cd. 8": (40.978, 29.038),
    "Çengelköy Mah. Çengelköy Cd. 55": (41.051, 29.052),
    "Kozyatağı Mah. Değirmen Sk. 12": (40.972, 29.096),
}
# (title, category, priority, region, address, team index or None, assignee keys, path of statuses)
WORK = [
    (
        "Trafo arızası — TM-14 Moda",
        "Trafo",
        Priority.CRITICAL,
        "Kadıköy",
        "Caferağa Mah. Moda Cd. 112",
        0,
        ["onur"],
        [S.ACCEPTED, S.ON_THE_WAY, S.IN_PROGRESS],
    ),
    (
        "Kesici bakımı — Fikirtepe",
        "Kesici",
        Priority.HIGH,
        "Kadıköy",
        "Fikirtepe Mah. Mandıra Cd. 4",
        0,
        ["hakan"],
        [S.ACCEPTED, S.ON_THE_WAY],
    ),
    (
        "OG hat kontrolü — Göztepe",
        "OG şebeke",
        Priority.MEDIUM,
        "Kadıköy",
        "Göztepe Mah. Fahrettin Kerim Gökay Cd. 210",
        0,
        ["emre"],
        [],
    ),
    (
        "Pano değişimi — Bostancı",
        "OG şebeke",
        Priority.MEDIUM,
        "Kadıköy",
        "Bostancı Mah. Emin Ali Paşa Cd. 87",
        0,
        ["onur"],
        [S.ACCEPTED],
    ),
    (
        "Kablo ek arızası — Moda",
        "Kablo",
        Priority.LOW,
        "Kadıköy",
        "Moda Mah. Şair Nefi Sk. 9",
        0,
        ["hakan"],
        [S.ACCEPTED, S.ON_THE_WAY, S.IN_PROGRESS, S.PENDING_REVIEW],
    ),
    (
        "Kablo arızası — Acıbadem",
        "Kablo",
        Priority.HIGH,
        "Üsküdar",
        "Acıbadem Cd. 190",
        1,
        ["burak"],
        [S.ACCEPTED, S.ON_THE_WAY, S.IN_PROGRESS],
    ),
    (
        "OG kesinti — Altunizade",
        "OG şebeke",
        Priority.CRITICAL,
        "Üsküdar",
        "Altunizade Mah. Kısıklı Cd. 41",
        1,
        ["zeynep", "cem"],
        [S.ACCEPTED, S.ON_THE_WAY],
    ),
    (
        "Yer altı kablo kontrolü — Kuzguncuk",
        "Kablo",
        Priority.LOW,
        "Üsküdar",
        "Kuzguncuk Mah. İcadiye Cd. 18",
        1,
        ["cem"],
        [],
    ),
    (
        "Sokak aydınlatması çalışmıyor — Bahariye",
        "Aydınlatma",
        Priority.MEDIUM,
        "Kadıköy",
        "Bahariye Cd. 45",
        2,
        ["ayse"],
        [],
    ),
    (
        "Sayaç değişimi — Ataşehir Bulvarı",
        "Sayaç",
        Priority.LOW,
        "Ataşehir",
        "Atatürk Mah. Ataşehir Blv. 32",
        3,
        ["nur"],
        [S.ACCEPTED, S.ON_THE_WAY, S.IN_PROGRESS],
    ),
    (
        "Sayaç mühürleme — İçerenköy",
        "Sayaç",
        Priority.MEDIUM,
        "Ataşehir",
        "İçerenköy Mah. Değirmen Yolu Cd. 7",
        3,
        ["nur"],
        [S.ACCEPTED],
    ),
    (
        "Kaçak kullanım kontrolü — Kayışdağı",
        "Sayaç",
        Priority.HIGH,
        "Ataşehir",
        "Kayışdağı Cd. 160",
        3,
        ["gokhan"],
        [],
    ),
    (
        "Trafo bakım kontrolü — Feneryolu",
        "Trafo",
        Priority.MEDIUM,
        "Kadıköy",
        "Feneryolu Mah. Bağdat Cd. 120",
        0,
        ["onur"],
        [S.ACCEPTED, S.ON_THE_WAY, S.IN_PROGRESS, S.PENDING_REVIEW, S.COMPLETED],
    ),
    (
        "Hat gerilim ölçümü — Suadiye",
        "OG şebeke",
        Priority.LOW,
        "Kadıköy",
        "Suadiye Mah. Bağdat Cd. 400",
        0,
        ["fatma"],
        [S.ACCEPTED, S.ON_THE_WAY, S.IN_PROGRESS, S.PENDING_REVIEW, S.COMPLETED],
    ),
    (
        "Aydınlatma direği hasarlı — Kalamış",
        "Aydınlatma",
        Priority.HIGH,
        "Kadıköy",
        "Fenerbahçe Mah. Kalamış Cd. 8",
        None,
        [],
        [],
    ),
    (
        "Elektrik kesintisi bildirimi — Çengelköy",
        "AG şebeke",
        Priority.CRITICAL,
        "Üsküdar",
        "Çengelköy Mah. Çengelköy Cd. 55",
        None,
        [],
        [],
    ),
    (
        "Pano kapağı açık — Kozyatağı",
        "AG şebeke",
        Priority.MEDIUM,
        "Ataşehir",
        "Kozyatağı Mah. Değirmen Sk. 12",
        None,
        [],
        [],
    ),
]


def principal(uid: str, org_id: str | None, role: Role | None, email: str) -> Principal:
    return Principal(uid=uid, email=email, organization_id=org_id, role=role)


def create() -> None:
    if STATE.exists():
        sys.exit(f"{STATE.name} exists: run `delete` first")
    ensure_firebase_app(PROJECT)
    db = firestore_client(PROJECT)
    orgs = OrganizationService(FirestoreOrganizationRepository(db), FirebaseClaimsWriter())
    wf = WorkforceService(FirestoreWorkforceRepository(db))
    wo = WorkOrderService(FirestoreWorkOrderRepository(db))
    state: dict = {"users": {}, "org_id": None, "invites": []}
    password = secrets.token_urlsafe(12) + "1"
    state["password"] = password
    try:
        admin_email = f"selin.aydin@{DOMAIN}"
        admin = auth.create_user(email=admin_email, password=password, display_name="Selin Aydın")
        state["users"]["selin"] = {"uid": admin.uid, "email": admin_email}
        org = orgs.create_organization(
            principal(admin.uid, None, None, admin_email),
            name="Boğaziçi Elektrik Dağıtım (demo)",
            sector="Elektrik dağıtım",
            team_size="21-100",
            time_zone="Europe/Istanbul",
            admin_name="Selin Aydın",
        )
        state["org_id"] = org.id
        boss = principal(admin.uid, org.id, Role.COMPANY_ADMIN, admin_email)

        uid: dict[str, str] = {}
        for key, name, role, _, _ in PEOPLE:
            email = f"{key}@{DOMAIN}"
            invite = orgs.create_invite(boss, org.id, email=email, role=role)
            state["invites"].append(invite.code)
            user = auth.create_user(email=email, password=password, display_name=name)
            uid[key] = user.uid
            state["users"][key] = {"uid": user.uid, "email": email}
            orgs.accept_invite(principal(user.uid, None, None, email), invite.code, name)

        wf.set_skills(boss, SKILLS)
        for key, _, _, skills, schedule in PEOPLE:
            wf.update_member(boss, uid[key], skills=skills, schedule=schedule)
        wf.update_member(
            boss,
            uid["fatma"],
            availability=AvailabilityMode.LEAVE,
            availability_until=datetime.now(UTC) + timedelta(days=3),
        )

        team_ids = []
        for name, region, leader, members, skills in TEAMS:
            team = wf.create_team(
                boss,
                name=name,
                region=region,
                skills=skills,
                leader_uid=uid[leader] if leader else None,
                member_uids=[uid[m] for m in members],
            )
            team_ids.append(team.id)

        for title, category, priority, region, address, team, people, path in WORK:
            order = wo.create(
                boss,
                title=title,
                description="Müşteri bildirimi üzerine oluşturuldu (demo).",
                category=category,
                priority=priority,
                location=Location(address, region, *COORDS[address]),
                team_id=team_ids[team] if team is not None else None,
                assignee_ids=[uid[p] for p in people],
            )
            roles = {key: role for key, _, role, _, _ in PEOPLE}
            for to in path:
                # The assignee moves the work along; the admin approves completion.
                lead = people[0]
                actor = (
                    boss
                    if to == S.COMPLETED
                    else principal(uid[lead], org.id, roles[lead], f"{lead}@{DOMAIN}")
                )
                order = wo.transition(actor, order.id, to=to, expected_status=order.status, reason=None)
    finally:
        STATE.write_text(json.dumps(state, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"Demo organization ready ({len(PEOPLE) + 1} users, {len(TEAMS)} teams, {len(WORK)} work orders).")
    print(f"Sign-in details: {STATE}")


def delete() -> None:
    if not STATE.exists():
        sys.exit("Nothing to delete")
    state = json.loads(STATE.read_text(encoding="utf-8"))
    ensure_firebase_app(PROJECT)
    db = firestore_client(PROJECT)
    for u in state["users"].values():
        try:
            auth.delete_user(u["uid"])
        except auth.UserNotFoundError:
            pass
        db.collection("users").document(u["uid"]).delete()
    for code in state["invites"]:
        db.collection("invites").document(code).delete()
    if state["org_id"]:
        db.recursive_delete(db.collection("organizations").document(state["org_id"]))
    STATE.unlink()
    print("Demo organization deleted.")


def add_customer() -> None:
    """Adds a demo customer (Figma: Müşteri portalı) to an existing demo organization; `delete` removes it."""
    state = json.loads(STATE.read_text(encoding="utf-8"))
    if "musteri" in state["users"]:
        sys.exit("Demo customer already exists")
    ensure_firebase_app(PROJECT)
    db = firestore_client(PROJECT)
    orgs = OrganizationService(FirestoreOrganizationRepository(db), FirebaseClaimsWriter())
    admin = state["users"]["selin"]
    boss = principal(admin["uid"], state["org_id"], Role.COMPANY_ADMIN, admin["email"])
    email = f"musteri@{DOMAIN}"
    invite = orgs.create_invite(boss, state["org_id"], email=email, role=Role.CUSTOMER)
    state["invites"].append(invite.code)
    user = auth.create_user(email=email, password=state["password"], display_name="Kerem Aksoy")
    state["users"]["musteri"] = {"uid": user.uid, "email": email}
    try:
        orgs.accept_invite(principal(user.uid, None, None, email), invite.code, "Kerem Aksoy")
    finally:
        STATE.write_text(json.dumps(state, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"Demo customer ready: {email} (same password as the other demo users).")


def add_owner() -> None:
    """A throwaway platform-owner account for trying the Süper Admin screens; `delete` removes it.
    Revoke or delete it after testing: a super admin sees every company's numbers."""
    state = json.loads(STATE.read_text(encoding="utf-8"))
    if "owner" in state["users"]:
        sys.exit("Demo owner already exists")
    ensure_firebase_app(PROJECT)
    email = f"platform@{DOMAIN}"
    user = auth.create_user(email=email, password=state["password"], display_name="Platform (demo)")
    auth.set_custom_user_claims(user.uid, {"role": "super_admin"})
    state["users"]["owner"] = {"uid": user.uid, "email": email}
    STATE.write_text(json.dumps(state, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"Demo platform owner ready: {email}")


def simulate() -> None:
    """Moves demo technicians: "on the way" ones approach their job, "in progress" ones stay on site.

    Writes positions directly (like a phone would, every 30 s) until Ctrl+C. Demo only: it skips the
    shift check so the map can be shown outside working hours.
    """
    import math
    import random
    import time as clock

    from app.modules.dashboard.service import FirestoreDashboardRepository
    from app.modules.location.service import HISTORY_TTL, FirestoreLocationRepository, Fix

    state = json.loads(STATE.read_text(encoding="utf-8"))
    ensure_firebase_app(PROJECT)
    db = firestore_client(PROJECT)
    org_id = state["org_id"]
    work = FirestoreDashboardRepository(db)
    locations = FirestoreLocationRepository(db)
    start: dict[str, tuple[float, float]] = {}
    step = 0
    print("Simulating live positions every 30 s (Ctrl+C to stop)...")
    while True:
        now = datetime.now(UTC)
        moved = 0
        for w in work.open_work(org_id, 500):
            if w.status not in (S.ON_THE_WAY, S.IN_PROGRESS) or w.location.lat is None:
                continue
            for uid in w.assignee_ids:
                lat, lng = w.location.lat, w.location.lng
                if w.status == S.ON_THE_WAY:
                    # Start ~1.5 km away and close in over ~10 minutes.
                    sl, sg = start.setdefault(uid, (lat + 0.012 * random.choice((-1, 1)), lng + 0.012))
                    t = min(1.0, step / 20)
                    lat, lng = sl + (lat - sl) * t, sg + (lng - sg) * t
                jitter = 0.00015
                fix = Fix(
                    lat + random.uniform(-jitter, jitter),
                    lng + random.uniform(-jitter, jitter),
                    8.0,
                    now,
                )
                locations.save_fix(org_id, uid, fix, now + HISTORY_TTL)
                moved += 1
        print(f"{now:%H:%M:%S} updated {moved} positions")
        step += 1
        clock.sleep(30 - (math.fmod(clock.time(), 1)))


if __name__ == "__main__":
    {
        "create": create,
        "delete": delete,
        "simulate": simulate,
        "add-customer": add_customer,
        "add-owner": add_owner,
    }[sys.argv[1] if len(sys.argv) > 1 else "create"]()
