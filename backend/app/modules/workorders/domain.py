"""Work order lifecycle. Server-side source of truth; mirrors client `WorkOrderStatus`."""

from dataclasses import dataclass, field
from datetime import datetime, timedelta
from enum import StrEnum

from app.core.security import Role


class WorkOrderStatus(StrEnum):
    CREATED = "CREATED"
    ASSIGNED = "ASSIGNED"
    ACCEPTED = "ACCEPTED"
    ON_THE_WAY = "ON_THE_WAY"
    IN_PROGRESS = "IN_PROGRESS"
    PENDING_REVIEW = "PENDING_REVIEW"
    COMPLETED = "COMPLETED"
    CANCELLED = "CANCELLED"
    REJECTED = "REJECTED"
    BLOCKED = "BLOCKED"


class Priority(StrEnum):
    CRITICAL = "CRITICAL"
    HIGH = "HIGH"
    MEDIUM = "MEDIUM"
    LOW = "LOW"


S = WorkOrderStatus

ALLOWED_TRANSITIONS: dict[WorkOrderStatus, frozenset[WorkOrderStatus]] = {
    S.CREATED: frozenset({S.ASSIGNED, S.CANCELLED}),
    S.ASSIGNED: frozenset({S.ACCEPTED, S.REJECTED, S.ASSIGNED, S.CANCELLED}),
    S.ACCEPTED: frozenset({S.ON_THE_WAY, S.BLOCKED, S.CANCELLED}),
    S.ON_THE_WAY: frozenset({S.IN_PROGRESS, S.BLOCKED, S.CANCELLED}),
    S.IN_PROGRESS: frozenset({S.PENDING_REVIEW, S.BLOCKED, S.CANCELLED}),
    S.PENDING_REVIEW: frozenset({S.COMPLETED, S.IN_PROGRESS}),
    # Resuming returns to the step the work was blocked at (ACCEPTED, ON_THE_WAY or IN_PROGRESS).
    S.BLOCKED: frozenset({S.ACCEPTED, S.ON_THE_WAY, S.IN_PROGRESS, S.ASSIGNED, S.CANCELLED}),
    S.REJECTED: frozenset({S.ASSIGNED, S.CANCELLED}),
    S.COMPLETED: frozenset(),
    S.CANCELLED: frozenset(),
}

# Transitions a field technician may perform on a work order assigned to them.
TECHNICIAN_TARGETS = frozenset(
    {S.ACCEPTED, S.REJECTED, S.ON_THE_WAY, S.IN_PROGRESS, S.PENDING_REVIEW, S.BLOCKED}
)
# Transitions reserved for supervisors (review, cancellation). Assignment goes through `assign`.
SUPERVISOR_ROLES = frozenset({Role.COMPANY_ADMIN, Role.OPERATIONS_MANAGER, Role.TEAM_LEADER})
REASON_REQUIRED = frozenset({S.REJECTED, S.BLOCKED, S.CANCELLED})

# Default SLA when none is given, by priority.
DEFAULT_SLA: dict[Priority, timedelta] = {
    Priority.CRITICAL: timedelta(hours=4),
    Priority.HIGH: timedelta(hours=8),
    Priority.MEDIUM: timedelta(hours=24),
    Priority.LOW: timedelta(hours=72),
}


class InvalidTransitionError(ValueError):
    def __init__(self, current: WorkOrderStatus, target: WorkOrderStatus) -> None:
        super().__init__(f"Invalid work order transition {current} -> {target}")
        self.current = current
        self.target = target


def ensure_transition(current: WorkOrderStatus, target: WorkOrderStatus) -> None:
    if target not in ALLOWED_TRANSITIONS[current]:
        raise InvalidTransitionError(current, target)


@dataclass
class Location:
    address: str
    region: str | None = None
    lat: float | None = None
    lng: float | None = None


@dataclass
class WorkOrder:
    id: str
    organization_id: str
    number: str
    title: str
    description: str
    category: str
    priority: Priority
    status: WorkOrderStatus
    location: Location
    sla_due_at: datetime
    created_at: datetime
    created_by: str
    updated_at: datetime
    source: str = "operations"
    asset_id: str | None = None
    team_id: str | None = None
    assignee_ids: list[str] = field(default_factory=list)
    version: int = 1
    # First acceptance and completion times, for response-time and throughput metrics.
    accepted_at: datetime | None = None
    completed_at: datetime | None = None


@dataclass
class WorkOrderEvent:
    """Immutable history entry (audit log) for one work order."""

    work_order_id: str
    organization_id: str
    type: str  # created | status_changed | assigned
    actor_uid: str
    at: datetime
    from_status: WorkOrderStatus | None = None
    to_status: WorkOrderStatus | None = None
    reason: str | None = None
    data: dict = field(default_factory=dict)
