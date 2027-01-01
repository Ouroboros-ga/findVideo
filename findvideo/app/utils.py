"""Shared URL extraction, filename sanitization, HTTP client, and header helpers."""

from __future__ import annotations

import re
from urllib.parse import quote, urlparse

import httpx

_URL_PATTERN = re.compile(r"https?://[^\s<>\"'\]）)】》，。！？；]+", re.IGNORECASE)
_TRAILING_PUNCT = re.compile(r"[.,;:!?，。！？；：）】》\"'`]+$")
_INVALID_FILENAME_CHARS = re.compile(r'[<>:"/\\|?*\x00-\x1f]')

_CONTENT_TYPE_EXT_MAP = {
    "image/jpeg": "jpg",
    "image/jpg": "jpg",
    "image/png": "png",
    "image/webp": "webp",
    "image/gif": "gif",
    "image/avif": "avif",
    "video/mp4": "mp4",
    "video/webm": "webm",
    "video/quicktime": "mov",
    "audio/mpeg": "mp3",
    "audio/mp3": "mp3",
    "audio/mp4": "m4a",
    "audio/aac": "aac",
    "audio/ogg": "ogg",
    "audio/webm": "webm",
}


def extract_url(raw_text: str) -> str:
    """Extract the first HTTP/HTTPS URL from messy social-media share copy."""
    if not raw_text or not raw_text.strip():
        raise ValueError("请输入或粘贴包含链接的内容。")
    match = _URL_PATTERN.search(raw_text.strip())
    if not match:
        raise ValueError("未在输入内容中识别到有效的 http/https 链接。")
    url = _TRAILING_PUNCT.sub("", match.group(0))
    if not url.lower().startswith(("http://", "https://")):
        raise ValueError("仅支持 http/https 协议链接。")
    return url


def sanitize_filename(name: str, max_len: int = 80, fallback: str = "media") -> str:
    """Clean a title into a Windows/macOS/Linux-safe filename stem."""
    cleaned = _INVALID_FILENAME_CHARS.sub(" ", name or "")
    cleaned = re.sub(r"\s+", " ", cleaned).strip(" .")
    if not cleaned:
        return fallback
    if len(cleaned) > max_len:
        cleaned = cleaned[:max_len].rstrip(" .")
    return cleaned or fallback


def build_content_disposition(filename: str, inline: bool = False) -> str:
    """Build RFC 5987 Content-Disposition header safe for non-ASCII filenames."""
    disposition = "inline" if inline else "attachment"
    ascii_name = filename.encode("ascii", "ignore").decode("ascii").strip()
    ascii_name = _INVALID_FILENAME_CHARS.sub("_", ascii_name)
    if not ascii_name or ascii_name.startswith("."):
        ext = filename.rsplit(".", 1)[-1] if "." in filename else "bin"
        ext = re.sub(r"[^A-Za-z0-9]", "", ext) or "bin"
        ascii_name = f"download.{ext}"
    encoded_utf8 = quote(filename, safe="")
    return f'{disposition}; filename="{ascii_name}"; filename*=UTF-8\'\'{encoded_utf8}'


def guess_ext_from_content_type(content_type: str | None, default: str = "bin") -> str:
    if not content_type:
        return default
    mime = content_type.split(";", 1)[0].strip().lower()
    return _CONTENT_TYPE_EXT_MAP.get(mime, default)


def format_size(num_bytes: int | None) -> str | None:
    """Format byte size into human-readable B/KB/MB/GB string."""
    if num_bytes is None or num_bytes <= 0:
        return None
    units = ("B", "KB", "MB", "GB")
    value = float(num_bytes)
    for unit in units:
        if value < 1024.0 or unit == units[-1]:
            if unit == "B":
                return f"{int(value)} B"
            return f"{value:.2f} {unit}"
        value /= 1024.0
    return None


def normalize_url_ext(url: str, default: str = "jpg") -> str:
    """Infer a safe file extension from a media URL path or query parameters."""
    parsed = urlparse(url)
    path = parsed.path.lower()
    if "." in path.rsplit("/", 1)[-1]:
        candidate = path.rsplit(".", 1)[-1].split("!", 1)[0].split("@", 1)[0]
        candidate = re.sub(r"[^a-z0-9]", "", candidate)
        if candidate in {"jpg", "jpeg", "png", "webp", "gif", "avif", "mp4", "webm", "mov", "m4a", "mp3", "aac"}:
            return "jpg" if candidate == "jpeg" else candidate
    query_fmt = re.search(r"(?:^|&)format=([a-z0-9]+)", parsed.query.lower())
    if query_fmt:
        fmt = query_fmt.group(1)
        if fmt in {"jpg", "jpeg", "png", "webp", "gif", "mp4"}:
            return "jpg" if fmt == "jpeg" else fmt
    return default


def make_http_client(
    proxy_url: str = "",
    timeout: float = 20.0,
    follow_redirects: bool = True,
) -> httpx.AsyncClient:
    """Create a configured httpx.AsyncClient respecting optional proxy settings."""
    kwargs: dict = {
        "follow_redirects": follow_redirects,
        "timeout": httpx.Timeout(timeout, connect=10.0),
    }
    if proxy_url and proxy_url.strip():
        kwargs["proxy"] = proxy_url.strip()
    return httpx.AsyncClient(**kwargs)
