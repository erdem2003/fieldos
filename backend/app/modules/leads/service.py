"""Demo requests from the marketing site (Figma: Tanıtım sitesi · Demo isteyin).

Anyone can send one, without signing in, so the endpoint is guarded by a hidden honeypot field,
per-address rate limiting and strict field limits. Only the platform owner reads them.

Firestore layout:
    demoRequests/{id}    name, company, email, phone, teamSize, sector, message, createdAt, status
"""

from __future__ import annotations

import logging
import re
import threading
import time
import uuid
from collections.abc import Callable
from dataclasses import asdict, dataclass
from datetime import UTC, datetime
from typing import Protocol

from app.core.security import Principal, Role

TEAM_SIZES = ("1-10", "11-50", "51-200", "200+")
SECTORS = ("electricity", "water", "maintenance", "telecom", "other")
_EMAIL = re.compile(r"^[^@\s]+@[^@\s]+\.[^@\s]+$")
_PHONE = re.compile(r"^\+?[0-9 ()\-]{7,20}$")
MAX_PER_HOUR = 5


class LeadError(Exception):
    def __init__(self, code: str, message: str) -> None:
        super().__init__(message)
        self.code = code


@dataclass
class DemoRequest:
    id: str
    name: str
    company: str
    email: str
    phone: str
    team_size: str
    sector: str
    message: str
    created_at: datetime
    status: str = "new"  # new | contacted | closed


class LeadRepository(Protocol):
    def save(self, req: DemoRequest) -> None: ...
    def list(self, limit: int) -> list[DemoRequest]: ...


class FirestoreLeadRepository:
    def __init__(self, client) -> None:
        self.col = client.collection("demoRequests")

    def save(self, req: DemoRequest) -> None:
        d = asdict(req)
        d.pop("id")
        self.col.document(req.id).set(d)

    def list(self, limit: int) -> list[DemoRequest]:
        q = self.col.order_by("created_at", direction="DESCENDING").limit(limit)
        return [DemoRequest(id=s.id, **s.to_dict()) for s in q.stream()]


class InMemoryLeadRepository:
    def __init__(self) -> None:
        self.items: list[DemoRequest] = []

    def save(self, req: DemoRequest) -> None:
        self.items.append(req)

    def list(self, limit: int) -> list[DemoRequest]:
        return sorted(self.items, key=lambda r: r.created_at, reverse=True)[:limit]


class LeadService:
    def __init__(self, repo: LeadRepository, now: Callable[[], datetime] = lambda: datetime.now(UTC)) -> None:
        self.repo = repo
        self.now = now
        self._hits: dict[str, list[float]] = {}
        self._lock = threading.Lock()
        # (DemoRequest) -> None: e.g. an e-mail to the sales inbox; set by the app when mail is configured
        self.on_new: Callable[[DemoRequest], None] | None = None

    def _limited(self, address: str) -> bool:
        cutoff = time.monotonic() - 3600
        with self._lock:
            hits = [t for t in self._hits.get(address, []) if t > cutoff]
            hits.append(time.monotonic())
            self._hits[address] = hits
            if len(self._hits) > 10_000:  # keep memory bounded
                self._hits = {k: v for k, v in self._hits.items() if v and v[-1] > cutoff}
            return len(hits) > MAX_PER_HOUR

    @staticmethod
    def _text(v: object, limit: int, required: bool = True) -> str:
        s = re.sub(r"\s+", " ", str(v or "")).strip()
        if required and not s:
            raise LeadError("invalid", "Required field is empty")
        if len(s) > limit:
            raise LeadError("invalid", "Field is too long")
        return s

    def submit(self, data: dict, address: str) -> DemoRequest | None:
        """Returns None for a bot (honeypot filled): it gets the same success answer."""
        if str(data.get("website") or "").strip():
            return None
        if self._limited(address or "?"):
            raise LeadError("rate_limited", "Too many requests")
        if data.get("consent") is not True:
            raise LeadError("invalid", "Consent is required")
        email = self._text(data.get("email"), 120).lower()
        if not _EMAIL.match(email):
            raise LeadError("invalid", "Not an e-mail address")
        phone = self._text(data.get("phone"), 20, required=False)
        if phone and not _PHONE.match(phone):
            raise LeadError("invalid", "Not a phone number")
        team_size = data.get("team_size") or ""
        sector = data.get("sector") or "other"
        if team_size not in TEAM_SIZES or sector not in SECTORS:
            raise LeadError("invalid", "Unknown option")
        req = DemoRequest(
            id=uuid.uuid4().hex,
            name=self._text(data.get("name"), 80),
            company=self._text(data.get("company"), 120),
            email=email,
            phone=phone,
            team_size=team_size,
            sector=sector,
            message=self._text(data.get("message"), 1000, required=False),
            created_at=self.now(),
        )
        self.repo.save(req)
        if self.on_new:
            try:
                self.on_new(req)
            except Exception:  # noqa: BLE001 - the request is stored either way
                logging.getLogger("fieldos").exception("Demo request notification failed")
        return req

    def list(self, principal: Principal, limit: int = 100) -> list[DemoRequest]:
        if principal.role != Role.SUPER_ADMIN:
            raise LeadError("forbidden", "Platform owner only")
        return self.repo.list(max(1, min(limit, 500)))
