"""Work order lifecycle. Server-side source of truth; mirrors client `WorkOrderStatus`."""

from enum import StrEnum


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


S = WorkOrderStatus

ALLOWED_TRANSITIONS: dict[WorkOrderStatus, frozenset[WorkOrderStatus]] = {
    S.CREATED: frozenset({S.ASSIGNED, S.CANCELLED}),
    S.ASSIGNED: frozenset({S.ACCEPTED, S.REJECTED, S.ASSIGNED, S.CANCELLED}),
    S.ACCEPTED: frozenset({S.ON_THE_WAY, S.BLOCKED, S.CANCELLED}),
    S.ON_THE_WAY: frozenset({S.IN_PROGRESS, S.BLOCKED, S.CANCELLED}),
    S.IN_PROGRESS: frozenset({S.PENDING_REVIEW, S.BLOCKED, S.CANCELLED}),
    S.PENDING_REVIEW: frozenset({S.COMPLETED, S.IN_PROGRESS}),
    S.BLOCKED: frozenset({S.ON_THE_WAY, S.IN_PROGRESS, S.ASSIGNED, S.CANCELLED}),
    S.REJECTED: frozenset({S.ASSIGNED, S.CANCELLED}),
    S.COMPLETED: frozenset(),
    S.CANCELLED: frozenset(),
}


class InvalidTransitionError(ValueError):
    def __init__(self, current: WorkOrderStatus, target: WorkOrderStatus) -> None:
        super().__init__(f"Invalid work order transition {current} -> {target}")
        self.current = current
        self.target = target


def ensure_transition(current: WorkOrderStatus, target: WorkOrderStatus) -> None:
    if target not in ALLOWED_TRANSITIONS[current]:
        raise InvalidTransitionError(current, target)
