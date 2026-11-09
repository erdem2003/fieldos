"""Writes `searchTokens` on work orders created before server-side search existed.

    PYTHONPATH=. uv run python scripts/backfill_search_tokens.py

Safe to run again: it only rewrites the tokens field.
"""

from app.core.config import get_settings
from app.core.firebase import firestore_client
from app.modules.workorders.repository import _from_doc
from app.modules.workorders.search import search_tokens


def main() -> None:
    db = firestore_client(get_settings().firebase_project_id)
    total = 0
    for org in db.collection("organizations").stream():
        for snap in org.reference.collection("workOrders").stream():
            wo = _from_doc(snap.id, snap.to_dict())
            snap.reference.update({"searchTokens": search_tokens(wo)})
            total += 1
    print(f"{total} work orders updated")


if __name__ == "__main__":
    main()
