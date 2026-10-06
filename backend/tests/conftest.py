import pytest
from fastapi.testclient import TestClient

from app.core.config import Settings
from app.core.realtime import InMemoryBroker
from app.main import create_app
from app.modules.assets.service import AssetService
from app.modules.dashboard.service import DashboardService
from app.modules.location.service import LocationService
from app.modules.messaging.service import MessagingService, NotificationPeople
from app.modules.notifications.service import NotificationService
from app.modules.organizations.service import OrganizationService
from app.modules.reports.service import ReportService
from app.modules.settings.service import OrgSettingsCache, SettingsService
from app.modules.vehicles.service import VehicleService
from app.modules.workforce.service import MemberView, WorkforceService
from app.modules.workorders.service import WorkOrderService
from tests.fakes import (
    FakeAuthAdmin,
    FakeClaims,
    FakeGeocoder,
    FakePush,
    InMemoryAssetRepository,
    InMemoryDashboardRepository,
    InMemoryLocationRepository,
    InMemoryMessagingRepository,
    InMemoryNotificationRepository,
    InMemoryOrganizationRepository,
    InMemoryReportRepository,
    InMemorySettingsRepository,
    InMemoryVehicleRepository,
    InMemoryWorkforceRepository,
    InMemoryWorkOrderRepository,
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
def app(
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
):
    notifications = NotificationService(notif_repo, push, broker)
    work_orders = WorkOrderService(wo_repo, geocoder=geocoder)
    return create_app(
        Settings(environment="test", sla_check_seconds=0),
        verifier=FakeVerifier(),
        organization_service=OrganizationService(repo, claims),
        work_order_service=work_orders,
        asset_service=AssetService(InMemoryAssetRepository(wo_repo), work_orders),
        vehicle_service=VehicleService(
            InMemoryVehicleRepository(), lambda org: {t.id: t.name for t in wf_repo.teams(org)}
        ),
        report_service=ReportService(InMemoryReportRepository(wo_repo), wf_repo),
        settings_service=SettingsService(
            settings_repo, auth_admin, cache=OrgSettingsCache(settings_repo, ttl_seconds=0)
        ),
        workforce_service=WorkforceService(wf_repo),
        dashboard_service=DashboardService(InMemoryDashboardRepository(wo_repo), wf_repo),
        location_service=LocationService(
            loc_repo, wf_repo, InMemoryDashboardRepository(wo_repo), broker=broker
        ),
        notification_service=notifications,
        messaging_service=MessagingService(
            msg_repo, wf_repo, wo_repo, NotificationPeople(wf_repo, notifications), broker=broker
        ),
        broker=broker,
    )


@pytest.fixture
def client(app):
    return TestClient(app)


def auth(token: str) -> dict:
    return {"Authorization": f"Bearer {token}"}
