"""Events other modules emit; kept free of service imports to avoid cycles."""

from __future__ import annotations

from dataclasses import dataclass, field

from app.modules.workorders.domain import WorkOrder, WorkOrderStatus


@dataclass
class WorkOrderChange:
    """What happened to a work order, as seen by listeners."""

    kind: str  # created | assigned | status
    work_order: WorkOrder
    actor_uid: str
    before: WorkOrderStatus | None = None
    reason: str | None = None
    previous_assignees: list[str] = field(default_factory=list)
