"""X (Twitter) parser using FxTwitter API with yt-dlp fallback."""

from __future__ import annotations

import asyncio
import re
from typing import Any
from urllib.parse import parse_qs, urlencode, urlparse, urlunparse

import yt_dlp

from app.config import Settings
from app.models import ContentKind, MediaItem, ParseResult
from app.parsers.base import DESKTOP_UA, ParseError, register_media_item, resolve_redirect
from app.token_store import TokenStore
from app.utils import format_size, make_http_client, normalize_url_ext, sanitize_filename

_TWEET_URL_RE = re.compile(
    r"(?:https?://)?(?:(?:www|mobile)\.)?(?:x\.com|twitter\.com|fxtwitter\.com|vxtwitter\.com)"
    r"/(?:(?P<user>[A-Za-z0-9_]+)/)?status/(?P<id>\d+)",
    re.IGNORECASE,
)
_TCO_RE = re.compile(r"https?://t\.co/[A-Za-z0-9]+", re.IGNORECASE)


def _clean_tweet_title(text: str | None, author: str, tweet_id: str) -> str:
    cleaned = _TCO_RE.sub("", text or "").strip()
    cleaned = re.sub(r"\s+", " ", cleaned)
    if cleaned:
        return sanitize_filename(cleaned, max_len=50)
    short_id = tweet_id[-6:] if len(tweet_id) > 6 else tweet_id
    author_part = sanitize_filename(author, max_len=20, fallback="user") if author else "user"
    return sanitize_filename(f"X_{author_part}_{short_id}", max_len=50)


def _upgrade_pbs_image_orig(url: str) -> tuple[str, str]:
    parsed = urlparse(url)
    ext = normalize_url_ext(url, default="jpg")
    if "pbs.twimg.com" in parsed.netloc.lower():
        qs = parse_qs(parsed.query, keep_blank_values=False)
        fmt = qs.get("format", [ext])[0].lower()
        if fmt == "jpeg":
            fmt = "jpg"
        ext = fmt or ext
        qs["format"] = [ext]
        qs["name"] = ["orig"]
        new_query = urlencode(qs, doseq=True)
        return urlunparse(parsed._replace(query=new_query)), ext
    return url, ext


def _extract_resolution_label(url: str, width: int | None, height: int | None, idx: int) -> str:
    match = re.search(r"/vid/(?:avc1|hevc|mp4)?/?(\d+)x(\d+)/", url)
    if match:
        w, h = int(match.group(1)), int(match.group(2))
        return f"{min(w, h) if w > h else max(w, h)}P"
    if height and height > 0:
        return f"{min(width, height) if width and width > height else height}P"
    return "最高清" if idx == 0 else f"清晰度 {idx + 1}"


def _extract_media_from_tweet(
    tweet: dict[str, Any],
    *,
    stem: str,
    settings: Settings,
    token_store: TokenStore,
) -> tuple[list[MediaItem], list[MediaItem], str | None]:
    media = tweet.get("media") or {}
    photos = media.get("photos") or []
    videos = media.get("videos") or []

    # Fallback when FxTwitter exposes unified media.all
    if not photos and not videos and isinstance(media.get("all"), list):
        for entry in media["all"]:
            if not isinstance(entry, dict):
                continue
            entry_type = (entry.get("type") or "").lower()
            if entry_type == "photo":
                photos.append(entry)
            elif entry_type in {"video", "gif"}:
                videos.append(entry)

    image_items: list[MediaItem] = []
    video_items: list[MediaItem] = []
    cover_url: str | None = None

    total_photos = len(photos)
    for idx, photo in enumerate(photos, start=1):
        raw_url = photo.get("url")
        if not raw_url:
            continue
        orig_url, ext = _upgrade_pbs_image_orig(raw_url)
        suffix = f"_{idx:02d}" if (total_photos > 1 or videos) else ""
        item = register_media_item(
            token_store,
            url=orig_url,
            filename=f"{stem}{suffix}",
            ext=ext,
            media_type="image",
            label=f"原图 {idx} (:orig)" if total_photos > 1 else "高清原图 (:orig)",
            headers={"User-Agent": DESKTOP_UA, "Referer": "https://x.com/"},
            use_proxy=bool(settings.proxy_url),
            width=photo.get("width"),
            height=photo.get("height"),
        )
        image_items.append(item)
        if cover_url is None:
            cover_url = item.preview_url

    for v_idx, video in enumerate(videos, start=1):
        thumb_url = video.get("thumbnail_url")
        if thumb_url and cover_url is None:
            thumb_orig, thumb_ext = _upgrade_pbs_image_orig(thumb_url)
            thumb_item = register_media_item(
                token_store,
                url=thumb_orig,
                filename=f"{stem}_封面",
                ext=thumb_ext,
                media_type="image",
                label="视频封面",
                headers={"User-Agent": DESKTOP_UA, "Referer": "https://x.com/"},
                use_proxy=bool(settings.proxy_url),
            )
            cover_url = thumb_item.preview_url

        duration = video.get("duration")
        if isinstance(duration, (int, float)) and duration > 1000:
            duration = round(float(duration) / 1000.0, 2)

        variants = [
            var
            for var in (video.get("variants") or [])
            if isinstance(var, dict)
            and var.get("url")
            and "mp4" in (var.get("content_type") or "video/mp4").lower()
        ]
        variants.sort(key=lambda item: int(item.get("bitrate") or 0), reverse=True)

        if not variants and video.get("url"):
            variants = [
                {
                    "url": video["url"],
                    "bitrate": video.get("bitrate") or 0,
                    "content_type": "video/mp4",
                }
            ]

        is_gif = (video.get("type") or "").lower() == "gif"
        vid_tag = f"_{v_idx:02d}" if len(videos) > 1 else ""
        for q_idx, variant in enumerate(variants):
            v_url = variant["url"]
            res_label = "GIF (MP4)" if is_gif else _extract_resolution_label(
                v_url, video.get("width"), video.get("height"), q_idx
            )
            bitrate = variant.get("bitrate")
            size_hint = f"{int(bitrate) // 1000} kbps" if bitrate else None
            quality_suffix = "" if q_idx == 0 else f"_{res_label}"
            video_items.append(
                register_media_item(
                    token_store,
                    url=v_url,
                    filename=f"{stem}{vid_tag}{quality_suffix}",
                    ext="mp4",
                    media_type="video",
                    label=f"视频 {v_idx} · {res_label}" if len(videos) > 1 else res_label,
                    headers={"User-Agent": DESKTOP_UA, "Referer": "https://x.com/"},
                    use_proxy=bool(settings.proxy_url),
                    width=video.get("width"),
                    height=video.get("height"),
                    duration=float(duration) if duration else None,
                    size_hint=size_hint,
                )
            )
            if is_gif:
                break

    return image_items, video_items, cover_url


def _extract_ytdlp_x(url: str, settings: Settings) -> dict[str, Any]:
    opts: dict[str, Any] = {
        "quiet": True,
        "no_warnings": True,
        "skip_download": True,
        "noplaylist": True,
    }
    if settings.proxy_url:
        opts["proxy"] = settings.proxy_url
    headers = {"User-Agent": DESKTOP_UA, "Referer": "https://x.com/"}
    if settings.x_cookie:
        headers["Cookie"] = settings.x_cookie
    opts["http_headers"] = headers

    with yt_dlp.YoutubeDL(opts) as ydl:
        info = ydl.extract_info(url, download=False)
    if not isinstance(info, dict):
        raise ParseError("未能从 X 推文提取媒体信息。")
    return info


async def parse_x(url: str, settings: Settings, token_store: TokenStore) -> ParseResult:
    resolved_url = url
    if urlparse(url).netloc.lower() in {"t.co", "www.t.co"}:
        resolved_url = await resolve_redirect(url, proxy_url=settings.proxy_url)

    match = _TWEET_URL_RE.search(resolved_url)
    if not match:
        raise ParseError("暂未识别到有效的 X / Twitter 推文链接。")

    user = match.group("user") or "i"
    tweet_id = match.group("id")
    canonical_url = f"https://x.com/{user}/status/{tweet_id}"

    fx_url = f"https://api.fxtwitter.com/{user}/status/{tweet_id}"
    fx_data: dict[str, Any] | None = None
    try:
        async with make_http_client(proxy_url=settings.proxy_url, timeout=15.0) as client:
            resp = await client.get(fx_url, headers={"User-Agent": DESKTOP_UA})
            if resp.status_code == 200:
                payload = resp.json()
                if isinstance(payload, dict) and isinstance(payload.get("tweet"), dict):
                    fx_data = payload["tweet"]
    except Exception:
        fx_data = None

    if fx_data is not None:
        author_info = fx_data.get("author") or {}
        author_name = author_info.get("name") or author_info.get("screen_name") or user
        stem = _clean_tweet_title(fx_data.get("text"), author_name, tweet_id)

        images, videos, cover_url = _extract_media_from_tweet(
            fx_data, stem=stem, settings=settings, token_store=token_store
        )
        notice: str | None = None

        quote = fx_data.get("quote")
        if not images and not videos and isinstance(quote, dict):
            q_author = (quote.get("author") or {}).get("name") or author_name
            q_stem = _clean_tweet_title(quote.get("text") or fx_data.get("text"), q_author, tweet_id)
            images, videos, cover_url = _extract_media_from_tweet(
                quote, stem=q_stem, settings=settings, token_store=token_store
            )
            if images or videos:
                notice = "主推文不含媒体，已自动提取其引用推文中的媒体文件。"

        if images or videos:
            if images and videos:
                kind: ContentKind = "mixed"
                kind_label = "图 + 视频混合推文"
            elif videos:
                kind = "video"
                kind_label = "X 视频"
            else:
                kind = "gallery"
                kind_label = f"X 图集（{len(images)} 张原图）"

            return ParseResult(
                platform="x",
                platform_label="X (Twitter)",
                source_url=canonical_url,
                content_kind=kind,
                content_kind_label=kind_label,
                title=stem,
                author=author_name,
                author_avatar=author_info.get("avatar_url"),
                cover_url=cover_url,
                images=images,
                videos=videos,
                notice=notice,
            )

    # Fallback to yt-dlp (supports X_COOKIE for restricted/adult tweets)
    try:
        info = await asyncio.to_thread(_extract_ytdlp_x, canonical_url, settings)
    except ParseError:
        raise
    except Exception as exc:
        raise ParseError(f"X 推文解析失败：{exc}（若为受限推文，请在设置中配置代理或 X Cookie）") from exc

    author = str(info.get("uploader") or info.get("uploader_id") or user)
    stem = _clean_tweet_title(info.get("description") or info.get("title"), author, tweet_id)
    images: list[MediaItem] = []
    videos: list[MediaItem] = []
    cover_url: str | None = None

    thumb = info.get("thumbnail")
    if isinstance(thumb, str) and thumb.startswith("http"):
        t_orig, t_ext = _upgrade_pbs_image_orig(thumb)
        cover_item = register_media_item(
            token_store,
            url=t_orig,
            filename=f"{stem}_封面",
            ext=t_ext,
            media_type="image",
            label="推文封面",
            headers={"User-Agent": DESKTOP_UA, "Referer": "https://x.com/"},
            use_proxy=bool(settings.proxy_url),
        )
        cover_url = cover_item.preview_url
        if not info.get("formats"):
            images.append(cover_item)

    formats = [
        f
        for f in (info.get("formats") or [])
        if isinstance(f, dict) and f.get("url") and f.get("ext") == "mp4"
    ]
    formats.sort(key=lambda f: (int(f.get("height") or 0), float(f.get("tbr") or 0)), reverse=True)
    seen_heights: set[int] = set()
    for f in formats:
        h = int(f.get("height") or 0)
        if h in seen_heights and h > 0:
            continue
        if h > 0:
            seen_heights.add(h)
        res = f"{h}P" if h > 0 else "MP4"
        videos.append(
            register_media_item(
                token_store,
                url=f["url"],
                filename=stem if len(videos) == 0 else f"{stem}_{res}",
                ext="mp4",
                media_type="video",
                label=res,
                headers={"User-Agent": DESKTOP_UA, "Referer": "https://x.com/"},
                use_proxy=bool(settings.proxy_url),
                width=f.get("width"),
                height=f.get("height"),
                duration=info.get("duration"),
                size_hint=format_size(f.get("filesize") or f.get("filesize_approx")),
            )
        )

    if not images and not videos:
        raise ParseError("该推文中未发现可下载的图片或视频。")

    kind = "video" if videos else "gallery"
    return ParseResult(
        platform="x",
        platform_label="X (Twitter)",
        source_url=canonical_url,
        content_kind=kind,
        content_kind_label="X 视频" if videos else "X 图片",
        title=stem,
        author=author,
        cover_url=cover_url,
        images=images,
        videos=videos,
        notice="已通过 yt-dlp 回退模式提取媒体。",
    )
