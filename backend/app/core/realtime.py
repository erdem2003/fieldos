"""Real-time fan-out of change events to connected browsers (Server-Sent Events).

Events are small JSON hints per organization ({"type": "work_order", "id": ...}); clients re-read
what they show. One process: an in-memory broker. Several Cloud Run instances: Redis pub/sub
(FIELDOS_REDIS_URL, e.g. Upstash), so an event published on one instance reaches streams on all.
"""

from __future__ import annotations

import asyncio
import json
import logging
import threading
from collections.abc import AsyncIterator
from typing import Protocol

logger = logging.getLogger(__name__)


class Broker(Protocol):
    def publish(self, org_id: str, event: dict) -> None: ...
    def subscribe(self, org_id: str) -> AsyncIterator[dict]: ...


class InMemoryBroker:
    """Thread-safe publish (services run in FastAPI's thread pool) to asyncio subscribers."""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._subs: dict[str, set[tuple[asyncio.AbstractEventLoop, asyncio.Queue]]] = {}

    def publish(self, org_id: str, event: dict) -> None:
        with self._lock:
            targets = list(self._subs.get(org_id, ()))
        for loop, queue in targets:
            try:
                loop.call_soon_threadsafe(queue.put_nowait, event)
            except RuntimeError:  # loop closed: the stream is going away
                pass

    async def subscribe(self, org_id: str) -> AsyncIterator[dict]:
        queue: asyncio.Queue = asyncio.Queue(maxsize=1000)
        entry = (asyncio.get_running_loop(), queue)
        with self._lock:
            self._subs.setdefault(org_id, set()).add(entry)
        try:
            while True:
                yield await queue.get()
        finally:
            with self._lock:
                self._subs.get(org_id, set()).discard(entry)


class RedisBroker:
    def __init__(self, url: str) -> None:
        import redis
        import redis.asyncio as aioredis

        self._sync = redis.Redis.from_url(url)
        self._url = url
        self._aio = aioredis

    @staticmethod
    def _channel(org_id: str) -> str:
        return f"fieldos:org:{org_id}"

    def publish(self, org_id: str, event: dict) -> None:
        try:
            self._sync.publish(self._channel(org_id), json.dumps(event))
        except Exception:  # noqa: BLE001 - real-time hints must never fail a request
            logger.warning("Real-time publish failed")

    async def subscribe(self, org_id: str) -> AsyncIterator[dict]:
        client = self._aio.Redis.from_url(self._url)
        pubsub = client.pubsub()
        await pubsub.subscribe(self._channel(org_id))
        try:
            async for message in pubsub.listen():
                if message.get("type") == "message":
                    yield json.loads(message["data"])
        finally:
            await pubsub.unsubscribe()
            await client.aclose()


class NullBroker:
    def publish(self, org_id: str, event: dict) -> None:
        pass

    async def subscribe(self, org_id: str) -> AsyncIterator[dict]:
        while True:
            await asyncio.sleep(3600)
            yield {}


def create_broker(redis_url: str | None) -> Broker:
    return RedisBroker(redis_url) if redis_url else InMemoryBroker()
