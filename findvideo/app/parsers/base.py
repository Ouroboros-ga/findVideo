"""Shared parser utilities, exceptions, UA constants, and TokenStore registration."""

from __future__ import annotations

import http.cookiejar
from typing import Any
from urllib.parse import urljoin

from app.models import MediaItem, MediaType
from app.token_store import MediaResource, TokenStore
from app.utils import make_http_client

DESKTOP_UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
    "AppleWebKit/537.36 (KHTML, like Gecko) "
    "Chrome/134.0.0.0 Safari/537.36"
)

MOBILE_UA = (
    "Mozilla/5.0 (iPhone; CPU iPhone OS 18_2 like Mac OS X) "
    "AppleWebKit/605.1.15 (KHTML, like Gecko) "
    "Version/18.2 Mobile/15E148 Safari/604.1"
)


class ParseError(Exception):
    """Domain-level parsing error surfaced cleanly to API callers."""

    def __init__(self, message: str, status_code: int = 422) -> None:
        super().__init__(message)
        self.message = message
        self.status_code = status_code


def register_media_item(
    token_store: TokenStore,
    *,
    url: str,
    filename: str,
    ext: str,
    media_type: MediaType,
    label: str,
    headers: dict[str, str] | None = None,
    use_proxy: bool = False,
    width: int | None = None,
    height: int | None = None,
    duration: float | None = None,
    size_hint: str | None = None,
    ytdlp_url: str | None = None,
    ytdlp_format: str | None = None,
    ytdlp_cookies_header: str | None = None,
    ytdlp_merge_ext: str | None = None,
    preview_url_override: str | None = None,
    live_video_token: str | None = None,
    live_video_download_url: str | None = None,
) -> MediaItem:
    """Register an upstream resource in TokenStore and build a MediaItem DTO."""
    clean_ext = ext.lstrip(".").lower() or "bin"
    full_filename = filename if filename.lower().endswith(f".{clean_ext}") else f"{filename}.{clean_ext}"
    resource = MediaResource(
        url=url,
        filename=full_filename,
        ext=clean_ext,
        media_type=media_type,
        headers=dict(headers or {}),
        use_proxy=use_proxy,
        ytdlp_url=ytdlp_url,
        ytdlp_format=ytdlp_format,
        ytdlp_cookies_header=ytdlp_cookies_header,
        ytdlp_merge_ext=ytdlp_merge_ext,
    )
    token = token_store.register(resource)
    return MediaItem(
        token=token,
        type=media_type,
        label=label,
        preview_url=preview_url_override or f"/api/media/{token}",
        download_url=f"/api/download/{token}",
        filename=full_filename,
        ext=clean_ext,
        width=width,
        height=height,
        duration=duration,
        size_hint=size_hint,
        live_video_token=live_video_token,
        live_video_download_url=live_video_download_url,
    )


async def resolve_redirect(
    url: str,
    *,
    proxy_url: str = "",
    headers: dict[str, str] | None = None,
    timeout: float = 15.0,
) -> str:
    """Follow HTTP redirects on short URLs and return the resolved final URL."""
    req_headers = {"User-Agent": DESKTOP_UA}
    if headers:
        req_headers.update(headers)
    async with make_http_client(proxy_url=proxy_url, timeout=timeout, follow_redirects=True) as client:
        resp = await client.get(url, headers=req_headers)
        return str(resp.url)


async def resolve_first_redirect(
    url: str,
    *,
    proxy_url: str = "",
    headers: dict[str, str] | None = None,
    timeout: float = 15.0,
) -> str:
    """Resolve only the first 3xx Location header verbatim without double-following."""
    req_headers = {"User-Agent": DESKTOP_UA}
    if headers:
        req_headers.update(headers)
    async with make_http_client(proxy_url=proxy_url, timeout=timeout, follow_redirects=False) as client:
        resp = await client.get(url, headers=req_headers)
        location = resp.headers.get("location")
        if 300 <= resp.status_code < 400 and location:
            return urljoin(url, location)
        return str(resp.url)


def inject_cookie_header(ydl: Any, cookie_header: str, domain: str) -> None:
    """Populate a YoutubeDL instance's cookiejar from a raw Cookie header string."""
    if not cookie_header or not cookie_header.strip():
        return
    jar = getattr(ydl, "cookiejar", None)
    if jar is None:
        return
    normalized_domain = domain if domain.startswith(".") else f".{domain}"
    for part in cookie_header.split(";"):
        piece = part.strip()
        if not piece or "=" not in piece:
            continue
        name, value = piece.split("=", 1)
        name = name.strip()
        if not name:
            continue
        cookie = http.cookiejar.Cookie(
            version=0,
            name=name,
            value=value.strip(),
            port=None,
            port_specified=False,
            domain=normalized_domain,
            domain_specified=True,
            domain_initial_dot=normalized_domain.startswith("."),
            path="/",
            path_specified=True,
            secure=False,
            expires=None,
            discard=True,
            comment=None,
            comment_url=None,
            rest={},
            rfc2109=False,
        )
        jar.set_cookie(cookie)
