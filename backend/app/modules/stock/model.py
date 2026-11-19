"""Warehouse data (Figma: Depo ve stok)."""

from __future__ import annotations

from dataclasses import dataclass, field
from datetime import datetime

UNITS = ("adet", "m", "kg", "lt", "rulo", "paket", "kutu", "set")
WAREHOUSE_KINDS = ("main", "site", "vehicle")
# receipt: into a warehouse · issue: out without a job (scrap, loss) · transfer: between warehouses
# count: stock-take correction (+/-) · use: used on a work order · return: correction of a use
MOVE_KINDS = ("receipt", "issue", "transfer", "count", "use", "return")
REQUEST_STATUSES = ("pending", "approved", "delivered", "rejected", "cancelled")


@dataclass
class Item:
    id: str
    organization_id: str
    code: str
    name: str
    category: str
    unit: str
    unit_price: float | None = None
    # warehouse id -> critical level; below it the warehouse's manager is notified
    min_levels: dict[str, float] = field(default_factory=dict)
    active: bool = True
    created_at: datetime | None = None


@dataclass
class Warehouse:
    id: str
    organization_id: str
    name: str
    kind: str  # main | site | vehicle
    vehicle_id: str | None = None
    team_id: str | None = None
    manager_uid: str | None = None
    location: str = ""
    active: bool = True


@dataclass
class Level:
    warehouse_id: str
    item_id: str
    qty: float = 0
    alerted: bool = False  # a low-stock notice was sent and the level has not recovered since


@dataclass
class Move:
    id: str
    organization_id: str
    at: datetime
    kind: str
    item_id: str
    qty: float  # always positive; from_wh loses it, to_wh gains it
    by_uid: str
    from_wh: str | None = None
    to_wh: str | None = None
    work_order_id: str | None = None
    team_id: str | None = None  # team of the work order (consumption by team)
    request_id: str | None = None
    doc_no: str | None = None
    unit_price: float | None = None
    note: str = ""


@dataclass
class RequestLine:
    item_id: str
    qty: float
    approved: float | None = None


@dataclass
class StockRequest:
    id: str
    organization_id: str
    number: str
    requester_uid: str
    source_wh: str
    target_wh: str
    lines: list[RequestLine]
    created_at: datetime
    status: str = "pending"
    work_order_id: str | None = None
    note: str = ""
    decided_by: str | None = None
    decided_at: datetime | None = None
    decision_note: str = ""
    delivered_at: datetime | None = None


class InsufficientStock(Exception):
    def __init__(self, item_id: str, warehouse_id: str, available: float) -> None:
        super().__init__(f"Not enough {item_id} in {warehouse_id}")
        self.item_id, self.warehouse_id, self.available = item_id, warehouse_id, available
