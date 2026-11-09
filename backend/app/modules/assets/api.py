from datetime import date, datetime
from typing import Annotated

from fastapi import APIRouter, Depends, HTTPException, Request, Response, status
from pydantic import BaseModel, Field

from app.core.security import CurrentPrincipal
from app.modules.assets.service import Asset, AssetDetail, AssetError, AssetService, AssetView
from app.modules.workorders.api import WorkOrderOut
from app.modules.workorders.service import WorkOrderError

router = APIRouter(prefix="/v1", tags=["assets"])
_service: AssetService | None = None


def set_asset_service(service: AssetService) -> None:
    global _service
    _service = service


def get_service() -> AssetService:
    if _service is None:
        raise RuntimeError("AssetService not configured")
    return _service


Service = Annotated[AssetService, Depends(get_service)]
_STATUS = {"plan_limit": 402, "forbidden": 403, "not_found": 404, "invalid": 422, "conflict": 409}


def _fail(e: AssetError | WorkOrderError) -> HTTPException:
    return HTTPException(_STATUS.get(e.code, 400), {"code": e.code, "message": str(e)})


class AssetIn(BaseModel):
    name: str = Field(min_length=1, max_length=120)
    category: str = Field(min_length=1, max_length=60)
    status: str = "active"
    serial: str | None = Field(default=None, max_length=80)
    model: str | None = Field(default=None, max_length=120)
    address: str = Field(default="", max_length=300)
    region: str | None = Field(default=None, max_length=80)
    installed_at: date | None = None
    warranty_until: date | None = None
    maintenance_interval_months: int | None = None
    next_maintenance_at: date | None = None


class AssetOut(BaseModel):
    id: str
    code: str
    name: str
    category: str
    status: str
    serial: str | None
    model: str | None
    address: str
    region: str | None
    installed_at: date | None
    warranty_until: date | None
    maintenance_interval_months: int | None
    next_maintenance_at: date | None
    last_maintenance_at: date | None
    last_maintenance_work_order_id: str | None
    pending_maintenance_work_order_id: str | None
    updated_at: datetime | None
    maintenance: str = "none"  # ok | due (within 14 days) | overdue | none
    open_work_orders: int = 0

    @classmethod
    def of(cls, a: Asset, view: AssetView | None = None) -> "AssetOut":
        fields = {k: getattr(a, k) for k in cls.model_fields if hasattr(a, k)}
        if view:
            fields.update(maintenance=view.maintenance, open_work_orders=view.open_work_orders)
        return cls(**fields)


class AssetDetailOut(BaseModel):
    asset: AssetOut
    work_orders: list[WorkOrderOut]

    @classmethod
    def of(cls, d: AssetDetail) -> "AssetDetailOut":
        return cls(
            asset=AssetOut.of(d.view.asset, d.view), work_orders=[WorkOrderOut.of(w) for w in d.work_orders]
        )


class CategoriesModel(BaseModel):
    categories: list[str]


class FaultIn(BaseModel):
    description: str = Field(min_length=1, max_length=2000)
    urgent: bool = False


@router.get("/assets", response_model=list[AssetOut])
def list_assets(principal: CurrentPrincipal, service: Service):
    """Every asset with its maintenance state and open work order count (clients filter and search)."""
    try:
        return [AssetOut.of(v.asset, v) for v in service.list(principal)]
    except AssetError as e:
        raise _fail(e) from e


@router.post("/assets", response_model=AssetOut, status_code=status.HTTP_201_CREATED)
def create_asset(body: AssetIn, principal: CurrentPrincipal, service: Service):
    try:
        return AssetOut.of(service.create(principal, body.model_dump()))
    except AssetError as e:
        raise _fail(e) from e


@router.get("/assets/by-code/{code}", response_model=AssetDetailOut)
def asset_by_code(code: str, principal: CurrentPrincipal, service: Service):
    """QR scan: `A-7QK2M` or `fieldos:asset:A-7QK2M`."""
    try:
        return AssetDetailOut.of(service.by_code(principal, code))
    except AssetError as e:
        raise _fail(e) from e


@router.get("/assets/{asset_id}", response_model=AssetDetailOut)
def get_asset(asset_id: str, principal: CurrentPrincipal, service: Service):
    try:
        return AssetDetailOut.of(service.get(principal, asset_id))
    except AssetError as e:
        raise _fail(e) from e


@router.put("/assets/{asset_id}", response_model=AssetOut)
def update_asset(asset_id: str, body: AssetIn, principal: CurrentPrincipal, service: Service):
    try:
        return AssetOut.of(service.update(principal, asset_id, body.model_dump()))
    except AssetError as e:
        raise _fail(e) from e


@router.post(
    "/assets/{asset_id}/maintenance", response_model=WorkOrderOut, status_code=status.HTTP_201_CREATED
)
def open_maintenance(asset_id: str, principal: CurrentPrincipal, service: Service):
    try:
        return WorkOrderOut.of(service.open_maintenance(principal, asset_id))
    except (AssetError, WorkOrderError) as e:
        raise _fail(e) from e


@router.post("/assets/{asset_id}/faults", response_model=WorkOrderOut, status_code=status.HTTP_201_CREATED)
def report_fault(asset_id: str, body: FaultIn, principal: CurrentPrincipal, service: Service):
    try:
        return WorkOrderOut.of(service.report_fault(principal, asset_id, body.description, body.urgent))
    except (AssetError, WorkOrderError) as e:
        raise _fail(e) from e


@router.get("/asset-categories", response_model=CategoriesModel)
def get_categories(principal: CurrentPrincipal, service: Service):
    try:
        return CategoriesModel(categories=service.categories(principal))
    except AssetError as e:
        raise _fail(e) from e


@router.put("/asset-categories", response_model=CategoriesModel)
def put_categories(body: CategoriesModel, principal: CurrentPrincipal, service: Service):
    try:
        return CategoriesModel(categories=service.set_categories(principal, body.categories))
    except AssetError as e:
        raise _fail(e) from e


class AssetFileOut(BaseModel):
    id: str
    name: str
    kind: str  # photo | pdf
    size: int
    uploaded_by_name: str
    uploaded_at: datetime

    @classmethod
    def of(cls, f) -> "AssetFileOut":
        return cls(
            id=f.id,
            name=f.name,
            kind=f.kind,
            size=f.size,
            uploaded_by_name=f.uploaded_by_name,
            uploaded_at=f.uploaded_at,
        )


@router.get("/assets/{asset_id}/files", response_model=list[AssetFileOut])
def list_files(asset_id: str, principal: CurrentPrincipal, service: Service):
    try:
        return [AssetFileOut.of(f) for f in service.list_files(principal, asset_id)]
    except AssetError as e:
        raise _fail(e) from e


@router.post("/assets/{asset_id}/files", response_model=AssetFileOut, status_code=status.HTTP_201_CREATED)
async def add_file(
    asset_id: str, request: Request, principal: CurrentPrincipal, service: Service, name: str = ""
):
    """Raw body: image/jpeg, image/png (anyone who may see the asset) or application/pdf (managers)."""
    content_type = request.headers.get("content-type", "").split(";")[0].strip().lower()
    data = await request.body()
    try:
        return AssetFileOut.of(service.add_file(principal, asset_id, data, content_type, name))
    except AssetError as e:
        raise _fail(e) from e


@router.get("/assets/{asset_id}/files/{file_id}")
def get_file(asset_id: str, file_id: str, principal: CurrentPrincipal, service: Service):
    try:
        meta, data, content_type = service.file(principal, asset_id, file_id)
    except AssetError as e:
        raise _fail(e) from e
    disposition = (
        "inline"
        if meta.kind == "photo"
        else f'attachment; filename="{meta.name.encode("ascii", "ignore").decode() or "belge.pdf"}"'
    )
    return Response(
        data,
        media_type=content_type,
        headers={"Cache-Control": "private, max-age=86400", "Content-Disposition": disposition},
    )


@router.delete("/assets/{asset_id}/files/{file_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_file(asset_id: str, file_id: str, principal: CurrentPrincipal, service: Service):
    try:
        service.delete_file(principal, asset_id, file_id)
    except AssetError as e:
        raise _fail(e) from e
