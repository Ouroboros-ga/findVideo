from __future__ import annotations

import json
import time
import uuid
from typing import Any

import httpx
import jwt
from fastapi import APIRouter, Depends, HTTPException, Request, status
from fastapi.responses import JSONResponse, StreamingResponse

from ..db import utcnow_iso
from ..deps import AppServices, get_current_account, get_services
from .. import llm_gateway
from ..llm_gateway import (
    _build_headers,
    chat_completion_via_provider,
    collect_account_models,
    ensure_gateway_key,
    list_account_provider_rows,
    lookup_account_by_gateway_key,
    merge_generation_params,
    normalize_openai_base_url,
    probe_provider_models,
    resolve_provider_for_model,
    row_to_provider_out,
    sanitize_upstream_chat_payload,
)
from ..models import (
    GatewayKeyOut,
    GenerationParams,
    LlmProviderChatTestRequest,
    LlmProviderChatTestResponse,
    LlmProviderCreate,
    LlmProviderOut,
    LlmProviderProbeRequest,
    LlmProviderProbeResponse,
    LlmProviderUpdate,
)

router = APIRouter(tags=["providers"])


def _clean_models(models: list[str]) -> list[str]:
    return list(dict.fromkeys(m.strip() for m in models if m and m.strip()))


@router.get("/api/providers", response_model=list[LlmProviderOut])
async def list_providers(
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> list[LlmProviderOut]:
    rows = list_account_provider_rows(services.db, account["id"], only_enabled=False)
    return [row_to_provider_out(r, services.secrets) for r in rows]


@router.post("/api/providers", response_model=LlmProviderOut, status_code=status.HTTP_201_CREATED)
async def create_provider(
    body: LlmProviderCreate,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> LlmProviderOut:
    now = utcnow_iso()
    pid = f"prov-{uuid.uuid4().hex[:10]}"
    norm_url = normalize_openai_base_url(body.base_url)
    api_key_enc = services.secrets.encrypt(body.api_key.strip())
    models = _clean_models(body.models)
    params = body.params

    with services.db.session() as conn:
        conn.execute(
            """
            INSERT INTO llm_providers (
                id, account_id, name, provider_type, base_url, api_key_enc,
                models_json, enabled,
                default_context_window, default_max_tokens, default_temperature,
                default_top_p, default_presence_penalty, default_frequency_penalty,
                timeout_seconds, extra_headers_json, created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            (
                pid,
                account["id"],
                body.name.strip(),
                body.provider_type.strip() or "openai_compat",
                norm_url,
                api_key_enc,
                json.dumps(models, ensure_ascii=False),
                1 if body.enabled else 0,
                params.context_window,
                params.max_tokens,
                params.temperature,
                params.top_p,
                params.presence_penalty,
                params.frequency_penalty,
                params.timeout_seconds,
                json.dumps(body.extra_headers, ensure_ascii=False),
                now,
                now,
            ),
        )
        row = conn.execute("SELECT * FROM llm_providers WHERE id = ?", (pid,)).fetchone()
    return row_to_provider_out(row, services.secrets)


@router.put("/api/providers/{provider_id}", response_model=LlmProviderOut)
async def update_provider(
    provider_id: str,
    body: LlmProviderUpdate,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> LlmProviderOut:
    with services.db.session() as conn:
        existing = conn.execute(
            "SELECT * FROM llm_providers WHERE id = ? AND account_id = ?",
            (provider_id, account["id"]),
        ).fetchone()
        if not existing:
            raise HTTPException(status_code=404, detail="Provider not found")

        name = body.name.strip() if body.name is not None else existing["name"]
        provider_type = body.provider_type.strip() if body.provider_type is not None else existing["provider_type"]
        base_url = normalize_openai_base_url(body.base_url) if body.base_url is not None else existing["base_url"]
        api_key_enc = (
            services.secrets.encrypt(body.api_key.strip())
            if body.api_key is not None and body.api_key.strip()
            else existing["api_key_enc"]
        )
        models_json = (
            json.dumps(_clean_models(body.models), ensure_ascii=False)
            if body.models is not None
            else existing["models_json"]
        )
        enabled = (1 if body.enabled else 0) if body.enabled is not None else existing["enabled"]
        extra_headers_json = (
            json.dumps(body.extra_headers, ensure_ascii=False)
            if body.extra_headers is not None
            else existing["extra_headers_json"]
        )

        if body.params is not None:
            cw = body.params.context_window
            mt = body.params.max_tokens
            temp = body.params.temperature
            tp = body.params.top_p
            pp = body.params.presence_penalty
            fp = body.params.frequency_penalty
            to = body.params.timeout_seconds
        else:
            cw = existing["default_context_window"]
            mt = existing["default_max_tokens"]
            temp = existing["default_temperature"]
            tp = existing["default_top_p"]
            pp = existing["default_presence_penalty"]
            fp = existing["default_frequency_penalty"]
            to = existing["timeout_seconds"]

        now = utcnow_iso()
        conn.execute(
            """
            UPDATE llm_providers SET
                name = ?, provider_type = ?, base_url = ?, api_key_enc = ?,
                models_json = ?, enabled = ?,
                default_context_window = ?, default_max_tokens = ?, default_temperature = ?,
                default_top_p = ?, default_presence_penalty = ?, default_frequency_penalty = ?,
                timeout_seconds = ?, extra_headers_json = ?, updated_at = ?
            WHERE id = ? AND account_id = ?
            """,
            (
                name,
                provider_type,
                base_url,
                api_key_enc,
                models_json,
                enabled,
                cw,
                mt,
                temp,
                tp,
                pp,
                fp,
                to,
                extra_headers_json,
                now,
                provider_id,
                account["id"],
            ),
        )
        row = conn.execute("SELECT * FROM llm_providers WHERE id = ?", (provider_id,)).fetchone()
    return row_to_provider_out(row, services.secrets)


@router.delete("/api/providers/{provider_id}")
async def delete_provider(
    provider_id: str,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> dict[str, Any]:
    with services.db.session() as conn:
        cur = conn.execute(
            "DELETE FROM llm_providers WHERE id = ? AND account_id = ?",
            (provider_id, account["id"]),
        )
        if cur.rowcount == 0:
            raise HTTPException(status_code=404, detail="Provider not found")
    return {"deleted": True, "id": provider_id}


@router.post("/api/providers/probe", response_model=LlmProviderProbeResponse)
async def probe_provider(
    body: LlmProviderProbeRequest,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> LlmProviderProbeResponse:
    base_url = body.base_url.strip()
    api_key = body.api_key.strip()
    extra_headers = dict(body.extra_headers or {})

    if body.provider_id:
        with services.db.session() as conn:
            row = conn.execute(
                "SELECT * FROM llm_providers WHERE id = ? AND account_id = ?",
                (body.provider_id, account["id"]),
            ).fetchone()
        if not row:
            raise HTTPException(status_code=404, detail="Provider not found")
        if not base_url:
            base_url = row["base_url"]
        if not api_key:
            api_key = services.secrets.decrypt(row["api_key_enc"])
        if not extra_headers:
            extra_headers = json.loads(row["extra_headers_json"] or "{}")

    if not base_url:
        raise HTTPException(status_code=400, detail="请填写平台 Base URL")

    ok, latency_ms, models, message = await probe_provider_models(
        base_url=base_url,
        api_key=api_key,
        extra_headers=extra_headers,
    )
    return LlmProviderProbeResponse(ok=ok, latency_ms=latency_ms, models=models, message=message)


@router.post("/api/providers/{provider_id}/chat-test", response_model=LlmProviderChatTestResponse)
async def test_provider_chat(
    provider_id: str,
    body: LlmProviderChatTestRequest,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> LlmProviderChatTestResponse:
    with services.db.session() as conn:
        row = conn.execute(
            "SELECT * FROM llm_providers WHERE id = ? AND account_id = ?",
            (provider_id, account["id"]),
        ).fetchone()
    if not row:
        raise HTTPException(status_code=404, detail="Provider not found")

    configured_models = [str(m).strip() for m in json.loads(row["models_json"] or "[]") if str(m).strip() != "*"]
    chosen_model = body.model.strip() or (configured_models[0] if configured_models else "")
    if not chosen_model:
        raise HTTPException(status_code=400, detail="请先勾选或输入至少一个模型名称")

    start = time.perf_counter()
    try:
        reply, applied = await chat_completion_via_provider(
            row=dict(row),
            secrets_box=services.secrets,
            model=chosen_model,
            messages=[{"role": "user", "content": body.prompt or "请简短回复：连接正常"}],
        )
        elapsed = int((time.perf_counter() - start) * 1000)
        return LlmProviderChatTestResponse(
            ok=True,
            model=chosen_model,
            latency_ms=elapsed,
            reply=reply[:600],
            applied_params=applied,
        )
    except Exception as exc:
        elapsed = int((time.perf_counter() - start) * 1000)
        return LlmProviderChatTestResponse(
            ok=False,
            model=chosen_model,
            latency_ms=elapsed,
            error=str(exc)[:400],
        )


def _public_base_url(request: Request) -> str:
    proto = (request.headers.get("x-forwarded-proto") or request.url.scheme or "http").split(",")[0].strip()
    host = (request.headers.get("x-forwarded-host") or request.headers.get("host") or "").split(",")[0].strip()
    if host:
        return f"{proto}://{host}".rstrip("/")
    return str(request.base_url).rstrip("/")


@router.get("/api/providers/gateway-key", response_model=GatewayKeyOut)
async def get_gateway_key(
    request: Request,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> GatewayKeyOut:
    full_key, preview, updated_at = ensure_gateway_key(services.db, services.secrets, account["id"], rotate=False)
    base = _public_base_url(request)
    return GatewayKeyOut(
        has_key=True,
        key_preview=preview,
        full_key="",
        openai_base_url=f"{base}/v1",
        updated_at=updated_at,
    )


@router.post("/api/providers/gateway-key/reveal", response_model=GatewayKeyOut)
async def reveal_gateway_key(
    request: Request,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> GatewayKeyOut:
    full_key, preview, updated_at = ensure_gateway_key(services.db, services.secrets, account["id"], rotate=False)
    base = _public_base_url(request)
    return GatewayKeyOut(
        has_key=True,
        key_preview=preview,
        full_key=full_key,
        openai_base_url=f"{base}/v1",
        updated_at=updated_at,
    )


@router.post("/api/providers/gateway-key/rotate", response_model=GatewayKeyOut)
async def rotate_gateway_key(
    request: Request,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> GatewayKeyOut:
    full_key, preview, updated_at = ensure_gateway_key(services.db, services.secrets, account["id"], rotate=True)
    base = _public_base_url(request)
    return GatewayKeyOut(
        has_key=True,
        key_preview=preview,
        full_key=full_key,
        openai_base_url=f"{base}/v1",
        updated_at=updated_at,
    )


# --- Built-in OpenAI-Compatible Aggregated Gateway (/v1) ---

def _resolve_v1_account(request: Request, services: AppServices) -> dict[str, Any]:
    auth_header = request.headers.get("authorization", "")
    if not auth_header.lower().startswith("bearer "):
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Missing Bearer token")
    token = auth_header.split(" ", 1)[1].strip()

    # 1. StoryBridge gateway key (sbk-...)
    acct = lookup_account_by_gateway_key(services.db, token)
    if acct:
        return acct

    # 2. StoryBridge access JWT
    try:
        payload = services.tokens.verify_jwt(token, expected_type="access")
    except jwt.InvalidTokenError as exc:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid gateway token") from exc

    with services.db.session() as conn:
        row = conn.execute("SELECT * FROM accounts WHERE id = ?", (payload["sub"],)).fetchone()
    if not row:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Account not found")
    return dict(row)


@router.get("/v1/models")
async def openai_list_models(
    request: Request,
    services: AppServices = Depends(get_services),
) -> dict[str, Any]:
    account = _resolve_v1_account(request, services)
    items = collect_account_models(services.db, account["id"])
    return {
        "object": "list",
        "data": [
            {
                "id": item.id,
                "object": "model",
                "owned_by": item.owned_by or "storybridge",
                "context_window": item.context_window,
                "max_tokens": item.max_tokens,
                "temperature": item.temperature,
                "top_p": item.top_p,
                "presence_penalty": item.presence_penalty,
                "frequency_penalty": item.frequency_penalty,
            }
            for item in items
        ],
    }


@router.post("/v1/chat/completions")
async def openai_chat_completions(
    request: Request,
    services: AppServices = Depends(get_services),
):
    account = _resolve_v1_account(request, services)
    try:
        payload = await request.json()
    except Exception as exc:
        raise HTTPException(status_code=400, detail=f"Invalid JSON body: {exc}") from exc

    model_req = str(payload.get("model") or "").strip()
    resolved = resolve_provider_for_model(services.db, account["id"], model_req)
    if not resolved:
        raise HTTPException(
            status_code=404,
            detail=f"Model '{model_req}' is not configured in any enabled provider",
        )
    row, upstream_model = resolved
    api_key = services.secrets.decrypt(row["api_key_enc"])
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

    override_params = {
        k: payload[k]
        for k in ("max_tokens", "max_completion_tokens", "temperature", "top_p", "presence_penalty", "frequency_penalty")
        if k in payload and payload[k] is not None
    }
    merged = merge_generation_params(upstream_model, provider_params, override_params)

    upstream_body = dict(payload)
    upstream_body["model"] = upstream_model
    for k in ("max_tokens", "max_completion_tokens", "temperature", "top_p", "presence_penalty", "frequency_penalty"):
        upstream_body.pop(k, None)
    upstream_body.update(merged)
    sanitize_upstream_chat_payload(upstream_body, row["provider_type"], row["base_url"])

    norm_url = normalize_openai_base_url(row["base_url"])
    headers = _build_headers(api_key, extra_headers)
    is_stream = bool(upstream_body.get("stream"))

    if is_stream:
        client = httpx.AsyncClient(
            base_url=norm_url,
            headers=headers,
            transport=llm_gateway.get_test_transport(),
            timeout=float(provider_params.timeout_seconds),
        )
        try:
            req = client.build_request("POST", "/chat/completions", json=upstream_body)
            upstream_resp = await client.send(req, stream=True)
        except Exception as exc:
            await client.aclose()
            raise HTTPException(status_code=502, detail=f"Upstream error: {exc}") from exc

        async def _stream():
            try:
                async for chunk in upstream_resp.aiter_bytes():
                    yield chunk
            finally:
                await upstream_resp.aclose()
                await client.aclose()

        return StreamingResponse(
            _stream(),
            status_code=upstream_resp.status_code,
            media_type=upstream_resp.headers.get("content-type", "text/event-stream"),
        )

    async with httpx.AsyncClient(
        base_url=norm_url,
        headers=headers,
        transport=llm_gateway.get_test_transport(),
        timeout=float(provider_params.timeout_seconds),
    ) as client:
        try:
            resp = await client.post("/chat/completions", json=upstream_body)
        except Exception as exc:
            raise HTTPException(status_code=502, detail=f"Upstream error: {exc}") from exc
        try:
            return JSONResponse(status_code=resp.status_code, content=resp.json())
        except Exception:
            return JSONResponse(status_code=resp.status_code, content={"detail": resp.text[:500]})
