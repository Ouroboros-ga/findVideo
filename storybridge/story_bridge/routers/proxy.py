from __future__ import annotations

import httpx
from fastapi import APIRouter, Depends, HTTPException, Request, status
from fastapi.responses import StreamingResponse

from ..deps import AppServices, get_services

router = APIRouter(tags=["proxy"])

HOP_BY_HOP_HEADERS = {
    "connection",
    "keep-alive",
    "proxy-authenticate",
    "proxy-authorization",
    "te",
    "trailers",
    "transfer-encoding",
    "upgrade",
    "host",
    "content-length",
}


async def _forward_stream(
    request: Request,
    base_url: str,
    transport: httpx.AsyncBaseTransport | None,
    upstream_path: str,
    extra_headers: dict[str, str] | None = None,
    error_label: str = "upstream",
) -> StreamingResponse:
    target_path = "/" + upstream_path.lstrip("/")
    query = request.url.query
    if query:
        target_path = f"{target_path}?{query}"

    fwd_headers = {
        k: v
        for k, v in request.headers.items()
        if k.lower() not in HOP_BY_HOP_HEADERS
    }
    if extra_headers:
        fwd_headers.update(extra_headers)
    fwd_headers.setdefault("X-Forwarded-Proto", request.url.scheme)
    if "host" in request.headers:
        fwd_headers.setdefault("X-Forwarded-Host", request.headers["host"])

    body = await request.body()
    client = httpx.AsyncClient(base_url=base_url, transport=transport, timeout=None)
    try:
        upstream_req = client.build_request(
            method=request.method,
            url=target_path,
            headers=fwd_headers,
            content=body,
        )
        upstream_resp = await client.send(upstream_req, stream=True)
    except Exception as exc:
        await client.aclose()
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail=f"{error_label} upstream error: {exc}",
        ) from exc

    resp_headers = {
        k: v
        for k, v in upstream_resp.headers.items()
        if k.lower() not in HOP_BY_HOP_HEADERS and k.lower() not in {"set-cookie", "content-encoding"}
    }

    async def _stream():
        try:
            async for chunk in upstream_resp.aiter_bytes():
                yield chunk
        finally:
            await upstream_resp.aclose()
            await client.aclose()

    response = StreamingResponse(
        _stream(),
        status_code=upstream_resp.status_code,
        headers=resp_headers,
        media_type=upstream_resp.headers.get("content-type"),
    )
    for sc in upstream_resp.headers.get_list("set-cookie"):
        response.headers.append("set-cookie", sc)
    return response


async def _proxy_to_mumu(request: Request, upstream_path: str, services: AppServices) -> StreamingResponse:
    cookie_val = request.cookies.get(services.settings.slot_cookie_name, "")
    slot_payload = services.tokens.verify_slot_cookie(cookie_val)
    if not slot_payload:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Missing, invalid, or expired novel slot cookie",
        )

    base_url = services.clients.mumu.base_url_for_slot(slot_payload.slot)
    transport = services.clients.mumu.transport_for_slot(slot_payload.slot)
    return await _forward_stream(
        request=request,
        base_url=base_url,
        transport=transport,
        upstream_path=upstream_path,
        extra_headers={
            "X-StoryBridge-Account": slot_payload.account_id,
            "X-StoryBridge-Slot": str(slot_payload.slot),
        },
        error_label=f"MuMuAINovel slot {slot_payload.slot}",
    )


@router.api_route(
    "/novel",
    methods=["GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "HEAD"],
)
@router.api_route(
    "/novel/{path:path}",
    methods=["GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "HEAD"],
)
async def novel_slot_proxy(
    request: Request,
    path: str = "",
    services: AppServices = Depends(get_services),
) -> StreamingResponse:
    return await _proxy_to_mumu(request, path, services)


@router.api_route(
    "/tavern",
    methods=["GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "HEAD"],
)
@router.api_route(
    "/tavern/{path:path}",
    methods=["GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "HEAD"],
)
async def local_tavern_proxy(
    request: Request,
    path: str = "",
    services: AppServices = Depends(get_services),
) -> StreamingResponse:
    """Transparent local SillyTavern proxy preserving Cookie & CSRF headers when running without Caddy."""
    return await _forward_stream(
        request=request,
        base_url=services.clients.sillytavern.base_url,
        transport=services.clients.sillytavern.transport,
        upstream_path=path,
        error_label="SillyTavern",
    )
