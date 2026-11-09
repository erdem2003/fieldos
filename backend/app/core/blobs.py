"""File bytes kept in Firestore (no Cloud Storage on the free plan).

A Firestore document holds at most 1 MiB, so a file is split into chunks:
    organizations/{orgId}/blobs/{key}                 size, chunks, contentType, createdAt
    organizations/{orgId}/blobs/{key}/chunks/{index}  data (≤ 900 KB)
"""

from __future__ import annotations

from datetime import UTC, datetime
from typing import Protocol

CHUNK = 900_000


class BlobStore(Protocol):
    def put(self, org_id: str, key: str, data: bytes, content_type: str) -> None: ...
    def get(self, org_id: str, key: str) -> tuple[bytes, str] | None: ...
    def delete(self, org_id: str, key: str) -> None: ...


class FirestoreBlobStore:
    def __init__(self, client) -> None:
        self.db = client

    def _doc(self, org_id: str, key: str):
        return self.db.collection("organizations").document(org_id).collection("blobs").document(key)

    def put(self, org_id: str, key: str, data: bytes, content_type: str) -> None:
        ref = self._doc(org_id, key)
        parts = [data[i : i + CHUNK] for i in range(0, len(data), CHUNK)] or [b""]
        # Chunks first, the header last: a reader never sees a header without its chunks.
        for i, part in enumerate(parts):
            ref.collection("chunks").document(str(i)).set({"data": part})
        ref.set(
            {
                "size": len(data),
                "chunks": len(parts),
                "contentType": content_type,
                "createdAt": datetime.now(UTC),
            }
        )

    def get(self, org_id: str, key: str) -> tuple[bytes, str] | None:
        ref = self._doc(org_id, key)
        head = ref.get()
        if not head.exists:
            return None
        d = head.to_dict() or {}
        out = bytearray()
        for i in range(int(d.get("chunks", 0))):
            snap = ref.collection("chunks").document(str(i)).get()
            if not snap.exists:
                return None
            out += bytes(snap.get("data"))
        return bytes(out), d.get("contentType", "application/octet-stream")

    def delete(self, org_id: str, key: str) -> None:
        ref = self._doc(org_id, key)
        for c in ref.collection("chunks").stream():
            c.reference.delete()
        ref.delete()


class MemoryBlobStore:
    """For tests and local runs without Firestore."""

    def __init__(self) -> None:
        self.items: dict[tuple[str, str], tuple[bytes, str]] = {}

    def put(self, org_id: str, key: str, data: bytes, content_type: str) -> None:
        self.items[(org_id, key)] = (data, content_type)

    def get(self, org_id: str, key: str) -> tuple[bytes, str] | None:
        return self.items.get((org_id, key))

    def delete(self, org_id: str, key: str) -> None:
        self.items.pop((org_id, key), None)
