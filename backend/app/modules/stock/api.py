from datetime import datetime
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, Query, Response, status
from pydantic import BaseModel, Field

from app.core.security import CurrentPrincipal
from app.modules.stock.model import Item, Move, StockRequest, Warehouse
from app.modules.stock.service import ItemView, MaterialLine, StockError, StockService, WarehouseView

router = APIRouter(prefix="/v1", tags=["stock"])
_service: StockService | None = None


def set_stock_service(service: StockService) -> None:
    global _service
    _service = service


def get_service() -> StockService:
    if _service is None:
        raise RuntimeError("StockService not configured")
    return _service


Service = Annotated[StockService, Depends(get_service)]
_STATUS = {
    "forbidden": 403,
    "not_found": 404,
    "invalid": 422,
    "conflict": 409,
    "insufficient": 409,
    "not_configured": 503,
}


def _fail(e: StockError) -> HTTPException:
    return HTTPException(_STATUS.get(e.code, 400), {"code": e.code, "message": str(e), **e.extra})


def _call(fn, *a, **kw):
    try:
        return fn(*a, **kw)
    except StockError as e:
        raise _fail(e) from e


# ---- models -----------------------------------------------------------------------------------------


class ItemOut(BaseModel):
    id: str
    code: str
    name: str
    category: str
    unit: str
    unit_price: float | None
    min_levels: dict[str, float]
    active: bool
    levels: dict[str, float] = {}
    total: float = 0
    min_total: float = 0
    status: str = "none"


def _item(i: Item, v: ItemView | None = None) -> ItemOut:
    return ItemOut(
        id=i.id,
        code=i.code,
        name=i.name,
        category=i.category,
        unit=i.unit,
        unit_price=i.unit_price,
        min_levels=i.min_levels,
        active=i.active,
        **({"levels": v.levels, "total": v.total, "min_total": v.min_total, "status": v.status} if v else {}),
    )


class ItemIn(BaseModel):
    code: str = Field(min_length=1, max_length=30)
    name: str = Field(min_length=1, max_length=80)
    category: str = Field(default="", max_length=40)
    unit: str = "adet"
    unit_price: float | None = None
    min_levels: dict[str, float] = {}
    active: bool = True


class MoveOut(BaseModel):
    id: str
    at: datetime
    kind: str
    item_id: str
    qty: float
    by_uid: str
    from_wh: str | None
    to_wh: str | None
    work_order_id: str | None
    request_id: str | None
    doc_no: str | None
    unit_price: float | None
    note: str


def _mv(m: Move) -> MoveOut:
    return MoveOut(**{k: getattr(m, k) for k in MoveOut.model_fields})


class ItemDetailOut(BaseModel):
    item: ItemOut
    moves: list[MoveOut]


class WarehouseOut(BaseModel):
    id: str
    name: str
    kind: str
    vehicle_id: str | None
    team_id: str | None
    manager_uid: str | None
    location: str
    active: bool
    items: int = 0
    value: float = 0
    critical: int = 0


def _wh(w: Warehouse, v: WarehouseView | None = None) -> WarehouseOut:
    return WarehouseOut(
        id=w.id,
        name=w.name,
        kind=w.kind,
        vehicle_id=w.vehicle_id,
        team_id=w.team_id,
        manager_uid=w.manager_uid,
        location=w.location,
        active=w.active,
        **({"items": v.items, "value": v.value, "critical": v.critical} if v else {}),
    )


class WarehouseIn(BaseModel):
    name: str = Field(default="", max_length=60)
    kind: str = "main"
    manager_uid: str | None = None
    location: str = Field(default="", max_length=120)
    active: bool = True


class LineIn(BaseModel):
    item_id: str
    qty: float
    unit_price: float | None = None


class MoveIn(BaseModel):
    kind: str  # receipt | issue | transfer | count
    warehouse_id: str
    to_warehouse_id: str | None = None
    doc_no: str | None = Field(default=None, max_length=40)
    note: str = Field(default="", max_length=200)
    lines: list[LineIn]


class RequestLineOut(BaseModel):
    item_id: str
    qty: float
    approved: float | None


class RequestOut(BaseModel):
    id: str
    number: str
    requester_uid: str
    source_wh: str
    target_wh: str
    work_order_id: str | None
    lines: list[RequestLineOut]
    status: str
    note: str
    created_at: datetime
    decided_by: str | None
    decided_at: datetime | None
    decision_note: str
    delivered_at: datetime | None


def _req(r: StockRequest) -> RequestOut:
    return RequestOut(
        **{k: getattr(r, k) for k in RequestOut.model_fields if k != "lines"},
        lines=[RequestLineOut(item_id=x.item_id, qty=x.qty, approved=x.approved) for x in r.lines],
    )


class RequestIn(BaseModel):
    source_warehouse_id: str
    target_warehouse_id: str | None = None
    work_order_id: str | None = None
    note: str = Field(default="", max_length=200)
    lines: list[LineIn]


class DecisionIn(BaseModel):
    approve: bool
    deliver: bool = False
    note: str = Field(default="", max_length=200)
    lines: list[LineIn] = []


class MaterialOut(BaseModel):
    item_id: str
    name: str
    unit: str
    qty: float
    unit_price: float | None
    warehouse_id: str | None


def _mat(m: MaterialLine) -> MaterialOut:
    return MaterialOut(**m.__dict__)


class MaterialsIn(BaseModel):
    warehouse_id: str | None = None
    lines: list[LineIn]


class SummaryOut(BaseModel):
    critical: int
    empty: int
    pending_requests: int
    month_consumption: float
    stock_value: float


class ConsumptionOut(BaseModel):
    key: str
    label: str
    qty: float
    unit: str
    work_orders: int
    value: float
    previous_value: float
    top_team: str | None


def _lines(lines: list[LineIn]) -> list[dict]:
    return [ln.model_dump() for ln in lines]


# ---- routes -----------------------------------------------------------------------------------------


@router.get("/stock/summary", response_model=SummaryOut)
def summary(principal: CurrentPrincipal, service: Service) -> SummaryOut:
    return SummaryOut(**_call(service.summary, principal).__dict__)


@router.get("/stock/items", response_model=list[ItemOut])
def items(principal: CurrentPrincipal, service: Service, inactive: bool = False) -> list[ItemOut]:
    return [_item(v.item, v) for v in _call(service.items, principal, inactive)]


@router.post("/stock/items", response_model=ItemOut, status_code=status.HTTP_201_CREATED)
def create_item(body: ItemIn, principal: CurrentPrincipal, service: Service) -> ItemOut:
    return _item(_call(service.create_item, principal, body.model_dump()))


@router.get("/stock/items/{item_id}", response_model=ItemDetailOut)
def item(item_id: str, principal: CurrentPrincipal, service: Service) -> ItemDetailOut:
    view, moves = _call(service.item, principal, item_id)
    return ItemDetailOut(item=_item(view.item, view), moves=[_mv(m) for m in moves])


@router.put("/stock/items/{item_id}", response_model=ItemOut)
def update_item(item_id: str, body: ItemIn, principal: CurrentPrincipal, service: Service) -> ItemOut:
    return _item(_call(service.update_item, principal, item_id, body.model_dump()))


@router.get("/stock/warehouses", response_model=list[WarehouseOut])
def warehouses(principal: CurrentPrincipal, service: Service) -> list[WarehouseOut]:
    return [_wh(v.warehouse, v) for v in _call(service.warehouses, principal)]


@router.post("/stock/warehouses", response_model=WarehouseOut, status_code=status.HTTP_201_CREATED)
def create_warehouse(body: WarehouseIn, principal: CurrentPrincipal, service: Service) -> WarehouseOut:
    return _wh(_call(service.save_warehouse, principal, None, body.model_dump()))


@router.put("/stock/warehouses/{wh_id}", response_model=WarehouseOut)
def update_warehouse(
    wh_id: str, body: WarehouseIn, principal: CurrentPrincipal, service: Service
) -> WarehouseOut:
    return _wh(_call(service.save_warehouse, principal, wh_id, body.model_dump(exclude_unset=True)))


@router.post("/stock/moves", response_model=list[MoveOut], status_code=status.HTTP_201_CREATED)
def record(body: MoveIn, principal: CurrentPrincipal, service: Service) -> list[MoveOut]:
    moves = _call(
        service.record,
        principal,
        kind=body.kind,
        warehouse_id=body.warehouse_id,
        to_warehouse_id=body.to_warehouse_id,
        lines=_lines(body.lines),
        doc_no=body.doc_no,
        note=body.note,
    )
    return [_mv(m) for m in moves]


@router.get("/stock/moves", response_model=list[MoveOut])
def moves(
    principal: CurrentPrincipal,
    service: Service,
    item_id: str | None = None,
    limit: Annotated[int, Query(ge=1, le=500)] = 100,
) -> list[MoveOut]:
    return [_mv(m) for m in _call(service.moves, principal, item_id=item_id, limit=limit)]


@router.get("/stock/requests", response_model=list[RequestOut])
def requests(
    principal: CurrentPrincipal,
    service: Service,
    status_: Annotated[str | None, Query(alias="status")] = None,
) -> list[RequestOut]:
    return [_req(r) for r in _call(service.requests, principal, status_)]


@router.post("/stock/requests", response_model=RequestOut, status_code=status.HTTP_201_CREATED)
def create_request(body: RequestIn, principal: CurrentPrincipal, service: Service) -> RequestOut:
    return _req(
        _call(
            service.create_request,
            principal,
            source_warehouse_id=body.source_warehouse_id,
            target_warehouse_id=body.target_warehouse_id,
            work_order_id=body.work_order_id,
            lines=_lines(body.lines),
            note=body.note,
        )
    )


@router.post("/stock/requests/{request_id}/decision", response_model=RequestOut)
def decide(request_id: str, body: DecisionIn, principal: CurrentPrincipal, service: Service) -> RequestOut:
    return _req(
        _call(
            service.decide,
            principal,
            request_id,
            approve=body.approve,
            deliver=body.deliver,
            lines=_lines(body.lines),
            note=body.note,
        )
    )


@router.post("/stock/requests/{request_id}/deliver", response_model=RequestOut)
def deliver(request_id: str, principal: CurrentPrincipal, service: Service) -> RequestOut:
    return _req(_call(service.deliver, principal, request_id))


@router.post("/stock/requests/{request_id}/cancel", response_model=RequestOut)
def cancel(request_id: str, principal: CurrentPrincipal, service: Service) -> RequestOut:
    return _req(_call(service.cancel, principal, request_id))


@router.get("/work-orders/{wo_id}/materials", response_model=list[MaterialOut])
def materials(wo_id: str, principal: CurrentPrincipal, service: Service) -> list[MaterialOut]:
    return [_mat(m) for m in _call(service.materials, principal, wo_id)]


@router.post(
    "/work-orders/{wo_id}/materials", response_model=list[MaterialOut], status_code=status.HTTP_201_CREATED
)
def use(wo_id: str, body: MaterialsIn, principal: CurrentPrincipal, service: Service) -> list[MaterialOut]:
    return [_mat(m) for m in _call(service.use, principal, wo_id, _lines(body.lines), body.warehouse_id)]


@router.put("/work-orders/{wo_id}/materials", response_model=list[MaterialOut])
def correct(
    wo_id: str, body: MaterialsIn, principal: CurrentPrincipal, service: Service
) -> list[MaterialOut]:
    return [_mat(m) for m in _call(service.correct, principal, wo_id, _lines(body.lines))]


@router.get("/stock/consumption", response_model=list[ConsumptionOut])
def consumption(
    principal: CurrentPrincipal, service: Service, month: str | None = None, group: str = "item"
) -> list[ConsumptionOut]:
    return [ConsumptionOut(**r.__dict__ | {}) for r in _call(service.consumption, principal, month, group)]


@router.get("/stock/consumption.csv")
def consumption_csv(
    principal: CurrentPrincipal, service: Service, month: str | None = None, group: str = "item"
) -> Response:
    data = _call(service.consumption_csv, principal, month, group)
    return Response(
        data,
        media_type="text/csv; charset=utf-8",
        headers={"Content-Disposition": f'attachment; filename="malzeme-tuketimi-{month or "bu-ay"}.csv"'},
    )
