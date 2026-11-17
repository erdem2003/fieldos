from app.core.security import Role
from app.modules.organizations.repository import AuditEntry, Invite, Member, Organization


class InMemoryOrganizationRepository:
    def __init__(self) -> None:
        self.orgs: dict[str, Organization] = {}
        self.members: dict[tuple[str, str], Member] = {}
        self.users: dict[str, tuple[str, str]] = {}
        self.invites: dict[str, Invite] = {}
        self.audit: list[AuditEntry] = []
        self.teams: dict[str, dict[str, str]] = {}  # org -> {team_id: name}
        self.team_members: dict[str, list[str]] = {}

    def find_membership(self, uid):
        return self.users.get(uid)

    def get_organization(self, org_id):
        return self.orgs.get(org_id)

    def create_organization(self, org, admin, audit):
        self.orgs[org.id] = org
        self._member(admin)
        self.audit.append(audit)

    def get_member(self, org_id, uid):
        return self.members.get((org_id, uid))

    def save_invite(self, invite, audit):
        self.invites[invite.code] = invite
        self.audit.append(audit)

    def get_invite(self, code):
        return self.invites.get(code)

    def accept_invite(self, invite, member, audit):
        invite.status = "accepted"
        invite.accepted_by = member.uid
        self._member(member)
        if invite.team_id in self.teams.get(invite.organization_id, {}):
            self.team_members.setdefault(invite.team_id, []).append(member.uid)
        self.audit.append(audit)

    def pending_invites(self, org_id):
        return [i for i in self.invites.values() if i.organization_id == org_id and i.status == "pending"]

    def add_member(self, member, team_id):
        self._member(member)
        if team_id in self.teams.get(member.organization_id, {}):
            self.team_members.setdefault(team_id, []).append(member.uid)

    def team_name(self, org_id, team_id):
        return self.teams.get(org_id, {}).get(team_id)

    def _member(self, m):
        self.members[(m.organization_id, m.uid)] = m
        self.users[m.uid] = (m.organization_id, m.role)


class FakeClaims:
    def __init__(self) -> None:
        self.claims: dict[str, dict] = {}

    def set_claims(self, uid: str, organization_id: str, role: Role) -> None:
        self.claims[uid] = {"org": organization_id, "role": getattr(role, "value", role)}


class InMemoryWorkOrderRepository:
    def __init__(self, members: dict[str, set[str]] | None = None) -> None:
        self.items: dict[tuple[str, str], object] = {}
        self.history: dict[str, list] = {}
        self.counters: dict[str, int] = {}
        self.members = members or {}

    def next_number(self, org_id):
        n = self.counters.get(org_id, 1)
        self.counters[org_id] = n + 1
        return f"WO-{n:04d}"

    def create(self, wo, event):
        import copy

        self.items[(wo.organization_id, wo.id)] = copy.deepcopy(wo)
        self.history.setdefault(wo.id, []).append(event)

    def get(self, org_id, wo_id):
        import copy

        wo = self.items.get((org_id, wo_id))
        return copy.deepcopy(wo) if wo else None

    def list(self, org_id, q):
        from app.modules.workorders.repository import filter_search
        from app.modules.workorders.search import query_words

        rows = [w for (o, _), w in self.items.items() if o == org_id]
        if q.text and (typed := query_words(q.text)):
            return filter_search(rows, q, typed), None
        if q.statuses:
            rows = [w for w in rows if w.status in q.statuses]
        if q.priority:
            rows = [w for w in rows if w.priority == q.priority]
        if q.team_id:
            rows = [w for w in rows if w.team_id == q.team_id]
        if q.assignee_id:
            rows = [w for w in rows if q.assignee_id in w.assignee_ids]
        rows.sort(key=lambda w: w.sla_due_at)
        if q.cursor:
            ids = [w.id for w in rows]
            rows = rows[ids.index(q.cursor) + 1 :] if q.cursor in ids else rows
        page = rows[: q.limit]
        return page, (page[-1].id if len(rows) > q.limit else None)

    def update(self, wo, expected_version, event):
        import copy

        from app.modules.workorders.repository import ConcurrentModificationError

        current = self.items.get((wo.organization_id, wo.id))
        if current is None or current.version != expected_version:
            raise ConcurrentModificationError(wo.id)
        self.items[(wo.organization_id, wo.id)] = copy.deepcopy(wo)
        self.history.setdefault(wo.id, []).append(event)

    def events(self, org_id, wo_id):
        return list(self.history.get(wo_id, []))

    def member_ids(self, org_id, uids):
        return {u for u in uids if u in self.members.get(org_id, set())}

    def count(self, org_id, statuses, due_before=None, assignee_id=None):
        return sum(
            1
            for (o, _), w in self.items.items()
            if o == org_id
            and w.status in statuses
            and (due_before is None or w.sla_due_at < due_before)
            and (assignee_id is None or assignee_id in w.assignee_ids)
        )


class InMemoryWorkforceRepository:
    def __init__(self, members=None) -> None:
        self._members = members or {}
        self._teams: dict[str, list] = {}
        self._skills: dict[str, list[str]] = {}
        self.work: dict[str, list] = {}  # org -> [ActiveWork]
        self.history: dict[tuple[str, str], list] = {}  # (org, uid) -> [WorkSummary], newest first
        self.tz = "Europe/Istanbul"

    def members(self, org_id):
        import copy

        return copy.deepcopy(self._members.get(org_id, []))

    def update_member(self, org_id, member, at):
        import copy

        items = self._members[org_id]
        items[[m.uid for m in items].index(member.uid)] = copy.deepcopy(member)

    def teams(self, org_id):
        import copy

        return copy.deepcopy(self._teams.get(org_id, []))

    def save_teams(self, teams, create=None):
        import copy

        for t in teams:
            items = self._teams.setdefault(t.organization_id, [])
            ids = [x.id for x in items]
            if t.id in ids:
                items[ids.index(t.id)] = copy.deepcopy(t)
            else:
                items.append(copy.deepcopy(t))

    def delete_team(self, org_id, team_id):
        self._teams[org_id] = [t for t in self._teams.get(org_id, []) if t.id != team_id]

    def active_work(self, org_id):
        return list(self.work.get(org_id, []))

    def assignee_work(self, org_id, uid, since, limit):
        items = self.history.get((org_id, uid), [])
        return [w for w in items if since is None or w.updated_at >= since][:limit]

    def skills(self, org_id):
        return list(self._skills.get(org_id, []))

    def set_skills(self, org_id, skills):
        self._skills[org_id] = list(skills)

    def time_zone(self, org_id):
        return self.tz


class InMemoryDashboardRepository:
    """Reads the work order fake so dashboard tests use the same data the API wrote."""

    def __init__(self, work_orders) -> None:
        self.wo = work_orders

    def _all(self, org_id):
        return [w for (o, _), w in self.wo.items.items() if o == org_id]

    def open_work(self, org_id, limit):
        from app.modules.dashboard.service import OPEN_STATUSES

        return [w for w in self._all(org_id) if w.status in OPEN_STATUSES][:limit]

    def completed_since(self, org_id, since):
        return [w for w in self._all(org_id) if w.completed_at and w.completed_at >= since]

    def accepted_since(self, org_id, since):
        return [w for w in self._all(org_id) if w.accepted_at and w.accepted_at >= since]

    def last_event(self, org_id, wo_id):
        events = self.wo.history.get(wo_id, [])
        return events[-1] if events else None


class InMemoryLocationRepository:
    def __init__(self) -> None:
        self.state: dict[tuple[str, str], object] = {}
        self.history: list[tuple[str, str, object, object]] = []

    def states(self, org_id):
        return {uid: s for (o, uid), s in self.state.items() if o == org_id}

    def _get(self, org_id, uid):
        from app.modules.location.service import LiveState

        return self.state.setdefault((org_id, uid), LiveState(uid, None, None))

    def save_fix(self, org_id, uid, fix, expire_at):
        self._get(org_id, uid).last = fix
        self.history.append((org_id, uid, fix, expire_at))

    def set_paused(self, org_id, uid, paused_at):
        self._get(org_id, uid).paused_at = paused_at


class FakeGeocoder:
    def __init__(self) -> None:
        self.calls: list[str] = []

    def geocode(self, address, region):
        self.calls.append(address)
        return (40.98, 29.03) if "Moda" in address else None


class InMemoryNotificationRepository:
    def __init__(self, members) -> None:
        # members: org -> {uid: role}
        self.members = members
        self.teams: dict[str, set[str]] = {}  # uid -> team ids
        self.items: list = []
        self.prefs: dict[str, dict] = {}
        self.tokens: dict[str, list[str]] = {}
        self.languages: dict[str, str] = {}
        self.sla: dict[str, dict] = {}  # wo id -> flags
        self.candidates: list = []

    def recipients(self, org_id):
        from app.modules.notifications.service import Recipient

        return {
            uid: Recipient(
                uid,
                role,
                self.teams.get(uid, set()),
                dict(self.prefs.get(uid, {})),
                list(self.tokens.get(uid, [])),
                self.languages.get(uid),
            )
            for uid, role in self.members.get(org_id, {}).items()
        }

    def save(self, items, expire_at):
        self.items.extend(items)

    def list(self, org_id, uid, limit):
        mine = [n for n in self.items if n.organization_id == org_id and n.uid == uid]
        return sorted(mine, key=lambda n: n.created_at, reverse=True)[:limit]

    def unread(self, org_id, uid):
        return sum(
            1 for n in self.items if n.organization_id == org_id and n.uid == uid and n.read_at is None
        )

    def mark_read(self, org_id, uid, ids, at):
        for n in self.items:
            if n.organization_id == org_id and n.uid == uid and (ids is None or n.id in ids):
                n.read_at = at

    def set_prefs(self, org_id, uid, prefs):
        self.prefs.setdefault(uid, {}).update(prefs)

    def add_token(self, org_id, uid, token, language=None):
        if language:
            self.languages[uid] = language
        self.tokens.setdefault(uid, [])
        if token not in self.tokens[uid]:
            self.tokens[uid].append(token)

    def remove_tokens(self, org_id, uid, tokens):
        self.tokens[uid] = [t for t in self.tokens.get(uid, []) if t not in tokens]

    def sla_candidates(self, before):
        return [
            (w, self.sla.get(w.id, {}).get("slaWarnedAt"), self.sla.get(w.id, {}).get("slaOverdueAt"))
            for w in self.candidates
            if w.sla_due_at <= before
        ]

    def mark_sla(self, org_id, wo_id, field_name, at):
        self.sla.setdefault(wo_id, {})[field_name] = at


class FakePush:
    def __init__(self) -> None:
        self.sent: list[tuple[list[str], str, bool]] = []
        self.dead: set[str] = set()

    def send(self, tokens, title, body, data, high):
        self.sent.append((list(tokens), title, high))
        return [t for t in tokens if t in self.dead]


class InMemoryMessagingRepository:
    def __init__(self) -> None:
        self.convs: dict[tuple[str, str], object] = {}
        self.msgs: dict[tuple[str, str], list] = {}
        self.read: dict[tuple[str, str, str], object] = {}

    def get(self, org_id, conv_id):
        import copy

        return copy.deepcopy(self.convs.get((org_id, conv_id)))

    def get_many(self, org_id, ids):
        return {i: self.get(org_id, i) for i in ids if (org_id, i) in self.convs}

    def recent(self, org_id, limit):
        items = [c for (o, _), c in self.convs.items() if o == org_id and c.last_at]
        return sorted(items, key=lambda c: c.last_at, reverse=True)[:limit]

    def append(self, org_id, conv_id, kind, ref_id, message):
        from app.modules.messaging.service import Conversation, Message, Read

        conv = self.convs.setdefault((org_id, conv_id), Conversation(conv_id, kind, ref_id))
        if message.client_id:
            prior = next(
                (m for m in self.msgs.get((org_id, conv_id), []) if m.client_id == message.client_id), None
            )
            if prior:
                import dataclasses

                return self.get(org_id, conv_id), dataclasses.replace(prior, repeat=True)
        conv.seq += 1
        person = message.sender_uid is not None
        conv.user_seq += 1 if person else 0
        msg = Message(
            conv.seq,
            message.sender_uid,
            message.text,
            message.at,
            message.event,
            message.client_id,
            photo_id=message.photo_id,
        )
        self.msgs.setdefault((org_id, conv_id), []).append(msg)
        conv.last_text, conv.last_sender_uid, conv.last_system, conv.last_at = (
            msg.text or ("📷" if msg.photo_id else ""),
            msg.sender_uid,
            not person,
            msg.at,
        )
        if person:
            self.read[(org_id, conv_id, msg.sender_uid)] = Read(msg.sender_uid, conv.seq, conv.user_seq)
        return self.get(org_id, conv_id), msg

    def messages(self, org_id, conv_id, before, limit):
        items = [m for m in self.msgs.get((org_id, conv_id), []) if before is None or m.seq < before]
        return items[-limit:]

    def reads(self, org_id, conv_id):
        return [r for (o, c, _), r in self.read.items() if o == org_id and c == conv_id]

    def reads_of(self, org_id, uid, conv_ids):
        return {c: self.read[(org_id, c, uid)] for c in conv_ids if (org_id, c, uid) in self.read}

    def mark_read(self, org_id, conv_id, read, at):
        cur = self.read.get((org_id, conv_id, read.uid))
        if cur is None or cur.seq < read.seq:
            self.read[(org_id, conv_id, read.uid)] = read


class InMemoryPlatformRepository:
    def __init__(self) -> None:
        from app.modules.platform.service import OrgSummary

        self.orgs = {
            "org-a": OrgSummary("org-a", "Boğaziçi Elektrik", users=4, open_work_orders=3),
            "org-b": OrgSummary("org-b", "Anadolu Enerji", users=1),
        }

    def organizations(self):
        import copy

        return copy.deepcopy(list(self.orgs.values()))

    def organization(self, org_id):
        import copy

        return copy.deepcopy(self.orgs.get(org_id))

    def set_suspended(self, org_id, suspended):
        self.orgs[org_id].suspended = suspended

    def set_plan(self, org_id, plan):
        self.orgs[org_id].plan = plan

    def is_suspended(self, org_id):
        return bool(self.orgs.get(org_id) and self.orgs[org_id].suspended)

    def ping(self):
        pass


class InMemoryCustomerRepository:
    def __init__(self, wo_repo) -> None:
        self.wo = wo_repo
        self.items: dict[tuple[str, str], object] = {}
        self.photos: dict[tuple[str, str], bytes] = {}

    def extras(self, org_id, wo_id):
        import copy

        return copy.deepcopy(self.items.get((org_id, wo_id)))

    def save_extras(self, org_id, extras):
        import copy

        self.items[(org_id, extras.work_order_id)] = copy.deepcopy(extras)

    def requests_of(self, org_id, uid):
        return [
            w
            for (o, _), w in self.wo.items.items()
            if o == org_id and w.created_by == uid and w.source == "customer"
        ]

    def save_photo(self, org_id, key, data):
        self.photos[(org_id, key)] = data

    def photo(self, org_id, key):
        return self.photos.get((org_id, key))


class InMemoryInspectionRepository:
    def __init__(self) -> None:
        self.tpl: dict[str, list] = {}
        self.reports: dict[tuple[str, str], object] = {}
        self.photos: dict[tuple[str, str], bytes] = {}

    def templates(self, org_id):
        import copy

        return copy.deepcopy(self.tpl.get(org_id))

    def set_templates(self, org_id, templates):
        import copy

        self.tpl[org_id] = copy.deepcopy(templates)

    def report(self, org_id, wo_id):
        import copy

        return copy.deepcopy(self.reports.get((org_id, wo_id)))

    def save_report(self, org_id, report):
        import copy

        self.reports[(org_id, report.work_order_id)] = copy.deepcopy(report)

    def save_photo(self, org_id, key, data):
        self.photos[(org_id, key)] = data

    def photo(self, org_id, key):
        return self.photos.get((org_id, key))

    def delete_photo(self, org_id, key):
        self.photos.pop((org_id, key), None)


class InMemoryUsageRepository:
    def __init__(self) -> None:
        self.counts: dict[tuple[str, str], int] = {}

    def used(self, org_id, day):
        return self.counts.get((org_id, day), 0)

    def add(self, org_id, day):
        self.counts[(org_id, day)] = self.used(org_id, day) + 1
        return self.counts[(org_id, day)]


class ScriptedModel:
    """Chat model fake: returns queued replies in order and records every request."""

    def __init__(self) -> None:
        self.replies: list = []
        self.requests: list[list[dict]] = []

    def complete(self, messages, tools):
        import copy

        self.requests.append(copy.deepcopy(messages))
        return self.replies.pop(0)


class InMemoryVehicleRepository:
    def __init__(self) -> None:
        self.items: dict[tuple[str, str], object] = {}

    def list(self, org_id):
        import copy

        return [copy.deepcopy(v) for (o, _), v in self.items.items() if o == org_id]

    def get(self, org_id, vehicle_id):
        import copy

        return copy.deepcopy(self.items.get((org_id, vehicle_id)))

    def save(self, vehicle):
        import copy

        self.items[(vehicle.organization_id, vehicle.id)] = copy.deepcopy(vehicle)

    def all_with_alerts(self):
        import copy

        alerts = getattr(self, "alerts", {})
        return [(copy.deepcopy(v), dict(alerts.get(k, {}))) for k, v in self.items.items()]

    def mark_alert(self, org_id, vehicle_id, kind, marker):
        self.alerts = getattr(self, "alerts", {})
        self.alerts.setdefault((org_id, vehicle_id), {})[kind] = marker


class InMemoryAssetRepository:
    def __init__(self, wo_repo) -> None:
        self.items: dict[tuple[str, str], object] = {}
        self.cats: dict[str, list[str]] = {}
        self.wo = wo_repo

    def list(self, org_id):
        import copy

        return [copy.deepcopy(a) for (o, _), a in self.items.items() if o == org_id]

    def get(self, org_id, asset_id):
        import copy

        return copy.deepcopy(self.items.get((org_id, asset_id)))

    def by_code(self, org_id, code):
        return next(
            (self.get(org_id, i) for (o, i), a in self.items.items() if o == org_id and a.code == code), None
        )

    def save(self, asset):
        import copy

        self.items[(asset.organization_id, asset.id)] = copy.deepcopy(asset)

    def work_orders(self, org_id, asset_id, limit):
        return [w for (o, _), w in self.wo.items.items() if o == org_id and w.asset_id == asset_id][:limit]

    def open_work(self, org_id):
        from app.modules.workorders.domain import WorkOrderStatus as S

        return [
            w
            for (o, _), w in self.wo.items.items()
            if o == org_id and w.status not in (S.COMPLETED, S.CANCELLED)
        ]

    def categories(self, org_id):
        return list(self.cats.get(org_id, []))

    def set_categories(self, org_id, categories):
        self.cats[org_id] = list(categories)


class InMemoryReportRepository:
    def __init__(self, wo_repo) -> None:
        self.wo = wo_repo

    def _all(self, org_id):
        return [w for (o, _), w in self.wo.items.items() if o == org_id]

    def created_between(self, org_id, start, end, limit):
        return [w for w in self._all(org_id) if start <= w.created_at < end][:limit]

    def completed_between(self, org_id, start, end, limit):
        return [w for w in self._all(org_id) if w.completed_at and start <= w.completed_at < end][:limit]

    def open_work(self, org_id, limit):
        from app.modules.workorders.domain import WorkOrderStatus as S

        return [w for w in self._all(org_id) if w.status not in (S.COMPLETED, S.CANCELLED)][:limit]

    def asset_names(self, org_id):
        return {}


class InMemorySettingsRepository:
    _KEYS = {
        "displayName": "display_name",
        "phone": "phone",
        "photoVersion": "photo_version",
        "role": "role",
        "disabled": "disabled",
        "name": "name",
        "timeZone": "time_zone",
        "slaHours": "sla_hours",
        "locationIntervalSeconds": "location_interval_seconds",
        "locationRetentionDays": "location_retention_days",
        "logoVersion": "logo_version",
    }

    def __init__(self) -> None:
        from app.modules.settings.service import OrgSettings, Profile

        self.people = {
            "org-a": {
                "u-admin-a": Profile(
                    "u-admin-a", "Selin Kaya", "admin@bogazici-elektrik.com.tr", "company_admin"
                ),
                "u-ops-a": Profile(
                    "u-ops-a", "Selin Aydın", "selin@bogazici-elektrik.com.tr", "operations_manager"
                ),
                "u-tech-a": Profile(
                    "u-tech-a", "Elif Demir", "elif@bogazici-elektrik.com.tr", "field_technician"
                ),
                "u-tech-a2": Profile(
                    "u-tech-a2", "Can Şahin", "can@bogazici-elektrik.com.tr", "field_technician"
                ),
            }
        }
        self.orgs = {"org-a": OrgSettings(name="Boğaziçi Elektrik")}
        self.images = {}
        self.invites = {}

    def profile(self, org_id, uid):
        import copy

        return copy.deepcopy(self.people.get(org_id, {}).get(uid))

    def profiles(self, org_id):
        import copy

        return copy.deepcopy(list(self.people.get(org_id, {}).values()))

    def update_profile(self, org_id, uid, values):
        p = self.people[org_id][uid]
        for k, v in values.items():
            if k in self._KEYS:
                setattr(p, self._KEYS[k], v)

    def org(self, org_id):
        import copy

        from app.modules.settings.service import OrgSettings

        return copy.deepcopy(self.orgs.get(org_id) or OrgSettings(name=org_id))

    def update_org(self, org_id, values):
        from app.modules.settings.service import OrgSettings

        o = self.orgs.setdefault(org_id, OrgSettings(name=org_id))
        for k, v in values.items():
            setattr(o, self._KEYS[k], v)

    def save_image(self, org_id, key, data, version):
        self.images[(org_id, key)] = data

    def image(self, org_id, key):
        return self.images.get((org_id, key))

    def delete_image(self, org_id, key):
        self.images.pop((org_id, key), None)

    def pending_invites(self, org_id):
        from app.modules.settings.service import PendingInvite

        return [
            PendingInvite(c, i["email"], i["role"], i["expires_at"])
            for c, i in self.invites.items()
            if i["org"] == org_id and i["status"] == "pending"
        ]

    def cancel_invite(self, org_id, code):
        i = self.invites.get(code)
        if not i or i["org"] != org_id or i["status"] != "pending":
            return False
        i["status"] = "cancelled"
        return True


class FakeAuthAdmin:
    def __init__(self) -> None:
        self.roles = {}
        self.disabled = {}

    def set_role(self, uid, org_id, role):
        self.roles[uid] = getattr(role, "value", role)

    def set_disabled(self, uid, disabled):
        self.disabled[uid] = disabled


class InMemoryBillingRepository:
    def __init__(self) -> None:
        self.accounts: dict[str, object] = {}
        self.usage: dict[str, tuple[int, int]] = {}

    def account(self, org_id: str):
        return self.accounts.get(org_id)

    def org_for_customer(self, customer_id: str):
        return next((o for o, a in self.accounts.items() if a.customer_id == customer_id), None)

    def update(self, org_id: str, fields: dict) -> None:
        from app.modules.billing.service import Account

        a = self.accounts.setdefault(org_id, Account(org_id))
        names = {
            "plan": "plan",
            "stripeCustomerId": "customer_id",
            "stripeSubscriptionId": "subscription_id",
            "subscriptionStatus": "status",
            "currentPeriodEnd": "period_end",
            "cancelAtPeriodEnd": "cancel_at_period_end",
        }
        for k, v in fields.items():
            setattr(a, names[k], v)

    def counts(self, org_id: str) -> tuple[int, int]:
        return self.usage.get(org_id, (0, 0))


class FakeGateway:
    def __init__(self) -> None:
        self.changed: list[tuple[str, str]] = []

    def checkout(self, plan, org_id, email, customer_id, return_url) -> str:
        return f"https://checkout.stripe.test/{org_id}/{plan.id}"

    def change_plan(self, subscription_id, plan) -> None:
        self.changed.append((subscription_id, plan.id))

    def portal(self, customer_id, return_url) -> str:
        return f"https://billing.stripe.test/{customer_id}"

    def parse_event(self, payload: bytes, signature: str) -> dict:
        import json

        from app.modules.billing.service import BillingError

        if signature != "good":
            raise BillingError("signature", "Invalid signature")
        return json.loads(payload)
