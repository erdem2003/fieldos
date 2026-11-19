"""Permission catalog and the built-in role presets.

Every company defines its own roles (Settings > Roles); a role is a set of permissions, some of them
with a scope. The backend checks permissions, never role names.

Role ids of the built-in presets are the historic role values (company_admin, operations_manager,
...). Users created before custom roles keep their `role` claim and resolve to the preset with the
same id, so nothing had to be migrated in Firebase Auth. `company_admin` is the system role
"Şirket sahibi": every permission, cannot be edited or deleted, at least one active holder.
"""

from collections.abc import Mapping
from dataclasses import dataclass, field

# Scope of a scoped permission: the whole company, the teams the person belongs to / leads, or only
# what is assigned to the person.
ALL, TEAM, OWN = "all", "team", "own"
SCOPES = (ALL, TEAM, OWN)

# Which app a role's members get: the management panel, the field app or the customer portal.
ADMIN_APP, FIELD_APP, CUSTOMER_APP = "admin", "field", "customer"
APPS = (ADMIN_APP, FIELD_APP, CUSTOMER_APP)

OWNER_ROLE_ID = "company_admin"


@dataclass(frozen=True)
class Permission:
    key: str
    group: str
    scoped: bool = False


CATALOG: tuple[Permission, ...] = (
    # Employees and accounts
    Permission("employees.view", "employees", scoped=True),
    Permission("employees.invite", "employees"),
    Permission("employees.freeze", "employees"),
    Permission("employees.position", "employees"),
    Permission("employees.assign_role", "employees"),
    Permission("employees.contact", "employees", scoped=True),
    Permission("employees.sensitive", "employees"),
    # Roles and the audit log
    Permission("roles.manage", "roles"),
    Permission("audit.view", "roles"),
    # Teams
    Permission("teams.view", "teams"),
    Permission("teams.manage", "teams"),
    Permission("teams.members", "teams"),
    # Work orders
    Permission("workorders.view", "workorders", scoped=True),
    Permission("workorders.create", "workorders"),
    Permission("workorders.assign", "workorders"),
    Permission("workorders.approve", "workorders"),
    Permission("workorders.cancel", "workorders"),
    Permission("workorders.work", "workorders"),
    Permission("workorders.report", "workorders"),
    # Equipment, checklists, vehicles
    Permission("assets.view", "assets"),
    Permission("assets.manage", "assets"),
    Permission("checklists.manage", "assets"),
    Permission("vehicles.view", "vehicles"),
    Permission("vehicles.manage", "vehicles"),
    # Map and location
    Permission("location.view", "map", scoped=True),
    Permission("location.share", "map"),
    # Messages
    Permission("messages.use", "messages"),
    Permission("messages.all", "messages"),
    # Dashboard and reports
    Permission("dashboard.view", "reports", scoped=True),
    Permission("reports.view", "reports", scoped=True),
    Permission("reports.schedule", "reports"),
    # Warehouse and stock (Figma: Depo ve stok)
    Permission("stock.view", "stock", scoped=True),
    Permission("stock.manage", "stock"),
    Permission("stock.request", "stock"),
    Permission("stock.approve", "stock"),
    Permission("stock.use", "stock"),
    Permission("stock.count", "stock"),
    # Settings and subscription
    Permission("settings.org", "settings"),
    Permission("billing.manage", "settings"),
    # AI assistant
    Permission("assistant.use", "assistant"),
)

BY_KEY: dict[str, Permission] = {p.key: p for p in CATALOG}

# key -> scope (scoped permissions) or None (plain permissions)
Grants = Mapping[str, str | None]


def normalize(grants: Mapping[str, str | None]) -> dict[str, str | None]:
    """Known keys only; scoped permissions get a valid scope (default: all), plain ones None."""
    out: dict[str, str | None] = {}
    for key, scope in grants.items():
        p = BY_KEY.get(key)
        if p is None:
            continue
        out[key] = (scope if scope in SCOPES else ALL) if p.scoped else None
    return out


def everything() -> dict[str, str | None]:
    return {p.key: (ALL if p.scoped else None) for p in CATALOG}


_SCOPE_RANK = {OWN: 0, TEAM: 1, ALL: 2}
# Duties that give no power over anyone else; handing them out needs no matching permission.
DUTIES = frozenset({"location.share", "stock.use", "stock.request"})


def covers(holder: Grants, wanted: Grants) -> bool:
    """True when [holder] has every permission of [wanted] with at least as wide a scope.

    Used so nobody hands out more than they have (inviting or assigning a role). Duties are skipped:
    an operations manager who does not share a location may still add field technicians who do."""
    for key, scope in wanted.items():
        if key in DUTIES:
            continue
        if key not in holder:
            return False
        if scope is not None and _SCOPE_RANK.get(holder[key] or ALL, 2) < _SCOPE_RANK.get(scope, 2):
            return False
    return True


@dataclass(frozen=True)
class RolePreset:
    id: str
    name: str
    description: str
    color: str
    app: str
    grants: dict[str, str | None] = field(default_factory=dict)


_SUPERVISE = {
    "employees.view": ALL,
    "teams.view": None,
    "workorders.create": None,
    "workorders.assign": None,
    "workorders.approve": None,
    "workorders.cancel": None,
    "workorders.work": None,
    "workorders.report": None,
    "assets.view": None,
    "vehicles.view": None,
    "messages.use": None,
    "assistant.use": None,
}

# The roles every company had before custom roles; ids are the historic role claim values.
PRESETS: dict[str, RolePreset] = {
    OWNER_ROLE_ID: RolePreset(
        OWNER_ROLE_ID, "Şirket sahibi", "Tüm yetkiler", "1D3B5C", ADMIN_APP, everything()
    ),
    "operations_manager": RolePreset(
        "operations_manager",
        "Operasyon Müdürü",
        "İş emirleri, ekipler, onaylar",
        "0F766E",
        ADMIN_APP,
        {
            **_SUPERVISE,
            "employees.invite": None,
            "employees.position": None,
            "employees.contact": ALL,
            "teams.manage": None,
            "teams.members": None,
            "stock.view": ALL,
            "stock.manage": None,
            "stock.approve": None,
            "stock.count": None,
            "workorders.view": ALL,
            "assets.manage": None,
            "checklists.manage": None,
            "vehicles.manage": None,
            "location.view": ALL,
            "messages.all": None,
            "dashboard.view": ALL,
            "reports.view": ALL,
            "reports.schedule": None,
        },
    ),
    "team_leader": RolePreset(
        "team_leader",
        "Ekip Lideri",
        "Kendi ekibinin işleri",
        "0891B2",
        # Leaders have always had the management panel on the web (their team's board and map).
        ADMIN_APP,
        {
            **_SUPERVISE,
            "employees.contact": TEAM,
            "stock.view": TEAM,
            "stock.request": None,
            "stock.use": None,
            "workorders.view": TEAM,
            "location.view": TEAM,
            "location.share": None,
            "dashboard.view": TEAM,
            "reports.view": TEAM,
        },
    ),
    "field_technician": RolePreset(
        "field_technician",
        "Saha Teknisyeni",
        "Atanan işler",
        "475569",
        FIELD_APP,
        {
            "employees.view": ALL,
            "teams.view": None,
            "workorders.view": OWN,
            "stock.view": OWN,
            "stock.request": None,
            "stock.use": None,
            "workorders.work": None,
            "workorders.report": None,
            "assets.view": None,
            "vehicles.view": None,
            "location.share": None,
            "messages.use": None,
        },
    ),
    "customer": RolePreset(
        "customer",
        "Müşteri",
        "Arıza bildirir, talebini izler",
        "BE185D",
        # The customer portal comes with the app type, not with a permission.
        CUSTOMER_APP,
        {},
    ),
}

# "Örnek rollerle başla" adds these to a new company (the owner role always exists).
EXAMPLE_ROLE_IDS = ("operations_manager", "team_leader", "field_technician", "customer")
