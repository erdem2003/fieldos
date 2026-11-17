"""Customer portal (Figma: Müşteri portalı): customers report faults and follow them.

A request is a work order with source "customer", created unassigned so supervisors pick it up in
Approvals (urgent ones as CRITICAL). The customer sees only their own requests and a reduced view:
status steps with times, the team name, the completion note and their rating — never technicians,
internal chat or field photos.

Firestore layout:
    organizations/{orgId}/customerRequests/{woId}   customerUid, urgent, photoIds, rating, comment, ratedAt
    organizations/{orgId}/images/req-{woId}-{photoId}  request photos (JPEG ≤ 1280 px)
Work orders keep `createdBy` = the customer and `source` = "customer".
"""

from __future__ import annotations

import secrets
from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import UTC, datetime
from typing import Protocol

from app.core.permissions import CUSTOMER_APP
from app.core.security import Principal
from app.modules.inspections.service import InspectionError, fit_jpeg
from app.modules.workorders.domain import Location, Priority, WorkOrder, WorkOrderEvent, WorkOrderStatus
from app.modules.workorders.service import WorkOrderError, WorkOrderService

S = WorkOrderStatus
MAX_PHOTOS = 3
SOURCE = "customer"
CATEGORY = "Müşteri talebi"

# What the customer sees, in order (Figma: Talep detayı · Durum).
STEPS = ("received", "assigned", "on_the_way", "in_progress", "completed")
_STEP_OF = {
    S.CREATED: "received",
    S.REJECTED: "received",  # the team turned it down: back in the pool, not the customer's concern
    S.ASSIGNED: "assigned",
    S.ACCEPTED: "assigned",
    S.ON_THE_WAY: "on_the_way",
    S.IN_PROGRESS: "in_progress",
    S.BLOCKED: "in_progress",
    S.PENDING_REVIEW: "in_progress",
    S.COMPLETED: "completed",
    S.CANCELLED: "cancelled",
}


class CustomerError(Exception):
    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code


@dataclass
class RequestExtras:
    work_order_id: str
    customer_uid: str
    urgent: bool = False
    photo_ids: list[str] = field(default_factory=list)
    rating: int | None = None
    comment: str | None = None
    rated_at: datetime | None = None


@dataclass
class CustomerRequest:
    work_order: WorkOrder
    extras: RequestExtras
    step: str
    steps: list[tuple[str, datetime | None]]  # (step, reached at) for every step up to now
    team_name: str | None = None
    completion_note: str | None = None


class CustomerRepository(Protocol):
    def extras(self, org_id: str, wo_id: str) -> RequestExtras | None: ...
    def save_extras(self, org_id: str, extras: RequestExtras) -> None: ...
    def requests_of(self, org_id: str, uid: str) -> list[WorkOrder]: ...
    def save_photo(self, org_id: str, key: str, data: bytes) -> None: ...
    def photo(self, org_id: str, key: str) -> bytes | None: ...


def request_photo_key(wo_id: str, photo_id: str) -> str:
    return f"req-{wo_id}-{photo_id}"


class CustomerService:
    def __init__(
        self,
        repo: CustomerRepository,
        work_orders: WorkOrderService,
        team_names: Callable[[str], dict[str, str]],
        completion_note: Callable[[str, str], str | None] = lambda org, wo: None,
        now: Callable[[], datetime] = lambda: datetime.now(UTC),
    ) -> None:
        self.repo = repo
        self.work_orders = work_orders
        self.team_names = team_names
        self.completion_note = completion_note
        self.now = now

    # ---- customer side ------------------------------------------------------------------------

    def create(
        self, principal: Principal, title: str, description: str, address: str, urgent: bool
    ) -> CustomerRequest:
        org_id = self._customer(principal)
        try:
            wo = self.work_orders.create(
                principal,
                title=title.strip(),
                description=description.strip(),
                category=CATEGORY,
                priority=Priority.CRITICAL if urgent else Priority.MEDIUM,
                location=Location(address.strip()),
                source=SOURCE,
            )
        except WorkOrderError as e:
            raise CustomerError(e.code, str(e)) from e
        extras = RequestExtras(wo.id, principal.uid, urgent)
        self.repo.save_extras(org_id, extras)
        return self._view(org_id, wo, extras)

    def mine(self, principal: Principal) -> list[CustomerRequest]:
        org_id = self._customer(principal)
        out = []
        for wo in self.repo.requests_of(org_id, principal.uid):
            extras = self.repo.extras(org_id, wo.id) or RequestExtras(wo.id, principal.uid)
            out.append(self._view(org_id, wo, extras, with_steps=False))
        return sorted(out, key=lambda r: r.work_order.created_at, reverse=True)

    def get(self, principal: Principal, wo_id: str) -> CustomerRequest:
        org_id = self._customer(principal)
        wo, extras = self._own(org_id, principal, wo_id)
        return self._view(org_id, wo, extras)

    def add_photo(self, principal: Principal, wo_id: str, data: bytes) -> CustomerRequest:
        org_id = self._customer(principal)
        wo, extras = self._own(org_id, principal, wo_id)
        if wo.status not in (S.CREATED, S.ASSIGNED, S.ACCEPTED, S.REJECTED):
            raise CustomerError("conflict", "Photos can be added until the team is on the way")
        if len(extras.photo_ids) >= MAX_PHOTOS:
            raise CustomerError("invalid", f"At most {MAX_PHOTOS} photos per request")
        try:
            jpeg = fit_jpeg(data)
        except InspectionError as e:
            raise CustomerError(e.code, str(e)) from e
        photo_id = secrets.token_hex(6)
        self.repo.save_photo(org_id, request_photo_key(wo.id, photo_id), jpeg)
        extras.photo_ids.append(photo_id)
        self.repo.save_extras(org_id, extras)
        return self._view(org_id, wo, extras)

    def rate(self, principal: Principal, wo_id: str, stars: int, comment: str | None) -> CustomerRequest:
        org_id = self._customer(principal)
        wo, extras = self._own(org_id, principal, wo_id)
        if wo.status != S.COMPLETED:
            raise CustomerError("conflict", "Only completed requests can be rated")
        if extras.rating is not None:
            raise CustomerError("conflict", "This request is already rated")
        if not 1 <= stars <= 5:
            raise CustomerError("invalid", "Rating must be 1–5")
        extras.rating, extras.comment, extras.rated_at = (
            stars,
            (comment or "").strip()[:1000] or None,
            self.now(),
        )
        self.repo.save_extras(org_id, extras)
        return self._view(org_id, wo, extras)

    # ---- company side -------------------------------------------------------------------------

    def extras_for(self, principal: Principal, wo_id: str) -> RequestExtras | None:
        """Urgency, photos and rating of a customer request, for whoever may see the work order."""
        try:
            wo = self.work_orders.get(principal, wo_id)
        except WorkOrderError as e:
            raise CustomerError(e.code, str(e)) from e
        return self.repo.extras(wo.organization_id, wo.id) if wo.source == SOURCE else None

    def photo(self, principal: Principal, wo_id: str, photo_id: str) -> bytes:
        org_id = principal.require_organization()
        if principal.app == CUSTOMER_APP:
            _, extras = self._own(org_id, principal, wo_id)
        else:
            extras = self.extras_for(principal, wo_id)
        data = (
            self.repo.photo(org_id, request_photo_key(wo_id, photo_id))
            if extras and photo_id in extras.photo_ids
            else None
        )
        if data is None:
            raise CustomerError("not_found", "Photo not found")
        return data

    # ---- helpers ------------------------------------------------------------------------------

    @staticmethod
    def _customer(principal: Principal) -> str:
        org_id = principal.require_organization()
        if principal.app != CUSTOMER_APP:
            raise CustomerError("forbidden", "Only customers use the customer portal")
        return org_id

    def _own(self, org_id: str, principal: Principal, wo_id: str) -> tuple[WorkOrder, RequestExtras]:
        wo = self.work_orders.repo.get(org_id, wo_id)
        extras = self.repo.extras(org_id, wo_id) if wo else None
        # Someone else's request looks the same as a missing one.
        if wo is None or wo.source != SOURCE or wo.created_by != principal.uid or extras is None:
            raise CustomerError("not_found", "Request not found")
        return wo, extras

    def _view(
        self, org_id: str, wo: WorkOrder, extras: RequestExtras, with_steps: bool = True
    ) -> CustomerRequest:
        step = _STEP_OF.get(wo.status, "received")
        steps: list[tuple[str, datetime | None]] = []
        if with_steps:
            steps = self._steps(wo, self.work_orders.repo.events(org_id, wo.id))
        note = self.completion_note(org_id, wo.id) if wo.status == S.COMPLETED else None
        team = self.team_names(org_id).get(wo.team_id or "") if wo.team_id else None
        return CustomerRequest(wo, extras, step, steps, team, note)

    @staticmethod
    def _steps(wo: WorkOrder, events: list[WorkOrderEvent]) -> list[tuple[str, datetime | None]]:
        """First time each customer-facing step was reached; cancelled requests end there."""
        reached: dict[str, datetime] = {"received": wo.created_at}
        for e in sorted(events, key=lambda e: e.at):
            if e.to_status is None:
                continue
            s = _STEP_OF.get(e.to_status)
            if s and s not in reached:
                reached[s] = e.at
        if wo.status == S.CANCELLED:
            return [(s, reached[s]) for s in (*STEPS, "cancelled") if s in reached]
        current = STEPS.index(_STEP_OF.get(wo.status, "received"))
        return [(s, reached.get(s)) for s in STEPS[: current + 1]]
