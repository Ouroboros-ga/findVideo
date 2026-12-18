"""In-memory opaque token registry for SSRF-safe media proxying and downloading."""

from __future__ import annotations

import secrets
import time
from collections import OrderedDict
from dataclasses import dataclass, field


@dataclass
class MediaResource:
    url: str
    filename: str
    ext: str
    media_type: str
    headers: dict[str, str] = field(default_factory=dict)
    use_proxy: bool = False
    ytdlp_url: str | None = None
    ytdlp_format: str | None = None
    ytdlp_cookies_header: str | None = None
    ytdlp_merge_ext: str | None = None
    created_at: float = field(default_factory=time.monotonic)


class TokenStore:
    """Bounded TTL store mapping opaque tokens to validated upstream resources."""

    def __init__(self, ttl_seconds: float = 7200.0, max_entries: int = 5000) -> None:
        self.ttl_seconds = ttl_seconds
        self.max_entries = max_entries
        self._items: OrderedDict[str, MediaResource] = OrderedDict()

    def _prune(self, now: float) -> None:
        expired_keys = [
            key
            for key, res in self._items.items()
            if (now - res.created_at) > self.ttl_seconds
        ]
        for key in expired_keys:
            self._items.pop(key, None)
        while len(self._items) > self.max_entries:
            self._items.popitem(last=False)

    def register(self, resource: MediaResource) -> str:
        now = time.monotonic()
        token = secrets.token_urlsafe(24)
        resource.created_at = now
        self._items[token] = resource
        self._items.move_to_end(token)
        self._prune(now)
        return token

    def get(self, token: str) -> MediaResource | None:
        now = time.monotonic()
        res = self._items.get(token)
        if res is None:
            return None
        if (now - res.created_at) > self.ttl_seconds:
            self._items.pop(token, None)
            return None
        return res

    def get_many(self, tokens: list[str]) -> list[MediaResource]:
        result: list[MediaResource] = []
        for token in tokens:
            item = self.get(token)
            if item is not None:
                result.append(item)
        return result
