from __future__ import annotations

import secrets
import time
from typing import Any

import jwt
from fastapi import APIRouter, Depends, HTTPException, Query, Request, status
from fastapi.responses import RedirectResponse

from ..crypto import verify_password
from ..deps import AppServices, get_current_account, get_services
from ..models import (
    AccountOut,
    LoginRequest,
    RefreshRequest,
    SsoTicketRequest,
    SsoTicketResponse,
    TokenResponse,
)

router = APIRouter(tags=["auth"])

# Per-IP sliding window failed-login tracker for brute-force protection
_LOGIN_FAILURES: dict[str, list[float]] = {}


def reset_login_rate_limits() -> None:
    _LOGIN_FAILURES.clear()


def _client_ip(request: Request) -> str:
    real_ip = request.headers.get("x-real-ip", "").strip()
    if real_ip:
        return real_ip
    xff = request.headers.get("x-forwarded-for", "").strip()
    if xff:
        return xff.split(",")[0].strip()
    return request.client.host if request.client else "unknown"


def _check_login_rate_limit(ip: str, max_attempts: int, window_seconds: int) -> None:
    now = time.time()
    cutoff = now - window_seconds
    recent = [ts for ts in _LOGIN_FAILURES.get(ip, []) if ts > cutoff]
    if recent:
        _LOGIN_FAILURES[ip] = recent
    else:
        _LOGIN_FAILURES.pop(ip, None)
    if len(recent) >= max_attempts:
        retry_after = max(1, int(recent[0] + window_seconds - now))
        raise HTTPException(
            status_code=status.HTTP_429_TOO_MANY_REQUESTS,
            detail=f"登录失败次数过多，请 {retry_after} 秒后再试",
            headers={"Retry-After": str(retry_after)},
        )


def _record_login_failure(ip: str) -> None:
    _LOGIN_FAILURES.setdefault(ip, []).append(time.time())


def _clear_login_failures(ip: str) -> None:
    _LOGIN_FAILURES.pop(ip, None)


def _resolve_public_url(template: str, request: Request) -> str:
    if not template:
        return ""
    host = request.url.hostname or "127.0.0.1"
    scheme = request.headers.get("x-forwarded-proto") or request.url.scheme or "http"
    return template.replace("{scheme}", scheme).replace("{host}", host).rstrip("/")


def _to_account_out(row: dict[str, Any], services: AppServices, request: Request) -> AccountOut:
    return AccountOut(
        id=row["id"],
        username=row["username"],
        display_name=row["display_name"],
        slot=row["slot"],
        st_handle=row["st_handle"],
        new_api_admin_url=_resolve_public_url(services.settings.new_api_admin_url, request),
    )


@router.get("/api/auth/panel-config")
async def get_panel_config(services: AppServices = Depends(get_services)) -> dict[str, Any]:
    return {
        "require_access_code": bool(services.settings.panel_access_code.strip()),
        "show_demo_hints": bool(services.settings.show_demo_hints),
        "docs_enabled": not bool(services.settings.disable_docs),
    }


@router.post("/api/auth/login", response_model=TokenResponse)
async def login(
    body: LoginRequest,
    request: Request,
    services: AppServices = Depends(get_services),
) -> TokenResponse:
    ip = _client_ip(request)
    _check_login_rate_limit(
        ip,
        services.settings.login_max_attempts,
        services.settings.login_window_seconds,
    )

    expected_code = services.settings.panel_access_code.strip()
    is_web_panel = request.headers.get("x-storybridge-panel", "").strip() == "1"
    if expected_code and (is_web_panel or body.access_code or request.headers.get("x-panel-code")):
        supplied_code = (body.access_code or request.headers.get("x-panel-code", "")).strip()
        if not supplied_code or not secrets.compare_digest(supplied_code, expected_code):
            _record_login_failure(ip)
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail="安全访问口令错误",
            )

    with services.db.session() as conn:
        row = conn.execute("SELECT * FROM accounts WHERE username = ?", (body.username,)).fetchone()
    if not row or not verify_password(body.password, row["password_hash"]):
        _record_login_failure(ip)
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid username or password")

    _clear_login_failures(ip)
    account = dict(row)
    access = services.tokens.mint_access_token(account["id"], account["username"], account["slot"])
    refresh = services.tokens.mint_refresh_token(account["id"], account["username"], account["slot"])
    return TokenResponse(
        access_token=access,
        refresh_token=refresh,
        expires_in=services.settings.access_token_ttl_seconds,
        account=_to_account_out(account, services, request),
    )


@router.post("/api/auth/refresh", response_model=TokenResponse)
async def refresh_token(
    body: RefreshRequest,
    request: Request,
    services: AppServices = Depends(get_services),
) -> TokenResponse:
    try:
        payload = services.tokens.verify_jwt(body.refresh_token, expected_type="refresh")
    except jwt.InvalidTokenError as exc:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail=f"Invalid refresh token: {exc}") from exc

    with services.db.session() as conn:
        row = conn.execute("SELECT * FROM accounts WHERE id = ?", (payload["sub"],)).fetchone()
    if not row:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Account not found")

    account = dict(row)
    access = services.tokens.mint_access_token(account["id"], account["username"], account["slot"])
    refresh = services.tokens.mint_refresh_token(account["id"], account["username"], account["slot"])
    return TokenResponse(
        access_token=access,
        refresh_token=refresh,
        expires_in=services.settings.access_token_ttl_seconds,
        account=_to_account_out(account, services, request),
    )


@router.get("/api/auth/me", response_model=AccountOut)
async def me(
    request: Request,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> AccountOut:
    return _to_account_out(account, services, request)


@router.post("/api/sso/tickets", response_model=SsoTicketResponse)
async def create_sso_ticket(
    body: SsoTicketRequest,
    request: Request,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> SsoTicketResponse:
    now = time.time()
    ttl = services.settings.sso_ticket_ttl_seconds
    ticket = secrets.token_urlsafe(32)
    with services.db.session() as conn:
        conn.execute("DELETE FROM sso_tickets WHERE expires_at <= ?", (now,))
        conn.execute(
            """
            INSERT INTO sso_tickets (ticket, account_id, target, expires_at, consumed_at, created_at)
            VALUES (?, ?, ?, ?, NULL, ?)
            """,
            (ticket, account["id"], body.target, now + ttl, now),
        )

    if body.target == "tavern" and services.settings.tavern_public_base_url:
        callback_path = f"/sso/tavern/callback?ticket={ticket}"
        base = _resolve_public_url(services.settings.tavern_public_base_url, request)
        callback_url = f"{base}{callback_path}"
    elif body.target == "novel" and services.settings.novel_public_base_url:
        callback_path = f"/sso/novel/callback?ticket={ticket}&redirect=/"
        base = _resolve_public_url(services.settings.novel_public_base_url, request)
        callback_url = f"{base}{callback_path}"
    elif body.target == "tavern":
        callback_path = f"/sso/tavern/callback?ticket={ticket}&redirect=/tavern/"
        base = str(request.base_url).rstrip("/")
        callback_url = f"{base}{callback_path}"
    else:
        callback_path = f"/sso/novel/callback?ticket={ticket}&redirect=/novel/"
        base = str(request.base_url).rstrip("/")
        callback_url = f"{base}{callback_path}"

    return SsoTicketResponse(
        ticket=ticket,
        target=body.target,
        expires_in=ttl,
        callback_path=callback_path,
        callback_url=callback_url,
    )


def _consume_sso_ticket(services: AppServices, ticket: str, expected_target: str) -> dict[str, Any]:
    now = time.time()
    with services.db.session() as conn:
        row = conn.execute(
            """
            SELECT t.ticket, t.target, t.expires_at, a.*
            FROM sso_tickets t
            JOIN accounts a ON a.id = t.account_id
            WHERE t.ticket = ?
            """,
            (ticket,),
        ).fetchone()
        if not row:
            raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid or already used SSO ticket")
        # Immediately destroy ticket (single-use) regardless of expiry or target mismatch
        cur = conn.execute("DELETE FROM sso_tickets WHERE ticket = ?", (ticket,))
        if cur.rowcount != 1:
            raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="SSO ticket already consumed")
        if row["target"] != expected_target:
            raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="SSO ticket target mismatch")
        if float(row["expires_at"]) <= now:
            raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="SSO ticket expired")
        return dict(row)


@router.get("/sso/tavern/callback")
async def tavern_sso_callback(
    ticket: str = Query(..., min_length=8),
    redirect: str = Query(default="/"),
    services: AppServices = Depends(get_services),
) -> RedirectResponse:
    account = _consume_sso_ticket(services, ticket, expected_target="tavern")
    st_password = services.secrets.decrypt(account["st_password_enc"])
    try:
        login_result = await services.clients.sillytavern.login_and_get_cookies(
            handle=account["st_handle"],
            password=st_password,
        )
    except Exception as exc:
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail=f"SillyTavern SSO login failed: {exc}",
        ) from exc

    safe_redirect = redirect if redirect.startswith("/") and not redirect.startswith("//") else "/"
    resp = RedirectResponse(url=safe_redirect, status_code=status.HTTP_302_FOUND)
    for cookie_header in login_result.set_cookie_headers:
        resp.headers.append("set-cookie", cookie_header)
    return resp


@router.get("/sso/novel/callback")
async def novel_sso_callback(
    ticket: str = Query(..., min_length=8),
    redirect: str = Query(default="/novel/"),
    services: AppServices = Depends(get_services),
) -> RedirectResponse:
    account = _consume_sso_ticket(services, ticket, expected_target="novel")
    signed_cookie = services.tokens.mint_slot_cookie(account["id"], account["slot"])

    safe_redirect = redirect if redirect.startswith("/") and not redirect.startswith("//") else "/novel/"
    resp = RedirectResponse(url=safe_redirect, status_code=status.HTTP_302_FOUND)
    resp.set_cookie(
        key=services.settings.slot_cookie_name,
        value=signed_cookie,
        max_age=services.settings.slot_cookie_ttl_seconds,
        httponly=True,
        secure=services.settings.cookie_secure,
        samesite="lax",
        path="/",
    )
    mumu_password = services.secrets.decrypt(account["mumu_password_enc"])
    mumu_cookies = await services.clients.mumu.login_local(
        slot=int(account["slot"]),
        username=str(account["mumu_username"]),
        password=mumu_password,
    )
    for cookie_header in mumu_cookies:
        resp.headers.append("set-cookie", cookie_header)
    return resp
