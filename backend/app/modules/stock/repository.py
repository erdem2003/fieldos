"""Storage for items, warehouses, stock levels, moves and requests (layout in service.py).

Stock levels change only through `apply`, which reads and writes the affected levels in one
Firestore transaction: two people taking the last item at the same moment cannot both succeed.
"""

from __future__ import annotations

import copy
import threading
from collections.abc import Iterable
from dataclasses import asdict
from datetime import datetime
from typing import Protocol

from app.modules.stock.model import InsufficientStock, Item, Level, Move, RequestLine, StockRequest, Warehouse


def deltas(moves: Iterable[Move]) -> dict[tuple[str, str], float]:
    out: dict[tuple[str, str], float] = {}
    for m in moves:
        if m.from_wh:
            out[(m.from_wh, m.item_id)] = out.get((m.from_wh, m.item_id), 0) - m.qty
        if m.to_wh:
            out[(m.to_wh, m.item_id)] = out.get((m.to_wh, m.item_id), 0) + m.qty
    return out


class StockRepository(Protocol):
    def items(self, org_id: str) -> list[Item]: ...
    def save_item(self, item: Item) -> None: ...
    def warehouses(self, org_id: str) -> list[Warehouse]: ...
    def save_warehouse(self, wh: Warehouse) -> None: ...
    def levels(self, org_id: str) -> list[Level]: ...
    def set_alerted(self, org_id: str, warehouse_id: str, item_id: str, alerted: bool) -> None: ...
    def apply(self, org_id: str, moves: list[Move], check: bool) -> list[Level]: ...
    def moves(
        self,
        org_id: str,
        *,
        item_id: str | None = None,
        work_order_id: str | None = None,
        since: datetime | None = None,
        until: datetime | None = None,
        limit: int = 200,
    ) -> list[Move]: ...
    def requests(self, org_id: str) -> list[StockRequest]: ...
    def get_request(self, org_id: str, request_id: str) -> StockRequest | None: ...
    def save_request(self, req: StockRequest) -> None: ...
    def next_request_number(self, org_id: str) -> int: ...


def _level_id(wh: str, item: str) -> str:
    return f"{wh}__{item}"


class FirestoreStockRepository:
    def __init__(self, client) -> None:
        self.db = client

    def _col(self, org_id: str, name: str):
        return self.db.collection("organizations").document(org_id).collection(name)

    # items / warehouses
    def items(self, org_id: str) -> list[Item]:
        out = []
        for s in self._col(org_id, "stockItems").stream():
            d = s.to_dict()
            out.append(
                Item(
                    id=s.id,
                    organization_id=org_id,
                    code=d["code"],
                    name=d["name"],
                    category=d.get("category", ""),
                    unit=d.get("unit", "adet"),
                    unit_price=d.get("unitPrice"),
                    min_levels={k: float(v) for k, v in (d.get("minLevels") or {}).items()},
                    active=d.get("active", True),
                    created_at=d.get("createdAt"),
                )
            )
        return out

    def save_item(self, item: Item) -> None:
        self._col(item.organization_id, "stockItems").document(item.id).set(
            {
                "code": item.code,
                "name": item.name,
                "category": item.category,
                "unit": item.unit,
                "unitPrice": item.unit_price,
                "minLevels": item.min_levels,
                "active": item.active,
                "createdAt": item.created_at,
            }
        )

    def warehouses(self, org_id: str) -> list[Warehouse]:
        out = []
        for s in self._col(org_id, "warehouses").stream():
            d = s.to_dict()
            out.append(
                Warehouse(
                    id=s.id,
                    organization_id=org_id,
                    name=d["name"],
                    kind=d.get("kind", "main"),
                    vehicle_id=d.get("vehicleId"),
                    team_id=d.get("teamId"),
                    manager_uid=d.get("managerUid"),
                    location=d.get("location", ""),
                    active=d.get("active", True),
                )
            )
        return out

    def save_warehouse(self, wh: Warehouse) -> None:
        self._col(wh.organization_id, "warehouses").document(wh.id).set(
            {
                "name": wh.name,
                "kind": wh.kind,
                "vehicleId": wh.vehicle_id,
                "teamId": wh.team_id,
                "managerUid": wh.manager_uid,
                "location": wh.location,
                "active": wh.active,
            }
        )

    # levels
    def levels(self, org_id: str) -> list[Level]:
        return [
            Level(d["warehouseId"], d["itemId"], float(d.get("qty", 0)), bool(d.get("alerted", False)))
            for d in (s.to_dict() for s in self._col(org_id, "stockLevels").stream())
        ]

    def set_alerted(self, org_id: str, warehouse_id: str, item_id: str, alerted: bool) -> None:
        self._col(org_id, "stockLevels").document(_level_id(warehouse_id, item_id)).set(
            {"alerted": alerted}, merge=True
        )

    def apply(self, org_id: str, moves: list[Move], check: bool) -> list[Level]:
        from google.cloud import firestore

        change = deltas(moves)
        refs = {k: self._col(org_id, "stockLevels").document(_level_id(*k)) for k in change}
        move_col = self._col(org_id, "stockMoves")

        @firestore.transactional
        def run(tx) -> list[Level]:
            current = {}
            for k, ref in refs.items():
                snap = ref.get(transaction=tx)
                d = snap.to_dict() if snap.exists else {}
                current[k] = (float(d.get("qty", 0)), bool(d.get("alerted", False)))
            out = []
            for k, delta in change.items():
                qty = round(current[k][0] + delta, 4)
                if check and delta < 0 and qty < 0:
                    raise InsufficientStock(k[1], k[0], current[k][0])
                out.append(Level(k[0], k[1], qty, current[k][1]))
            for lv in out:
                tx.set(
                    refs[(lv.warehouse_id, lv.item_id)],
                    {"warehouseId": lv.warehouse_id, "itemId": lv.item_id, "qty": lv.qty},
                    merge=True,
                )
            for m in moves:
                tx.set(move_col.document(m.id), _move_doc(m))
            return out

        return run(self.db.transaction())

    def moves(
        self, org_id, *, item_id=None, work_order_id=None, since=None, until=None, limit=200
    ) -> list[Move]:
        from google.cloud.firestore_v1.base_query import FieldFilter

        q = self._col(org_id, "stockMoves")
        # One equality filter at most, plus the time range on `at` (single-field indexes only).
        if work_order_id:
            q = q.where(filter=FieldFilter("workOrderId", "==", work_order_id))
        elif item_id:
            q = q.where(filter=FieldFilter("itemId", "==", item_id))
        else:
            if since:
                q = q.where(filter=FieldFilter("at", ">=", since))
            if until:
                q = q.where(filter=FieldFilter("at", "<", until))
            q = q.order_by("at", direction="DESCENDING").limit(limit)
        rows = [_move(org_id, s.id, s.to_dict()) for s in q.stream()]
        rows = [m for m in rows if (since is None or m.at >= since) and (until is None or m.at < until)]
        return sorted(rows, key=lambda m: m.at, reverse=True)[:limit]

    # requests
    def requests(self, org_id: str) -> list[StockRequest]:
        return [_request(org_id, s.id, s.to_dict()) for s in self._col(org_id, "stockRequests").stream()]

    def get_request(self, org_id: str, request_id: str) -> StockRequest | None:
        s = self._col(org_id, "stockRequests").document(request_id).get()
        return _request(org_id, s.id, s.to_dict()) if s.exists else None

    def save_request(self, r: StockRequest) -> None:
        d = asdict(r)
        d.pop("id")
        d.pop("organization_id")
        self._col(r.organization_id, "stockRequests").document(r.id).set(d)

    def next_request_number(self, org_id: str) -> int:
        from google.cloud import firestore

        ref = (
            self.db.collection("organizations")
            .document(org_id)
            .collection("counters")
            .document("stockRequests")
        )

        @firestore.transactional
        def run(tx) -> int:
            snap = ref.get(transaction=tx)
            n = int((snap.to_dict() or {}).get("next", 1)) if snap.exists else 1
            tx.set(ref, {"next": n + 1})
            return n

        return run(self.db.transaction())


def _move_doc(m: Move) -> dict:
    return {
        "at": m.at,
        "kind": m.kind,
        "itemId": m.item_id,
        "qty": m.qty,
        "byUid": m.by_uid,
        "fromWh": m.from_wh,
        "toWh": m.to_wh,
        "workOrderId": m.work_order_id,
        "teamId": m.team_id,
        "requestId": m.request_id,
        "docNo": m.doc_no,
        "unitPrice": m.unit_price,
        "note": m.note,
    }


def _move(org_id: str, id_: str, d: dict) -> Move:
    return Move(
        id=id_,
        organization_id=org_id,
        at=d["at"],
        kind=d["kind"],
        item_id=d["itemId"],
        qty=float(d["qty"]),
        by_uid=d.get("byUid", ""),
        from_wh=d.get("fromWh"),
        to_wh=d.get("toWh"),
        work_order_id=d.get("workOrderId"),
        team_id=d.get("teamId"),
        request_id=d.get("requestId"),
        doc_no=d.get("docNo"),
        unit_price=d.get("unitPrice"),
        note=d.get("note", ""),
    )


def _request(org_id: str, id_: str, d: dict) -> StockRequest:
    return StockRequest(
        id=id_,
        organization_id=org_id,
        number=d["number"],
        requester_uid=d["requester_uid"],
        source_wh=d["source_wh"],
        target_wh=d["target_wh"],
        lines=[RequestLine(x["item_id"], float(x["qty"]), x.get("approved")) for x in d.get("lines", [])],
        created_at=d["created_at"],
        status=d.get("status", "pending"),
        work_order_id=d.get("work_order_id"),
        note=d.get("note", ""),
        decided_by=d.get("decided_by"),
        decided_at=d.get("decided_at"),
        decision_note=d.get("decision_note", ""),
        delivered_at=d.get("delivered_at"),
    )


class InMemoryStockRepository:
    def __init__(self) -> None:
        self._items: dict[tuple[str, str], Item] = {}
        self._whs: dict[tuple[str, str], Warehouse] = {}
        self._levels: dict[tuple[str, str, str], Level] = {}
        self._moves: list[Move] = []
        self._reqs: dict[tuple[str, str], StockRequest] = {}
        self._counters: dict[str, int] = {}
        self._lock = threading.Lock()

    def items(self, org_id):
        return [copy.deepcopy(i) for (o, _), i in self._items.items() if o == org_id]

    def save_item(self, item):
        self._items[(item.organization_id, item.id)] = copy.deepcopy(item)

    def warehouses(self, org_id):
        return [copy.deepcopy(w) for (o, _), w in self._whs.items() if o == org_id]

    def save_warehouse(self, wh):
        self._whs[(wh.organization_id, wh.id)] = copy.deepcopy(wh)

    def levels(self, org_id):
        return [copy.deepcopy(lv) for (o, _, _), lv in self._levels.items() if o == org_id]

    def set_alerted(self, org_id, warehouse_id, item_id, alerted):
        lv = self._levels.setdefault((org_id, warehouse_id, item_id), Level(warehouse_id, item_id, 0))
        lv.alerted = alerted

    def apply(self, org_id, moves, check):
        with self._lock:
            out = []
            for (wh, item), delta in deltas(moves).items():
                cur = self._levels.get((org_id, wh, item), Level(wh, item, 0))
                qty = round(cur.qty + delta, 4)
                if check and delta < 0 and qty < 0:
                    raise InsufficientStock(item, wh, cur.qty)
                out.append(Level(wh, item, qty, cur.alerted))
            for lv in out:
                self._levels[(org_id, lv.warehouse_id, lv.item_id)] = copy.deepcopy(lv)
            self._moves.extend(copy.deepcopy(moves))
            return out

    def moves(self, org_id, *, item_id=None, work_order_id=None, since=None, until=None, limit=200):
        rows = [
            m
            for m in self._moves
            if m.organization_id == org_id
            and (item_id is None or m.item_id == item_id)
            and (work_order_id is None or m.work_order_id == work_order_id)
            and (since is None or m.at >= since)
            and (until is None or m.at < until)
        ]
        return copy.deepcopy(sorted(rows, key=lambda m: m.at, reverse=True)[:limit])

    def requests(self, org_id):
        return [copy.deepcopy(r) for (o, _), r in self._reqs.items() if o == org_id]

    def get_request(self, org_id, request_id):
        return copy.deepcopy(self._reqs.get((org_id, request_id)))

    def save_request(self, req):
        self._reqs[(req.organization_id, req.id)] = copy.deepcopy(req)

    def next_request_number(self, org_id):
        with self._lock:
            n = self._counters.get(org_id, 1)
            self._counters[org_id] = n + 1
            return n
