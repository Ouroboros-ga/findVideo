"""Xiaohongshu (RED) parser supporting multi-image notes, videos, LivePhoto, and xsec_token preservation."""

from __future__ import annotations

import json
import re
from typing import Any
from urllib.parse import urlparse

from app.config import Settings
from app.models import ContentKind, MediaItem, ParseResult
from app.parsers.base import DESKTOP_UA, ParseError, register_media_item, resolve_redirect
from app.token_store import TokenStore
from app.utils import make_http_client, normalize_url_ext, sanitize_filename

_NOTE_ID_RE = re.compile(r"/(?:explore|discovery/item|user/profile/[0-9a-f]+)/([0-9a-fA-F]{16,32})")
_INITIAL_STATE_RE = re.compile(
    r"window\.__INITIAL_STATE__\s*=\s*(\{.*?\})\s*</script>",
    re.DOTALL,
)
_UNDEFINED_VALUE_RE = re.compile(r"(:\s*|,\s*|\[\s*)undefined(?=\s*[,}\]])")


def _xhs_headers(settings: Settings) -> dict[str, str]:
    headers = {
        "User-Agent": DESKTOP_UA,
        "Referer": "https://www.xiaohongshu.com/",
        "Accept-Language": "zh-CN,zh;q=0.9",
    }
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


def _extract_initial_state(html: str) -> dict[str, Any] | None:
    match = _INITIAL_STATE_RE.search(html)
    if not match:
        return None
    raw_json = match.group(1).strip().rstrip(";")
    cleaned = _UNDEFINED_VALUE_RE.sub(r"\1null", raw_json)
    try:
        data = json.loads(cleaned)
        return data if isinstance(data, dict) else None
    except json.JSONDecodeError:
        return None


def _extract_note_from_state(state: dict[str, Any], note_id: str | None) -> dict[str, Any] | None:
    note_section = state.get("note") or {}
    detail_map = note_section.get("noteDetailMap") or {}
    if isinstance(detail_map, dict):
        if note_id and isinstance(detail_map.get(note_id), dict):
            nested = detail_map[note_id].get("note")
            if isinstance(nested, dict):
                return nested
        for entry in detail_map.values():
            if isinstance(entry, dict) and isinstance(entry.get("note"), dict):
                return entry["note"]
    if isinstance(note_section.get("note"), dict):
        return note_section["note"]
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
    author = str(user_info.get("nickname") or "")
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
                    use_proxy=bool(settings.proxy_url),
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
                use_proxy=bool(settings.proxy_url),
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
            use_proxy=bool(settings.proxy_url),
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
        async with make_http_client(proxy_url=settings.proxy_url, timeout=20.0) as client:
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
                            use_proxy=bool(settings.proxy_url),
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
                            use_proxy=bool(settings.proxy_url),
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


async def parse_xiaohongshu(url: str, settings: Settings, token_store: TokenStore) -> ParseResult:
    ext_result = await _try_external_xhs_api(url, settings, token_store)
    if ext_result is not None:
        return ext_result

    resolved_url = url
    host = urlparse(url).netloc.lower()
    headers = _xhs_headers(settings)
    if "xhslink.com" in host:
        resolved_url = await resolve_redirect(
            url,
            proxy_url=settings.proxy_url,
            headers=headers,
        )

    match = _NOTE_ID_RE.search(resolved_url)
    note_id = match.group(1) if match else "note"

    async with make_http_client(proxy_url=settings.proxy_url, timeout=20.0) as client:
        resp = await client.get(resolved_url, headers=headers)
        if resp.status_code != 200:
            raise ParseError(f"小红书页面请求失败（HTTP {resp.status_code}）。")

    state = _extract_initial_state(resp.text)
    if not state:
        raise ParseError("未能从小红书页面解析状态数据（可能触发验证码或需在设置中填写 XHS_COOKIE）。")

    note = _extract_note_from_state(state, note_id if note_id != "note" else None)
    if not note:
        raise ParseError("未在小红书页面中找到笔记正文与媒体信息。")

    return _build_result_from_note(
        note,
        canonical_url=resolved_url,
        note_id=str(note.get("noteId") or note_id),
        settings=settings,
        token_store=token_store,
    )
