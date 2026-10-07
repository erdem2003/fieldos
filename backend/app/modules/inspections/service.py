"""Field completion report (Figma: İşi tamamla, Tamamlama raporu, Ayarlar · Kontrol listeleri).

Before sending a job to review the technician ticks the checklist of the job's category, adds photos
and writes what was done. Templates are per category; a job whose category has no template uses the
"Genel" one. Every item must be ticked and the template's minimum number of photos attached.

Firestore layout:
    organizations/{orgId}                                  checklistTemplates: [{category, items, minPhotos}]
    organizations/{orgId}/workOrders/{woId}/inspection/report
                                                           templateCategory, items: [{text, done}], note,
                                                           photoIds, updatedBy, updatedAt, submittedBy,
                                                           submittedAt
    organizations/{orgId}/images/wo-{woId}-{photoId}       data (JPEG ≤ 1280 px), version, updatedAt
"""

from __future__ import annotations

import io
import secrets
from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import UTC, datetime
from typing import Protocol

from app.core.security import Principal, Role
from app.modules.workorders.domain import WorkOrder, WorkOrderStatus
from app.modules.workorders.service import WorkOrderError, WorkOrderService

S = WorkOrderStatus
FALLBACK = "Genel"
EDITORS = frozenset({Role.COMPANY_ADMIN, Role.OPERATIONS_MANAGER})
MAX_PHOTOS = 6
MAX_UPLOAD = 8 * 1024 * 1024
PHOTO_EDGE = 1280
DEFAULT_TEMPLATES = (
    ("Genel", ("İş güvenliği önlemleri alındı", "İş tamamlandı, çalışma alanı temizlendi"), 0),
)


class InspectionError(Exception):
    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code


@dataclass
class Template:
    category: str
    items: list[str]
    min_photos: int = 0


@dataclass
class CheckItem:
    text: str
    done: bool = False


@dataclass
class Report:
    work_order_id: str
    template_category: str | None = None
    items: list[CheckItem] = field(default_factory=list)
    note: str = ""
    photo_ids: list[str] = field(default_factory=list)
    updated_by: str | None = None
    updated_at: datetime | None = None
    submitted_by: str | None = None
    submitted_at: datetime | None = None


class InspectionRepository(Protocol):
    def templates(self, org_id: str) -> list[Template] | None: ...
    def set_templates(self, org_id: str, templates: list[Template]) -> None: ...
    def report(self, org_id: str, wo_id: str) -> Report | None: ...
    def save_report(self, org_id: str, report: Report) -> None: ...
    def save_photo(self, org_id: str, key: str, data: bytes) -> None: ...
    def photo(self, org_id: str, key: str) -> bytes | None: ...
    def delete_photo(self, org_id: str, key: str) -> None: ...


def fit_jpeg(data: bytes, edge: int = PHOTO_EDGE) -> bytes:
    """Scales the longer edge down to [edge], applies EXIF rotation and re-encodes as JPEG (drops
    metadata such as GPS, so photos do not leak where the technician lives or took other pictures)."""
    from PIL import Image, ImageOps, UnidentifiedImageError

    if len(data) > MAX_UPLOAD:
        raise InspectionError("invalid", "Photo is larger than 8 MB")
    try:
        img = ImageOps.exif_transpose(Image.open(io.BytesIO(data))).convert("RGB")
        img.thumbnail((edge, edge), Image.Resampling.LANCZOS)
    except (UnidentifiedImageError, OSError, ValueError) as e:
        raise InspectionError("invalid", "Not a JPG or PNG image") from e
    out = io.BytesIO()
    img.save(out, "JPEG", quality=78, optimize=True)
    return out.getvalue()


def photo_key(wo_id: str, photo_id: str) -> str:
    return f"wo-{wo_id}-{photo_id}"


class InspectionService:
    def __init__(
        self,
        repo: InspectionRepository,
        work_orders: WorkOrderService,
        now: Callable[[], datetime] = lambda: datetime.now(UTC),
    ) -> None:
        self.repo = repo
        self.work_orders = work_orders
        self.now = now

    # ---- templates ----------------------------------------------------------------------------

    def templates(self, principal: Principal) -> list[Template]:
        org_id = principal.require_organization()
        stored = self.repo.templates(org_id)
        if stored is None:
            return [Template(c, list(items), m) for c, items, m in DEFAULT_TEMPLATES]
        return stored

    def set_templates(self, principal: Principal, templates: list[Template]) -> list[Template]:
        org_id = principal.require_organization()
        if principal.role not in EDITORS:
            raise InspectionError("forbidden", "Role cannot edit checklists")
        clean: list[Template] = []
        seen: set[str] = set()
        for t in templates:
            category = t.category.strip()
            items = [i.strip() for i in t.items if i.strip()]
            if not category or category.lower() in seen:
                raise InspectionError("invalid", "Each template needs a distinct category")
            if not 1 <= len(items) <= 30 or any(len(i) > 200 for i in items):
                raise InspectionError("invalid", "A template has 1–30 items of at most 200 characters")
            if not 0 <= t.min_photos <= MAX_PHOTOS:
                raise InspectionError("invalid", f"Minimum photos must be 0–{MAX_PHOTOS}")
            seen.add(category.lower())
            clean.append(Template(category, items, t.min_photos))
        if len(clean) > 50:
            raise InspectionError("invalid", "At most 50 templates")
        self.repo.set_templates(org_id, clean)
        return clean

    def template_for(self, principal: Principal, category: str) -> Template | None:
        by_name = {t.category.lower(): t for t in self.templates(principal)}
        return by_name.get((category or "").strip().lower()) or by_name.get(FALLBACK.lower())

    # ---- report -------------------------------------------------------------------------------

    def checklist(self, principal: Principal, wo_id: str) -> tuple[Template | None, Report | None]:
        wo = self._work_order(principal, wo_id)
        return self.template_for(principal, wo.category), self.repo.report(wo.organization_id, wo.id)

    def add_photo(self, principal: Principal, wo_id: str, data: bytes) -> Report:
        wo = self._editable(principal, wo_id)
        report = self._draft(wo)
        if len(report.photo_ids) >= MAX_PHOTOS:
            raise InspectionError("invalid", f"At most {MAX_PHOTOS} photos per job")
        photo_id = secrets.token_hex(6)
        self.repo.save_photo(wo.organization_id, photo_key(wo.id, photo_id), fit_jpeg(data))
        report.photo_ids.append(photo_id)
        return self._touch(principal, wo, report)

    def remove_photo(self, principal: Principal, wo_id: str, photo_id: str) -> Report:
        wo = self._editable(principal, wo_id)
        report = self._draft(wo)
        if photo_id not in report.photo_ids:
            raise InspectionError("not_found", "Photo not found")
        report.photo_ids.remove(photo_id)
        self.repo.delete_photo(wo.organization_id, photo_key(wo.id, photo_id))
        return self._touch(principal, wo, report)

    def photo(self, principal: Principal, wo_id: str, photo_id: str) -> bytes:
        wo = self._work_order(principal, wo_id)
        report = self.repo.report(wo.organization_id, wo.id)
        data = (
            self.repo.photo(wo.organization_id, photo_key(wo.id, photo_id))
            if report and photo_id in report.photo_ids
            else None
        )
        if data is None:
            raise InspectionError("not_found", "Photo not found")
        return data

    def complete(self, principal: Principal, wo_id: str, checked: list[str], note: str) -> WorkOrder:
        """Ticks, note and photos must satisfy the template; then the job goes to review."""
        wo = self._editable(principal, wo_id)
        template = self.template_for(principal, wo.category)
        report = self._draft(wo)
        ticked = set(checked)
        if template:
            missing = [i for i in template.items if i not in ticked]
            if missing:
                raise InspectionError("invalid", f"{len(missing)} checklist items are not ticked")
            if len(report.photo_ids) < template.min_photos:
                raise InspectionError("invalid", f"Add at least {template.min_photos} photos")
        text = (note or "").strip()
        if not text:
            raise InspectionError("invalid", "Describe the work done")
        report.template_category = template.category if template else None
        report.items = [CheckItem(i, i in ticked) for i in (template.items if template else [])]
        report.note = text[:4000]
        now = self.now()
        report.submitted_by, report.submitted_at = principal.uid, now
        self._touch(principal, wo, report)
        try:
            return self.work_orders.transition(
                principal, wo.id, to=S.PENDING_REVIEW, expected_status=S.IN_PROGRESS, reason=report.note
            )
        except WorkOrderError as e:
            raise InspectionError(e.code, str(e)) from e

    # ---- helpers ------------------------------------------------------------------------------

    def _work_order(self, principal: Principal, wo_id: str) -> WorkOrder:
        try:
            return self.work_orders.get(principal, wo_id)
        except WorkOrderError as e:
            raise InspectionError(e.code, str(e)) from e

    def _editable(self, principal: Principal, wo_id: str) -> WorkOrder:
        """Only an assignee fills the report, while the job is in progress."""
        wo = self._work_order(principal, wo_id)
        if principal.uid not in wo.assignee_ids:
            raise InspectionError("forbidden", "Only the assigned people complete this job")
        if wo.status != S.IN_PROGRESS:
            raise InspectionError("conflict", "The job is not in progress")
        return wo

    def _draft(self, wo: WorkOrder) -> Report:
        return self.repo.report(wo.organization_id, wo.id) or Report(wo.id)

    def _touch(self, principal: Principal, wo: WorkOrder, report: Report) -> Report:
        report.updated_by, report.updated_at = principal.uid, self.now()
        self.repo.save_report(wo.organization_id, report)
        return report
