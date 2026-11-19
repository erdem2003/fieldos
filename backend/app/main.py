import asyncio
import contextlib
import hmac
import logging
import time
import uuid

from fastapi import FastAPI, Header, HTTPException, Request
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse

from app.core.config import Settings, get_settings
from app.core.logging import configure_logging, request_id_var
from app.core.mail import Mailer
from app.core.realtime import Broker, create_broker
from app.core.security import (
    FirebaseTokenVerifier,
    TokenVerifier,
    set_read_only_check,
    set_role_resolver,
    set_suspension_check,
    set_token_verifier,
)
from app.modules.assets.api import router as assets_router
from app.modules.assets.api import set_asset_service
from app.modules.assets.service import AssetService
from app.modules.assistant.api import router as assistant_router
from app.modules.assistant.api import set_assistant_service
from app.modules.assistant.service import AssistantService
from app.modules.audit.service import AuditRepository, AuditService
from app.modules.billing.api import router as billing_router
from app.modules.billing.api import set_billing_service
from app.modules.billing.service import BillingService
from app.modules.customers.api import router as customers_router
from app.modules.customers.api import set_customer_service
from app.modules.customers.service import CustomerService
from app.modules.dashboard.api import router as dashboard_router
from app.modules.dashboard.api import set_dashboard_service
from app.modules.dashboard.service import DashboardService, upkeep
from app.modules.identity.api import router as identity_router
from app.modules.inspections.api import router as inspections_router
from app.modules.inspections.api import set_inspection_service
from app.modules.inspections.service import InspectionService
from app.modules.leads.api import router as leads_router
from app.modules.leads.api import set_lead_service
from app.modules.leads.service import LeadRepository, LeadService
from app.modules.location.api import router as location_router
from app.modules.location.api import set_location_service
from app.modules.location.service import LocationService
from app.modules.messaging.api import router as messaging_router
from app.modules.messaging.api import set_messaging_service
from app.modules.messaging.service import MessagingService, NotificationPeople
from app.modules.notifications.api import router as notifications_router
from app.modules.notifications.api import set_notification_service
from app.modules.notifications.service import FcmPush, NotificationService
from app.modules.organizations.api import router as organizations_router
from app.modules.organizations.api import set_organization_service
from app.modules.organizations.service import FirebaseClaimsWriter, OrganizationService
from app.modules.people.api import router as people_router
from app.modules.people.api import set_people_service
from app.modules.people.repository import PeopleRepository
from app.modules.people.service import Accounts, FernetCipher, FirebaseAccounts, PeopleService
from app.modules.platform.api import router as platform_router
from app.modules.platform.api import set_platform_service
from app.modules.platform.service import PlatformService
from app.modules.reports.api import router as reports_router
from app.modules.reports.api import set_report_service, set_schedule_service
from app.modules.reports.schedule import ReportScheduleService
from app.modules.reports.service import ReportService
from app.modules.roles.api import router as roles_router
from app.modules.roles.api import set_role_service
from app.modules.roles.service import RoleRepository, RoleService
from app.modules.settings.api import router as settings_router
from app.modules.settings.api import set_settings_service
from app.modules.settings.service import FirebaseAuthAdmin, OrgSettingsCache, SettingsService
from app.modules.stock.api import router as stock_router
from app.modules.stock.api import set_stock_service
from app.modules.stock.repository import StockRepository
from app.modules.stock.service import StockService
from app.modules.vehicles.api import router as vehicles_router
from app.modules.vehicles.api import set_vehicle_service
from app.modules.vehicles.service import VehicleService
from app.modules.workforce.api import router as workforce_router
from app.modules.workforce.api import set_workforce_service
from app.modules.workforce.service import WorkforceService
from app.modules.workorders.api import router as work_orders_router
from app.modules.workorders.api import set_work_order_service
from app.modules.workorders.service import WorkOrderService

logger = logging.getLogger("fieldos")
VEHICLE_CHECK_SECONDS = 6 * 3600


def create_app(
    settings: Settings | None = None,
    verifier: TokenVerifier | None = None,
    organization_service: OrganizationService | None = None,
    work_order_service: WorkOrderService | None = None,
    workforce_service: WorkforceService | None = None,
    dashboard_service: DashboardService | None = None,
    location_service: LocationService | None = None,
    notification_service: NotificationService | None = None,
    messaging_service: MessagingService | None = None,
    asset_service: AssetService | None = None,
    report_service: ReportService | None = None,
    settings_service: SettingsService | None = None,
    vehicle_service: VehicleService | None = None,
    assistant_service: AssistantService | None = None,
    inspection_service: InspectionService | None = None,
    customer_service: CustomerService | None = None,
    platform_service: PlatformService | None = None,
    schedule_service: ReportScheduleService | None = None,
    billing_service: BillingService | None = None,
    broker: Broker | None = None,
    role_repo: RoleRepository | None = None,
    audit_repo: AuditRepository | None = None,
    people_repo: PeopleRepository | None = None,
    stock_repo: StockRepository | None = None,
    lead_repo: LeadRepository | None = None,
    accounts: Accounts | None = None,
    mailer: Mailer | None = None,
) -> FastAPI:
    settings = settings or get_settings()
    broker = broker or create_broker(settings.redis_url or None)
    if notification_service is None:
        from app.core.firebase import firestore_client
        from app.modules.notifications.repository import FirestoreNotificationRepository

        notification_service = NotificationService(
            FirestoreNotificationRepository(firestore_client(settings.firebase_project_id)), FcmPush(), broker
        )
    set_notification_service(notification_service, broker)
    configure_logging(settings.log_level)
    verifier = verifier or FirebaseTokenVerifier(settings.firebase_project_id)
    set_token_verifier(verifier)
    if organization_service is None:
        from app.core.firebase import firestore_client
        from app.modules.organizations.repository import FirestoreOrganizationRepository

        organization_service = OrganizationService(
            FirestoreOrganizationRepository(firestore_client(settings.firebase_project_id)),
            FirebaseClaimsWriter(),
        )
    set_organization_service(organization_service)
    if work_order_service is None:
        from app.core.firebase import firestore_client
        from app.core.geocoding import NominatimGeocoder
        from app.modules.workorders.repository import FirestoreWorkOrderRepository

        work_order_service = WorkOrderService(
            FirestoreWorkOrderRepository(firestore_client(settings.firebase_project_id)),
            geocoder=NominatimGeocoder(),
        )
    work_order_service.listeners.append(notification_service.on_work_order)
    set_work_order_service(work_order_service)
    if workforce_service is None:
        from app.core.firebase import firestore_client
        from app.modules.workforce.service import FirestoreWorkforceRepository

        workforce_service = WorkforceService(
            FirestoreWorkforceRepository(firestore_client(settings.firebase_project_id))
        )
    set_workforce_service(workforce_service)
    if dashboard_service is None:
        from app.core.firebase import firestore_client
        from app.modules.dashboard.service import FirestoreDashboardRepository
        from app.modules.workforce.service import FirestoreWorkforceRepository

        db = firestore_client(settings.firebase_project_id)
        dashboard_service = DashboardService(
            FirestoreDashboardRepository(db), FirestoreWorkforceRepository(db)
        )
    set_dashboard_service(dashboard_service)
    if location_service is None:
        from app.core.firebase import firestore_client
        from app.modules.dashboard.service import FirestoreDashboardRepository
        from app.modules.location.service import FirestoreLocationRepository
        from app.modules.workforce.service import FirestoreWorkforceRepository

        db = firestore_client(settings.firebase_project_id)
        location_service = LocationService(
            FirestoreLocationRepository(db),
            FirestoreWorkforceRepository(db),
            FirestoreDashboardRepository(db),
            broker=broker,
        )
    set_location_service(location_service)
    if messaging_service is None:
        from app.core.firebase import firestore_client
        from app.modules.messaging.repository import FirestoreMessagingRepository
        from app.modules.workforce.service import FirestoreWorkforceRepository
        from app.modules.workorders.repository import FirestoreWorkOrderRepository

        db = firestore_client(settings.firebase_project_id)
        workforce_repo = FirestoreWorkforceRepository(db)
        messaging_service = MessagingService(
            FirestoreMessagingRepository(db),
            workforce_repo,
            FirestoreWorkOrderRepository(db),
            NotificationPeople(workforce_repo, notification_service),
            broker=broker,
        )
    work_order_service.listeners.append(messaging_service.on_work_order)
    set_messaging_service(messaging_service)
    if asset_service is None:
        from app.core.firebase import firestore_client
        from app.modules.assets.repository import FirestoreAssetRepository

        asset_service = AssetService(
            FirestoreAssetRepository(firestore_client(settings.firebase_project_id)), work_order_service
        )
    work_order_service.listeners.append(asset_service.on_work_order)
    if not settings.environment == "test":
        from app.core.blobs import FirestoreBlobStore
        from app.core.firebase import firestore_client
        from app.modules.assets.files import FirestoreAssetFileRepository

        db = firestore_client(settings.firebase_project_id)
        blob_store = FirestoreBlobStore(db)
        asset_service.files = FirestoreAssetFileRepository(db)
        asset_service.blobs = blob_store
        messaging_service.blobs = blob_store
    asset_service.names = lambda org, uid: next(
        (m.display_name for m in workforce_service.repo.members(org) if m.uid == uid), ""
    )
    set_asset_service(asset_service)
    if vehicle_service is None:
        from app.core.firebase import firestore_client
        from app.modules.vehicles.repository import FirestoreVehicleRepository
        from app.modules.workforce.service import FirestoreWorkforceRepository

        db = firestore_client(settings.firebase_project_id)
        teams_repo = FirestoreWorkforceRepository(db)
        vehicle_service = VehicleService(
            FirestoreVehicleRepository(db), lambda org: {t.id: t.name for t in teams_repo.teams(org)}
        )
    set_vehicle_service(vehicle_service)
    workforce_service.team_deleted.append(vehicle_service.on_team_deleted)
    dashboard_service.upkeep = lambda p: upkeep(asset_service, vehicle_service, p)
    if report_service is None:
        from app.core.firebase import firestore_client
        from app.modules.reports.repository import FirestoreReportRepository
        from app.modules.workforce.service import FirestoreWorkforceRepository

        db = firestore_client(settings.firebase_project_id)
        report_service = ReportService(FirestoreReportRepository(db), FirestoreWorkforceRepository(db))
    set_report_service(report_service)
    if schedule_service is None:
        from app.core.firebase import firestore_client
        from app.core.mail import SmtpMailer
        from app.modules.reports.schedule import FirestoreScheduleRepository

        db = firestore_client(settings.firebase_project_id)
        schedule_service = ReportScheduleService(
            FirestoreScheduleRepository(db),
            report_service,
            SmtpMailer(
                settings.smtp_host,
                settings.smtp_port,
                settings.smtp_user,
                settings.smtp_password,
                settings.smtp_from,
            )
            if settings.smtp_host
            else None,
            time_zone=report_service.workforce.time_zone,
            org_name=lambda org: (db.collection("organizations").document(org).get().to_dict() or {}).get(
                "name", ""
            ),
        )
    set_schedule_service(schedule_service)
    # Team leaders: own teams' work plus work without a team, everywhere work orders are read.
    teams_repo_for_scope = workforce_service.repo
    work_order_service.team_scope = lambda org, uid: {
        t.id for t in teams_repo_for_scope.teams(org) if t.leader_uid == uid or uid in t.member_uids
    }
    for scoped in (dashboard_service, report_service, location_service):
        scoped.scope = work_order_service
    if settings_service is None:
        from app.core.firebase import firestore_client
        from app.modules.settings.repository import FirestoreSettingsRepository

        settings_repo = FirestoreSettingsRepository(firestore_client(settings.firebase_project_id))
        settings_service = SettingsService(
            settings_repo,
            FirebaseAuthAdmin(),
            forget_session=getattr(verifier, "forget", lambda uid: None),
            cache=OrgSettingsCache(settings_repo),
        )
    if settings_service.cache is not None:
        work_order_service.sla_hours = settings_service.cache.sla_hours
        location_service.org_policy = settings_service.cache.location
    set_settings_service(settings_service)
    # Company roles and the change log (Settings > Roles, Değişiklik kaydı).
    if role_repo is None or audit_repo is None:
        from app.core.firebase import firestore_client
        from app.modules.audit.service import FirestoreAuditRepository
        from app.modules.roles.service import FirestoreRoleRepository

        roles_db = firestore_client(settings.firebase_project_id)
        role_repo = role_repo or FirestoreRoleRepository(roles_db)
        audit_repo = audit_repo or FirestoreAuditRepository(roles_db)
    staff_repo = workforce_service.repo
    role_service = RoleService(
        role_repo, members=lambda org: {m.uid: m.role for m in staff_repo.members(org)}
    )
    audit_service = AuditService(
        audit_repo, names=lambda org: {m.uid: m.display_name for m in staff_repo.members(org)}
    )
    role_service.audit = audit_service.record
    set_role_resolver(role_service.resolve)
    set_role_service(role_service, audit_service)
    organization_service.roles = role_service.resolve
    organization_service.audit = audit_service.record
    settings_service.roles = role_service.resolve
    settings_service.audit = audit_service.record
    # Employee cards, documents, direct accounts (Figma: Çalışan kartı ve hesaplar)
    if people_repo is None:
        from app.core.firebase import firestore_client
        from app.modules.people.repository import FirestorePeopleRepository

        people_repo = FirestorePeopleRepository(firestore_client(settings.firebase_project_id))
    people_service = PeopleService(people_repo, workforce_service.repo.members, workforce_service.repo.teams)
    people_service.cipher = FernetCipher(settings.pii_key) if settings.pii_key else None
    people_service.accounts = accounts or FirebaseAccounts()
    people_service.organizations = organization_service
    people_service.audit = audit_service.record
    people_service.app_url = settings.app_url
    if mailer is None and settings.smtp_host:
        from app.core.mail import SmtpMailer

        mailer = SmtpMailer(
            settings.smtp_host,
            settings.smtp_port,
            settings.smtp_user,
            settings.smtp_password,
            settings.smtp_from,
        )
    people_service.mailer = mailer
    if settings.environment == "test":
        from app.core.blobs import MemoryBlobStore

        people_service.blobs = MemoryBlobStore()
    else:
        people_service.blobs = asset_service.blobs
    set_people_service(people_service)
    # Warehouses and stock (Figma: Depo ve stok)
    if stock_repo is None:
        from app.core.firebase import firestore_client
        from app.modules.stock.repository import FirestoreStockRepository

        stock_repo = FirestoreStockRepository(firestore_client(settings.firebase_project_id))
    stock_service = StockService(
        stock_repo, vehicle_service.repo.list, workforce_service.repo.teams, workforce_service.repo.members
    )
    stock_service.work_orders = work_order_service
    stock_service.notify_low = notification_service.notify_stock_low
    stock_service.grants_of = lambda org, rid: r.grants if (r := role_service.resolve(org, rid)) else {}
    set_stock_service(stock_service)
    # Demo requests from the marketing site
    if lead_repo is None:
        from app.core.firebase import firestore_client
        from app.modules.leads.service import FirestoreLeadRepository

        lead_repo = FirestoreLeadRepository(firestore_client(settings.firebase_project_id))
    lead_service = LeadService(lead_repo)
    if mailer is not None and settings.leads_email:
        from app.core.mail import Mail

        def mail_lead(r) -> None:
            lines = [
                f"{r.name} ({r.company})",
                f"{r.email} {r.phone}",
                f"Ekip: {r.team_size} · Sektör: {r.sector}",
                "",
                r.message,
            ]
            body = chr(10).join(lines)
            mailer.send(Mail([settings.leads_email], f"Demo talebi: {r.company}", body, "<br>".join(lines)))

        lead_service.on_new = mail_lead
    set_lead_service(lead_service)
    notification_service.grants_of = lambda org, rid: (
        r.grants if (r := role_service.resolve(org, rid)) else {}
    )
    if assistant_service is None:
        from app.core.firebase import firestore_client
        from app.modules.assistant.model import OpenAIChatModel
        from app.modules.assistant.repository import FirestoreUsageRepository
        from app.modules.assistant.tools import AssistantTools

        people = workforce_service.repo
        assistant_service = AssistantService(
            AssistantTools(
                work_order_service,
                workforce_service,
                asset_service,
                vehicle_service,
                report_service,
                now=work_order_service.now,
            ),
            FirestoreUsageRepository(firestore_client(settings.firebase_project_id)),
            OpenAIChatModel(settings.openai_api_key, settings.openai_model, settings.openai_base_url)
            if settings.openai_api_key
            else None,
            settings.ai_daily_limit,
            time_zone=people.time_zone,
            names=lambda org, uid: next((m.display_name for m in people.members(org) if m.uid == uid), ""),
        )
    set_assistant_service(assistant_service)
    if inspection_service is None:
        from app.core.firebase import firestore_client
        from app.modules.inspections.repository import FirestoreInspectionRepository

        inspection_service = InspectionService(
            FirestoreInspectionRepository(firestore_client(settings.firebase_project_id)), work_order_service
        )
    set_inspection_service(inspection_service)
    if customer_service is None:
        from app.core.firebase import firestore_client
        from app.modules.customers.repository import FirestoreCustomerRepository

        customer_service = CustomerService(
            FirestoreCustomerRepository(firestore_client(settings.firebase_project_id)),
            work_order_service,
            lambda o: {},
        )
    # Team names and the technician's note, without the field details the customer must not see.
    customer_service.team_names = lambda org: {t.id: t.name for t in workforce_service.repo.teams(org)}
    customer_service.completion_note = lambda org, wo: (
        (r := inspection_service.repo.report(org, wo)) and r.note or None
    )
    set_customer_service(customer_service)
    if platform_service is None:
        from app.core.firebase import firestore_client
        from app.modules.platform.repository import FirestorePlatformRepository
        from app.modules.platform.service import HealthCheck, SuspensionCache

        platform_repo = FirestorePlatformRepository(firestore_client(settings.firebase_project_id))
        push = notification_service.push

        def firestore_check() -> HealthCheck:
            started = time.monotonic()
            platform_repo.ping()
            return HealthCheck("firestore", True, "ok", f"{int((time.monotonic() - started) * 1000)} ms")

        def push_check() -> HealthCheck:
            failed = push.recent_failures() if hasattr(push, "recent_failures") else 0
            return HealthCheck("push", failed == 0, "ok" if failed == 0 else "warning", str(failed))

        def live_check() -> HealthCheck:
            return HealthCheck("live", True, "ok", "redis" if settings.redis_url else "memory")

        def ai_check() -> HealthCheck:
            ok = assistant_service.configured
            return HealthCheck("ai", ok, "ok" if ok else "not_configured", "")

        def auth_check() -> HealthCheck:
            return HealthCheck("auth", True, "ok", "")

        platform_service = PlatformService(
            platform_repo,
            SuspensionCache(platform_repo),
            [firestore_check, auth_check, push_check, live_check, ai_check],
        )
    set_platform_service(platform_service)
    set_suspension_check(platform_service.suspension)
    if billing_service is None:
        from app.core.firebase import firestore_client
        from app.modules.billing.repository import FirestoreBillingRepository
        from app.modules.billing.stripe import StripeGateway

        billing_service = BillingService(
            FirestoreBillingRepository(firestore_client(settings.firebase_project_id)),
            StripeGateway(settings.stripe_secret_key, settings.stripe_webhook_secret)
            if settings.stripe_secret_key
            else None,
            app_url=settings.app_url,
        )
    billing_service.ai_used_today = lambda org: assistant_service.usage.used(org, assistant_service._day())
    organization_service.seats = lambda org: billing_service.can_add(org, "users")
    asset_service.quota = lambda org: billing_service.can_add(org, "assets")
    assistant_service.limit_for = billing_service.ai_limit
    set_billing_service(billing_service)
    set_read_only_check(billing_service.read_only)

    vehicle_checked = [float("-inf")]
    report_checked = [float("-inf")]

    def report_mail() -> None:
        """Weekly / monthly e-mail reports that are due, at most every 10 minutes per instance."""
        if time.monotonic() - report_checked[0] < 600:
            return
        report_checked[0] = time.monotonic()
        schedule_service.tick()

    def vehicle_dates() -> None:
        """Vehicle inspection / insurance / service alerts, at most every 6 hours per instance."""
        if time.monotonic() - vehicle_checked[0] < VEHICLE_CHECK_SECONDS:
            return
        vehicle_checked[0] = time.monotonic()
        vehicle_service.check_dates(
            lambda a: notification_service.notify_vehicle_date(
                a.vehicle.organization_id, a.vehicle.team_id, a.vehicle.plate, a.kind, a.stage, a.due
            )
        )

    document_checked = [float("-inf")]

    def document_dates() -> None:
        """Employee document expiry alerts, at most every 6 hours per instance."""
        if time.monotonic() - document_checked[0] < VEHICLE_CHECK_SECONDS:
            return
        document_checked[0] = time.monotonic()

        def notify(doc, stage) -> None:
            name = next(
                (
                    m.display_name
                    for m in workforce_service.repo.members(doc.organization_id)
                    if m.uid == doc.uid
                ),
                "",
            )
            notification_service.notify_document_date(
                doc.organization_id, doc.uid, name, doc.title, stage, doc.expires_on
            )

        people_service.check_documents(notify)

    def periodic() -> None:
        """One round of background checks; each step fails on its own without stopping the others."""
        for name, step in (
            ("SLA check", notification_service.check_sla),
            ("Scheduled report check", report_mail),
            ("Vehicle date check", vehicle_dates),
            ("Document date check", document_dates),
        ):
            try:
                step()
            except Exception:  # noqa: BLE001 - one failing check must not skip the rest
                logger.exception("%s failed", name)

    @contextlib.asynccontextmanager
    async def lifespan(_: FastAPI):
        task = None
        if settings.sla_check_seconds > 0:

            async def sla_loop() -> None:
                while True:
                    await asyncio.sleep(settings.sla_check_seconds)
                    await asyncio.to_thread(periodic)

            task = asyncio.create_task(sla_loop())
        yield
        if task:
            task.cancel()

    app = FastAPI(title="FieldOS API", version="0.1.0", lifespan=lifespan)
    app.add_middleware(
        CORSMiddleware,
        allow_origins=settings.cors_origin_list,
        allow_methods=["GET", "POST", "PUT", "PATCH", "DELETE"],
        allow_headers=[
            "Authorization",
            "Content-Type",
            "X-Request-ID",
            "Accept",
            "Cache-Control",
            "Last-Event-ID",
        ],
    )

    @app.middleware("http")
    async def request_id_middleware(request: Request, call_next):
        rid = request.headers.get("X-Request-ID") or uuid.uuid4().hex
        token = request_id_var.set(rid)
        try:
            response = await call_next(request)
        except Exception:
            # Never leak internals; the request id links the client report to the log entry.
            logger.exception("Unhandled error on %s %s", request.method, request.url.path)
            response = JSONResponse(
                {"detail": {"code": "internal_error", "message": "Unexpected error"}, "request_id": rid},
                status_code=500,
            )
        finally:
            request_id_var.reset(token)
        response.headers["X-Request-ID"] = rid
        return response

    # Cloud Run's front end reserves some paths ending in "z" (/healthz never reaches the app there).
    @app.get("/health", tags=["ops"])
    @app.get("/healthz", tags=["ops"], include_in_schema=False)
    def healthz() -> dict:
        return {"status": "ok"}

    @app.post("/internal/tick", tags=["ops"], status_code=204)
    def tick(x_cron_secret: str | None = Header(default=None)) -> None:
        """Cloud Scheduler calls this every minute; on Cloud Run an in-process loop sleeps with the CPU."""
        secret = settings.cron_secret
        if not secret or not x_cron_secret or not hmac.compare_digest(x_cron_secret, secret):
            raise HTTPException(status_code=404)
        periodic()

    app.include_router(identity_router)
    app.include_router(organizations_router)
    app.include_router(people_router)
    app.include_router(leads_router)
    app.include_router(stock_router)
    app.include_router(work_orders_router)
    app.include_router(workforce_router)
    app.include_router(dashboard_router)
    app.include_router(location_router)
    app.include_router(notifications_router)
    app.include_router(messaging_router)
    app.include_router(assets_router)
    app.include_router(vehicles_router)
    app.include_router(assistant_router)
    app.include_router(inspections_router)
    app.include_router(customers_router)
    app.include_router(platform_router)
    app.include_router(billing_router)
    app.include_router(reports_router)
    app.include_router(roles_router)
    app.include_router(settings_router)
    return app
