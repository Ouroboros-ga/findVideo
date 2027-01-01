from __future__ import annotations

from dataclasses import dataclass
from typing import Any

import httpx

from .config import Settings


@dataclass
class SillyTavernLoginResult:
    set_cookie_headers: list[str]
    status_code: int


class SillyTavernClient:
    """Thin HTTP client for SillyTavern CSRF + login SSO handoff."""

    def __init__(self, base_url: str, transport: httpx.AsyncBaseTransport | None = None) -> None:
        self.base_url = base_url.rstrip("/")
        self._transport = transport

    @property
    def transport(self) -> httpx.AsyncBaseTransport | None:
        return self._transport

    def _client(self) -> httpx.AsyncClient:
        return httpx.AsyncClient(base_url=self.base_url, transport=self._transport, timeout=20.0)

    async def login_and_get_cookies(self, handle: str, password: str) -> SillyTavernLoginResult:
        async with self._client() as client:
            csrf_resp = await client.get("/csrf-token")
            csrf_resp.raise_for_status()
            csrf_token = csrf_resp.json().get("token", "")
            headers = {"X-CSRF-Token": csrf_token} if csrf_token else {}
            login_resp = await client.post(
                "/api/users/login",
                json={"handle": handle, "password": password},
                headers=headers,
            )
            login_resp.raise_for_status()
            set_cookies = login_resp.headers.get_list("set-cookie")
            if not set_cookies and csrf_resp.headers.get_list("set-cookie"):
                set_cookies = csrf_resp.headers.get_list("set-cookie")
            return SillyTavernLoginResult(
                set_cookie_headers=set_cookies,
                status_code=login_resp.status_code,
            )


class MuMuClient:
    """Thin HTTP client for slot-isolated MuMuAINovel containers."""

    def __init__(
        self,
        slot_urls: dict[int, str],
        transports: dict[int, httpx.AsyncBaseTransport] | None = None,
    ) -> None:
        self._slot_urls = {k: v.rstrip("/") for k, v in slot_urls.items()}
        self._transports = transports or {}

    def _client(self, slot: int) -> httpx.AsyncClient:
        if slot not in self._slot_urls:
            raise ValueError(f"Unknown MuMu slot: {slot}")
        return httpx.AsyncClient(
            base_url=self._slot_urls[slot],
            transport=self._transports.get(slot),
            timeout=60.0,
        )

    def base_url_for_slot(self, slot: int) -> str:
        return self._slot_urls[slot]

    def transport_for_slot(self, slot: int) -> httpx.AsyncBaseTransport | None:
        return self._transports.get(slot)

    async def login_local(self, slot: int, username: str, password: str) -> list[str]:
        """Attempt local-auth login on real MuMuAINovel and return Set-Cookie headers (empty on unsupported stubs)."""
        if not username or not password:
            return []
        try:
            async with self._client(slot) as client:
                resp = await client.post(
                    "/api/auth/local/login",
                    json={"username": username, "password": password},
                )
                if resp.status_code == 200:
                    return resp.headers.get_list("set-cookie")
        except Exception:
            return []
        return []

    async def list_projects(self, slot: int) -> list[dict[str, Any]]:
        async with self._client(slot) as client:
            resp = await client.get("/api/projects")
            resp.raise_for_status()
            data = resp.json()
            return data if isinstance(data, list) else data.get("projects", [])

    async def create_project(self, slot: int, payload: dict[str, Any]) -> dict[str, Any]:
        async with self._client(slot) as client:
            resp = await client.post("/api/projects", json=payload)
            resp.raise_for_status()
            return resp.json()

    async def sync_worldbook(self, slot: int, project_id: str, payload: dict[str, Any]) -> dict[str, Any]:
        async with self._client(slot) as client:
            resp = await client.put(f"/api/projects/{project_id}/worldbook", json=payload)
            resp.raise_for_status()
            return resp.json()

    async def sync_character(self, slot: int, project_id: str, payload: dict[str, Any]) -> dict[str, Any]:
        async with self._client(slot) as client:
            resp = await client.put(f"/api/projects/{project_id}/characters", json=payload)
            resp.raise_for_status()
            return resp.json()

    async def sync_preset(self, slot: int, project_id: str, payload: dict[str, Any]) -> dict[str, Any]:
        async with self._client(slot) as client:
            resp = await client.put(f"/api/projects/{project_id}/preset", json=payload)
            resp.raise_for_status()
            return resp.json()

    async def trigger_outline(self, slot: int, project_id: str, payload: dict[str, Any]) -> dict[str, Any]:
        async with self._client(slot) as client:
            resp = await client.post(f"/api/projects/{project_id}/outline/generate", json=payload)
            resp.raise_for_status()
            return resp.json()

    async def get_project_entities(self, slot: int, project_id: str) -> dict[str, Any]:
        async with self._client(slot) as client:
            resp = await client.get(f"/api/projects/{project_id}/entities")
            resp.raise_for_status()
            return resp.json()

    async def list_chapters(self, slot: int, project_id: str) -> list[dict[str, Any]]:
        async with self._client(slot) as client:
            resp = await client.get(f"/api/projects/{project_id}/chapters")
            resp.raise_for_status()
            data = resp.json()
            return data if isinstance(data, list) else data.get("chapters", [])

    async def get_chapter_context(self, slot: int, project_id: str, chapter_id: str) -> dict[str, Any]:
        async with self._client(slot) as client:
            resp = await client.get(f"/api/projects/{project_id}/chapters/{chapter_id}/context")
            resp.raise_for_status()
            return resp.json()

    async def write_chapter(
        self,
        slot: int,
        project_id: str,
        chapter_id: str,
        content: str,
        mode: str,
    ) -> dict[str, Any]:
        async with self._client(slot) as client:
            resp = await client.post(
                f"/api/projects/{project_id}/chapters/{chapter_id}/writeback",
                json={"content": content, "mode": mode},
            )
            resp.raise_for_status()
            return resp.json()


class NewApiClient:
    """Thin HTTP client for QuantumNous/new-api model listing & polish completions."""

    def __init__(self, base_url: str, transport: httpx.AsyncBaseTransport | None = None) -> None:
        self.base_url = base_url.rstrip("/")
        self._transport = transport

    @property
    def transport(self) -> httpx.AsyncBaseTransport | None:
        return self._transport

    def _client(self, token: str) -> httpx.AsyncClient:
        headers = {"Authorization": f"Bearer {token}"} if token else {}
        return httpx.AsyncClient(
            base_url=self.base_url,
            headers=headers,
            transport=self._transport,
            timeout=90.0,
        )

    async def list_models(self, token: str) -> list[dict[str, Any]]:
        async with self._client(token) as client:
            resp = await client.get("/v1/models")
            resp.raise_for_status()
            payload = resp.json()
            return payload.get("data", [])

    async def chat_completion(
        self,
        token: str,
        model: str,
        messages: list[dict[str, str]],
        sampling_params: dict[str, Any] | None = None,
    ) -> str:
        body: dict[str, Any] = {
            "model": model,
            "messages": messages,
        }
        if sampling_params:
            for k in ("temperature", "top_p", "max_tokens", "presence_penalty", "frequency_penalty"):
                if k in sampling_params and sampling_params[k] is not None:
                    body[k] = sampling_params[k]
        async with self._client(token) as client:
            resp = await client.post("/v1/chat/completions", json=body)
            resp.raise_for_status()
            data = resp.json()
            choices = data.get("choices") or []
            if not choices:
                return ""
            return str((choices[0].get("message") or {}).get("content") or "")


@dataclass
class UpstreamClients:
    sillytavern: SillyTavernClient
    mumu: MuMuClient
    new_api: NewApiClient

    @classmethod
    def from_settings(cls, settings: Settings) -> UpstreamClients:
        return cls(
            sillytavern=SillyTavernClient(settings.sillytavern_url),
            mumu=MuMuClient(
                {
                    1: settings.mumu_slot_1_url,
                    2: settings.mumu_slot_2_url,
                    3: settings.mumu_slot_3_url,
                }
            ),
            new_api=NewApiClient(settings.new_api_url),
        )
