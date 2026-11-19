"""Warehouses and stock (Figma: Depo ve stok).

Warehouses are the main depot, site depots and one per vehicle (created automatically for every
vehicle; its team works from it). People request material for their vehicle, a manager approves
and delivers it (a transfer), and technicians record what they used on a work order (a `use`
move out of the vehicle). A level below an item's critical level notifies the warehouse manager
and everyone who manages stock, once until it recovers.

Who sees what (permission stock.view): `all` every warehouse; `team` / `own` the fixed warehouses
plus the vehicles of the person's teams.

Firestore layout (organizations/{orgId}/...):
    stockItems/{id}        code, name, category, unit, unitPrice, minLevels {warehouseId: n}, active
    warehouses/{id}        name, kind (main|site|vehicle), vehicleId, teamId, managerUid, location
    stockLevels/{wh}__{it} warehouseId, itemId, qty, alerted
    stockMoves/{id}        at, kind, itemId, qty, fromWh, toWh, workOrderId, teamId, requestId, ...
    stockRequests/{id}     number, requester_uid, source_wh, target_wh, lines, status, ...
    counters/stockRequests next
"""

from __future__ import annotations

import csv
import io
import re
import uuid
from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import UTC, datetime
from typing import Protocol

from app.core.permissions import ALL
from app.core.security import Principal
from app.modules.stock.model import (
    UNITS,
    InsufficientStock,
    Item,
    Level,
    Move,
    RequestLine,
    StockRequest,
    Warehouse,
)
from app.modules.stock.repository import StockRepository

MAX_LINES = 50
MAX_QTY = 1_000_000


class StockError(Exception):
    def __init__(self, code: str, message: str, **extra) -> None:
        super().__init__(message)
        self.code = code
        self.extra = extra


class VehicleInfo(Protocol):
    id: str
    plate: str
    team_id: str | None
    status: str


def level_status(qty: float, minimum: float | None) -> str:
    """ok | low (within 25% above the critical level) | critical | empty; `none` without a level."""
    if not minimum:
        return "none" if qty > 0 else "empty"
    if qty <= 0:
        return "empty"
    if qty < minimum:
        return "critical"
    return "low" if qty < minimum * 1.25 else "ok"


_RANK = {"empty": 4, "critical": 3, "low": 2, "ok": 1, "none": 0}


@dataclass
class ItemView:
    item: Item
    levels: dict[str, float]  # visible warehouse id -> qty
    total: float
    min_total: float
    status: str


@dataclass
class WarehouseView:
    warehouse: Warehouse
    items: int  # item kinds in stock
    value: float
    critical: int


@dataclass
class Summary:
    critical: int
    empty: int
    pending_requests: int
    month_consumption: float
    stock_value: float


@dataclass
class MaterialLine:
    item_id: str
    name: str
    unit: str
    qty: float
    unit_price: float | None
    warehouse_id: str | None


@dataclass
class ConsumptionRow:
    key: str
    label: str
    qty: float
    unit: str
    work_orders: int
    value: float
    previous_value: float
    top_team: str | None = None
    extra: dict = field(default_factory=dict)


class StockService:
    def __init__(
        self,
        repo: StockRepository,
        vehicles: Callable[[str], list],
        teams: Callable[[str], list],
        members: Callable[[str], list],
        now: Callable[[], datetime] = lambda: datetime.now(UTC),
    ) -> None:
        self.repo = repo
        self.vehicles = vehicles  # org -> [Vehicle]
        self.teams = teams  # org -> [Team]
        self.members = members  # org -> [MemberView]
        self.now = now
        self.work_orders = None  # WorkOrderService: visibility of work orders
        # (org, uids, item name, warehouse name, qty, minimum) -> notify; set by the app
        self.notify_low: Callable[..., None] | None = None
        # (org, role id) -> grants; who manages stock (notified about low levels)
        self.grants_of: Callable[[str, str], dict] = lambda org, rid: {}

    # ---- access ---------------------------------------------------------------------------------

    def _org(self, principal: Principal, permission: str = "stock.view") -> str:
        org = principal.require_organization()
        if not principal.can(permission):
            raise StockError("forbidden", f"Missing permission {permission}")
        return org

    def _my_teams(self, org: str, uid: str) -> set[str]:
        return {t.id for t in self.teams(org) if t.leader_uid == uid or uid in t.member_uids}

    def warehouses_all(self, org: str) -> list[Warehouse]:
        """Every warehouse; a vehicle without a warehouse gets one, a renamed / moved one is updated."""
        whs = self.repo.warehouses(org)
        by_vehicle = {w.vehicle_id: w for w in whs if w.vehicle_id}
        for v in self.vehicles(org):
            w = by_vehicle.get(v.id)
            active = getattr(v, "status", "active") != "inactive"
            if w is None:
                w = Warehouse(
                    f"veh-{v.id}", org, v.plate, "vehicle", vehicle_id=v.id, team_id=v.team_id, active=active
                )
                self.repo.save_warehouse(w)
                whs.append(w)
            elif (w.name, w.team_id, w.active) != (v.plate, v.team_id, active):
                w.name, w.team_id, w.active = v.plate, v.team_id, active
                self.repo.save_warehouse(w)
        return whs

    def _visible(self, principal: Principal, org: str) -> list[Warehouse]:
        whs = [w for w in self.warehouses_all(org) if w.active]
        if principal.scope("stock.view") == ALL:
            return whs
        mine = self._my_teams(org, principal.uid)
        return [w for w in whs if w.kind != "vehicle" or w.team_id in mine]

    def _wh(self, principal: Principal, org: str, wh_id: str | None) -> Warehouse:
        w = next((w for w in self._visible(principal, org) if w.id == wh_id), None)
        if w is None:
            raise StockError("not_found", "Warehouse not found")
        return w

    def _items(self, org: str) -> dict[str, Item]:
        return {i.id: i for i in self.repo.items(org)}

    # ---- items ----------------------------------------------------------------------------------

    def items(self, principal: Principal, include_inactive: bool = False) -> list[ItemView]:
        org = self._org(principal)
        visible = {w.id for w in self._visible(principal, org)}
        levels: dict[str, dict[str, float]] = {}
        for lv in self.repo.levels(org):
            if lv.warehouse_id in visible:
                levels.setdefault(lv.item_id, {})[lv.warehouse_id] = lv.qty
        out = []
        for it in self.repo.items(org):
            if not it.active and not include_inactive:
                continue
            lv = levels.get(it.id, {})
            statuses = [level_status(lv.get(w, 0), m) for w, m in it.min_levels.items() if w in visible and m]
            status = max(statuses, key=_RANK.get) if statuses else ("ok" if sum(lv.values()) > 0 else "empty")
            mins = sum(m for w, m in it.min_levels.items() if w in visible)
            out.append(ItemView(it, lv, round(sum(lv.values()), 4), mins, status))
        return sorted(out, key=lambda v: (-_RANK[v.status], v.item.name.lower()))

    def item(self, principal: Principal, item_id: str) -> tuple[ItemView, list[Move]]:
        view = next((v for v in self.items(principal, include_inactive=True) if v.item.id == item_id), None)
        if view is None:
            raise StockError("not_found", "Item not found")
        org = principal.require_organization()
        visible = {w.id for w in self._visible(principal, org)}
        moves = [
            m
            for m in self.repo.moves(org, item_id=item_id, limit=100)
            if m.from_wh in visible or m.to_wh in visible
        ]
        return view, moves[:50]

    def _clean_item(self, org: str, data: dict, existing: Item | None) -> Item:
        code = str(data.get("code") or "").strip().upper()
        name = str(data.get("name") or "").strip()
        if not re.fullmatch(r"[A-Z0-9][A-Z0-9._\-]{0,29}", code):
            raise StockError("invalid", "Code: letters, digits, . _ - (max 30)")
        if not 1 <= len(name) <= 80:
            raise StockError("invalid", "Name must be 1-80 characters")
        unit = data.get("unit") or "adet"
        if unit not in UNITS:
            raise StockError("invalid", "Unknown unit")
        price = data.get("unit_price")
        if price is not None and (not isinstance(price, int | float) or price < 0 or price > 10_000_000):
            raise StockError("invalid", "Unit price out of range")
        whs = {w.id for w in self.warehouses_all(org)}
        mins = {}
        for wh, m in (data.get("min_levels") or {}).items():
            if wh not in whs:
                raise StockError("invalid", "Unknown warehouse in critical levels")
            if not isinstance(m, int | float) or m < 0 or m > MAX_QTY:
                raise StockError("invalid", "Critical level out of range")
            if m:
                mins[wh] = float(m)
        if any(i.code == code and (existing is None or i.id != existing.id) for i in self.repo.items(org)):
            raise StockError("conflict", "An item with this code exists")
        return Item(
            id=existing.id if existing else uuid.uuid4().hex,
            organization_id=org,
            code=code,
            name=name,
            category=str(data.get("category") or "").strip()[:40],
            unit=unit,
            unit_price=float(price) if price is not None else None,
            min_levels=mins,
            active=bool(data.get("active", True)),
            created_at=existing.created_at if existing else self.now(),
        )

    def create_item(self, principal: Principal, data: dict) -> Item:
        org = self._org(principal, "stock.manage")
        item = self._clean_item(org, data, None)
        self.repo.save_item(item)
        return item

    def update_item(self, principal: Principal, item_id: str, data: dict) -> Item:
        org = self._org(principal, "stock.manage")
        existing = self._items(org).get(item_id)
        if existing is None:
            raise StockError("not_found", "Item not found")
        item = self._clean_item(org, data, existing)
        self.repo.save_item(item)
        return item

    # ---- warehouses -----------------------------------------------------------------------------

    def warehouses(self, principal: Principal) -> list[WarehouseView]:
        org = self._org(principal)
        items = self._items(org)
        whs = self._visible(principal, org)
        by_wh: dict[str, list[Level]] = {}
        for lv in self.repo.levels(org):
            by_wh.setdefault(lv.warehouse_id, []).append(lv)
        out = []
        for w in whs:
            lvs = [lv for lv in by_wh.get(w.id, []) if lv.item_id in items and items[lv.item_id].active]
            value = sum(lv.qty * (items[lv.item_id].unit_price or 0) for lv in lvs if lv.qty > 0)
            crit = sum(
                1
                for lv in lvs
                if level_status(lv.qty, items[lv.item_id].min_levels.get(w.id)) in ("critical", "empty")
                and items[lv.item_id].min_levels.get(w.id)
            )
            # items with a critical level but no stock row at all are empty too
            crit += sum(
                1
                for it in items.values()
                if it.active and it.min_levels.get(w.id) and not any(lv.item_id == it.id for lv in lvs)
            )
            out.append(WarehouseView(w, sum(1 for lv in lvs if lv.qty > 0), round(value, 2), crit))
        order = {"main": 0, "site": 1, "vehicle": 2}
        return sorted(out, key=lambda v: (order.get(v.warehouse.kind, 3), v.warehouse.name))

    def save_warehouse(self, principal: Principal, wh_id: str | None, data: dict) -> Warehouse:
        org = self._org(principal, "stock.manage")
        existing = next((w for w in self.warehouses_all(org) if w.id == wh_id), None) if wh_id else None
        if wh_id and existing is None:
            raise StockError("not_found", "Warehouse not found")
        name = str(data.get("name") or "").strip()
        kind = data.get("kind") or (existing.kind if existing else "main")
        if existing and existing.kind == "vehicle":
            name, kind = existing.name, "vehicle"  # the plate is the name; only the manager changes
        elif kind not in ("main", "site"):
            raise StockError("invalid", "Vehicle warehouses come from vehicles")
        if not 1 <= len(name) <= 60:
            raise StockError("invalid", "Name must be 1-60 characters")
        mgr = data.get("manager_uid") or None
        if mgr and not any(m.uid == mgr for m in self.members(org)):
            raise StockError("invalid", "Manager not found")
        w = existing or Warehouse(uuid.uuid4().hex, org, name, kind)
        w.name, w.kind, w.manager_uid = name, kind, mgr
        w.location = str(data.get("location") or "").strip()[:120]
        if "active" in data and kind != "vehicle":
            w.active = bool(data["active"])
        self.repo.save_warehouse(w)
        return w

    # ---- moves ----------------------------------------------------------------------------------

    def _lines(self, org: str, lines: list[dict]) -> list[tuple[Item, float, float | None]]:
        if not lines or len(lines) > MAX_LINES:
            raise StockError("invalid", f"1-{MAX_LINES} lines")
        items = self._items(org)
        out = []
        for ln in lines:
            it = items.get(ln.get("item_id"))
            if it is None or not it.active:
                raise StockError("invalid", "Unknown item")
            q = ln.get("qty")
            if not isinstance(q, int | float) or q < 0 or q > MAX_QTY:
                raise StockError("invalid", "Quantity out of range")
            p = ln.get("unit_price")
            if p is not None and (not isinstance(p, int | float) or p < 0):
                raise StockError("invalid", "Unit price out of range")
            out.append((it, float(q), float(p) if p is not None else None))
        return out

    def _apply(self, org: str, moves: list[Move], check: bool = True) -> list[Level]:
        if not moves:
            return []
        try:
            levels = self.repo.apply(org, moves, check)
        except InsufficientStock as e:
            it = self._items(org).get(e.item_id)
            raise StockError(
                "insufficient",
                "Not enough stock",
                item_id=e.item_id,
                item=it.name if it else e.item_id,
                warehouse_id=e.warehouse_id,
                available=e.available,
            ) from e
        self._check_low(org, levels)
        return levels

    def _check_low(self, org: str, levels: list[Level]) -> None:
        items = self._items(org)
        whs = {w.id: w for w in self.repo.warehouses(org)}
        for lv in levels:
            it = items.get(lv.item_id)
            minimum = it.min_levels.get(lv.warehouse_id) if it else None
            if not minimum:
                continue
            low = lv.qty < minimum
            if low and not lv.alerted:
                self.repo.set_alerted(org, lv.warehouse_id, lv.item_id, True)
                if self.notify_low:
                    w = whs.get(lv.warehouse_id)
                    uids = {m.uid for m in self.members(org) if "stock.manage" in self.grants_of(org, m.role)}
                    if w and w.manager_uid:
                        uids.add(w.manager_uid)
                    self.notify_low(org, sorted(uids), it.name, w.name if w else "", lv.qty, minimum)
            elif not low and lv.alerted:
                self.repo.set_alerted(org, lv.warehouse_id, lv.item_id, False)

    def _move(self, org: str, principal: Principal, kind: str, it: Item, qty: float, **kw) -> Move:
        return Move(uuid.uuid4().hex, org, self.now(), kind, it.id, qty, principal.uid, **kw)

    def record(
        self,
        principal: Principal,
        *,
        kind: str,
        warehouse_id: str,
        lines: list[dict],
        to_warehouse_id: str | None = None,
        doc_no: str | None = None,
        note: str = "",
    ) -> list[Move]:
        """Receipt, issue, transfer (stock.manage) or a stock-take count (stock.count)."""
        org = self._org(principal, "stock.count" if kind == "count" else "stock.manage")
        if kind not in ("receipt", "issue", "transfer", "count"):
            raise StockError("invalid", "Unknown move")
        wh = self._wh(principal, org, warehouse_id)
        to = self._wh(principal, org, to_warehouse_id) if kind == "transfer" else None
        if to is not None and to.id == wh.id:
            raise StockError("invalid", "Source and target are the same")
        parsed = self._lines(org, lines)
        doc = (doc_no or "").strip()[:40] or None
        note = (note or "").strip()[:200]
        moves = []
        if kind == "count":
            current = {lv.item_id: lv.qty for lv in self.repo.levels(org) if lv.warehouse_id == wh.id}
            for it, counted, _ in parsed:
                diff = round(counted - current.get(it.id, 0), 4)
                if diff > 0:
                    moves.append(self._move(org, principal, "count", it, diff, to_wh=wh.id, note=note))
                elif diff < 0:
                    moves.append(self._move(org, principal, "count", it, -diff, from_wh=wh.id, note=note))
            self._apply(org, moves, check=False)
            return moves
        for it, q, price in parsed:
            if q <= 0:
                raise StockError("invalid", "Quantity must be positive")
            if kind == "receipt":
                moves.append(
                    self._move(
                        org, principal, kind, it, q, to_wh=wh.id, doc_no=doc, unit_price=price, note=note
                    )
                )
                if price is not None and it.unit_price != price:
                    it.unit_price = price  # the latest purchase price values the stock
                    self.repo.save_item(it)
            elif kind == "issue":
                moves.append(self._move(org, principal, kind, it, q, from_wh=wh.id, doc_no=doc, note=note))
            else:
                moves.append(
                    self._move(org, principal, kind, it, q, from_wh=wh.id, to_wh=to.id, doc_no=doc, note=note)
                )
        self._apply(org, moves)
        return moves

    def moves(self, principal: Principal, *, item_id: str | None = None, limit: int = 100) -> list[Move]:
        org = self._org(principal)
        visible = {w.id for w in self._visible(principal, org)}
        rows = self.repo.moves(org, item_id=item_id, limit=min(max(limit, 1), 500))
        return [m for m in rows if m.from_wh in visible or m.to_wh in visible]

    # ---- requests -------------------------------------------------------------------------------

    def requests(self, principal: Principal, status: str | None = None) -> list[StockRequest]:
        org = self._org(principal)
        rows = self.repo.requests(org)
        if not principal.can("stock.approve"):
            rows = [r for r in rows if r.requester_uid == principal.uid]
        if status:
            rows = [r for r in rows if r.status == status]
        return sorted(rows, key=lambda r: r.created_at, reverse=True)

    def _vehicle_wh_of(self, principal: Principal, org: str, team_id: str | None) -> Warehouse | None:
        return next(
            (
                w
                for w in self._visible(principal, org)
                if w.kind == "vehicle" and w.team_id == team_id and team_id
            ),
            None,
        )

    def create_request(
        self,
        principal: Principal,
        *,
        source_warehouse_id: str,
        lines: list[dict],
        target_warehouse_id: str | None = None,
        work_order_id: str | None = None,
        note: str = "",
    ) -> StockRequest:
        org = self._org(principal, "stock.request")
        src = self._wh(principal, org, source_warehouse_id)
        if src.kind == "vehicle":
            raise StockError("invalid", "Request from a depot, not a vehicle")
        team_id = None
        if work_order_id:
            wo = self._work_order(principal, work_order_id)
            team_id = wo.team_id
        target = (
            self._wh(principal, org, target_warehouse_id)
            if target_warehouse_id
            else self._vehicle_wh_of(principal, org, team_id)
            or next(
                (
                    w
                    for w in self._visible(principal, org)
                    if w.kind == "vehicle" and w.team_id in self._my_teams(org, principal.uid)
                ),
                None,
            )
        )
        if target is None:
            raise StockError("invalid", "No vehicle to deliver to")
        if target.id == src.id:
            raise StockError("invalid", "Source and target are the same")
        parsed = self._lines(org, lines)
        if any(q <= 0 for _, q, _ in parsed):
            raise StockError("invalid", "Quantity must be positive")
        n = self.repo.next_request_number(org)
        req = StockRequest(
            id=uuid.uuid4().hex,
            organization_id=org,
            number=f"T-{n:04d}",
            requester_uid=principal.uid,
            source_wh=src.id,
            target_wh=target.id,
            lines=[RequestLine(it.id, q) for it, q, _ in parsed],
            created_at=self.now(),
            work_order_id=work_order_id,
            note=(note or "").strip()[:200],
        )
        self.repo.save_request(req)
        return req

    def _request(self, org: str, request_id: str) -> StockRequest:
        r = self.repo.get_request(org, request_id)
        if r is None:
            raise StockError("not_found", "Request not found")
        return r

    def decide(
        self,
        principal: Principal,
        request_id: str,
        *,
        approve: bool,
        lines: list[dict] | None = None,
        deliver: bool = False,
        note: str = "",
    ) -> StockRequest:
        org = self._org(principal, "stock.approve")
        r = self._request(org, request_id)
        if r.status != "pending":
            raise StockError("conflict", "Request is not pending")
        r.decided_by, r.decided_at, r.decision_note = principal.uid, self.now(), (note or "").strip()[:200]
        if not approve:
            r.status = "rejected"
            self.repo.save_request(r)
            return r
        given = {ln.get("item_id"): ln.get("qty") for ln in (lines or [])}
        for ln in r.lines:
            q = given.get(ln.item_id, ln.qty)
            if not isinstance(q, int | float) or q < 0 or q > ln.qty:
                raise StockError("invalid", "Approved quantity must be between 0 and the requested amount")
            ln.approved = float(q)
        if all(ln.approved == 0 for ln in r.lines):
            raise StockError("invalid", "Approve at least one item, or reject")
        r.status = "approved"
        if deliver:
            self._deliver(principal, org, r)
        self.repo.save_request(r)
        return r

    def deliver(self, principal: Principal, request_id: str) -> StockRequest:
        org = self._org(principal, "stock.approve")
        r = self._request(org, request_id)
        if r.status != "approved":
            raise StockError("conflict", "Request is not approved")
        self._deliver(principal, org, r)
        self.repo.save_request(r)
        return r

    def _deliver(self, principal: Principal, org: str, r: StockRequest) -> None:
        items = self._items(org)
        moves = [
            self._move(
                org,
                principal,
                "transfer",
                items[ln.item_id],
                ln.approved,
                from_wh=r.source_wh,
                to_wh=r.target_wh,
                request_id=r.id,
            )
            for ln in r.lines
            if ln.approved and ln.item_id in items
        ]
        self._apply(org, moves)
        r.status, r.delivered_at = "delivered", self.now()

    def cancel(self, principal: Principal, request_id: str) -> StockRequest:
        org = principal.require_organization()
        r = self._request(org, request_id)
        if r.requester_uid != principal.uid:
            raise StockError("forbidden", "Only the requester can cancel")
        if r.status != "pending":
            raise StockError("conflict", "Request is not pending")
        r.status = "cancelled"
        self.repo.save_request(r)
        return r

    # ---- materials on work orders ---------------------------------------------------------------

    def _work_order(self, principal: Principal, wo_id: str):
        if self.work_orders is None:
            raise StockError("not_configured", "Work orders are not available")
        from app.modules.workorders.service import WorkOrderError

        try:
            return self.work_orders.get(principal, wo_id)
        except WorkOrderError as e:
            raise StockError("not_found", "Work order not found") from e

    def _used(self, org: str, wo_id: str) -> dict[tuple[str, str | None], float]:
        used: dict[tuple[str, str | None], float] = {}
        for m in self.repo.moves(org, work_order_id=wo_id, limit=1000):
            if m.kind == "use":
                used[(m.item_id, m.from_wh)] = used.get((m.item_id, m.from_wh), 0) + m.qty
            elif m.kind == "return":
                used[(m.item_id, m.to_wh)] = used.get((m.item_id, m.to_wh), 0) - m.qty
        return {k: round(v, 4) for k, v in used.items() if round(v, 4) != 0}

    def materials(self, principal: Principal, wo_id: str) -> list[MaterialLine]:
        org = principal.require_organization()
        self._work_order(principal, wo_id)
        items = self._items(org)
        out = []
        for (item_id, wh), q in sorted(
            self._used(org, wo_id).items(),
            key=lambda kv: items.get(kv[0][0]).name if items.get(kv[0][0]) else "",
        ):
            it = items.get(item_id)
            if it:
                out.append(MaterialLine(item_id, it.name, it.unit, q, it.unit_price, wh))
        return out

    def use(
        self, principal: Principal, wo_id: str, lines: list[dict], warehouse_id: str | None = None
    ) -> list[MaterialLine]:
        """Adds what the technician used on [wo_id], taken out of the team's vehicle by default."""
        org = self._org(principal, "stock.use")
        wo = self._work_order(principal, wo_id)
        wh = (
            self._wh(principal, org, warehouse_id)
            if warehouse_id
            else self._vehicle_wh_of(principal, org, wo.team_id)
        )
        if wh is None:
            raise StockError("invalid", "The work order's team has no vehicle; choose a warehouse")
        moves = []
        for it, q, _ in self._lines(org, lines):
            if q > 0:
                moves.append(
                    self._move(
                        org,
                        principal,
                        "use",
                        it,
                        q,
                        from_wh=wh.id,
                        work_order_id=wo_id,
                        team_id=wo.team_id,
                        unit_price=it.unit_price,
                    )
                )
        self._apply(org, moves)
        return self.materials(principal, wo_id)

    def correct(self, principal: Principal, wo_id: str, lines: list[dict]) -> list[MaterialLine]:
        """Sets the used amounts (approval): differences go back to / come out of the same warehouse."""
        org = principal.require_organization()
        if not (principal.can("stock.approve") or principal.can("workorders.approve")):
            raise StockError("forbidden", "Missing permission stock.approve")
        wo = self._work_order(principal, wo_id)
        used = self._used(org, wo_id)
        items = self._items(org)
        wanted: dict[str, float] = {}
        for it, q, _ in self._lines(org, lines) if lines else []:
            wanted[it.id] = q
        moves = []
        default_wh = self._vehicle_wh_of(principal, org, wo.team_id)
        for item_id in set(wanted) | {k[0] for k in used}:
            per_wh = {wh: q for (i, wh), q in used.items() if i == item_id}
            have = sum(per_wh.values())
            diff = round(wanted.get(item_id, 0) - have, 4)
            it = items[item_id]
            if diff > 0:
                wh = next(iter(per_wh), None) or (default_wh.id if default_wh else None)
                if wh is None:
                    raise StockError("invalid", "The work order's team has no vehicle")
                moves.append(
                    self._move(
                        org,
                        principal,
                        "use",
                        it,
                        diff,
                        from_wh=wh,
                        work_order_id=wo_id,
                        team_id=wo.team_id,
                        unit_price=it.unit_price,
                    )
                )
            while diff < 0 and per_wh:
                wh, q = per_wh.popitem()
                back = min(q, -diff)
                moves.append(
                    self._move(
                        org, principal, "return", it, back, to_wh=wh, work_order_id=wo_id, team_id=wo.team_id
                    )
                )
                diff += back
        self._apply(org, moves)
        return self.materials(principal, wo_id)

    # ---- summary and reports --------------------------------------------------------------------

    @staticmethod
    def _month(month: str | None, now: datetime) -> tuple[datetime, datetime, datetime]:
        if month:
            if not re.fullmatch(r"\d{4}-(0[1-9]|1[0-2])", month):
                raise StockError("invalid", "Month must be YYYY-MM")
            y, m = int(month[:4]), int(month[5:])
        else:
            y, m = now.year, now.month
        start = datetime(y, m, 1, tzinfo=UTC)
        end = datetime(y + (m == 12), m % 12 + 1, 1, tzinfo=UTC)
        prev = datetime(y - (m == 1), (m - 2) % 12 + 1, 1, tzinfo=UTC)
        return prev, start, end

    def summary(self, principal: Principal) -> Summary:
        org = self._org(principal)
        views = self.items(principal)
        sees_all = principal.scope("stock.view") == ALL or principal.can("reports.view")
        rows = self.consumption(principal, None, "item", _check=False) if sees_all else []
        items = self._items(org)
        value = 0.0
        visible = {w.id for w in self._visible(principal, org)}
        for lv in self.repo.levels(org):
            it = items.get(lv.item_id)
            if it and it.active and lv.warehouse_id in visible and lv.qty > 0:
                value += lv.qty * (it.unit_price or 0)
        pending = len([r for r in self.requests(principal) if r.status == "pending"])
        return Summary(
            critical=sum(v.status in ("critical", "empty") for v in views),
            empty=sum(v.status == "empty" for v in views),
            pending_requests=pending,
            month_consumption=round(sum(r.value for r in rows), 2),
            stock_value=round(value, 2),
        )

    def consumption(
        self, principal: Principal, month: str | None, group: str = "item", _check: bool = True
    ) -> list[ConsumptionRow]:
        org = principal.require_organization()
        if _check and not (principal.scope("stock.view") == ALL or principal.can("reports.view")):
            raise StockError("forbidden", "Missing permission")
        if group not in ("item", "team", "work_order"):
            raise StockError("invalid", "group: item | team | work_order")
        prev, start, end = self._month(month, self.now())
        items = self._items(org)
        teams = {t.id: t.name for t in self.teams(org)}

        def collect(since, until):
            acc: dict[str, dict] = {}
            for m in self.repo.moves(org, since=since, until=until, limit=20000):
                if m.kind not in ("use", "return"):
                    continue
                sign = 1 if m.kind == "use" else -1
                it = items.get(m.item_id)
                price = m.unit_price if m.unit_price is not None else (it.unit_price if it else 0) or 0
                key = {"item": m.item_id, "team": m.team_id or "-", "work_order": m.work_order_id or "-"}[
                    group
                ]
                a = acc.setdefault(key, {"qty": 0.0, "value": 0.0, "wos": set(), "teams": {}})
                a["qty"] += sign * m.qty
                a["value"] += sign * m.qty * price
                if m.work_order_id:
                    a["wos"].add(m.work_order_id)
                if m.team_id:
                    a["teams"][m.team_id] = a["teams"].get(m.team_id, 0) + sign * m.qty
            return acc

        cur, before = collect(start, end), collect(prev, start)
        out = []
        for key, a in cur.items():
            if group == "item":
                it = items.get(key)
                label, unit = (it.name, it.unit) if it else (key, "")
            elif group == "team":
                label, unit = teams.get(key, "Ekipsiz"), ""
            else:
                label, unit = key, ""
            top = max(a["teams"].items(), key=lambda kv: kv[1])[0] if a["teams"] else None
            out.append(
                ConsumptionRow(
                    key,
                    label,
                    round(a["qty"], 4),
                    unit,
                    len(a["wos"]),
                    round(a["value"], 2),
                    round(before.get(key, {}).get("value", 0.0), 2),
                    teams.get(top) if top else None,
                )
            )
        return sorted(out, key=lambda r: -r.value)

    def consumption_csv(self, principal: Principal, month: str | None, group: str) -> bytes:
        rows = self.consumption(principal, month, group)
        buf = io.StringIO()
        w = csv.writer(buf)
        w.writerow(["key", "label", "qty", "unit", "work_orders", "value", "previous_value", "top_team"])
        for r in rows:
            w.writerow(
                [r.key, r.label, r.qty, r.unit, r.work_orders, r.value, r.previous_value, r.top_team or ""]
            )
        return ("﻿" + buf.getvalue()).encode("utf-8")
