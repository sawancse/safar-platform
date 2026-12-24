"""Chat history, per-chat locks and usage counters. Redis in production, memory for dev and tests."""

import json
import time
from typing import Any, Optional, Protocol

HISTORY_TTL = 24 * 3600
LOCK_TTL = 120


class Store(Protocol):
    async def history(self, chat_id: str) -> Optional[list[dict[str, Any]]]: ...
    async def save(self, chat_id: str, messages: list[dict[str, Any]]) -> None: ...
    async def lock(self, chat_id: str) -> bool: ...
    async def unlock(self, chat_id: str) -> None: ...
    async def hit(self, key: str, ttl: int) -> int: ...


class MemoryStore:
    """Single process only."""

    def __init__(self) -> None:
        self._data: dict[str, tuple[float, Any]] = {}

    def _get(self, key: str) -> Any:
        expires, value = self._data.get(key, (0.0, None))
        return value if expires > time.time() else None

    def _set(self, key: str, value: Any, ttl: int) -> None:
        now = time.time()
        if len(self._data) > 5000:
            self._data = {k: v for k, v in self._data.items() if v[0] > now}
        self._data[key] = (now + ttl, value)

    async def history(self, chat_id: str) -> Optional[list[dict[str, Any]]]:
        raw = self._get("chat:" + chat_id)
        return json.loads(raw) if raw else None

    async def save(self, chat_id: str, messages: list[dict[str, Any]]) -> None:
        self._set("chat:" + chat_id, json.dumps(messages), HISTORY_TTL)

    async def lock(self, chat_id: str) -> bool:
        if self._get("lock:" + chat_id):
            return False
        self._set("lock:" + chat_id, 1, LOCK_TTL)
        return True

    async def unlock(self, chat_id: str) -> None:
        self._data.pop("lock:" + chat_id, None)

    async def hit(self, key: str, ttl: int) -> int:
        expires, count = self._data.get("hits:" + key, (0.0, 0))
        if expires <= time.time():
            expires, count = time.time() + ttl, 0
        self._data["hits:" + key] = (expires, count + 1)
        return count + 1


class RedisStore:
    def __init__(self, url: str) -> None:
        import redis.asyncio as redis

        self._r = redis.from_url(url, decode_responses=True,
                                 socket_connect_timeout=3, socket_timeout=3)

    async def history(self, chat_id: str) -> Optional[list[dict[str, Any]]]:
        raw = await self._r.get("assistant:chat:" + chat_id)
        return json.loads(raw) if raw else None

    async def save(self, chat_id: str, messages: list[dict[str, Any]]) -> None:
        await self._r.set("assistant:chat:" + chat_id, json.dumps(messages), ex=HISTORY_TTL)

    async def lock(self, chat_id: str) -> bool:
        return bool(await self._r.set("assistant:lock:" + chat_id, "1", nx=True, ex=LOCK_TTL))

    async def unlock(self, chat_id: str) -> None:
        await self._r.delete("assistant:lock:" + chat_id)

    async def hit(self, key: str, ttl: int) -> int:
        name = "assistant:hits:" + key
        async with self._r.pipeline(transaction=True) as p:
            p.set(name, 0, ex=ttl, nx=True)
            p.incr(name)
            return int((await p.execute())[1])
