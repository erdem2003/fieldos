"""Asset photos and documents (Figma: Web · Ekipman detayı · Fotoğraf ve belgeler).

Photos (JPG / PNG) are shrunk to JPEG; PDFs are kept as they are (≤ 10 MB). Anyone who may see the
asset may add photos (a technician who scanned its QR code); documents and deleting are for managers.

Firestore: organizations/{orgId}/assets/{assetId}/files/{fileId}   name, kind (photo | pdf), size,
uploadedBy, uploadedByName, uploadedAt. Bytes live in the blob store under `asset-{assetId}-{fileId}`.
"""

from __future__ import annotations

import re
import uuid
from dataclasses import dataclass
from datetime import datetime
from typing import Protocol

MAX_PDF = 10 * 1024 * 1024
MAX_FILES = 30
PHOTO_TYPES = ("image/jpeg", "image/png")
PDF_TYPE = "application/pdf"


@dataclass
class AssetFile:
    id: str
    asset_id: str
    name: str
    kind: str  # photo | pdf
    size: int
    uploaded_by: str
    uploaded_by_name: str
    uploaded_at: datetime


class AssetFileRepository(Protocol):
    def list(self, org_id: str, asset_id: str) -> list[AssetFile]: ...
    def save(self, org_id: str, f: AssetFile) -> None: ...
    def delete(self, org_id: str, asset_id: str, file_id: str) -> None: ...


def blob_key(asset_id: str, file_id: str) -> str:
    return f"asset-{asset_id}-{file_id}"


def new_id() -> str:
    return uuid.uuid4().hex[:16]


def clean_name(name: str, kind: str) -> str:
    base = re.sub(r"[\\/:*?\"<>|\r\n]+", " ", name).strip()[:120]
    if not base:
        base = "Fotoğraf" if kind == "photo" else "Belge"
    if kind == "pdf" and not base.lower().endswith(".pdf"):
        base += ".pdf"
    return base


class FirestoreAssetFileRepository:
    def __init__(self, client) -> None:
        self.db = client

    def _col(self, org_id: str, asset_id: str):
        return (
            self.db.collection("organizations")
            .document(org_id)
            .collection("assets")
            .document(asset_id)
            .collection("files")
        )

    def list(self, org_id: str, asset_id: str) -> list[AssetFile]:
        out = []
        for d in self._col(org_id, asset_id).stream():
            v = d.to_dict() or {}
            out.append(
                AssetFile(
                    d.id,
                    asset_id,
                    v.get("name", ""),
                    v.get("kind", "photo"),
                    int(v.get("size", 0)),
                    v.get("uploadedBy", ""),
                    v.get("uploadedByName", ""),
                    v["uploadedAt"],
                )
            )
        return sorted(out, key=lambda f: f.uploaded_at, reverse=True)

    def save(self, org_id: str, f: AssetFile) -> None:
        self._col(org_id, f.asset_id).document(f.id).set(
            {
                "name": f.name,
                "kind": f.kind,
                "size": f.size,
                "uploadedBy": f.uploaded_by,
                "uploadedByName": f.uploaded_by_name,
                "uploadedAt": f.uploaded_at,
            }
        )

    def delete(self, org_id: str, asset_id: str, file_id: str) -> None:
        self._col(org_id, asset_id).document(file_id).delete()


class MemoryAssetFileRepository:
    def __init__(self) -> None:
        self.items: dict[tuple[str, str], dict[str, AssetFile]] = {}

    def list(self, org_id: str, asset_id: str) -> list[AssetFile]:
        return sorted(
            self.items.get((org_id, asset_id), {}).values(), key=lambda f: f.uploaded_at, reverse=True
        )

    def save(self, org_id: str, f: AssetFile) -> None:
        self.items.setdefault((org_id, f.asset_id), {})[f.id] = f

    def delete(self, org_id: str, asset_id: str, file_id: str) -> None:
        self.items.get((org_id, asset_id), {}).pop(file_id, None)
