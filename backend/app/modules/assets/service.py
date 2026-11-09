"""Assets (Figma: Ekipman): equipment register, periodic maintenance and field fault reports.

Each asset has a short code (`A-7QK2M`) printed as a QR label; scanning it on a phone opens the
asset. Maintenance is a date plus an interval: due soon / overdue assets are flagged, a maintenance
work order is opened with one click, and completing that work order moves the next date forward.

Firestore layout:
    organizations/{orgId}                    assetCategories: [str]
    organizations/{orgId}/assets/{assetId}   code, name, category, status, serial, model, address,
                                             region, installedAt, warrantyUntil,
                                             maintenanceIntervalMonths, nextMaintenanceAt,
                                             lastMaintenanceAt, lastMaintenanceWorkOrderId,
                                             pendingMaintenanceWorkOrderId, createdAt, updatedAt
Work orders reference an asset through `assetId`.
"""

from __future__ import annotations

import logging
import secrets
import uuid
from collections.abc import Callable
from dataclasses import dataclass, field, replace
from datetime import UTC, date, datetime, timedelta
from typing import Protocol

from app.core.security import Principal, Role
from app.modules.notifications.events import WorkOrderChange
from app.modules.workorders.domain import Location, Priority, WorkOrder, WorkOrderStatus
from app.modules.workorders.service import WorkOrderService

logger = logging.getLogger(__name__)
S = WorkOrderStatus
MANAGERS = frozenset({Role.COMPANY_ADMIN, Role.OPERATIONS_MANAGER})
VIEWERS = MANAGERS | {Role.TEAM_LEADER, Role.FIELD_TECHNICIAN}
STATUSES = ("active", "faulty", "maintenance", "inactive")
DUE_SOON = timedelta(days=14)
OPEN = frozenset(set(S) - {S.COMPLETED, S.CANCELLED})
CODE_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"  # no 0/O/1/I: read aloud or typed by hand


class AssetError(Exception):
    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code


@dataclass
class Asset:
    id: str
    organization_id: str
    code: str
    name: str
    category: str
    status: str = "active"
    serial: str | None = None
    model: str | None = None
    address: str = ""
    region: str | None = None
    installed_at: date | None = None
    warranty_until: date | None = None
    maintenance_interval_months: int | None = None
    next_maintenance_at: date | None = None
    last_maintenance_at: date | None = None
    last_maintenance_work_order_id: str | None = None
    pending_maintenance_work_order_id: str | None = None
    created_at: datetime | None = None
    updated_at: datetime | None = None


@dataclass
class AssetView:
    asset: Asset
    maintenance: str  # ok | due | overdue | none
    open_work_orders: int = 0


@dataclass
class AssetDetail:
    view: AssetView
    work_orders: list[WorkOrder] = field(default_factory=list)


class AssetRepository(Protocol):
    def list(self, org_id: str) -> list[Asset]: ...
    def get(self, org_id: str, asset_id: str) -> Asset | None: ...
    def by_code(self, org_id: str, code: str) -> Asset | None: ...
    def save(self, asset: Asset) -> None: ...
    def work_orders(self, org_id: str, asset_id: str, limit: int) -> list[WorkOrder]: ...
    def open_work(self, org_id: str) -> list[WorkOrder]: ...
    def categories(self, org_id: str) -> list[str]: ...
    def set_categories(self, org_id: str, categories: list[str]) -> None: ...


def add_months(d: date, months: int) -> date:
    y, m = divmod(d.month - 1 + months, 12)
    year, month = d.year + y, m + 1
    for day in (d.day, 30, 29, 28):
        try:
            return date(year, month, day)
        except ValueError:
            continue
    raise ValueError("unreachable")


class AssetService:
    def __init__(
        self,
        repo: AssetRepository,
        work_orders: WorkOrderService,
        now: Callable[[], datetime] = lambda: datetime.now(UTC),
    ) -> None:
        self.repo = repo
        self.work_orders = work_orders
        self.now = now
        # org id -> room for one more asset on the plan? Set by the app (billing); None = unlimited.
        self.quota: Callable[[str], bool] | None = None
        # Photos and documents (files.py); in memory unless the app sets Firestore stores.
        from app.core.blobs import MemoryBlobStore
        from app.modules.assets.files import MemoryAssetFileRepository

        self.files = MemoryAssetFileRepository()
        self.blobs = MemoryBlobStore()
        # (org id, uid) -> display name, for "uploaded by".
        self.names: Callable[[str, str], str] = lambda org, uid: ""

    # ---- queries ------------------------------------------------------------------------------

    def list(self, principal: Principal) -> list[AssetView]:
        org_id = self._viewer(principal)
        open_counts: dict[str, int] = {}
        for w in self.repo.open_work(org_id):
            if w.asset_id:
                open_counts[w.asset_id] = open_counts.get(w.asset_id, 0) + 1
        views = [self._view(a, open_counts.get(a.id, 0)) for a in self.repo.list(org_id)]
        return sorted(views, key=lambda v: v.asset.name.lower())

    def get(self, principal: Principal, asset_id: str) -> AssetDetail:
        org_id = self._viewer(principal)
        asset = self._asset(org_id, asset_id)
        history = sorted(
            self.repo.work_orders(org_id, asset.id, 50), key=lambda w: w.created_at, reverse=True
        )
        open_count = sum(1 for w in history if w.status in OPEN)
        return AssetDetail(self._view(asset, open_count), history)

    def by_code(self, principal: Principal, code: str) -> AssetDetail:
        org_id = self._viewer(principal)
        asset = self.repo.by_code(org_id, code.strip().upper().removeprefix("FIELDOS:ASSET:"))
        if asset is None:
            raise AssetError("not_found", "No asset with this code")
        return self.get(principal, asset.id)

    def categories(self, principal: Principal) -> list[str]:
        return self.repo.categories(self._viewer(principal))

    # ---- commands -----------------------------------------------------------------------------

    def create(self, principal: Principal, data: dict) -> Asset:
        org_id = self._manager(principal)
        if self.quota and not self.quota(org_id):
            raise AssetError("plan_limit", "The plan's asset limit is reached")
        now = self.now()
        asset = Asset(
            id=uuid.uuid4().hex, organization_id=org_id, code=self._new_code(org_id), name="", category=""
        )
        asset = self._apply(asset, data)
        asset.created_at = asset.updated_at = now
        self.repo.save(asset)
        return asset

    def update(self, principal: Principal, asset_id: str, data: dict) -> Asset:
        org_id = self._manager(principal)
        asset = self._apply(self._asset(org_id, asset_id), data)
        asset.updated_at = self.now()
        self.repo.save(asset)
        return asset

    def set_categories(self, principal: Principal, categories: list[str]) -> list[str]:
        org_id = self._manager(principal)
        clean = list(dict.fromkeys(c.strip() for c in categories if c.strip()))
        self.repo.set_categories(org_id, clean)
        return clean

    def open_maintenance(self, principal: Principal, asset_id: str) -> WorkOrder:
        """One-click maintenance work order (unassigned; the wizard's team step is not needed)."""
        org_id = self._manager(principal)
        asset = self._asset(org_id, asset_id)
        if asset.pending_maintenance_work_order_id:
            pending = self.work_orders.repo.get(org_id, asset.pending_maintenance_work_order_id)
            if pending and pending.status in OPEN:
                raise AssetError("conflict", "A maintenance work order is already open")
        interval = (
            f" — {asset.maintenance_interval_months} aylık" if asset.maintenance_interval_months else ""
        )
        wo = self.work_orders.create(
            principal,
            title=f"Periyodik bakım{interval} — {asset.name}",
            description="",
            category="Bakım",
            priority=Priority.MEDIUM,
            location=Location(asset.address, asset.region),
            asset_id=asset.id,
        )
        asset.pending_maintenance_work_order_id = wo.id
        asset.updated_at = self.now()
        self.repo.save(asset)
        return wo

    def report_fault(self, principal: Principal, asset_id: str, description: str, urgent: bool) -> WorkOrder:
        """Field fault report (Figma: Arıza bildir): an unassigned work order; the asset turns faulty."""
        org_id = self._viewer(principal)
        asset = self._asset(org_id, asset_id)
        text = (description or "").strip()
        if not text:
            raise AssetError("invalid", "Describe the fault")
        wo = self.work_orders.create(
            principal,
            title=f"Arıza — {asset.name}",
            description=text,
            category=asset.category or "Arıza",
            priority=Priority.CRITICAL if urgent else Priority.MEDIUM,
            location=Location(asset.address, asset.region),
            asset_id=asset.id,
            reported=True,
        )
        if asset.status != "faulty":
            asset.status = "faulty"
            asset.updated_at = self.now()
            self.repo.save(asset)
        return wo

    # ---- events -------------------------------------------------------------------------------

    def on_work_order(self, change: WorkOrderChange) -> None:
        """Completing the pending maintenance work order moves the next maintenance date forward."""
        try:
            wo = change.work_order
            if change.kind != "status" or wo.status != S.COMPLETED or not wo.asset_id:
                return
            asset = self.repo.get(wo.organization_id, wo.asset_id)
            if asset is None or asset.pending_maintenance_work_order_id != wo.id:
                return
            done = (wo.completed_at or self.now()).date()
            asset.last_maintenance_at = done
            asset.last_maintenance_work_order_id = wo.id
            asset.pending_maintenance_work_order_id = None
            if asset.maintenance_interval_months:
                asset.next_maintenance_at = add_months(done, asset.maintenance_interval_months)
            if asset.status == "maintenance":
                asset.status = "active"
            asset.updated_at = self.now()
            self.repo.save(asset)
        except Exception:  # noqa: BLE001 - never fail the work order request
            logger.exception("Asset maintenance update failed")

    # ---- helpers ------------------------------------------------------------------------------

    # --- photos and documents (files.py) -------------------------------------------------------

    def list_files(self, principal: Principal, asset_id: str):
        org_id = self._viewer(principal)
        self._asset(org_id, asset_id)
        return self.files.list(org_id, asset_id)

    def add_file(self, principal: Principal, asset_id: str, data: bytes, content_type: str, name: str):
        from app.modules.assets import files as F
        from app.modules.inspections.service import InspectionError, fit_jpeg

        org_id = self._viewer(principal)
        self._asset(org_id, asset_id)
        if len(self.files.list(org_id, asset_id)) >= F.MAX_FILES:
            raise AssetError("conflict", f"An asset can have at most {F.MAX_FILES} files")
        if content_type in F.PHOTO_TYPES:
            try:
                data, kind, stored_type = fit_jpeg(data), "photo", "image/jpeg"
            except InspectionError as e:
                raise AssetError("invalid", str(e)) from e
        elif content_type == F.PDF_TYPE:
            if principal.role not in MANAGERS:
                raise AssetError("forbidden", "Only managers add documents")
            if len(data) > F.MAX_PDF or not data.startswith(b"%PDF"):
                raise AssetError("invalid", "Send a PDF of at most 10 MB")
            kind, stored_type = "pdf", F.PDF_TYPE
        else:
            raise AssetError("invalid", "Send a JPG / PNG photo or a PDF")
        f = F.AssetFile(
            F.new_id(),
            asset_id,
            F.clean_name(name, kind),
            kind,
            len(data),
            principal.uid,
            self.names(org_id, principal.uid),
            self.now(),
        )
        self.blobs.put(org_id, F.blob_key(asset_id, f.id), data, stored_type)
        self.files.save(org_id, f)
        return f

    def file(self, principal: Principal, asset_id: str, file_id: str):
        from app.modules.assets import files as F

        org_id = self._viewer(principal)
        meta = next((f for f in self.files.list(org_id, asset_id) if f.id == file_id), None)
        blob = self.blobs.get(org_id, F.blob_key(asset_id, file_id)) if meta else None
        if meta is None or blob is None:
            raise AssetError("not_found", "File not found")
        return meta, blob[0], blob[1]

    def delete_file(self, principal: Principal, asset_id: str, file_id: str) -> None:
        from app.modules.assets import files as F

        org_id = self._manager(principal)
        if not any(f.id == file_id for f in self.files.list(org_id, asset_id)):
            raise AssetError("not_found", "File not found")
        self.files.delete(org_id, asset_id, file_id)
        self.blobs.delete(org_id, F.blob_key(asset_id, file_id))

    @staticmethod
    def _viewer(principal: Principal) -> str:
        org_id = principal.require_organization()
        if principal.role not in VIEWERS:
            raise AssetError("forbidden", "Role cannot view assets")
        return org_id

    @staticmethod
    def _manager(principal: Principal) -> str:
        org_id = principal.require_organization()
        if principal.role not in MANAGERS:
            raise AssetError("forbidden", "Role cannot manage assets")
        return org_id

    def _asset(self, org_id: str, asset_id: str) -> Asset:
        asset = self.repo.get(org_id, asset_id)
        if asset is None:
            raise AssetError("not_found", "Asset not found")
        return asset

    def _view(self, asset: Asset, open_count: int) -> AssetView:
        today = self.now().date()
        nxt = asset.next_maintenance_at
        state = (
            "none"
            if nxt is None
            else "overdue"
            if nxt < today
            else "due"
            if nxt <= today + DUE_SOON
            else "ok"
        )
        return AssetView(asset, state, open_count)

    def _apply(self, asset: Asset, data: dict) -> Asset:
        updated = replace(
            asset,
            **{
                k: v
                for k, v in data.items()
                if hasattr(asset, k) and k not in ("id", "code", "organization_id")
            },
        )
        updated.name = (updated.name or "").strip()
        updated.category = (updated.category or "").strip()
        if not updated.name:
            raise AssetError("invalid", "Name is required")
        if not updated.category:
            raise AssetError("invalid", "Category is required")
        if updated.status not in STATUSES:
            raise AssetError("invalid", "Unknown status")
        if (
            updated.maintenance_interval_months is not None
            and not 1 <= updated.maintenance_interval_months <= 120
        ):
            raise AssetError("invalid", "Maintenance interval must be 1–120 months")
        if (
            updated.maintenance_interval_months
            and updated.next_maintenance_at is None
            and (base := updated.last_maintenance_at or updated.installed_at)
        ):
            updated.next_maintenance_at = add_months(base, updated.maintenance_interval_months)
        return updated

    def _new_code(self, org_id: str) -> str:
        for _ in range(10):
            code = "A-" + "".join(secrets.choice(CODE_ALPHABET) for _ in range(5))
            if self.repo.by_code(org_id, code) is None:
                return code
        raise AssetError("conflict", "Could not allocate an asset code")
