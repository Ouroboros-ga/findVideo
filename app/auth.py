"""First-time password authentication, signed session cookies, and rate limiting."""

from __future__ import annotations

import hashlib
import hmac
import time
from collections import defaultdict, deque

from fastapi import Depends, HTTPException, Request, Response, status

from app.config import Settings

SESSION_COOKIE_NAME = "fv_session"
_MAX_FAILURES = 10
_WINDOW_SECONDS = 300.0


class LoginRateLimiter:
    """In-memory per-IP sliding-window failed-login limiter."""

    def __init__(self, max_failures: int = _MAX_FAILURES, window_seconds: float = _WINDOW_SECONDS) -> None:
        self.max_failures = max_failures
        self.window_seconds = window_seconds
        self._failures: dict[str, deque[float]] = defaultdict(deque)

    def _prune(self, client_ip: str, now: float) -> deque[float]:
        q = self._failures[client_ip]
        cutoff = now - self.window_seconds
        while q and q[0] < cutoff:
            q.popleft()
        return q

    def is_blocked(self, client_ip: str) -> bool:
        now = time.monotonic()
        q = self._prune(client_ip, now)
        return len(q) >= self.max_failures

    def record_failure(self, client_ip: str) -> None:
        now = time.monotonic()
        q = self._prune(client_ip, now)
        q.append(now)

    def reset(self, client_ip: str) -> None:
        self._failures.pop(client_ip, None)


def get_client_ip(request: Request) -> str:
    forwarded = request.headers.get("x-forwarded-for", "").split(",")[0].strip()
    if forwarded:
        return forwarded
    return request.client.host if request.client else "unknown"


def verify_password(input_password: str, expected_password: str) -> bool:
    return hmac.compare_digest(
        input_password.encode("utf-8"),
        expected_password.encode("utf-8"),
    )


def sign_session_token(secret: str, ttl_days: int) -> str:
    issued = int(time.time())
    expires = issued + max(1, ttl_days) * 86400
    payload = f"{issued}.{expires}"
    sig = hmac.new(
        secret.encode("utf-8"),
        payload.encode("utf-8"),
        hashlib.sha256,
    ).hexdigest()
    return f"{payload}.{sig}"


def verify_session_token(token: str | None, secret: str) -> bool:
    if not token:
        return False
    parts = token.split(".")
    if len(parts) != 3:
        return False
    issued_s, expires_s, provided_sig = parts
    try:
        expires = int(expires_s)
        int(issued_s)
    except ValueError:
        return False
    if expires < int(time.time()):
        return False

    payload = f"{issued_s}.{expires_s}"
    expected_sig = hmac.new(
        secret.encode("utf-8"),
        payload.encode("utf-8"),
        hashlib.sha256,
    ).hexdigest()
    return hmac.compare_digest(provided_sig, expected_sig)


def set_session_cookie(response: Response, request: Request, settings: Settings) -> None:
    token = sign_session_token(settings.session_secret, settings.session_ttl_days)
    is_https = (
        request.url.scheme == "https"
        or request.headers.get("x-forwarded-proto", "").lower() == "https"
    )
    response.set_cookie(
        key=SESSION_COOKIE_NAME,
        value=token,
        max_age=max(1, settings.session_ttl_days) * 86400,
        httponly=True,
        samesite="lax",
        secure=is_https,
        path="/",
    )


def clear_session_cookie(response: Response) -> None:
    response.delete_cookie(key=SESSION_COOKIE_NAME, path="/")


def is_authenticated(request: Request, settings: Settings) -> bool:
    token = request.cookies.get(SESSION_COOKIE_NAME)
    return verify_session_token(token, settings.session_secret)


def get_settings_dep(request: Request) -> Settings:
    return request.app.state.settings


def require_auth(
    request: Request,
    settings: Settings = Depends(get_settings_dep),
) -> None:
    if not is_authenticated(request, settings):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="尚未验证访问密码或会话已过期，请重新验证。",
        )
