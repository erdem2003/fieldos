"""One-off: give roles saved before warehouse and stock existed the stock permissions of their preset.

Company roles copied from the built-in presets (operations_manager, team_leader, field_technician)
were stored with the permissions of that time, so they have no `stock.*` permission and those people
cannot see the warehouse. This adds the preset's stock permissions to such roles when the role has
no stock permission at all (a role an admin already edited for stock is left alone).

    PYTHONPATH=. uv run python scripts/migrate_stock_grants.py           # dry run
    PYTHONPATH=. uv run python scripts/migrate_stock_grants.py --apply
"""

from __future__ import annotations

import sys

from app.core.config import get_settings
from app.core.firebase import firestore_client
from app.core.permissions import PRESETS


def main(apply: bool) -> int:
    db = firestore_client(get_settings().firebase_project_id)
    changed = 0
    for org in db.collection("organizations").stream():
        for snap in org.reference.collection("roles").stream():
            preset = PRESETS.get(snap.id)
            if preset is None or snap.id == "company_admin":
                continue
            grants = dict((snap.to_dict() or {}).get("grants") or {})
            if any(k.startswith("stock.") for k in grants):
                continue
            add = {k: v for k, v in preset.grants.items() if k.startswith("stock.")}
            if not add:
                continue
            print(f"{org.id} / {snap.id}: + {', '.join(sorted(add))}")
            changed += 1
            if apply:
                snap.reference.update({"grants": {**grants, **add}})
    print(("updated" if apply else "would update"), changed, "roles")
    return 0


if __name__ == "__main__":
    sys.exit(main("--apply" in sys.argv))
