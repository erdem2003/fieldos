"""Platform administration (Figma: Süper Admin) — for the platform owner only (role super_admin).

The super admin sees every company as numbers and account state: plan, user / work / asset counts,
last activity; can suspend or reopen a company and change its plan. Work orders, messages, photos and
locations of companies are never exposed here.

Firestore: `organizations/{orgId}` gains `suspended` (bool) and `plan` (trial | starter | pro | enterprise).
A suspended company's users are refused by the API (see core.security.set_suspension_check).
"""

from __future__ import annotations

import time
from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import datetime
from typing import Protocol

from app.core.security import Principal, Role

PLANS = ("trial", "starter", "pro", "enterprise")


class PlatformError(Exception):
    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code


@dataclass
class OrgSummary:
    id: str
    name: str
    sector: str | None = None
    team_size: str | None = None
    created_at: datetime | None = None
    admin_email: str | None = None
    plan: str = "trial"
    suspended: bool = False
    users: int = 0
    open_work_orders: int = 0
    assets: int = 0
    last_activity: datetime | None = None
    ai_questions_today: int | None = None


@dataclass
class HealthCheck:
    name: str  # api | firestore | auth | push | live | ai
    ok: bool
    state: str  # ok | warning | not_configured | down
    detail: str = ""
    extra: dict = field(default_factory=dict)


class PlatformRepository(Protocol):
    def organizations(self) -> list[OrgSummary]: ...
    def organization(self, org_id: str) -> OrgSummary | None: ...
    def set_suspended(self, org_id: str, suspended: bool) -> None: ...
    def set_plan(self, org_id: str, plan: str) -> None: ...
    def is_suspended(self, org_id: str) -> bool: ...
    def ping(self) -> None: ...


class SuspensionCache:
    """Per-instance answer to "is this company suspended?", refreshed every [ttl_seconds]."""

    def __init__(self, repo: PlatformRepository, ttl_seconds: float = 60) -> None:
        self.repo = repo
        self.ttl = ttl_seconds
        self._cache: dict[str, tuple[float, bool]] = {}

    def __call__(self, org_id: str) -> bool:
        now = time.monotonic()
        hit = self._cache.get(org_id)
        if hit and now - hit[0] < self.ttl:
            return hit[1]
        try:
            value = self.repo.is_suspended(org_id)
        except Exception:  # noqa: BLE001 - never lock everyone out because the check itself failed
            value = hit[1] if hit else False
        self._cache[org_id] = (now, value)
        return value

    def forget(self, org_id: str) -> None:
        self._cache.pop(org_id, None)


class PlatformService:
    def __init__(
        self,
        repo: PlatformRepository,
        suspension: SuspensionCache | None = None,
        checks: list[Callable[[], HealthCheck]] | None = None,
    ) -> None:
        self.repo = repo
        self.suspension = suspension
        self.checks = checks or []

    def organizations(self, principal: Principal) -> list[OrgSummary]:
        self._owner(principal)
        return sorted(self.repo.organizations(), key=lambda o: o.name.lower())

    def organization(self, principal: Principal, org_id: str) -> OrgSummary:
        self._owner(principal)
        org = self.repo.organization(org_id)
        if org is None:
            raise PlatformError("not_found", "Organization not found")
        return org

    def set_suspended(self, principal: Principal, org_id: str, suspended: bool) -> OrgSummary:
        self.organization(principal, org_id)
        self.repo.set_suspended(org_id, suspended)
        if self.suspension:
            self.suspension.forget(org_id)
        return self.organization(principal, org_id)

    def set_plan(self, principal: Principal, org_id: str, plan: str) -> OrgSummary:
        self.organization(principal, org_id)
        if plan not in PLANS:
            raise PlatformError("invalid", "Unknown plan")
        self.repo.set_plan(org_id, plan)
        return self.organization(principal, org_id)

    def health(self, principal: Principal) -> list[HealthCheck]:
        self._owner(principal)
        out = [HealthCheck("api", True, "ok", "")]
        for check in self.checks:
            try:
                out.append(check())
            except Exception as e:  # noqa: BLE001 - a failing probe is itself the result
                out.append(HealthCheck(getattr(check, "name", "unknown"), False, "down", str(e)[:200]))
        return out

    @staticmethod
    def _owner(principal: Principal) -> None:
        if principal.role != Role.SUPER_ADMIN:
            raise PlatformError("forbidden", "Platform administration is for the platform owner")
