"""Address → coordinates for the operations map.

Uses OpenStreetMap Nominatim (free, no key). Its usage policy allows at most one request per second
with an identifying User-Agent, so calls are serialized, cached and only made when a work order is
created without coordinates. Failures never block work order creation.
"""

from __future__ import annotations

import logging
import threading
import time
from functools import lru_cache
from typing import Protocol

import httpx

logger = logging.getLogger(__name__)


class Geocoder(Protocol):
    def geocode(self, address: str, region: str | None) -> tuple[float, float] | None: ...


class NoGeocoder:
    def geocode(self, address: str, region: str | None) -> tuple[float, float] | None:
        return None


class NominatimGeocoder:
    URL = "https://nominatim.openstreetmap.org/search"

    def __init__(self, country_codes: str = "tr", timeout: float = 5.0) -> None:
        self.country_codes = country_codes
        self.timeout = timeout
        self._lock = threading.Lock()
        self._last = 0.0

    def geocode(self, address: str, region: str | None) -> tuple[float, float] | None:
        query = ", ".join(p for p in (address.strip(), (region or "").strip()) if p)
        return self._cached(query) if query else None

    @lru_cache(maxsize=1024)  # noqa: B019 - one long-lived instance per process
    def _cached(self, query: str) -> tuple[float, float] | None:
        with self._lock:  # Nominatim policy: max 1 request/second
            wait = 1.0 - (time.monotonic() - self._last)
            if wait > 0:
                time.sleep(wait)
            self._last = time.monotonic()
            try:
                r = httpx.get(
                    self.URL,
                    params={"q": query, "format": "jsonv2", "limit": 1, "countrycodes": self.country_codes},
                    headers={"User-Agent": "FieldOS/0.1 (field operations platform)"},
                    timeout=self.timeout,
                )
                r.raise_for_status()
                hits = r.json()
            except (httpx.HTTPError, ValueError):
                logger.warning("Geocoding failed for a work order address")
                return None
        if not hits:
            return None
        return float(hits[0]["lat"]), float(hits[0]["lon"])
