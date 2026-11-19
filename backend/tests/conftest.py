import pytest
from fastapi.testclient import TestClient

from app.core.config import Settings
from app.core.realtime import InMemoryBroker
from app.main import create_app
from app.modules.assets.service import AssetService
from app.modules.assistant.service import AssistantService
from app.modules.assistant.tools import AssistantTools
from app.modules.billing.service import BillingService
from app.modules.customers.service import CustomerService
from app.modules.dashboard.service import DashboardService
from app.modules.inspections.service import InspectionService
from app.modules.location.service import LocationService
from app.modules.messaging.service import MessagingService, NotificationPeople
from app.modules.notifications.service import NotificationService
from app.modules.organizations.service import OrganizationService
from app.modules.platform.service import PlatformService, SuspensionCache
from app.modules.reports.schedule import MemoryScheduleRepository, ReportScheduleService
from app.modules.reports.service import ReportService
from app.modules.settings.service import OrgSettingsCache, SettingsService
from app.modules.vehicles.service import VehicleService
from app.modules.workforce.service import MemberView, WorkforceService
from app.modules.workorders.service import WorkOrderService
from tests.fakes import (
    FakeAuthAdmin,
    FakeClaims,
    FakeGateway,
    FakeGeocoder,
    FakePush,
    InMemoryAssetRepository,
    InMemoryBillingRepository,
    InMemoryCustomerRepository,
    InMemoryDashboardRepository,
    InMemoryInspectionRepository,
    InMemoryLocationRepository,
    InMemoryMessagingRepository,
    InMemoryNotificationRepository,
    InMemoryOrganizationRepository,
    InMemoryPlatformRepository,
    InMemoryReportRepository,
    InMemorySettingsRepository,
    InMemoryUsageRepository,
    InMemoryVehicleRepository,
    InMemoryWorkforceRepository,
    InMemoryWorkOrderRepository,
    ScriptedModel,
)

# token -> decoded claims, as firebase-admin would return them
TOKENS = {
    "tech-a": {
        "uid": "u-tech-a",
        "email": "elif@bogazici-elektrik.com.tr",
        "org": "org-a",
        "role": "field_technician",
    },
    "admin-a": {
        "uid": "u-admin-a",
        "email": "admin@bogazici-elektrik.com.tr",
        "org": "org-a",
        "role": "company_admin",
    },
    "admin-b": {
        "uid": "u-admin-b",
        "email": "admin@anadolu-enerji.com.tr",
        "org": "org-b",
        "role": "company_admin",
    },
    "tech-a2": {
        "uid": "u-tech-a2",
        "email": "can@bogazici-elektrik.com.tr",
        "org": "org-a",
        "role": "field_technician",
    },
    "ops-a": {
        "uid": "u-ops-a",
        "email": "selin@bogazici-elektrik.com.tr",
        "org": "org-a",
        "role": "operations_manager",
    },
    "lead-a": {
        "uid": "u-lead-a",
        "email": "murat@bogazici-elektrik.com.tr",
        "org": "org-a",
        "role": "team_leader",
    },
    "owner": {"uid": "u-owner", "email": "owner@fieldos.app", "role": "super_admin"},
    "customer-a": {"uid": "u-cust-a", "email": "musteri@abone.com.tr", "org": "org-a", "role": "customer"},
    "no-org": {"uid": "u-new", "email": "new@yeni-sirket.com.tr"},
    "invitee": {"uid": "u-invitee", "email": "elif.demir@bogazici-elektrik.com.tr"},
    "forged-role": {"uid": "u-x", "email": "x@yeni-sirket.com.tr", "org": "org-a", "role": "god_mode"},
}


class FakeVerifier:
    def verify(self, id_token: str) -> dict:
        if id_token not in TOKENS:
            raise ValueError("invalid token")
        return TOKENS[id_token]


@pytest.fixture
def repo():
    return InMemoryOrganizationRepository()


@pytest.fixture
def claims():
    return FakeClaims()


@pytest.fixture
def wo_repo():
    return InMemoryWorkOrderRepository(members={"org-a": {"u-tech-a", "u-tech-a2", "u-admin-a"}})


@pytest.fixture
def wf_repo():
    members = [
        MemberView("u-admin-a", "Selin Kaya", "admin@bogazici-elektrik.com.tr", "company_admin"),
        MemberView("u-tech-a", "Elif Demir", "elif@bogazici-elektrik.com.tr", "field_technician"),
        MemberView("u-tech-a2", "Can Şahin", "can@bogazici-elektrik.com.tr", "field_technician"),
        MemberView("u-lead-a", "Murat Kaya", "murat@bogazici-elektrik.com.tr", "team_leader"),
    ]
    return InMemoryWorkforceRepository(members={"org-a": members})


@pytest.fixture
def loc_repo():
    return InMemoryLocationRepository()


@pytest.fixture
def geocoder():
    return FakeGeocoder()


@pytest.fixture
def notif_repo():
    return InMemoryNotificationRepository(
        {
            "org-a": {
                "u-admin-a": "company_admin",
                "u-ops-a": "operations_manager",
                "u-tech-a": "field_technician",
                "u-tech-a2": "field_technician",
            }
        }
    )


@pytest.fixture
def push():
    return FakePush()


@pytest.fixture
def broker():
    return InMemoryBroker()


@pytest.fixture
def msg_repo():
    return InMemoryMessagingRepository()


@pytest.fixture
def settings_repo():
    return InMemorySettingsRepository()


@pytest.fixture
def auth_admin():
    return FakeAuthAdmin()


@pytest.fixture
def ai_model():
    return ScriptedModel()


@pytest.fixture
def ai_usage():
    return InMemoryUsageRepository()


@pytest.fixture
def mailer():
    from app.core.mail import MemoryMailer

    return MemoryMailer()


class FakeAccounts:
    """Firebase Auth accounts for direct account creation."""

    def __init__(self) -> None:
        self.users: dict[str, dict] = {}
        self.passwords: dict[str, str] = {}
        self.deleted: list[str] = []

    def create_user(self, email, display_name):
        from app.modules.people.service import AccountExists

        if any(u["email"] == email for u in self.users.values()) or email in {
            t.get("email") for t in TOKENS.values()
        }:
            raise AccountExists(email)
        uid = f"u-new-{len(self.users) + 1}"
        self.users[uid] = {"email": email, "name": display_name}
        return uid

    def set_password(self, uid, password):
        self.passwords[uid] = password

    def delete_user(self, uid):
        self.deleted.append(uid)
        self.users.pop(uid, None)


PII_KEY = "q0f8pT6m9wT4mJ0eQqgH1m3s0W1w5o6Zk2xY8nB7c4E="


@pytest.fixture
def accounts():
    return FakeAccounts()


@pytest.fixture
def people_repo():
    from app.modules.people.repository import InMemoryPeopleRepository

    return InMemoryPeopleRepository()


@pytest.fixture
def stock_repo():
    from app.modules.stock.repository import InMemoryStockRepository

    return InMemoryStockRepository()


@pytest.fixture
def lead_repo():
    from app.modules.leads.service import InMemoryLeadRepository

    return InMemoryLeadRepository()


@pytest.fixture
def billing():
    return BillingService(InMemoryBillingRepository(), FakeGateway(), ttl_seconds=0)


@pytest.fixture
def app(
    billing,
    mailer,
    repo,
    claims,
    wo_repo,
    wf_repo,
    loc_repo,
    geocoder,
    notif_repo,
    push,
    broker,
    msg_repo,
    settings_repo,
    auth_admin,
    ai_model,
    ai_usage,
    role_repo,
    audit_repo,
    accounts,
    people_repo,
    stock_repo,
    lead_repo,
):
    notifications = NotificationService(notif_repo, push, broker)
    work_orders = WorkOrderService(wo_repo, geocoder=geocoder)
    workforce = WorkforceService(wf_repo)
    assets = AssetService(InMemoryAssetRepository(wo_repo), work_orders)
    vehicles = VehicleService(
        InMemoryVehicleRepository(), lambda org: {t.id: t.name for t in wf_repo.teams(org)}
    )
    reports = ReportService(InMemoryReportRepository(wo_repo), wf_repo)
    return create_app(
        Settings(environment="test", sla_check_seconds=0, pii_key=PII_KEY, app_url="https://app.test"),
        verifier=FakeVerifier(),
        organization_service=OrganizationService(repo, claims),
        work_order_service=work_orders,
        asset_service=assets,
        vehicle_service=vehicles,
        report_service=reports,
        inspection_service=InspectionService(InMemoryInspectionRepository(), work_orders),
        platform_service=PlatformService(
            platform_repo := InMemoryPlatformRepository(), SuspensionCache(platform_repo, ttl_seconds=0)
        ),
        customer_service=CustomerService(InMemoryCustomerRepository(wo_repo), work_orders, lambda o: {}),
        assistant_service=AssistantService(
            AssistantTools(work_orders, workforce, assets, vehicles, reports, now=work_orders.now),
            ai_usage,
            ai_model,
            daily_limit=3,
            time_zone=wf_repo.time_zone,
        ),
        settings_service=SettingsService(
            settings_repo, auth_admin, cache=OrgSettingsCache(settings_repo, ttl_seconds=0)
        ),
        workforce_service=workforce,
        dashboard_service=DashboardService(InMemoryDashboardRepository(wo_repo), wf_repo),
        location_service=LocationService(
            loc_repo, wf_repo, InMemoryDashboardRepository(wo_repo), broker=broker
        ),
        notification_service=notifications,
        messaging_service=MessagingService(
            msg_repo, wf_repo, wo_repo, NotificationPeople(wf_repo, notifications), broker=broker
        ),
        billing_service=billing,
        schedule_service=ReportScheduleService(
            MemoryScheduleRepository(),
            reports,
            mailer,
            time_zone=wf_repo.time_zone,
            org_name=lambda o: "Boğaziçi",
        ),
        broker=broker,
        role_repo=role_repo,
        audit_repo=audit_repo,
        people_repo=people_repo,
        stock_repo=stock_repo,
        lead_repo=lead_repo,
        accounts=accounts,
        mailer=mailer,
    )


@pytest.fixture
def role_repo():
    from app.modules.roles.service import InMemoryRoleRepository

    return InMemoryRoleRepository()


@pytest.fixture
def audit_repo():
    from app.modules.audit.service import InMemoryAuditRepository

    return InMemoryAuditRepository()


@pytest.fixture
def client(app):
    return TestClient(app)


def auth(token: str) -> dict:
    return {"Authorization": f"Bearer {token}"}
