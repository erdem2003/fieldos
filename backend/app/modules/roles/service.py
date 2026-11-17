"""Company roles (Figma: Ayarlar · Roller / Rol düzenle).

Roles are stored per company in organizations/{orgId}/roles/{roleId}. The owner role
(`company_admin`, "Şirket sahibi") is built in: every permission, never stored, never edited.
Ids of the historic built-in roles resolve to their presets until the company stores its own copy.
"""

from __future__ import annotations

import re
import threading
import time
import uuid
from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import UTC, datetime
from typing import Protocol

from app.core.permissions import (
    APPS,
    CATALOG,
    CUSTOMER_APP,
    EXAMPLE_ROLE_IDS,
    OWNER_ROLE_ID,
    PRESETS,
    covers,
    everything,
    normalize,
)
from app.core.security import Principal, ResolvedRole

_COLOR = re.compile(r"^[0-9A-Fa-f]{6}$")
MAX_ROLES = 50


class RoleError(Exception):
    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code


@dataclass
class CompanyRole:
    id: str
    organization_id: str
    name: str
    description: str
    color: str
    app: str
    grants: dict[str, str | None] = field(default_factory=dict)
    system: bool = False
    updated_at: datetime | None = None

    def resolved(self) -> ResolvedRole:
        return ResolvedRole(self.id, self.name, self.app, dict(self.grants), self.system)


@dataclass
class RoleView:
    role: CompanyRole
    members: int


class RoleRepository(Protocol):
    def list(self, org_id: str) -> list[CompanyRole]: ...

    def save(self, role: CompanyRole) -> None: ...

    def delete(self, org_id: str, role_id: str) -> None: ...


class InMemoryRoleRepository:
    def __init__(self) -> None:
        self.items: dict[str, dict[str, CompanyRole]] = {}

    def list(self, org_id: str) -> list[CompanyRole]:
        return list(self.items.get(org_id, {}).values())

    def save(self, role: CompanyRole) -> None:
        self.items.setdefault(role.organization_id, {})[role.id] = role

    def delete(self, org_id: str, role_id: str) -> None:
        self.items.get(org_id, {}).pop(role_id, None)


class FirestoreRoleRepository:
    def __init__(self, db) -> None:
        self.db = db

    def _col(self, org_id: str):
        return self.db.collection("organizations").document(org_id).collection("roles")

    def list(self, org_id: str) -> list[CompanyRole]:
        out = []
        for d in self._col(org_id).stream():
            v = d.to_dict()
            out.append(
                CompanyRole(
                    id=d.id,
                    organization_id=org_id,
                    name=v.get("name", ""),
                    description=v.get("description", ""),
                    color=v.get("color", "475569"),
                    app=v.get("app", "admin"),
                    grants=normalize(v.get("grants") or {}),
                    updated_at=v.get("updatedAt"),
                )
            )
        return out

    def save(self, role: CompanyRole) -> None:
        self._col(role.organization_id).document(role.id).set(
            {
                "name": role.name,
                "description": role.description,
                "color": role.color.upper(),
                "app": role.app,
                "grants": role.grants,
                "updatedAt": role.updated_at,
            }
        )

    def delete(self, org_id: str, role_id: str) -> None:
        self._col(org_id).document(role_id).delete()


def owner_role(org_id: str) -> CompanyRole:
    p = PRESETS[OWNER_ROLE_ID]
    return CompanyRole(
        OWNER_ROLE_ID, org_id, p.name, p.description, p.color, p.app, everything(), system=True
    )


def preset_role(org_id: str, role_id: str) -> CompanyRole:
    p = PRESETS[role_id]
    return CompanyRole(p.id, org_id, p.name, p.description, p.color, p.app, dict(p.grants))


class RoleService:
    def __init__(
        self,
        repo: RoleRepository,
        members: Callable[[str], dict[str, str]],
        now: Callable[[], datetime] = lambda: datetime.now(UTC),
        cache_seconds: float = 30,
    ) -> None:
        self.repo = repo
        self.members = members  # org id -> {uid: role id} of active members
        self.now = now
        # Set by the app: change log writer (principal, action, kind, target, details).
        self.audit: Callable[..., None] | None = None
        self._ttl = cache_seconds
        self._lock = threading.Lock()
        self._cache: dict[str, tuple[float, dict[str, CompanyRole]]] = {}

    # ---- resolution (every authenticated request) ----------------------------------------------

    def _stored(self, org_id: str) -> dict[str, CompanyRole]:
        now = time.monotonic()
        with self._lock:
            hit = self._cache.get(org_id)
        if hit and now - hit[0] < self._ttl:
            return hit[1]
        roles = {r.id: r for r in self.repo.list(org_id) if r.id != OWNER_ROLE_ID}
        with self._lock:
            self._cache[org_id] = (now, roles)
        return roles

    def forget(self, org_id: str) -> None:
        with self._lock:
            self._cache.pop(org_id, None)

    def role(self, org_id: str, role_id: str) -> CompanyRole | None:
        if role_id == OWNER_ROLE_ID:
            return owner_role(org_id)
        stored = self._stored(org_id).get(role_id)
        if stored is not None:
            return stored
        return preset_role(org_id, role_id) if role_id in PRESETS else None

    def resolve(self, org_id: str, role_id: str) -> ResolvedRole | None:
        role = self.role(org_id, role_id)
        return role.resolved() if role else None

    # ---- queries -------------------------------------------------------------------------------

    def list(self, principal: Principal) -> list[RoleView]:
        """Owner first, then by name. Historic built-in roles still held by someone are listed (and
        stored) even if the company never saved them, so they can be edited like any other."""
        org_id = self._member(principal)
        stored = self._stored(org_id)
        counts: dict[str, int] = {}
        for role_id in self.members(org_id).values():
            counts[role_id] = counts.get(role_id, 0) + 1
        missing = [rid for rid in counts if rid != OWNER_ROLE_ID and rid not in stored and rid in PRESETS]
        for rid in missing:
            role = preset_role(org_id, rid)
            role.updated_at = self.now()
            self.repo.save(role)
        if missing:
            self.forget(org_id)
            stored = self._stored(org_id)
        roles = [owner_role(org_id), *sorted(stored.values(), key=lambda r: r.name.lower())]
        return [RoleView(r, counts.get(r.id, 0)) for r in roles]

    @staticmethod
    def catalog() -> list[dict]:
        return [{"key": p.key, "group": p.group, "scoped": p.scoped} for p in CATALOG]

    # ---- changes -------------------------------------------------------------------------------

    def create(
        self, principal: Principal, *, name: str, description: str, color: str, app: str, grants: dict
    ) -> CompanyRole:
        org_id = self._manager(principal)
        if len(self._stored(org_id)) >= MAX_ROLES:
            raise RoleError("invalid", f"At most {MAX_ROLES} roles")
        role = CompanyRole(uuid.uuid4().hex, org_id, "", "", "", app)
        self._apply(principal, role, name, description, color, app, grants)
        self.repo.save(role)
        self.forget(org_id)
        self._log(principal, "role.created", role.name, {"permissions": len(role.grants), "app": role.app})
        return role

    def update(
        self,
        principal: Principal,
        role_id: str,
        *,
        name: str,
        description: str,
        color: str,
        app: str,
        grants: dict,
    ) -> CompanyRole:
        org_id = self._manager(principal)
        role = self._editable(org_id, role_id)
        before = dict(role.grants)
        old_name = role.name
        self._apply(principal, role, name, description, color, app, grants)
        self.repo.save(role)
        self.forget(org_id)
        added = sorted(k for k in role.grants if k not in before or before[k] != role.grants[k])
        removed = sorted(k for k in before if k not in role.grants)
        details = {"added": added, "removed": removed}
        if old_name != role.name:
            details["renamed_from"] = old_name
        self._log(principal, "role.updated", role.name, details)
        return role

    def delete(self, principal: Principal, role_id: str) -> None:
        org_id = self._manager(principal)
        role = self._editable(org_id, role_id)
        if any(rid == role_id for rid in self.members(org_id).values()):
            raise RoleError("conflict", "Move the people in this role to another role first")
        self.repo.delete(org_id, role_id)
        self.forget(org_id)
        self._log(principal, "role.deleted", role.name, {})

    def add_examples(self, principal: Principal) -> list[CompanyRole]:
        """ "Örnek rollerle başla": the built-in examples the company does not have yet."""
        org_id = self._manager(principal)
        stored = self._stored(org_id)
        names = {r.name.lower() for r in stored.values()}
        added = []
        for rid in EXAMPLE_ROLE_IDS:
            role = preset_role(org_id, rid)
            if rid in stored or role.name.lower() in names:
                continue
            role.updated_at = self.now()
            self.repo.save(role)
            added.append(role)
        self.forget(org_id)
        if added:
            self._log(principal, "role.examples", "", {"roles": [r.name for r in added]})
        return added

    # ---- helpers -------------------------------------------------------------------------------

    @staticmethod
    def _member(principal: Principal) -> str:
        org_id = principal.require_organization()
        if principal.app == CUSTOMER_APP:
            raise RoleError("forbidden", "Customers do not see roles")
        return org_id

    @staticmethod
    def _manager(principal: Principal) -> str:
        org_id = principal.require_organization()
        if not principal.can("roles.manage"):
            raise RoleError("forbidden", "Role cannot manage roles")
        return org_id

    def _editable(self, org_id: str, role_id: str) -> CompanyRole:
        if role_id == OWNER_ROLE_ID:
            raise RoleError("forbidden", "The owner role cannot be changed")
        role = self.role(org_id, role_id)
        if role is None:
            raise RoleError("not_found", "Role not found")
        return role

    def _apply(
        self,
        principal: Principal,
        role: CompanyRole,
        name: str,
        description: str,
        color: str,
        app: str,
        grants: dict,
    ) -> None:
        name = " ".join(name.split())
        if not 1 <= len(name) <= 40:
            raise RoleError("invalid", "Name must be 1–40 characters")
        taken = {
            r.name.lower()
            for r in [owner_role(role.organization_id), *self._stored(role.organization_id).values()]
            if r.id != role.id
        }
        if name.lower() in taken:
            raise RoleError("conflict", "A role with this name exists")
        if not _COLOR.match(color or ""):
            raise RoleError("invalid", "Color must be a 6-digit hex value")
        if app not in APPS:
            raise RoleError("invalid", "Unknown app")
        clean = {} if app == CUSTOMER_APP else normalize(grants or {})
        if not principal.is_owner and not covers(principal.grants or {}, clean):
            # Nobody builds a role stronger than their own (then assigns it to themselves).
            raise RoleError("forbidden", "A role cannot have permissions you do not have")
        role.name = name
        role.description = " ".join((description or "").split())[:120]
        role.color = color.upper()
        role.app = app
        role.grants = clean
        role.updated_at = self.now()

    def _log(self, principal: Principal, action: str, target: str, details: dict) -> None:
        if self.audit:
            self.audit(principal, action, "role", target=target, details=details)
