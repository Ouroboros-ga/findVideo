"""Xiaohongshu (RED) parser supporting multi-image notes, videos, LivePhoto, and xsec_token preservation."""

from __future__ import annotations

import json
import re
from typing import Any
from urllib.parse import urlparse

import httpx
from yt_dlp.utils import js_to_json

from app.config import Settings
from app.models import ContentKind, MediaItem, ParseResult
from app.parsers.base import (
    DESKTOP_UA,
    MOBILE_UA,
    ParseError,
    register_media_item,
    resolve_first_redirect,
)
from app.token_store import TokenStore
from app.utils import make_http_client, normalize_url_ext, sanitize_filename

_NOTE_ID_RE = re.compile(r"/(?:explore|discovery/item|user/profile/[0-9a-f]+)/([0-9a-fA-F]{16,32})")
_STATE_ASSIGN_RE = re.compile(r"window\.__INITIAL_STATE__\s*=\s*\{")
_UNDEFINED_VALUE_RE = re.compile(r"(:\s*|,\s*|\[\s*)(?:undefined|void\s+0)(?=\s*[,}\]])")


def _xhs_headers(settings: Settings, *, mobile: bool = False) -> dict[str, str]:
    headers = {
        "User-Agent": MOBILE_UA if mobile else DESKTOP_UA,
        "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8",
        "Accept-Language": "zh-CN,zh;q=0.9,en;q=0.8",
        "Upgrade-Insecure-Requests": "1",
        "Sec-Fetch-Dest": "document",
        "Sec-Fetch-Mode": "navigate",
        "Sec-Fetch-Site": "none",
    }
    if not mobile:
        headers["Referer"] = "https://www.xiaohongshu.com/"
    if settings.xhs_cookie:
        headers["Cookie"] = settings.xhs_cookie
    return headers


def _ensure_https(url: str) -> str:
    clean = url.strip()
    if clean.startswith("//"):
        return "https:" + clean
    if clean.startswith("http://"):
        return "https://" + clean[len("http://") :]
    return clean


def _extract_balanced_json_object(text: str, start_brace_idx: int) -> str | None:
    """Scan from '{' respecting strings and escape sequences to find the matching '}'."""
    if start_brace_idx < 0 or start_brace_idx >= len(text) or text[start_brace_idx] != "{":
        return None
    depth = 0
    in_string = False
    quote_char = ""
    escaped = False
    for idx in range(start_brace_idx, len(text)):
        ch = text[idx]
        if in_string:
            if escaped:
                escaped = False
            elif ch == "\\":
                escaped = True
            elif ch == quote_char:
                in_string = False
            continue
        if ch in ('"', "'"):
            in_string = True
            quote_char = ch
        elif ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                return text[start_brace_idx : idx + 1]
    return None


def _extract_initial_state(html: str) -> dict[str, Any] | None:
    match = _STATE_ASSIGN_RE.search(html)
    if not match:
        return None
    brace_idx = match.end() - 1
    raw_json = _extract_balanced_json_object(html, brace_idx)
    if not raw_json:
        return None

    cleaned = _UNDEFINED_VALUE_RE.sub(r"\1null", raw_json)
    for candidate in (cleaned, None):
        text_to_parse = candidate
        if text_to_parse is None:
            try:
                text_to_parse = js_to_json(raw_json)
            except Exception:
                continue
        try:
            data = json.loads(text_to_parse)
            if isinstance(data, dict):
                return data
        except json.JSONDecodeError:
            continue
    return None


def _extract_note_from_state(state: dict[str, Any], note_id: str | None) -> dict[str, Any] | None:
    note_section = state.get("note") or {}
    detail_map = note_section.get("noteDetailMap") or {}
    if isinstance(detail_map, dict):
        if note_id and isinstance(detail_map.get(note_id), dict):
            nested = detail_map[note_id].get("note")
            if isinstance(nested, dict) and nested:
                return nested
        for entry in detail_map.values():
            if isinstance(entry, dict) and isinstance(entry.get("note"), dict) and entry["note"]:
                return entry["note"]
    if isinstance(note_section.get("note"), dict) and note_section["note"]:
        return note_section["note"]

    # Mobile H5 state fallback: state["noteData"]["data"]["noteData"]
    mobile_section = state.get("noteData") or {}
    if isinstance(mobile_section, dict):
        mobile_data = mobile_section.get("data") or {}
        if isinstance(mobile_data, dict):
            mobile_note = mobile_data.get("noteData")
            if isinstance(mobile_note, dict) and mobile_note:
                return mobile_note
            if mobile_data.get("imageList") or mobile_data.get("video"):
                return mobile_data

    return None


def _pick_xhs_stream_url(stream: dict[str, Any] | None) -> str | None:
    if not isinstance(stream, dict):
        return None
    for codec in ("h264", "h265", "av1"):
        entries = stream.get(codec)
        if isinstance(entries, list):
            for entry in entries:
                if isinstance(entry, dict) and entry.get("masterUrl"):
                    return _ensure_https(str(entry["masterUrl"]))
                if isinstance(entry, dict) and isinstance(entry.get("backupUrls"), list) and entry["backupUrls"]:
                    return _ensure_https(str(entry["backupUrls"][0]))
    return None


def _pick_xhs_image_url(img: dict[str, Any]) -> str | None:
    for key in ("urlDefault", "urlPre", "url"):
        val = img.get(key)
        if isinstance(val, str) and val.strip():
            return _ensure_https(val)
    info_list = img.get("infoList") or []
    for entry in info_list:
        if isinstance(entry, dict) and entry.get("url"):
            return _ensure_https(str(entry["url"]))
    trace_id = img.get("traceId")
    if isinstance(trace_id, str) and trace_id.strip():
        return f"https://sns-img-bd.xhscdn.com/{trace_id.strip().lstrip('/')}"
    return None


def _build_result_from_note(
    note: dict[str, Any],
    *,
    canonical_url: str,
    note_id: str,
    settings: Settings,
    token_store: TokenStore,
) -> ParseResult:
    user_info = note.get("user") or {}
    author = str(user_info.get("nickname") or user_info.get("nickName") or "")
    avatar = _ensure_https(str(user_info["avatar"])) if user_info.get("avatar") else None
    raw_title = str(note.get("title") or note.get("desc") or "").strip()
    stem = sanitize_filename(raw_title or f"XHS_{author or 'user'}_{note_id[-6:]}", max_len=50)

    dl_headers = {
        "User-Agent": DESKTOP_UA,
        "Referer": "https://www.xiaohongshu.com/",
    }
    if settings.xhs_cookie:
        dl_headers["Cookie"] = settings.xhs_cookie

    images: list[MediaItem] = []
    videos: list[MediaItem] = []
    cover_url: str | None = None
    has_live_photo = False

    note_type = str(note.get("type") or "").lower()
    video_obj = note.get("video") or {}
    is_video_note = note_type == "video" or bool(
        (video_obj.get("consumer") or {}).get("originVideoKey")
        or (video_obj.get("media") or {}).get("stream")
    )

    if is_video_note:
        origin_key = (video_obj.get("consumer") or {}).get("originVideoKey")
        video_url = (
            f"https://sns-video-bd.xhscdn.com/{str(origin_key).lstrip('/')}"
            if origin_key
            else _pick_xhs_stream_url((video_obj.get("media") or {}).get("stream"))
        )
        if video_url:
            dur = (video_obj.get("media") or {}).get("video", {}).get("duration") or video_obj.get("duration")
            videos.append(
                register_media_item(
                    token_store,
                    url=video_url,
                    filename=stem,
                    ext="mp4",
                    media_type="video",
                    label="无水印原片 MP4",
                    headers=dl_headers,
                    use_proxy=False,
                    duration=float(dur) if dur else None,
                )
            )

    image_list = note.get("imageList") or []
    total_imgs = len(image_list)
    for idx, img in enumerate(image_list, start=1):
        if not isinstance(img, dict):
            continue
        img_url = _pick_xhs_image_url(img)
        if not img_url:
            continue
        ext = normalize_url_ext(img_url, default="jpg")
        suffix = f"_{idx:02d}" if total_imgs > 1 else ""
        if is_video_note and total_imgs == 1:
            suffix = "_封面"

        live_token: str | None = None
        live_dl: str | None = None
        media_type: str = "image"
        live_url = _pick_xhs_stream_url(img.get("stream")) if img.get("livePhoto") else None
        if live_url:
            has_live_photo = True
            media_type = "live_photo"
            live_item = register_media_item(
                token_store,
                url=live_url,
                filename=f"{stem}{suffix}_实况",
                ext="mp4",
                media_type="video",
                label=f"实况动图 {idx}",
                headers=dl_headers,
                use_proxy=False,
            )
            live_token = live_item.token
            live_dl = live_item.download_url

        item = register_media_item(
            token_store,
            url=img_url,
            filename=f"{stem}{suffix}",
            ext=ext,
            media_type=media_type,  # type: ignore[arg-type]
            label=(
                "视频封面原图"
                if is_video_note
                else (f"实况 LivePhoto {idx}" if live_url else (f"原图 {idx}" if total_imgs > 1 else "高清原图"))
            ),
            headers=dl_headers,
            use_proxy=False,
            width=img.get("width"),
            height=img.get("height"),
            live_video_token=live_token,
            live_video_download_url=live_dl,
        )
        images.append(item)
        if cover_url is None:
            cover_url = item.preview_url

    if not images and not videos:
        raise ParseError("未能在该小红书笔记中提取到媒体文件（如需登录态请在设置中填写 XHS_COOKIE）。")

    if is_video_note:
        content_kind: ContentKind = "video"
        kind_label = "小红书无水印视频"
        notice = None
    elif has_live_photo:
        content_kind = "mixed"
        kind_label = "图文 + 实况 LivePhoto"
        notice = "已自动将实况 LivePhoto 拆解为高清静态原图与动图 MP4 视频。"
    else:
        content_kind = "gallery"
        kind_label = f"小红书无水印图集（{len(images)} 张原图）"
        notice = None

    return ParseResult(
        platform="xiaohongshu",
        platform_label="小红书",
        source_url=canonical_url,
        content_kind=content_kind,
        content_kind_label=kind_label,
        title=stem,
        author=author,
        author_avatar=avatar,
        cover_url=cover_url,
        images=images,
        videos=videos,
        notice=notice,
    )


async def _try_external_xhs_api(
    url: str,
    settings: Settings,
    token_store: TokenStore,
) -> ParseResult | None:
    base = settings.xhs_api_url.rstrip("/")
    if not base:
        return None
    try:
        async with make_http_client(proxy_url="", timeout=20.0) as client:
            resp = await client.post(
                f"{base}/xhs/detail",
                json={"url": url, "download": False},
            )
            if resp.status_code != 200:
                return None
            payload = resp.json()
            data = payload.get("data") if isinstance(payload, dict) else None
            if not isinstance(data, dict):
                return None
            urls = data.get("下载地址") or data.get("urls") or []
            if not isinstance(urls, list) or not urls:
                return None

            title = sanitize_filename(str(data.get("作品标题") or data.get("title") or "XHS_Note"), max_len=50)
            author = str(data.get("作者昵称") or data.get("author") or "")
            dl_headers = _xhs_headers(settings)
            images: list[MediaItem] = []
            videos: list[MediaItem] = []
            for idx, u in enumerate(urls, start=1):
                if not isinstance(u, str) or not u.startswith("http"):
                    continue
                ext = normalize_url_ext(u, default="jpg")
                if ext in {"mp4", "mov"}:
                    videos.append(
                        register_media_item(
                            token_store,
                            url=u,
                            filename=title if len(urls) == 1 else f"{title}_{idx:02d}",
                            ext=ext,
                            media_type="video",
                            label=f"视频 {idx}",
                            headers=dl_headers,
                            use_proxy=False,
                        )
                    )
                else:
                    images.append(
                        register_media_item(
                            token_store,
                            url=u,
                            filename=title if len(urls) == 1 else f"{title}_{idx:02d}",
                            ext=ext,
                            media_type="image",
                            label=f"原图 {idx}",
                            headers=dl_headers,
                            use_proxy=False,
                        )
                    )
            if not images and not videos:
                return None
            return ParseResult(
                platform="xiaohongshu",
                platform_label="小红书",
                source_url=url,
                content_kind="video" if videos and not images else ("mixed" if videos else "gallery"),
                content_kind_label="小红书笔记 (XHS-Downloader)",
                title=title,
                author=author,
                cover_url=images[0].preview_url if images else None,
                images=images,
                videos=videos,
            )
    except Exception:
        return None


def _is_risk_blocked_response(final_url: str, html: str) -> bool:
    lower_url = final_url.lower()
    if "/404/sec_" in lower_url or "xhs_sec_server" in lower_url or "/login" in lower_url:
        return True
    if "captcha" in lower_url:
        return True
    return "xhs_sec_server" in html or "error_code=300031" in html


async def _fetch_xhs_html(target_url: str, settings: Settings, *, mobile: bool) -> httpx.Response:
    headers = _xhs_headers(settings, mobile=mobile)
    try:
        async with make_http_client(proxy_url="", timeout=20.0) as client:
            return await client.get(target_url, headers=headers)
    except httpx.HTTPError:
        if settings.proxy_url:
            async with make_http_client(proxy_url=settings.proxy_url, timeout=20.0) as client:
                return await client.get(target_url, headers=headers)
        raise


def _build_url_variant(resolved_url: str, note_id: str, target_prefix: str) -> str | None:
    if note_id == "note":
        return None
    parsed = urlparse(resolved_url)
    query_suffix = f"?{parsed.query}" if parsed.query else ""
    scheme = parsed.scheme or "https"
    netloc = parsed.netloc or "www.xiaohongshu.com"
    return f"{scheme}://{netloc}/{target_prefix}/{note_id}{query_suffix}"


async def parse_xiaohongshu(url: str, settings: Settings, token_store: TokenStore) -> ParseResult:
    ext_result = await _try_external_xhs_api(url, settings, token_store)
    if ext_result is not None:
        return ext_result

    resolved_url = url
    host = urlparse(url).netloc.lower().split(":", 1)[0]
    if host in {"xhslink.com", "www.xhslink.com", "xhslink.cn", "www.xhslink.cn"}:
        short_headers = {
            "User-Agent": MOBILE_UA,
            "Accept-Language": "zh-CN,zh;q=0.9",
        }
        try:
            resolved_url = await resolve_first_redirect(url, proxy_url="", headers=short_headers)
        except httpx.HTTPError:
            if settings.proxy_url:
                resolved_url = await resolve_first_redirect(
                    url, proxy_url=settings.proxy_url, headers=short_headers
                )
            else:
                raise

    parsed_resolved = urlparse(resolved_url)
    match = _NOTE_ID_RE.search(parsed_resolved.path)
    note_id = match.group(1) if match else "note"

    attempts: list[tuple[str, bool]] = []
    if "/discovery/item/" in parsed_resolved.path or "app_share" in parsed_resolved.query:
        attempts.append((resolved_url, True))
        attempts.append((resolved_url, False))
        explore_variant = _build_url_variant(resolved_url, note_id, "explore")
        if explore_variant and explore_variant != resolved_url:
            attempts.append((explore_variant, False))
    else:
        attempts.append((resolved_url, False))
        discovery_variant = _build_url_variant(resolved_url, note_id, "discovery/item")
        if discovery_variant and discovery_variant != resolved_url:
            attempts.append((discovery_variant, True))

    saw_risk_block = False
    last_status: int | None = None
    for attempt_url, use_mobile in attempts:
        resp = await _fetch_xhs_html(attempt_url, settings, mobile=use_mobile)
        last_status = resp.status_code
        if resp.status_code != 200:
            continue
        final_url = str(resp.url)
        if _is_risk_blocked_response(final_url, resp.text):
            saw_risk_block = True
            continue
        state = _extract_initial_state(resp.text)
        if not state:
            continue
        note = _extract_note_from_state(state, note_id if note_id != "note" else None)
        if note:
            return _build_result_from_note(
                note,
                canonical_url=resolved_url,
                note_id=str(note.get("noteId") or note_id),
                settings=settings,
                token_store=token_store,
            )

    if saw_risk_block:
        raise ParseError(
            "小红书触发风控或分享链接中的 xsec_token 已失效，请从小红书 App 重新复制完整分享口令，或在设置中配置 XHS_COOKIE。"
        )
    if last_status is not None and last_status != 200:
        raise ParseError(f"小红书页面请求失败（HTTP {last_status}）。")
    raise ParseError(
        "未能从小红书页面解析笔记数据（可能缺少有效的 xsec_token，或需在设置中填写 XHS_COOKIE）。"
    )
