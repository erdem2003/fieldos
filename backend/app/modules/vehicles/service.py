"""Vehicles (Figma: Araçlar): fleet register with team assignment and document / service dates.

No live vehicle tracking (MVP decision): a vehicle is assigned to one team, and its inspection,
insurance and service dates are watched. The nearest date decides the list warning — due within
30 days or overdue.

Firestore layout:
    organizations/{orgId}/vehicles/{vehicleId}   plate, type, status, makeModel, year, teamId,
                                                 inspectionUntil, insuranceUntil, lastServiceAt,
                                                 nextServiceAt, createdAt, updatedAt
"""

from __future__ import annotations

import re
import uuid
from collections.abc import Callable
from dataclasses import dataclass, replace
from datetime import UTC, date, datetime, timedelta
from typing import Protocol

from app.core.security import Principal, Role

MANAGERS = frozenset({Role.COMPANY_ADMIN, Role.OPERATIONS_MANAGER})
VIEWERS = MANAGERS | {Role.TEAM_LEADER, Role.FIELD_TECHNICIAN}
TYPES = ("van", "light_commercial", "pickup", "crane_truck", "car", "other")
STATUSES = ("active", "in_service", "faulty", "inactive")
DUE_SOON = timedelta(days=30)
# Dates that need attention, in the order shown when two fall on the same day.
WATCHED = (
    ("inspection", "inspection_until"),
    ("insurance", "insurance_until"),
    ("service", "next_service_at"),
)


class VehicleError(Exception):
    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code


@dataclass
class Vehicle:
    id: str
    organization_id: str
    plate: str
    type: str = "van"
    status: str = "active"
    make_model: str | None = None
    year: int | None = None
    team_id: str | None = None
    inspection_until: date | None = None
    insurance_until: date | None = None
    last_service_at: date | None = None
    next_service_at: date | None = None
    created_at: datetime | None = None
    updated_at: datetime | None = None


@dataclass
class VehicleView:
    vehicle: Vehicle
    team_name: str | None
    next_due_kind: str | None  # inspection | insurance | service
    next_due_at: date | None
    due: str  # ok | due (within 30 days) | overdue | none


class VehicleRepository(Protocol):
    def list(self, org_id: str) -> list[Vehicle]: ...
    def get(self, org_id: str, vehicle_id: str) -> Vehicle | None: ...
    def save(self, vehicle: Vehicle) -> None: ...
    # Every organization's vehicles with the alerts already sent ({kind: "yyyy-mm-dd:stage"}).
    def all_with_alerts(self) -> list[tuple[Vehicle, dict[str, str]]]: ...
    def mark_alert(self, org_id: str, vehicle_id: str, kind: str, marker: str) -> None: ...


# Alerted dates: inspection, insurance and the next service. Stages: 30 days, 7 days, overdue.
ALERT_DATES = {"inspection": "inspection_until", "insurance": "insurance_until", "service": "next_service_at"}


@dataclass
class DateAlert:
    vehicle: Vehicle
    kind: str  # inspection | insurance | service
    stage: str  # 30 | 7 | overdue
    due: date


def alert_stage(due: date, today: date) -> str | None:
    days = (due - today).days
    if days < 0:
        return "overdue"
    if days <= 7:
        return "7"
    if days <= 30:
        return "30"
    return None


def normalize_plate(plate: str) -> str:
    """`34fos101`, `34 FOS 101` and `34-fos-101` are the same plate."""
    compact = re.sub(r"[\s\-]+", "", plate or "").upper()
    m = re.fullmatch(r"(\d{2})([A-ZÇĞİÖŞÜ]{1,3})(\d{2,4})", compact)
    return " ".join(m.groups()) if m else re.sub(r"\s+", " ", (plate or "").strip().upper())


class VehicleService:
    def __init__(
        self,
        repo: VehicleRepository,
        team_names: Callable[[str], dict[str, str]],
        now: Callable[[], datetime] = lambda: datetime.now(UTC),
    ) -> None:
        self.repo = repo
        self.team_names = team_names
        self.now = now

    def on_team_deleted(self, org_id: str, team_id: str) -> None:
        for v in self.repo.list(org_id):
            if v.team_id == team_id:
                v.team_id = None
                v.updated_at = self.now()
                self.repo.save(v)

    def check_dates(self, notify: Callable[[DateAlert], None], today: date | None = None) -> int:
        """Periodic: one notification per date and stage (30 days, 7 days, overdue). Returns alerts sent."""
        today = today or self.now().date()
        sent = 0
        for v, done in self.repo.all_with_alerts():
            if v.status == "inactive":
                continue
            for kind, attr in ALERT_DATES.items():
                due = getattr(v, attr)
                stage = alert_stage(due, today) if due else None
                marker = f"{due}:{stage}"
                if stage is None or done.get(kind) == marker:
                    continue
                notify(DateAlert(v, kind, stage, due))
                self.repo.mark_alert(v.organization_id, v.id, kind, marker)
                sent += 1
        return sent

    def list(self, principal: Principal) -> list[VehicleView]:
        org_id = self._viewer(principal)
        teams = self.team_names(org_id)
        return sorted((self._view(v, teams) for v in self.repo.list(org_id)), key=lambda v: v.vehicle.plate)

    def create(self, principal: Principal, data: dict) -> VehicleView:
        org_id = self._manager(principal)
        teams = self.team_names(org_id)
        vehicle = self._apply(Vehicle(id=uuid.uuid4().hex, organization_id=org_id, plate=""), data, teams)
        vehicle.created_at = vehicle.updated_at = self.now()
        self.repo.save(vehicle)
        return self._view(vehicle, teams)

    def update(self, principal: Principal, vehicle_id: str, data: dict) -> VehicleView:
        org_id = self._manager(principal)
        current = self.repo.get(org_id, vehicle_id)
        if current is None:
            raise VehicleError("not_found", "Vehicle not found")
        teams = self.team_names(org_id)
        vehicle = self._apply(current, data, teams)
        vehicle.updated_at = self.now()
        self.repo.save(vehicle)
        return self._view(vehicle, teams)

    # ---- helpers ------------------------------------------------------------------------------

    @staticmethod
    def _viewer(principal: Principal) -> str:
        org_id = principal.require_organization()
        if principal.role not in VIEWERS:
            raise VehicleError("forbidden", "Role cannot view vehicles")
        return org_id

    @staticmethod
    def _manager(principal: Principal) -> str:
        org_id = principal.require_organization()
        if principal.role not in MANAGERS:
            raise VehicleError("forbidden", "Role cannot manage vehicles")
        return org_id

    def _view(self, v: Vehicle, teams: dict[str, str]) -> VehicleView:
        dated = [(d, kind) for kind, attr in WATCHED if (d := getattr(v, attr)) is not None]
        if not dated or v.status == "inactive":
            return VehicleView(v, teams.get(v.team_id or ""), None, None, "none")
        at, kind = min(dated, key=lambda x: (x[0], [k for k, _ in WATCHED].index(x[1])))
        today = self.now().date()
        due = "overdue" if at < today else "due" if at <= today + DUE_SOON else "ok"
        return VehicleView(v, teams.get(v.team_id or ""), kind, at, due)

    def _apply(self, vehicle: Vehicle, data: dict, teams: dict[str, str]) -> Vehicle:
        updated = replace(
            vehicle,
            **{k: v for k, v in data.items() if hasattr(vehicle, k) and k not in ("id", "organization_id")},
        )
        updated.plate = normalize_plate(updated.plate)
        updated.make_model = (updated.make_model or "").strip() or None
        if len(updated.plate) < 4:
            raise VehicleError("invalid", "Plate is required")
        if updated.type not in TYPES:
            raise VehicleError("invalid", "Unknown vehicle type")
        if updated.status not in STATUSES:
            raise VehicleError("invalid", "Unknown status")
        if updated.year is not None and not 1950 <= updated.year <= self.now().year + 1:
            raise VehicleError("invalid", "Model year is out of range")
        if updated.team_id and updated.team_id not in teams:
            raise VehicleError("invalid", "Unknown team")
        if any(
            o.plate == updated.plate and o.id != updated.id for o in self.repo.list(updated.organization_id)
        ):
            raise VehicleError("conflict", "A vehicle with this plate already exists")
        return updated
