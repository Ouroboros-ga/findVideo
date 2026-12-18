"""YouTube & YouTube Shorts parser via yt-dlp."""

from __future__ import annotations

import asyncio
from typing import Any

import yt_dlp

from app.config import Settings
from app.models import MediaItem, ParseResult
from app.parsers.base import DESKTOP_UA, ParseError, register_media_item
from app.token_store import TokenStore
from app.utils import format_size, normalize_url_ext, sanitize_filename


def _extract_youtube_info(url: str, settings: Settings) -> dict[str, Any]:
    opts: dict[str, Any] = {
        "quiet": True,
        "no_warnings": True,
        "skip_download": True,
        "noplaylist": True,
    }
    if settings.proxy_url:
        opts["proxy"] = settings.proxy_url
    with yt_dlp.YoutubeDL(opts) as ydl:
        info = ydl.extract_info(url, download=False)
    if not isinstance(info, dict):
        raise ParseError("未能解析该 YouTube 视频信息。")
    return info


def _pick_best_thumbnail(info: dict[str, Any]) -> str | None:
    thumbs = [
        t
        for t in (info.get("thumbnails") or [])
        if isinstance(t, dict) and isinstance(t.get("url"), str) and t["url"].startswith("http")
    ]
    if thumbs:
        thumbs.sort(
            key=lambda t: (
                int(t.get("width") or 0) * int(t.get("height") or 0),
                int(t.get("preference") or 0),
            ),
            reverse=True,
        )
        return thumbs[0]["url"]
    thumb = info.get("thumbnail")
    return thumb if isinstance(thumb, str) and thumb.startswith("http") else None


def _pick_progressive_preview_url(formats: list[dict[str, Any]]) -> str | None:
    progressive = [
        f
        for f in formats
        if isinstance(f, dict)
        and isinstance(f.get("url"), str)
        and f.get("ext") == "mp4"
        and f.get("vcodec") not in (None, "none")
        and f.get("acodec") not in (None, "none")
    ]
    if not progressive:
        return None
    progressive.sort(key=lambda f: int(f.get("height") or 0), reverse=True)
    return progressive[0]["url"]


async def parse_youtube(url: str, settings: Settings, token_store: TokenStore) -> ParseResult:
    try:
        info = await asyncio.to_thread(_extract_youtube_info, url, settings)
    except ParseError:
        raise
    except Exception as exc:
        raise ParseError(f"YouTube 解析失败：{exc}（若在国内网络请先在设置中配置代理）") from exc

    source_url = str(info.get("webpage_url") or url)
    is_shorts = "/shorts/" in source_url.lower() or "/shorts/" in url.lower()
    raw_title = str(info.get("title") or "YouTube_Video")
    stem = sanitize_filename(raw_title, max_len=60, fallback="YouTube_Video")
    author = str(info.get("uploader") or info.get("channel") or "")
    duration = float(info["duration"]) if info.get("duration") else None

    images: list[MediaItem] = []
    videos: list[MediaItem] = []
    audios: list[MediaItem] = []
    cover_url: str | None = None

    best_thumb = _pick_best_thumbnail(info)
    if best_thumb:
        cover_ext = normalize_url_ext(best_thumb, default="jpg")
        cover_item = register_media_item(
            token_store,
            url=best_thumb,
            filename=f"{stem}_封面",
            ext=cover_ext,
            media_type="image",
            label="高清封面原图",
            headers={"User-Agent": DESKTOP_UA},
            use_proxy=bool(settings.proxy_url),
        )
        images.append(cover_item)
        cover_url = cover_item.preview_url

    formats = [f for f in (info.get("formats") or []) if isinstance(f, dict)]
    progressive_url = _pick_progressive_preview_url(formats)

    available_heights = sorted(
        {
            int(f.get("height") or 0)
            for f in formats
            if f.get("vcodec") not in (None, "none") and int(f.get("height") or 0) > 0
        },
        reverse=True,
    )

    tiers: list[tuple[int, str]] = []
    for target in (2160, 1440, 1080, 720, 480):
        if any(h >= target for h in available_heights):
            tiers.append((target, f"{target}P MP4" + (" (4K 混流)" if target == 2160 else " (FFmpeg 混流)" if target >= 1080 else "")))
    if not tiers:
        tiers.append((1080, "最佳画质 MP4"))

    # Deduplicate to up to 3 useful tiers
    for max_h, label in tiers[:3]:
        matching = [
            f
            for f in formats
            if f.get("vcodec") not in (None, "none") and int(f.get("height") or 0) <= max_h
        ]
        matching.sort(key=lambda f: int(f.get("height") or 0), reverse=True)
        sample_size = matching[0].get("filesize") or matching[0].get("filesize_approx") if matching else None
        fmt_expr = f"bestvideo[height<={max_h}]+bestaudio/best[height<={max_h}]/best"
        videos.append(
            register_media_item(
                token_store,
                url=progressive_url or source_url,
                filename=f"{stem}_{max_h}P",
                ext="mp4",
                media_type="video",
                label=label,
                headers={"User-Agent": DESKTOP_UA},
                use_proxy=bool(settings.proxy_url),
                height=max_h,
                duration=duration,
                size_hint=format_size(sample_size),
                ytdlp_url=source_url,
                ytdlp_format=fmt_expr,
                ytdlp_merge_ext="mp4",
                preview_url_override=None if progressive_url else cover_url,
            )
        )

    audio_formats = [
        f
        for f in formats
        if f.get("acodec") not in (None, "none") and f.get("vcodec") in (None, "none")
    ]
    audio_formats.sort(key=lambda f: float(f.get("abr") or 0), reverse=True)
    audio_url = audio_formats[0].get("url") if audio_formats else None
    audio_size = (
        audio_formats[0].get("filesize") or audio_formats[0].get("filesize_approx")
        if audio_formats
        else None
    )
    audios.append(
        register_media_item(
            token_store,
            url=audio_url or source_url,
            filename=f"{stem}_音频",
            ext="m4a",
            media_type="audio",
            label="纯音频 M4A",
            headers={"User-Agent": DESKTOP_UA},
            use_proxy=bool(settings.proxy_url),
            duration=duration,
            size_hint=format_size(audio_size),
            ytdlp_url=source_url,
            ytdlp_format="bestaudio[ext=m4a]/bestaudio",
            ytdlp_merge_ext="m4a",
        )
    )

    return ParseResult(
        platform="youtube",
        platform_label="YouTube",
        source_url=source_url,
        content_kind="video",
        content_kind_label="YouTube Shorts" if is_shorts else "YouTube 视频",
        title=stem,
        author=author,
        cover_url=cover_url,
        images=images,
        videos=videos,
        audios=audios,
        notice="高画质 MP4 将在点击下载时自动由后端 FFmpeg 混流音视频输出。",
    )
