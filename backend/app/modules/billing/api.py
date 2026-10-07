from datetime import datetime
from typing import Annotated

from fastapi import APIRouter, Depends, Header, HTTPException, Request, status
from fastapi.concurrency import run_in_threadpool
from pydantic import BaseModel

from app.core.security import CurrentPrincipal
from app.modules.billing.service import PAID, PLANS, BillingError, BillingService, Overview

router = APIRouter(prefix="/v1/billing", tags=["billing"])
_service: BillingService | None = None


def set_billing_service(service: BillingService) -> None:
    global _service
    _service = service


def get_service() -> BillingService:
    if _service is None:
        raise RuntimeError("BillingService not configured")
    return _service


Service = Annotated[BillingService, Depends(get_service)]
_STATUS = {
    "forbidden": 403,
    "not_found": 404,
    "invalid": 422,
    "conflict": 409,
    "unavailable": 503,
    "provider": 502,
    "signature": 400,
}


def _fail(e: BillingError) -> HTTPException:
    return HTTPException(_STATUS.get(e.code, 400), {"code": e.code, "message": str(e)})


class PlanOut(BaseModel):
    id: str
    price_minor: int
    currency: str
    users: int | None
    assets: int | None
    ai_daily: int


class BillingOut(BaseModel):
    plan: str
    status: str | None
    trial_ends_at: datetime | None
    period_end: datetime | None
    cancel_at_period_end: bool
    has_payment_method: bool
    read_only: bool
    configured: bool
    test_mode: bool
    users: int
    assets: int
    ai_today: int
    limits: PlanOut
    plans: list[PlanOut]

    @classmethod
    def of(cls, o: Overview) -> "BillingOut":
        a = o.account
        return cls(
            plan=a.plan,
            status=a.status,
            trial_ends_at=a.trial_ends_at,
            period_end=a.period_end,
            cancel_at_period_end=a.cancel_at_period_end,
            has_payment_method=bool(a.customer_id),
            read_only=o.read_only,
            configured=o.configured,
            test_mode=True,
            users=o.users,
            assets=o.assets,
            ai_today=o.ai_today,
            limits=_plan(a.plan),
            plans=[_plan(p) for p in PAID],
        )


def _plan(plan_id: str) -> PlanOut:
    p = PLANS.get(plan_id, PLANS["trial"])
    return PlanOut(
        id=p.id,
        price_minor=p.price_minor,
        currency="TRY",
        users=p.users,
        assets=p.assets,
        ai_daily=p.ai_daily,
    )


class CheckoutIn(BaseModel):
    plan: str


class UrlOut(BaseModel):
    url: str | None


@router.get("", response_model=BillingOut)
def overview(principal: CurrentPrincipal, service: Service):
    try:
        return BillingOut.of(service.overview(principal))
    except BillingError as e:
        raise _fail(e) from e


@router.post("/checkout", response_model=UrlOut)
def checkout(body: CheckoutIn, principal: CurrentPrincipal, service: Service):
    """`url` is the Stripe Checkout page; null when a running subscription was switched in place."""
    try:
        return UrlOut(url=service.checkout(principal, body.plan))
    except BillingError as e:
        raise _fail(e) from e


@router.post("/portal", response_model=UrlOut)
def portal(principal: CurrentPrincipal, service: Service):
    try:
        return UrlOut(url=service.portal(principal))
    except BillingError as e:
        raise _fail(e) from e


@router.post("/webhook", status_code=status.HTTP_204_NO_CONTENT)
async def webhook(
    request: Request,
    service: Service,
    stripe_signature: Annotated[str, Header(alias="Stripe-Signature")] = "",
):
    """Called by Stripe only; authenticated by the signature, not a Firebase token."""
    payload = await request.body()
    try:
        await run_in_threadpool(service.handle_webhook, payload, stripe_signature)
    except BillingError as e:
        raise _fail(e) from e
