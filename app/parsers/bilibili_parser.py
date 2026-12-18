"""Bilibili parser supporting BV/av videos, b23.tv short links, and Opus/Dynamic image posts."""

from __future__ import annotations

import asyncio
import json
import re
from typing import Any
from urllib.parse import urlparse

import yt_dlp

from app.config import Settings
from app.models import ContentKind, MediaItem, ParseResult
from app.parsers.base import (
    DESKTOP_UA,
    ParseError,
    inject_cookie_header,
    register_media_item,
    resolve_redirect,
)
from app.token_store import TokenStore
from app.utils import format_size, make_http_client, normalize_url_ext, sanitize_filename

_DYNAMIC_ID_RE = re.compile(
    r"(?:t\.bilibili\.com/|bilibili\.com/(?:opus|dynamic)/)(\d+)",
    re.IGNORECASE,
)
_INITIAL_STATE_RE = re.compile(
    r"window\.__INITIAL_STATE__\s*=\s*(\{.*?\});\s*\(function",
    re.DOTALL,
)
_AT_SUFFIX_RE = re.compile(r"@[^/?#]+$")


def _strip_bili_image_resize(url: str) -> str:
    clean = url.strip()
    if clean.startswith("//"):
        clean = "https:" + clean
    elif clean.startswith("http://"):
        clean = "https://" + clean[len("http://") :]
    return _AT_SUFFIX_RE.sub("", clean)


def _bili_headers(settings: Settings, referer: str = "https://www.bilibili.com/") -> dict[str, str]:
    headers = {
        "User-Agent": DESKTOP_UA,
        "Referer": referer,
    }
    if settings.bilibili_cookie:
        headers["Cookie"] = settings.bilibili_cookie
    return headers


def _extract_ytdlp_bili(url: str, settings: Settings) -> dict[str, Any]:
    def _run_once(use_proxy: bool) -> dict[str, Any]:
        opts: dict[str, Any] = {
            "quiet": True,
            "no_warnings": True,
            "skip_download": True,
            "noplaylist": True,
            "http_headers": _bili_headers(settings),
        }
        if use_proxy and settings.proxy_url:
            opts["proxy"] = settings.proxy_url
        with yt_dlp.YoutubeDL(opts) as ydl:
            if settings.bilibili_cookie:
                inject_cookie_header(ydl, settings.bilibili_cookie, ".bilibili.com")
            info = ydl.extract_info(url, download=False)
        if not isinstance(info, dict):
            raise ParseError("未能解析该 B站视频信息。")
        return info

    try:
        # Prefer direct domestic connection; fallback to configured proxy on network/geo error
        return _run_once(use_proxy=False)
    except ParseError:
        raise
    except Exception:
        if settings.proxy_url:
            return _run_once(use_proxy=True)
        raise


def _collect_pics_from_module(major: dict[str, Any]) -> list[str]:
    urls: list[str] = []
    if not isinstance(major, dict):
        return urls
    major_type = major.get("type")
    if major_type == "MAJOR_TYPE_DRAW":
        for item in ((major.get("draw") or {}).get("items") or []):
            if isinstance(item, dict) and item.get("src"):
                urls.append(str(item["src"]))
    elif major_type == "MAJOR_TYPE_OPUS":
        for pic in ((major.get("opus") or {}).get("pics") or []):
            if isinstance(pic, dict) and pic.get("url"):
                urls.append(str(pic["url"]))
    return urls


def _extract_opus_html_pics(html: str) -> tuple[str, str, list[str]]:
    match = _INITIAL_STATE_RE.search(html)
    if not match:
        return "", "", []
    try:
        state = json.loads(match.group(1))
    except json.JSONDecodeError:
        return "", "", []

    detail = state.get("detail") or {}
    author = ""
    title = ""
    pics: list[str] = []

    basic = detail.get("basic") or {}
    author = str((detail.get("modules") or [{}])[0].get("module_author", {}).get("name") or "") if isinstance(detail.get("modules"), list) else ""
    for mod in (detail.get("modules") or []):
        if not isinstance(mod, dict):
            continue
        if mod.get("module_type") == "MODULE_TYPE_AUTHOR":
            author = str((mod.get("module_author") or {}).get("name") or author)
        elif mod.get("module_type") == "MODULE_TYPE_TITLE":
            title = str((mod.get("module_title") or {}).get("text") or title)
        elif mod.get("module_type") == "MODULE_TYPE_CONTENT":
            for para in ((mod.get("module_content") or {}).get("paragraphs") or []):
                if not isinstance(para, dict):
                    continue
                for pic in ((para.get("pic") or {}).get("pics") or []):
                    if isinstance(pic, dict) and pic.get("url"):
                        pics.append(str(pic["url"]))
    if not title and basic.get("title"):
        title = str(basic["title"])
    return title, author, pics


async def _parse_dynamic_or_opus(
    dynamic_id: str,
    canonical_url: str,
    settings: Settings,
    token_store: TokenStore,
) -> ParseResult:
    api_url = f"https://api.bilibili.com/x/polymer/web-dynamic/v1/detail?id={dynamic_id}"
    headers = _bili_headers(settings, referer="https://t.bilibili.com/")

    raw_pics: list[str] = []
    title = ""
    author = ""
    avatar: str | None = None
    embedded_bvid: str | None = None

    try:
        async with make_http_client(proxy_url=settings.proxy_url, timeout=15.0) as client:
            resp = await client.get(api_url, headers=headers)
            if resp.status_code == 200:
                payload = resp.json()
                item = ((payload.get("data") or {}).get("item")) if isinstance(payload, dict) else None
                if isinstance(item, dict):
                    modules = item.get("modules") or {}
                    mod_author = modules.get("module_author") or {}
                    author = str(mod_author.get("name") or "")
                    avatar = mod_author.get("face")

                    mod_dyn = modules.get("module_dynamic") or {}
                    desc = mod_dyn.get("desc") or {}
                    major = mod_dyn.get("major") or {}
                    opus = major.get("opus") or {}
                    title = str(opus.get("title") or (opus.get("summary") or {}).get("text") or desc.get("text") or "")

                    raw_pics.extend(_collect_pics_from_module(major))
                    if major.get("type") == "MAJOR_TYPE_ARCHIVE":
                        embedded_bvid = (major.get("archive") or {}).get("bvid")

                    # Check forwarded dynamic if root has no pics
                    if not raw_pics and isinstance(item.get("orig"), dict):
                        orig_dyn = (item["orig"].get("modules") or {}).get("module_dynamic") or {}
                        orig_major = orig_dyn.get("major") or {}
                        raw_pics.extend(_collect_pics_from_module(orig_major))
                        if not title:
                            title = str((orig_dyn.get("desc") or {}).get("text") or "")
                        if not embedded_bvid and orig_major.get("type") == "MAJOR_TYPE_ARCHIVE":
                            embedded_bvid = (orig_major.get("archive") or {}).get("bvid")
    except Exception:
        pass

    # HTML fallback for Opus pages
    if not raw_pics and not embedded_bvid:
        try:
            async with make_http_client(proxy_url=settings.proxy_url, timeout=15.0) as client:
                html_resp = await client.get(
                    f"https://www.bilibili.com/opus/{dynamic_id}",
                    headers=_bili_headers(settings),
                )
                if html_resp.status_code == 200:
                    html_title, html_author, html_pics = _extract_opus_html_pics(html_resp.text)
                    title = title or html_title
                    author = author or html_author
                    raw_pics.extend(html_pics)
        except Exception:
            pass

    if not raw_pics and embedded_bvid:
        return await _parse_video(f"https://www.bilibili.com/video/{embedded_bvid}", settings, token_store)

    if not raw_pics:
        raise ParseError("未能在该 B站动态中提取到图文原图（如受风控限制请在设置中配置 BILIBILI_COOKIE）。")

    stem = sanitize_filename(title or f"Bilibili_{author or 'user'}_{dynamic_id[-6:]}", max_len=50)
    dl_headers = _bili_headers(settings)
    images: list[MediaItem] = []
    dedup_urls: list[str] = []
    seen: set[str] = set()
    for u in raw_pics:
        orig = _strip_bili_image_resize(u)
        if orig not in seen:
            seen.add(orig)
            dedup_urls.append(orig)

    for idx, pic_url in enumerate(dedup_urls, start=1):
        ext = normalize_url_ext(pic_url, default="jpg")
        suffix = f"_{idx:02d}" if len(dedup_urls) > 1 else ""
        images.append(
            register_media_item(
                token_store,
                url=pic_url,
                filename=f"{stem}{suffix}",
                ext=ext,
                media_type="image",
                label=f"原图 {idx}" if len(dedup_urls) > 1 else "高清原图",
                headers=dl_headers,
                use_proxy=bool(settings.proxy_url),
            )
        )

    return ParseResult(
        platform="bilibili",
        platform_label="哔哩哔哩",
        source_url=canonical_url,
        content_kind="gallery",
        content_kind_label=f"B站图文动态（{len(images)} 张原图）",
        title=stem,
        author=author,
        author_avatar=avatar,
        cover_url=images[0].preview_url if images else None,
        images=images,
    )


async def _parse_video(url: str, settings: Settings, token_store: TokenStore) -> ParseResult:
    try:
        info = await asyncio.to_thread(_extract_ytdlp_bili, url, settings)
    except ParseError:
        raise
    except Exception as exc:
        msg = str(exc)
        lower = msg.lower()
        if "412" in msg or "rate limit" in lower:
            raise ParseError(
                "B站触发风控限制（HTTP 412），请在设置中配置 BILIBILI_COOKIE 或直接在 App「浏览」Tab 切换 B站登录后下载。"
            ) from exc
        if "login" in lower or "premium" in lower or "supporter" in lower or "-403" in msg:
            raise ParseError(
                "该 B站视频需要登录或大会员权限：请使用 App「浏览」Tab 切换 B站登录后直接下载，或在设置中配置 BILIBILI_COOKIE。"
            ) from exc
        if "geo-restricted" in lower or "-404" in msg:
            raise ParseError(
                "该 B站视频可能受地区限制或已下架；如有代理/大会员 Cookie 可配置后再试，或使用 App「浏览」Tab 直接播放提取。"
            ) from exc
        raise ParseError(f"B站视频解析失败：{exc}（大会员或高画质内容可配置 BILIBILI_COOKIE）") from exc

    source_url = str(info.get("webpage_url") or url)
    stem = sanitize_filename(str(info.get("title") or "Bilibili_Video"), max_len=60)
    author = str(info.get("uploader") or "")
    duration = float(info["duration"]) if info.get("duration") else None
    dl_headers = _bili_headers(settings)
    cookie_hdr = settings.bilibili_cookie or None

    images: list[MediaItem] = []
    videos: list[MediaItem] = []
    audios: list[MediaItem] = []
    cover_url: str | None = None

    thumb = info.get("thumbnail")
    if isinstance(thumb, str) and thumb.startswith("http"):
        thumb_orig = _strip_bili_image_resize(thumb)
        cover_item = register_media_item(
            token_store,
            url=thumb_orig,
            filename=f"{stem}_封面",
            ext=normalize_url_ext(thumb_orig, default="jpg"),
            media_type="image",
            label="高清封面原图",
            headers=dl_headers,
            use_proxy=False,
        )
        images.append(cover_item)
        cover_url = cover_item.preview_url

    formats = [f for f in (info.get("formats") or []) if isinstance(f, dict)]
    progressive = [
        f
        for f in formats
        if isinstance(f.get("url"), str)
        and f.get("vcodec") not in (None, "none")
        and f.get("acodec") not in (None, "none")
    ]
    preview_direct = progressive[0]["url"] if progressive else None

    heights = sorted(
        {
            int(f.get("height") or 0)
            for f in formats
            if f.get("vcodec") not in (None, "none") and int(f.get("height") or 0) > 0
        },
        reverse=True,
    )

    tiers: list[tuple[int, str]] = []
    for target in (2160, 1080, 720, 480):
        if any(h >= target for h in heights):
            if target >= 2160:
                tier_label = "4K 超清 DASH"
            elif target >= 1080:
                tier_label = "1080P DASH 合并"
            else:
                tier_label = f"{target}P MP4"
            tiers.append((target, tier_label))
    if not tiers:
        tiers.append((1080, "最佳画质 MP4"))

    for max_h, label in tiers[:3]:
        matching = [
            f
            for f in formats
            if f.get("vcodec") not in (None, "none") and int(f.get("height") or 0) <= max_h
        ]
        matching.sort(key=lambda f: int(f.get("height") or 0), reverse=True)
        size_val = matching[0].get("filesize") or matching[0].get("filesize_approx") if matching else None
        videos.append(
            register_media_item(
                token_store,
                url=preview_direct or source_url,
                filename=f"{stem}_{max_h}P",
                ext="mp4",
                media_type="video",
                label=label,
                headers=dl_headers,
                use_proxy=False,
                height=max_h,
                duration=duration,
                size_hint=format_size(size_val),
                ytdlp_url=source_url,
                ytdlp_format=f"bestvideo[height<={max_h}]+bestaudio/best[height<={max_h}]/best",
                ytdlp_cookies_header=cookie_hdr,
                ytdlp_merge_ext="mp4",
                preview_url_override=None if preview_direct else cover_url,
            )
        )

    audio_fmts = [
        f
        for f in formats
        if f.get("acodec") not in (None, "none") and f.get("vcodec") in (None, "none")
    ]
    audio_fmts.sort(key=lambda f: float(f.get("abr") or 0), reverse=True)
    audio_direct = audio_fmts[0].get("url") if audio_fmts else None
    audio_size = audio_fmts[0].get("filesize") or audio_fmts[0].get("filesize_approx") if audio_fmts else None
    audios.append(
        register_media_item(
            token_store,
            url=audio_direct or source_url,
            filename=f"{stem}_音频",
            ext="m4a",
            media_type="audio",
            label="纯音频 M4A",
            headers=dl_headers,
            use_proxy=False,
            duration=duration,
            size_hint=format_size(audio_size),
            ytdlp_url=source_url,
            ytdlp_format="bestaudio[ext=m4a]/bestaudio",
            ytdlp_cookies_header=cookie_hdr,
            ytdlp_merge_ext="m4a",
        )
    )

    notice = "B站高画质采用 DASH 音视频分离流，点击下载将自动通过 FFmpeg 合并为完整 MP4。"
    if not settings.bilibili_cookie:
        notice += " 如需 1080P60/4K/大会员画质，可在 App「浏览」Tab 切换 B站登录后直接下载或同步 Cookie 到后端。"

    return ParseResult(
        platform="bilibili",
        platform_label="哔哩哔哩",
        source_url=source_url,
        content_kind="video",
        content_kind_label="B站视频",
        title=stem,
        author=author,
        cover_url=cover_url,
        images=images,
        videos=videos,
        audios=audios,
        notice=notice,
    )


async def parse_bilibili(url: str, settings: Settings, token_store: TokenStore) -> ParseResult:
    resolved_url = url
    host = urlparse(url).netloc.lower()
    if host in {"b23.tv", "www.b23.tv", "bili2233.cn", "www.bili2233.cn"}:
        resolved_url = await resolve_redirect(
            url,
            proxy_url=settings.proxy_url,
            headers={"User-Agent": DESKTOP_UA},
        )

    dyn_match = _DYNAMIC_ID_RE.search(resolved_url)
    if dyn_match:
        return await _parse_dynamic_or_opus(
            dyn_match.group(1),
            resolved_url.split("?", 1)[0],
            settings,
            token_store,
        )

    return await _parse_video(resolved_url, settings, token_store)
