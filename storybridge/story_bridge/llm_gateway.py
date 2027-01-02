from __future__ import annotations

import hashlib
import json
import secrets
import time
from typing import Any
from urllib.parse import urlparse

import httpx

from .crypto import SecretBox
from .db import Database, utcnow_iso
from .models import GenerationParams, LlmProviderOut, ModelItem

# Optional transport override for unit/integration tests without real outbound network calls.
_TEST_TRANSPORT: httpx.AsyncBaseTransport | None = None


def set_test_transport(transport: httpx.AsyncBaseTransport | None) -> None:
    global _TEST_TRANSPORT
    _TEST_TRANSPORT = transport


def get_test_transport() -> httpx.AsyncBaseTransport | None:
    return _TEST_TRANSPORT


def mask_secret(secret: str) -> str:
    s = (secret or "").strip()
    if not s:
        return ""
    if len(s) <= 8:
        return "••••"
    return f"{s[:5]}••••{s[-4:]}"


def normalize_openai_base_url(raw_url: str) -> str:
    url = raw_url.strip().rstrip("/")
    if not url:
        return ""
    if not url.startswith(("http://", "https://")):
        url = "https://" + url
    parsed = urlparse(url)
    path = (parsed.path or "").rstrip("/")
    if not path:
        return f"{url}/v1"
    return url


def _is_o_series_reasoning_model(model: str) -> bool:
    name = model.strip().lower().split("/")[-1]
    return name.startswith(("o1", "o3", "o4"))


def _is_deepseek_reasoner(model: str) -> bool:
    name = model.strip().lower().split("/")[-1]
    return "deepseek-reasoner" in name or name.endswith("-r1")


EXTENDED_SAMPLER_FIELDS: tuple[str, ...] = (
    "top_k",
    "min_p",
    "top_a",
    "typical_p",
    "tfs_z",
    "repetition_penalty",
    "repeat_penalty",
    "mirostat",
    "mirostat_tau",
    "mirostat_eta",
)
EXTENDED_SAMPLER_PROVIDER_TYPES: frozenset[str] = frozenset(
    {"openrouter", "ollama", "koboldcpp", "vllm", "llamacpp", "lmstudio", "local"}
)


def sanitize_upstream_chat_payload(
    payload: dict[str, Any],
    provider_type: str,
    base_url: str,
) -> dict[str, Any]:
    """Strip non-standard sampler fields for strict OpenAI-compatible upstreams."""
    ptype = (provider_type or "").strip().lower()
    url_lower = (base_url or "").strip().lower()
    allow_extended = ptype in EXTENDED_SAMPLER_PROVIDER_TYPES or "openrouter.ai" in url_lower
    if not allow_extended:
        for key in EXTENDED_SAMPLER_FIELDS:
            payload.pop(key, None)
    return payload


def merge_generation_params(
    model: str,
    provider_params: GenerationParams,
    override_params: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Build upstream OpenAI-compatible sampling payload with long-text anti-truncation defaults."""
    overrides = override_params or {}

    def _pick(key: str, default_val: Any) -> Any:
        if key in overrides and overrides[key] is not None:
            return overrides[key]
        return default_val

    requested_max = overrides.get("max_tokens")
    if requested_max is None:
        requested_max = overrides.get("max_completion_tokens")
    max_tokens = requested_max if requested_max is not None else provider_params.max_tokens
    temperature = _pick("temperature", provider_params.temperature)
    top_p = _pick("top_p", provider_params.top_p)
    presence_penalty = _pick("presence_penalty", provider_params.presence_penalty)
    frequency_penalty = _pick("frequency_penalty", provider_params.frequency_penalty)

    payload: dict[str, Any] = {}
    if _is_o_series_reasoning_model(model):
        if isinstance(max_tokens, int) and max_tokens > 0:
            payload["max_completion_tokens"] = max_tokens
        return payload

    if isinstance(max_tokens, int) and max_tokens > 0:
        payload["max_tokens"] = max_tokens

    if _is_deepseek_reasoner(model):
        return payload

    if temperature is not None:
        payload["temperature"] = float(temperature)
    if top_p is not None:
        payload["top_p"] = float(top_p)
    if presence_penalty is not None and float(presence_penalty) != 0.0:
        payload["presence_penalty"] = float(presence_penalty)
    if frequency_penalty is not None and float(frequency_penalty) != 0.0:
        payload["frequency_penalty"] = float(frequency_penalty)

    return payload


def row_to_provider_out(row: Any, secrets_box: SecretBox) -> LlmProviderOut:
    raw_key = secrets_box.decrypt(row["api_key_enc"])
    models = json.loads(row["models_json"] or "[]")
    extra_headers = json.loads(row["extra_headers_json"] or "{}")
    return LlmProviderOut(
        id=row["id"],
        name=row["name"],
        provider_type=row["provider_type"],
        base_url=row["base_url"],
        api_key_masked=mask_secret(raw_key),
        has_api_key=bool(raw_key),
        models=[str(m) for m in models if str(m).strip()],
        enabled=bool(row["enabled"]),
        params=GenerationParams(
            context_window=int(row["default_context_window"]),
            max_tokens=int(row["default_max_tokens"]),
            temperature=float(row["default_temperature"]),
            top_p=float(row["default_top_p"]),
            presence_penalty=float(row["default_presence_penalty"]),
            frequency_penalty=float(row["default_frequency_penalty"]),
            timeout_seconds=int(row["timeout_seconds"]),
        ),
        extra_headers={str(k): str(v) for k, v in extra_headers.items()},
        created_at=row["created_at"],
        updated_at=row["updated_at"],
    )


def list_account_provider_rows(db: Database, account_id: str, only_enabled: bool = False) -> list[dict[str, Any]]:
    sql = "SELECT * FROM llm_providers WHERE account_id = ?"
    if only_enabled:
        sql += " AND enabled = 1"
    sql += " ORDER BY created_at ASC"
    with db.session() as conn:
        rows = conn.execute(sql, (account_id,)).fetchall()
    return [dict(r) for r in rows]


def collect_account_models(db: Database, account_id: str) -> list[ModelItem]:
    rows = list_account_provider_rows(db, account_id, only_enabled=True)
    seen: set[str] = set()
    items: list[ModelItem] = []
    for row in rows:
        models = json.loads(row["models_json"] or "[]")
        for raw_m in models:
            mid = str(raw_m).strip()
            if not mid or mid == "*" or mid in seen:
                continue
            seen.add(mid)
            items.append(
                ModelItem(
                    id=mid,
                    owned_by=row["name"],
                    provider_id=row["id"],
                    context_window=int(row["default_context_window"]),
                    max_tokens=int(row["default_max_tokens"]),
                    temperature=float(row["default_temperature"]),
                    top_p=float(row["default_top_p"]),
                    presence_penalty=float(row["default_presence_penalty"]),
                    frequency_penalty=float(row["default_frequency_penalty"]),
                )
            )
    return items


def resolve_provider_for_model(
    db: Database,
    account_id: str,
    model_id: str,
) -> tuple[dict[str, Any], str] | None:
    """Resolve an enabled provider row and effective upstream model ID for an account."""
    rows = list_account_provider_rows(db, account_id, only_enabled=True)
    if not rows:
        return None
    target = (model_id or "").strip()

    # 1. Exact match on configured model list
    for row in rows:
        models = [str(m).strip() for m in json.loads(row["models_json"] or "[]")]
        if target in models:
            return row, target

    # 2. Match provider-prefixed syntax: "<provider_name>/<model_id>"
    if "/" in target:
        prefix, rest = target.split("/", 1)
        for row in rows:
            if row["name"].strip().lower() == prefix.strip().lower():
                return row, rest.strip()

    # 3. Wildcard '*' provider fallback
    for row in rows:
        models = [str(m).strip() for m in json.loads(row["models_json"] or "[]")]
        if "*" in models and target:
            return row, target

    # 4. If no model specified, use first model of first enabled provider
    if not target:
        for row in rows:
            models = [str(m).strip() for m in json.loads(row["models_json"] or "[]") if str(m).strip() != "*"]
            if models:
                return row, models[0]
    return None


def _build_headers(api_key: str, extra_headers: dict[str, str] | None = None) -> dict[str, str]:
    headers = {"Content-Type": "application/json"}
    if api_key:
        headers["Authorization"] = f"Bearer {api_key}"
    if extra_headers:
        for k, v in extra_headers.items():
            if k.strip() and k.strip().lower() not in {"host", "content-length"}:
                headers[k.strip()] = str(v)
    return headers


async def probe_provider_models(
    base_url: str,
    api_key: str,
    extra_headers: dict[str, str] | None = None,
    timeout_seconds: float = 20.0,
) -> tuple[bool, int, list[str], str]:
    norm_url = normalize_openai_base_url(base_url)
    start = time.perf_counter()
    try:
        async with httpx.AsyncClient(
            base_url=norm_url,
            headers=_build_headers(api_key, extra_headers),
            transport=_TEST_TRANSPORT,
            timeout=timeout_seconds,
        ) as client:
            resp = await client.get("/models")
            elapsed = int((time.perf_counter() - start) * 1000)
            if resp.status_code >= 400:
                detail = resp.text[:240].strip()
                return False, elapsed, [], f"HTTP {resp.status_code}: {detail}"
            data = resp.json()
            raw_list = data.get("data") if isinstance(data, dict) else data
            models: list[str] = []
            if isinstance(raw_list, list):
                for entry in raw_list:
                    if isinstance(entry, dict) and entry.get("id"):
                        models.append(str(entry["id"]))
                    elif isinstance(entry, str) and entry.strip():
                        models.append(entry.strip())
            models = sorted(dict.fromkeys(models))
            return True, elapsed, models, f"连通成功，发现 {len(models)} 个可用模型"
    except Exception as exc:
        elapsed = int((time.perf_counter() - start) * 1000)
        return False, elapsed, [], f"连接失败：{exc}"


async def chat_completion_via_provider(
    row: dict[str, Any],
    secrets_box: SecretBox,
    model: str,
    messages: list[dict[str, Any]],
    override_params: dict[str, Any] | None = None,
) -> tuple[str, dict[str, Any]]:
    api_key = secrets_box.decrypt(row["api_key_enc"])
    extra_headers = json.loads(row["extra_headers_json"] or "{}")
    provider_params = GenerationParams(
        context_window=int(row["default_context_window"]),
        max_tokens=int(row["default_max_tokens"]),
        temperature=float(row["default_temperature"]),
        top_p=float(row["default_top_p"]),
        presence_penalty=float(row["default_presence_penalty"]),
        frequency_penalty=float(row["default_frequency_penalty"]),
        timeout_seconds=int(row["timeout_seconds"]),
    )
    applied = merge_generation_params(model, provider_params, override_params)
    body: dict[str, Any] = {"model": model, "messages": messages, **applied}

    norm_url = normalize_openai_base_url(row["base_url"])
    async with httpx.AsyncClient(
        base_url=norm_url,
        headers=_build_headers(api_key, extra_headers),
        transport=_TEST_TRANSPORT,
        timeout=float(provider_params.timeout_seconds),
    ) as client:
        resp = await client.post("/chat/completions", json=body)
        resp.raise_for_status()
        data = resp.json()
        choices = data.get("choices") or []
        if not choices:
            return "", applied
        msg = choices[0].get("message") or {}
        content = msg.get("content") or msg.get("reasoning_content") or ""
        return str(content), applied


def ensure_gateway_key(db: Database, secrets_box: SecretBox, account_id: str, rotate: bool = False) -> tuple[str, str, str]:
    """Return (full_key, preview, updated_at) for the account's OpenAI-compatible gateway key."""
    with db.session() as conn:
        row = conn.execute("SELECT * FROM gateway_keys WHERE account_id = ?", (account_id,)).fetchone()
        if row and not rotate:
            full_key = secrets_box.decrypt(row["key_enc"])
            return full_key, row["key_preview"], row["updated_at"]

        new_key = "sbk-" + secrets.token_urlsafe(30)
        key_hash = hashlib.sha256(new_key.encode("utf-8")).hexdigest()
        key_enc = secrets_box.encrypt(new_key)
        preview = mask_secret(new_key)
        now = utcnow_iso()
        conn.execute(
            """
            INSERT INTO gateway_keys (account_id, key_hash, key_enc, key_preview, updated_at)
            VALUES (?, ?, ?, ?, ?)
            ON CONFLICT(account_id) DO UPDATE SET
                key_hash = excluded.key_hash,
                key_enc = excluded.key_enc,
                key_preview = excluded.key_preview,
                updated_at = excluded.updated_at
            """,
            (account_id, key_hash, key_enc, preview, now),
        )
        return new_key, preview, now


def lookup_account_by_gateway_key(db: Database, raw_key: str) -> dict[str, Any] | None:
    if not raw_key.startswith("sbk-"):
        return None
    key_hash = hashlib.sha256(raw_key.encode("utf-8")).hexdigest()
    with db.session() as conn:
        row = conn.execute(
            """
            SELECT a.* FROM gateway_keys g
            JOIN accounts a ON a.id = g.account_id
            WHERE g.key_hash = ?
            """,
            (key_hash,),
        ).fetchone()
    return dict(row) if row else None
