"""Read-only tools the assistant may call. Each one goes through the regular services with the
asking user's principal, so organization scoping and role rules are the same as in the app.
Results are compact JSON-able dicts; long lists are cut to keep the model prompt small."""

from __future__ import annotations

from collections.abc import Callable
from dataclasses import dataclass
from datetime import date, datetime, timedelta
from typing import Any

from app.core.security import Principal
from app.modules.assets.service import AssetService
from app.modules.reports.service import ReportService
from app.modules.vehicles.service import VehicleService
from app.modules.workforce.service import WorkforceService
from app.modules.workorders.domain import Priority, WorkOrder, WorkOrderStatus
from app.modules.workorders.repository import WorkOrderQuery
from app.modules.workorders.service import OPEN_STATUSES, SLA_RISK_WINDOW, WorkOrderService

MAX_ITEMS = 40
S = WorkOrderStatus

# OpenAI function definitions (JSON schema). Descriptions are part of the prompt.
SPECS: list[dict] = [
    {
        "name": "work_orders",
        "description": "Work orders of the organization. scope: open (not completed or cancelled), "
        "overdue (open and past SLA), sla_risk (open, SLA within 2 hours), completed (completed in the "
        "last `days` days). Optional filters by region, team name and priority.",
        "parameters": {
            "type": "object",
            "properties": {
                "scope": {"type": "string", "enum": ["open", "overdue", "sla_risk", "completed"]},
                "days": {"type": "integer", "minimum": 1, "maximum": 90},
                "region": {"type": "string"},
                "team": {"type": "string"},
                "priority": {"type": "string", "enum": [p.value for p in Priority]},
            },
            "required": ["scope"],
        },
    },
    {
        "name": "teams",
        "description": "Teams with region, members, open work count and how many members are in the "
        "field, available, off shift or on leave right now.",
        "parameters": {"type": "object", "properties": {}},
    },
    {
        "name": "people",
        "description": "Employees with role, team, current presence (in_field, available, off_shift, "
        "on_leave, sick) and active work order count.",
        "parameters": {"type": "object", "properties": {}},
    },
    {
        "name": "assets",
        "description": "Equipment. filter: maintenance_due (within 14 days), maintenance_overdue, "
        "faulty, all.",
        "parameters": {
            "type": "object",
            "properties": {
                "filter": {
                    "type": "string",
                    "enum": ["maintenance_due", "maintenance_overdue", "faulty", "all"],
                }
            },
            "required": ["filter"],
        },
    },
    {
        "name": "vehicles",
        "description": "Vehicles with team and the nearest inspection / insurance / service date. "
        "filter: due (within 30 days), overdue, all.",
        "parameters": {
            "type": "object",
            "properties": {"filter": {"type": "string", "enum": ["due", "overdue", "all"]}},
            "required": ["filter"],
        },
    },
    {
        "name": "performance",
        "description": "Performance between two dates (inclusive, yyyy-MM-dd, organization time zone): "
        "opened / completed counts, SLA met %, average response and completion minutes, per team and "
        "per person.",
        "parameters": {
            "type": "object",
            "properties": {"from": {"type": "string"}, "to": {"type": "string"}},
            "required": ["from", "to"],
        },
    },
]


@dataclass
class ToolResult:
    data: Any
    work_orders: list[WorkOrder]


class AssistantTools:
    def __init__(
        self,
        work_orders: WorkOrderService,
        workforce: WorkforceService,
        assets: AssetService,
        vehicles: VehicleService,
        reports: ReportService,
        now: Callable[[], datetime],
    ) -> None:
        self.work_orders = work_orders
        self.workforce = workforce
        self.assets = assets
        self.vehicles = vehicles
        self.reports = reports
        self.now = now

    def call(self, principal: Principal, name: str, args: dict) -> ToolResult:
        handler = getattr(self, "_" + name, None)
        if name not in {s["name"] for s in SPECS} or handler is None:
            return ToolResult({"error": f"unknown tool {name}"}, [])
        try:
            return handler(principal, args)
        except Exception as e:  # noqa: BLE001 - the model gets the error text and can answer around it
            return ToolResult({"error": str(e) or e.__class__.__name__}, [])

    # ---- tools --------------------------------------------------------------------------------

    def _work_orders(self, principal: Principal, args: dict) -> ToolResult:
        scope = args.get("scope", "open")
        now = self.now()
        statuses = [S.COMPLETED] if scope == "completed" else sorted(OPEN_STATUSES)
        items, _ = self.work_orders.list(principal, WorkOrderQuery(statuses=statuses, limit=300))
        teams = self._team_names(principal)
        region = (args.get("region") or "").strip().lower()
        team = (args.get("team") or "").strip().lower()
        priority = args.get("priority")
        since = now - timedelta(days=int(args.get("days") or 7))

        def keep(w: WorkOrder) -> bool:
            if scope == "overdue" and w.sla_due_at >= now:
                return False
            if scope == "sla_risk" and not now <= w.sla_due_at <= now + SLA_RISK_WINDOW:
                return False
            if scope == "completed" and (w.completed_at is None or w.completed_at < since):
                return False
            if (
                region
                and region not in (w.location.region or "").lower()
                and region not in w.location.address.lower()
            ):
                return False
            if team and team not in teams.get(w.team_id or "", "").lower():
                return False
            return not priority or w.priority == priority

        picked = sorted((w for w in items if keep(w)), key=lambda w: w.sla_due_at)
        rows = [
            {
                "number": w.number,
                "title": w.title,
                "status": w.status.value,
                "priority": w.priority.value,
                "team": teams.get(w.team_id or "") or None,
                "region": w.location.region,
                "sla_due_at": w.sla_due_at.isoformat(timespec="minutes"),
                "minutes_past_sla": max(0, int((now - w.sla_due_at).total_seconds() // 60))
                if w.status in OPEN_STATUSES
                else None,
                "completed_at": w.completed_at.isoformat(timespec="minutes") if w.completed_at else None,
            }
            for w in picked[:MAX_ITEMS]
        ]
        return ToolResult({"count": len(picked), "items": rows, "truncated": len(picked) > MAX_ITEMS}, picked)

    def _teams(self, principal: Principal, args: dict) -> ToolResult:
        members = self.workforce.members(principal)
        rows = []
        for t in self.workforce.teams(principal):
            team_members = [m for m in members if m.team_id == t.id]
            presence: dict[str, int] = {}
            for m in team_members:
                presence[m.presence] = presence.get(m.presence, 0) + 1
            rows.append(
                {
                    "name": t.name,
                    "region": t.region,
                    "members": len(team_members),
                    "open_work_orders": t.active_work_orders,
                    "presence": presence,
                }
            )
        return ToolResult({"items": rows}, [])

    def _people(self, principal: Principal, args: dict) -> ToolResult:
        teams = self._team_names(principal)
        rows = [
            {
                "name": m.display_name,
                "role": m.role,
                "team": teams.get(m.team_id or "") or None,
                "presence": m.presence,
                "active_work_orders": m.active_work_orders,
            }
            for m in self.workforce.members(principal)
        ]
        return ToolResult({"count": len(rows), "items": rows[: MAX_ITEMS * 2]}, [])

    def _assets(self, principal: Principal, args: dict) -> ToolResult:
        f = args.get("filter", "all")
        views = self.assets.list(principal)
        keep = {
            "maintenance_due": lambda v: v.maintenance == "due",
            "maintenance_overdue": lambda v: v.maintenance == "overdue",
            "faulty": lambda v: v.asset.status == "faulty",
        }.get(f, lambda v: True)
        picked = [v for v in views if keep(v)]
        rows = [
            {
                "name": v.asset.name,
                "category": v.asset.category,
                "region": v.asset.region,
                "status": v.asset.status,
                "next_maintenance_at": v.asset.next_maintenance_at.isoformat()
                if v.asset.next_maintenance_at
                else None,
                "maintenance": v.maintenance,
                "open_work_orders": v.open_work_orders,
            }
            for v in picked[:MAX_ITEMS]
        ]
        return ToolResult({"count": len(picked), "items": rows, "truncated": len(picked) > MAX_ITEMS}, [])

    def _vehicles(self, principal: Principal, args: dict) -> ToolResult:
        f = args.get("filter", "all")
        picked = [v for v in self.vehicles.list(principal) if f == "all" or v.due == f]
        rows = [
            {
                "plate": v.vehicle.plate,
                "make_model": v.vehicle.make_model,
                "type": v.vehicle.type,
                "status": v.vehicle.status,
                "team": v.team_name,
                "next_due": v.next_due_kind,
                "next_due_at": v.next_due_at.isoformat() if v.next_due_at else None,
                "due": v.due,
            }
            for v in picked[:MAX_ITEMS]
        ]
        return ToolResult({"count": len(picked), "items": rows}, [])

    def _performance(self, principal: Principal, args: dict) -> ToolResult:
        start, end = date.fromisoformat(args["from"]), date.fromisoformat(args["to"])
        r = self.reports.report(principal, start, end)

        def perf(p):
            return {
                "name": p.name,
                "completed": p.completed,
                "sla_met_pct": p.sla_met_pct,
                "avg_completion_minutes": p.avg_completion_minutes,
            }

        return ToolResult(
            {
                "from": r.start.isoformat(),
                "to": r.end.isoformat(),
                "summary": r.summary.__dict__,
                "previous_period": r.previous.__dict__,
                "teams": [perf(p) for p in r.teams[:MAX_ITEMS]],
                "people": [perf(p) for p in r.people[:MAX_ITEMS]],
                "overdue_open": len(r.overdue),
            },
            list(r.overdue),
        )

    def _team_names(self, principal: Principal) -> dict[str, str]:
        return {t.id: t.name for t in self.workforce.teams(principal)}
