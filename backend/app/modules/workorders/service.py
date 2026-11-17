from __future__ import annotations

import uuid
from collections.abc import Callable
from datetime import UTC, datetime, timedelta

from app.core.geocoding import Geocoder, NoGeocoder
from app.core.permissions import ALL, CUSTOMER_APP, OWN, TEAM
from app.core.security import Principal
from app.modules.notifications.events import WorkOrderChange
from app.modules.workorders.domain import (
    DEFAULT_SLA,
    REASON_REQUIRED,
    TECHNICIAN_TARGETS,
    InvalidTransitionError,
    Location,
    Priority,
    WorkOrder,
    WorkOrderEvent,
    WorkOrderStatus,
    ensure_transition,
)
from app.modules.workorders.repository import (
    ConcurrentModificationError,
    WorkOrderQuery,
    WorkOrderRepository,
)

S = WorkOrderStatus
OPEN_STATUSES = frozenset(set(S) - {S.COMPLETED, S.CANCELLED})
SLA_RISK_WINDOW = timedelta(hours=2)


class WorkOrderError(Exception):
    """Business rule violation; `code` maps to an HTTP status in the API layer."""

    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code


class WorkOrderService:
    def __init__(
        self,
        repo: WorkOrderRepository,
        now: Callable[[], datetime] = lambda: datetime.now(UTC),
        geocoder: Geocoder | None = None,
        listeners: list[Callable[[WorkOrderChange], None]] | None = None,
    ) -> None:
        self.repo = repo
        self.geocoder = geocoder or NoGeocoder()
        # Organization's default SLA hours per priority (Settings); built-in defaults when unset.
        self.sla_hours: Callable[[str], dict[str, int]] | None = None
        # Notified after every successful change (notifications, real-time updates).
        self.listeners = listeners or []
        self.now = now
        # (org_id, uid) -> ids of the teams the person leads or belongs to. Team leaders only see
        # their own teams' work and work without a team; None = no restriction (tests, scripts).
        self.team_scope: Callable[[str, str], set[str]] | None = None

    def led_teams(self, principal: Principal) -> set[str] | None:
        """Teams a team-scoped viewer (workorders.view = team) is limited to; None otherwise."""
        if principal.scope("workorders.view") != TEAM or self.team_scope is None:
            return None
        return self.team_scope(principal.require_organization(), principal.uid)

    def visible_to(self, principal: Principal, wo: WorkOrder) -> bool:
        """Read access; the other modules filter work orders with this too."""
        scope = principal.scope("workorders.view")
        if scope == ALL:
            return True
        if scope == TEAM:
            teams = self.led_teams(principal)
            return (
                teams is None or wo.team_id is None or wo.team_id in teams or principal.uid in wo.assignee_ids
            )
        return scope == OWN and principal.uid in wo.assignee_ids

    def _manageable(self, principal: Principal, wo: WorkOrder) -> None:
        """Team leaders change only their own teams' work (assigning unassigned work is checked in assign)."""
        teams = self.led_teams(principal)
        if teams is not None and wo.team_id not in teams:
            raise WorkOrderError("forbidden", "Only your team's work orders can be changed")

    def _emit(self, change: WorkOrderChange) -> None:
        for listener in self.listeners:
            listener(change)

    # ---- queries

    def get(self, principal: Principal, wo_id: str) -> WorkOrder:
        org_id = principal.require_organization()
        wo = self.repo.get(org_id, wo_id)
        if wo is None or not self.visible_to(principal, wo):
            raise WorkOrderError("not_found", "Work order not found")
        return wo

    def list(self, principal: Principal, query: WorkOrderQuery) -> tuple[list[WorkOrder], str | None]:
        org_id = principal.require_organization()
        scope = principal.scope("workorders.view")
        if scope == OWN:
            # Own scope (field staff): only ever the work assigned to them.
            query.assignee_id = principal.uid
        elif scope is None:
            raise WorkOrderError("forbidden", "Role cannot list work orders")
        items, cursor = self.repo.list(org_id, query)
        if self.led_teams(principal) is not None:
            items = [w for w in items if self.visible_to(principal, w)]
        return items, cursor

    def summary(self, principal: Principal) -> dict[str, int]:
        """Counts for the list tabs. SLA risk = open work due within the next 2 hours (or overdue)."""
        org_id = principal.require_organization()
        scope = principal.scope("workorders.view")
        mine = principal.uid if scope == OWN else None
        if scope is None:
            raise WorkOrderError("forbidden", "Role cannot list work orders")
        if self.led_teams(principal) is not None:
            open_work, _ = self.repo.list(org_id, WorkOrderQuery(statuses=sorted(OPEN_STATUSES), limit=1000))
            open_work = [w for w in open_work if self.visible_to(principal, w)]
            due = self.now() + SLA_RISK_WINDOW
            return {
                "open": len(open_work),
                "sla_risk": sum(1 for w in open_work if w.sla_due_at <= due),
                "unassigned": sum(1 for w in open_work if w.status == S.CREATED),
                "pending_review": sum(1 for w in open_work if w.status == S.PENDING_REVIEW),
            }
        return {
            "open": self.repo.count(org_id, list(OPEN_STATUSES), assignee_id=mine),
            "sla_risk": self.repo.count(
                org_id, list(OPEN_STATUSES), due_before=self.now() + SLA_RISK_WINDOW, assignee_id=mine
            ),
            "unassigned": self.repo.count(org_id, [S.CREATED], assignee_id=mine),
            "pending_review": self.repo.count(org_id, [S.PENDING_REVIEW], assignee_id=mine),
        }

    def history(self, principal: Principal, wo_id: str) -> list[WorkOrderEvent]:
        wo = self.get(principal, wo_id)
        return self.repo.events(wo.organization_id, wo.id)

    # ---- commands

    def create(
        self,
        principal: Principal,
        *,
        title: str,
        description: str,
        category: str,
        priority: Priority,
        location: Location,
        sla_due_at: datetime | None = None,
        asset_id: str | None = None,
        team_id: str | None = None,
        assignee_ids: list[str] | None = None,
        reported: bool = False,
        source: str = "operations",
    ) -> WorkOrder:
        """`reported`: a fault reported from the field against an asset (Figma: Arıza bildir) —
        any field role may create it, unassigned, so supervisors pick it up in Approvals."""
        org_id = principal.require_organization()
        field_report = (
            reported and asset_id and not team_id and not assignee_ids and principal.can("workorders.report")
        )
        # Customer requests (Figma: Müşteri portalı) arrive unassigned, like field reports.
        customer_request = (
            source == "customer" and principal.app == CUSTOMER_APP and not team_id and not assignee_ids
        )
        if not principal.can("workorders.create") and not field_report and not customer_request:
            raise WorkOrderError("forbidden", "Role cannot create work orders")
        teams = self.led_teams(principal)
        if teams is not None and team_id and team_id not in teams:
            raise WorkOrderError("forbidden", "Team leaders create work for their own team")
        assignees = self._validated_assignees(org_id, assignee_ids or [])
        if location.lat is None or location.lng is None:
            # Best effort: without coordinates the work order is simply not on the map.
            point = self.geocoder.geocode(location.address, location.region)
            if point:
                location = Location(location.address, location.region, point[0], point[1])
        now = self.now()
        status = S.ASSIGNED if (team_id or assignees) else S.CREATED
        wo = WorkOrder(
            id=uuid.uuid4().hex,
            organization_id=org_id,
            number=self.repo.next_number(org_id),
            title=title,
            description=description,
            category=category,
            priority=priority,
            status=status,
            location=location,
            sla_due_at=sla_due_at or now + self._default_sla(org_id, priority),
            created_at=now,
            created_by=principal.uid,
            updated_at=now,
            asset_id=asset_id,
            team_id=team_id,
            assignee_ids=assignees,
            # A field fault report says so on the work order ("Kaynak: Saha").
            source="field" if field_report and source == "operations" else source,
        )
        self.repo.create(
            wo,
            WorkOrderEvent(
                wo.id, org_id, "created", principal.uid, now, None, status, data={"number": wo.number}
            ),
        )
        self._emit(WorkOrderChange("created", wo, principal.uid))
        return wo

    def assign(
        self,
        principal: Principal,
        wo_id: str,
        *,
        team_id: str | None,
        assignee_ids: list[str],
        expected_version: int,
    ) -> WorkOrder:
        if not principal.can("workorders.assign"):
            raise WorkOrderError("forbidden", "Role cannot assign work orders")
        wo = self.get(principal, wo_id)
        if not team_id and not assignee_ids:
            raise WorkOrderError("invalid", "Assign a team or at least one person")
        teams = self.led_teams(principal)
        if teams is not None and (team_id not in teams or (wo.team_id and wo.team_id not in teams)):
            # A leader takes unassigned work into their own team, never into or out of another one.
            raise WorkOrderError("forbidden", "Team leaders assign work to their own team only")
        self._check_transition(wo.status, S.ASSIGNED)
        before = wo.status
        previous = list(wo.assignee_ids)
        wo.team_id = team_id
        wo.assignee_ids = self._validated_assignees(wo.organization_id, assignee_ids)
        saved = self._save(
            principal, wo, S.ASSIGNED, expected_version, "assigned", before, None, {"teamId": team_id}
        )
        self._emit(WorkOrderChange("assigned", saved, principal.uid, before, previous_assignees=previous))
        return saved

    def transition(
        self,
        principal: Principal,
        wo_id: str,
        *,
        to: WorkOrderStatus,
        expected_status: WorkOrderStatus | None,
        reason: str | None,
    ) -> WorkOrder:
        wo = self.get(principal, wo_id)
        if expected_status is not None and wo.status != expected_status:
            # Offline client acted on stale state: the server is authoritative.
            raise WorkOrderError("conflict", f"Work order is {wo.status}, expected {expected_status}")
        if to == S.ASSIGNED:
            raise WorkOrderError("invalid", "Use the assign endpoint")
        assignee = principal.uid in wo.assignee_ids
        field_step = assignee and to in TECHNICIAN_TARGETS and principal.can("workorders.work")
        if not field_step:
            # Everything else is a supervisor decision: cancelling, or approving / sending back /
            # unblocking. Assignees without that permission only make field steps.
            needed = "workorders.cancel" if to == S.CANCELLED else "workorders.approve"
            if not principal.can(needed):
                raise WorkOrderError("forbidden", "Not allowed to make this change")
            if not assignee:
                self._manageable(principal, wo)
        # Sent back from review: the team needs to know why.
        returning = wo.status == S.PENDING_REVIEW and to == S.IN_PROGRESS
        if (to in REASON_REQUIRED or returning) and not (reason and reason.strip()):
            raise WorkOrderError("invalid", "A reason is required")
        self._check_transition(wo.status, to)
        before = wo.status
        saved = self._save(principal, wo, to, wo.version, "status_changed", before, reason)
        self._emit(WorkOrderChange("status", saved, principal.uid, before, reason, list(saved.assignee_ids)))
        return saved

    # ---- helpers

    def _default_sla(self, org_id: str, priority: Priority) -> timedelta:
        try:
            hours = self.sla_hours(org_id).get(priority.value) if self.sla_hours else None
        except Exception:  # noqa: BLE001 - settings unreadable: fall back to the built-in default
            hours = None
        return timedelta(hours=hours) if hours else DEFAULT_SLA[priority]

    def _save(self, principal, wo, to, expected_version, event_type, before, reason, data=None) -> WorkOrder:
        now = self.now()
        wo.status = to
        wo.updated_at = now
        if to == S.ACCEPTED and wo.accepted_at is None:
            wo.accepted_at = now
        if to == S.COMPLETED:
            wo.completed_at = now
        wo.version = expected_version + 1
        try:
            self.repo.update(
                wo,
                expected_version,
                WorkOrderEvent(
                    wo.id, wo.organization_id, event_type, principal.uid, now, before, to, reason, data or {}
                ),
            )
        except ConcurrentModificationError as e:
            raise WorkOrderError("conflict", "Work order was changed by someone else") from e
        return wo

    @staticmethod
    def _check_transition(current: WorkOrderStatus, to: WorkOrderStatus) -> None:
        try:
            ensure_transition(current, to)
        except InvalidTransitionError as e:
            raise WorkOrderError("invalid_transition", str(e)) from e

    def _validated_assignees(self, org_id: str, uids: list[str]) -> list[str]:
        unique = list(dict.fromkeys(uids))
        if unique and self.repo.member_ids(org_id, unique) != set(unique):
            raise WorkOrderError("invalid", "Assignees must be members of the organization")
        return unique
