"""X (Twitter) parser using FxTwitter API, Syndication Card API, and yt-dlp fallback."""

from __future__ import annotations

import asyncio
import json
import math
import re
import xml.etree.ElementTree as ET
from typing import Any
from urllib.parse import parse_qs, unquote, urlencode, urlparse, urlunparse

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


def _is_hls_url(url: str) -> bool:
    clean = url.split("?", 1)[0].split("#", 1)[0].lower()
    return clean.endswith(".m3u8") or ".m3u8" in clean


def _compute_syndication_token(tweet_id: str) -> str:
    try:
        raw = (float(tweet_id) / 1e15) * math.pi
    except (ValueError, TypeError):
        return "0"
    int_part = int(math.floor(raw))
    frac_part = raw - int_part
    digits = "0123456789abcdefghijklmnopqrstuvwxyz"

    def _to_base36_int(n: int) -> str:
        if n <= 0:
            return "0"
        out: list[str] = []
        while n > 0:
            out.append(digits[n % 36])
            n //= 36
        return "".join(reversed(out))

    chars = [_to_base36_int(int_part)]
    for _ in range(12):
        if frac_part <= 1e-12:
            break
        frac_part *= 36.0
        d = max(0, min(35, int(math.floor(frac_part))))
        chars.append(digits[d])
        frac_part -= d
    token = re.sub(r"[0.]", "", "".join(chars))
    return token or "0"


def _parse_vmap_xml(xml_text: str) -> list[dict[str, Any]]:
    raw_variants: list[dict[str, Any]] = []
    seen_urls: set[str] = set()

    def _push(raw_url: str | None, bitrate: int = 0, content_type: str = "") -> None:
        if not raw_url:
            return
        url = unquote(raw_url.strip())
        if not url.startswith(("http://", "https://")) or url in seen_urls:
            return
        seen_urls.add(url)
        raw_variants.append(
            {
                "url": url,
                "bitrate": bitrate,
                "content_type": content_type.lower(),
            }
        )

    try:
        root = ET.fromstring(xml_text)
        for elem in root.iter():
            tag = elem.tag.split("}", 1)[-1].lower()
            if tag == "videovariant":
                br_raw = elem.attrib.get("bit_rate") or elem.attrib.get("bitrate") or "0"
                try:
                    br = int(br_raw)
                except ValueError:
                    br = 0
                _push(
                    elem.attrib.get("url"),
                    bitrate=br,
                    content_type=elem.attrib.get("content_type") or "",
                )
            elif tag == "mediafile":
                br_raw = elem.attrib.get("bitrate") or "0"
                try:
                    br = int(br_raw)
                except ValueError:
                    br = 0
                _push(elem.text, bitrate=br, content_type=elem.attrib.get("type") or "")
    except ET.ParseError:
        for match in re.finditer(r"videoVariant\b([^>]*)", xml_text, re.IGNORECASE):
            attrs = match.group(1)
            um = re.search(r'\burl=["\']([^"\']+)["\']', attrs, re.IGNORECASE)
            bm = re.search(r'\bbit_?rate=["\']?(\d+)["\']?', attrs, re.IGNORECASE)
            cm = re.search(r'\bcontent_type=["\']([^"\']+)["\']', attrs, re.IGNORECASE)
            if um:
                _push(um.group(1), bitrate=int(bm.group(1)) if bm else 0, content_type=cm.group(1) if cm else "")
        for mf in re.finditer(
            r"<MediaFile[^>]*>(?:\s*<!\[CDATA\[([\s\S]*?)\]\]>\s*|([\s\S]*?))</MediaFile>",
            xml_text,
            re.IGNORECASE,
        ):
            _push(mf.group(1) or mf.group(2))

    mp4s = [
        v
        for v in raw_variants
        if not _is_hls_url(v["url"])
        and "mpegurl" not in v["content_type"]
        and (".mp4" in v["url"].lower() or "mp4" in v["content_type"])
    ]
    mp4s.sort(key=lambda item: int(item.get("bitrate") or 0), reverse=True)
    if mp4s:
        return mp4s

    return [v for v in raw_variants if _is_hls_url(v["url"]) or "mpegurl" in v["content_type"]]


def _normalize_binding_values(binding_values: Any) -> dict[str, Any]:
    result: dict[str, Any] = {}
    if isinstance(binding_values, list):
        for entry in binding_values:
            if isinstance(entry, dict) and entry.get("key"):
                result[str(entry["key"])] = entry.get("value")
    elif isinstance(binding_values, dict):
        for k, v in binding_values.items():
            result[str(k)] = v
    return result


def _get_binding_value(bv_map: dict[str, Any], key: str) -> Any:
    obj = bv_map.get(key)
    if obj is None:
        return None
    if not isinstance(obj, dict):
        return obj
    if "string_value" in obj:
        return obj["string_value"]
    if "image_value" in obj:
        return obj["image_value"]
    if "boolean_value" in obj:
        return obj["boolean_value"]
    if "scribe_value" in obj:
        return obj["scribe_value"]
    return obj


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

        raw_variants = [v for v in (video.get("variants") or []) if isinstance(v, dict) and v.get("url")]
        variants = [
            var
            for var in raw_variants
            if "mp4" in (var.get("content_type") or "video/mp4").lower()
            and not _is_hls_url(var["url"])
        ]
        variants.sort(key=lambda item: int(item.get("bitrate") or 0), reverse=True)

        hls_variants = [
            var
            for var in raw_variants
            if _is_hls_url(var["url"]) or "mpegurl" in (var.get("content_type") or "").lower()
        ]

        if not variants and video.get("url") and not _is_hls_url(str(video["url"])):
            variants = [
                {
                    "url": video["url"],
                    "bitrate": video.get("bitrate") or 0,
                    "content_type": "video/mp4",
                }
            ]
        elif not hls_variants and video.get("url") and _is_hls_url(str(video["url"])):
            hls_variants = [
                {
                    "url": video["url"],
                    "bitrate": video.get("bitrate") or 0,
                    "content_type": "application/x-mpegURL",
                }
            ]

        is_gif = (video.get("type") or "").lower() == "gif"
        vid_tag = f"_{v_idx:02d}" if len(videos) > 1 else ""
        if variants:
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
        elif hls_variants:
            hls_url = str(hls_variants[0]["url"])
            video_items.append(
                register_media_item(
                    token_store,
                    url="",
                    filename=f"{stem}{vid_tag}",
                    ext="mp4",
                    media_type="video",
                    label=f"视频 {v_idx} · HLS 高清" if len(videos) > 1 else "HLS 高清 (MP4)",
                    headers={"User-Agent": DESKTOP_UA, "Referer": "https://x.com/"},
                    use_proxy=bool(settings.proxy_url),
                    width=video.get("width"),
                    height=video.get("height"),
                    duration=float(duration) if duration else None,
                    ytdlp_url=hls_url,
                    ytdlp_merge_ext="mp4",
                    ytdlp_cookies_header=settings.x_cookie or None,
                    preview_url_override=cover_url,
                )
            )

    return image_items, video_items, cover_url


def _register_raw_media_entity(
    entity: dict[str, Any],
    *,
    stem: str,
    idx_tag: str,
    settings: Settings,
    token_store: TokenStore,
    cover_url: str | None,
) -> tuple[list[MediaItem], list[MediaItem], str | None]:
    images: list[MediaItem] = []
    videos: list[MediaItem] = []
    m_type = str(entity.get("type") or "").lower()

    if m_type == "photo":
        raw_url = entity.get("media_url_https") or entity.get("media_url")
        if raw_url:
            orig_url, ext = _upgrade_pbs_image_orig(str(raw_url))
            orig_info = entity.get("original_info") or {}
            item = register_media_item(
                token_store,
                url=orig_url,
                filename=f"{stem}{idx_tag}",
                ext=ext,
                media_type="image",
                label="高清原图 (:orig)",
                headers={"User-Agent": DESKTOP_UA, "Referer": "https://x.com/"},
                use_proxy=bool(settings.proxy_url),
                width=orig_info.get("width"),
                height=orig_info.get("height"),
            )
            images.append(item)
            if cover_url is None:
                cover_url = item.preview_url
        return images, videos, cover_url

    if m_type in {"video", "animated_gif", "gif"}:
        thumb_url = entity.get("media_url_https") or entity.get("media_url")
        if thumb_url and cover_url is None:
            t_orig, t_ext = _upgrade_pbs_image_orig(str(thumb_url))
            thumb_item = register_media_item(
                token_store,
                url=t_orig,
                filename=f"{stem}_封面",
                ext=t_ext,
                media_type="image",
                label="视频封面",
                headers={"User-Agent": DESKTOP_UA, "Referer": "https://x.com/"},
                use_proxy=bool(settings.proxy_url),
            )
            cover_url = thumb_item.preview_url

        v_info = entity.get("video_info") or {}
        dur_ms = v_info.get("duration_millis") or 0
        duration = round(float(dur_ms) / 1000.0, 2) if dur_ms else None
        orig_info = entity.get("original_info") or {}
        width = orig_info.get("width")
        height = orig_info.get("height")
        is_gif = m_type in {"animated_gif", "gif"}

        raw_variants = [v for v in (v_info.get("variants") or []) if isinstance(v, dict) and v.get("url")]
        mp4s = [
            v
            for v in raw_variants
            if "mp4" in (v.get("content_type") or "video/mp4").lower() and not _is_hls_url(str(v["url"]))
        ]
        mp4s.sort(key=lambda item: int(item.get("bitrate") or 0), reverse=True)
        hls = [
            v
            for v in raw_variants
            if _is_hls_url(str(v["url"])) or "mpegurl" in (v.get("content_type") or "").lower()
        ]

        if mp4s:
            for q_idx, variant in enumerate(mp4s):
                v_url = str(variant["url"])
                res_label = "GIF (MP4)" if is_gif else _extract_resolution_label(v_url, width, height, q_idx)
                bitrate = variant.get("bitrate")
                size_hint = f"{int(bitrate) // 1000} kbps" if bitrate else None
                q_suffix = "" if q_idx == 0 else f"_{res_label}"
                videos.append(
                    register_media_item(
                        token_store,
                        url=v_url,
                        filename=f"{stem}{idx_tag}{q_suffix}",
                        ext="mp4",
                        media_type="video",
                        label=res_label,
                        headers={"User-Agent": DESKTOP_UA, "Referer": "https://x.com/"},
                        use_proxy=bool(settings.proxy_url),
                        width=width,
                        height=height,
                        duration=duration,
                        size_hint=size_hint,
                    )
                )
                if is_gif:
                    break
        elif hls:
            videos.append(
                register_media_item(
                    token_store,
                    url="",
                    filename=f"{stem}{idx_tag}",
                    ext="mp4",
                    media_type="video",
                    label="HLS 高清 (MP4)",
                    headers={"User-Agent": DESKTOP_UA, "Referer": "https://x.com/"},
                    use_proxy=bool(settings.proxy_url),
                    width=width,
                    height=height,
                    duration=duration,
                    ytdlp_url=str(hls[0]["url"]),
                    ytdlp_merge_ext="mp4",
                    ytdlp_cookies_header=settings.x_cookie or None,
                    preview_url_override=cover_url,
                )
            )

    return images, videos, cover_url


async def _fetch_syndication_tweet(tweet_id: str, settings: Settings) -> dict[str, Any] | None:
    token = _compute_syndication_token(tweet_id)
    url = f"https://cdn.syndication.twimg.com/tweet-result?id={tweet_id}&lang=en&token={token}"
    try:
        async with make_http_client(proxy_url=settings.proxy_url, timeout=15.0) as client:
            resp = await client.get(
                url,
                headers={"User-Agent": DESKTOP_UA, "Referer": "https://platform.twitter.com/"},
            )
            if resp.status_code == 200:
                payload = resp.json()
                if isinstance(payload, dict):
                    return payload
    except Exception:
        return None
    return None


async def _extract_media_from_syndication_tweet(
    data: dict[str, Any],
    *,
    tweet_id: str,
    user: str,
    settings: Settings,
    token_store: TokenStore,
) -> tuple[list[MediaItem], list[MediaItem], str | None, str, str, str | None, bool]:
    user_info = data.get("user") or {}
    author = str(user_info.get("name") or user_info.get("screen_name") or user)
    avatar = user_info.get("profile_image_url_https")
    raw_text = str(data.get("text") or "")

    images: list[MediaItem] = []
    videos: list[MediaItem] = []
    cover_url: str | None = None
    from_card = False

    # 1. mediaDetails
    media_details = data.get("mediaDetails") or []
    stem = _clean_tweet_title(raw_text, author, tweet_id)
    if isinstance(media_details, list) and media_details:
        for idx, entity in enumerate(media_details, start=1):
            if not isinstance(entity, dict):
                continue
            tag = f"_{idx:02d}" if len(media_details) > 1 else ""
            imgs, vids, cover_url = _register_raw_media_entity(
                entity,
                stem=stem,
                idx_tag=tag,
                settings=settings,
                token_store=token_store,
                cover_url=cover_url,
            )
            images.extend(imgs)
            videos.extend(vids)

    # 2. card (unified_card or legacy VMAP card)
    card = data.get("card")
    if not images and not videos and isinstance(card, dict):
        bv_map = _normalize_binding_values(card.get("binding_values"))
        raw_unified = _get_binding_value(bv_map, "unified_card")
        if raw_unified:
            unified: dict[str, Any] | None = None
            if isinstance(raw_unified, dict):
                unified = raw_unified
            elif isinstance(raw_unified, str):
                try:
                    parsed = json.loads(raw_unified)
                    if isinstance(parsed, dict):
                        unified = parsed
                except json.JSONDecodeError:
                    unified = None

            if unified:
                if not _TCO_RE.sub("", raw_text).strip():
                    dest_objs = unified.get("destination_objects") or {}
                    for d_val in dest_objs.values():
                        vanity = (
                            ((d_val or {}).get("data") or {}).get("url_data") or {}
                        ).get("vanity")
                        if vanity:
                            raw_text = str(vanity)
                            stem = _clean_tweet_title(raw_text, author, tweet_id)
                            break

                media_entities = unified.get("media_entities") or {}
                if isinstance(media_entities, dict):
                    ent_list = [v for v in media_entities.values() if isinstance(v, dict)]
                    for idx, entity in enumerate(ent_list, start=1):
                        tag = f"_{idx:02d}" if len(ent_list) > 1 else ""
                        imgs, vids, cover_url = _register_raw_media_entity(
                            entity,
                            stem=stem,
                            idx_tag=tag,
                            settings=settings,
                            token_store=token_store,
                            cover_url=cover_url,
                        )
                        images.extend(imgs)
                        videos.extend(vids)
                    if images or videos:
                        from_card = True

        # Legacy VMAP / stream card
        if not images and not videos:
            stream_url = (
                _get_binding_value(bv_map, "amplify_url_vmap")
                or _get_binding_value(bv_map, "player_stream_url")
                or _get_binding_value(bv_map, "vmap_url")
            )
            if isinstance(stream_url, str) and stream_url.startswith(("http://", "https://")):
                if not _TCO_RE.sub("", raw_text).strip():
                    fallback_title = _get_binding_value(bv_map, "title") or _get_binding_value(bv_map, "vanity_url")
                    if isinstance(fallback_title, str) and fallback_title.strip():
                        raw_text = fallback_title.strip()
                        stem = _clean_tweet_title(raw_text, author, tweet_id)

                thumb_val = None
                for t_key in (
                    "player_image_original",
                    "player_image_x_large",
                    "player_image_large",
                    "player_image",
                    "player_image_small",
                    "thumbnail_image_original",
                ):
                    cand = _get_binding_value(bv_map, t_key)
                    if isinstance(cand, dict) and cand.get("url") and "/player-placeholder" not in str(cand["url"]):
                        thumb_val = cand
                        break
                if thumb_val:
                    t_orig, t_ext = _upgrade_pbs_image_orig(str(thumb_val["url"]))
                    cover_item = register_media_item(
                        token_store,
                        url=t_orig,
                        filename=f"{stem}_封面",
                        ext=t_ext,
                        media_type="image",
                        label="视频封面",
                        headers={"User-Agent": DESKTOP_UA, "Referer": "https://x.com/"},
                        use_proxy=bool(settings.proxy_url),
                        width=thumb_val.get("width"),
                        height=thumb_val.get("height"),
                    )
                    cover_url = cover_item.preview_url

                dur_raw = _get_binding_value(bv_map, "content_duration_seconds")
                try:
                    duration = float(dur_raw) if dur_raw else None
                except (ValueError, TypeError):
                    duration = None

                variants: list[dict[str, Any]] = []
                if ".vmap" in stream_url.lower() or "/vmap/" in stream_url.lower():
                    try:
                        async with make_http_client(proxy_url=settings.proxy_url, timeout=15.0) as client:
                            vmap_resp = await client.get(
                                stream_url,
                                headers={"User-Agent": DESKTOP_UA, "Referer": "https://x.com/"},
                            )
                            if vmap_resp.status_code == 200:
                                variants = _parse_vmap_xml(vmap_resp.text)
                    except Exception:
                        variants = []
                else:
                    variants = [{"url": stream_url, "bitrate": 0, "content_type": ""}]

                mp4_vars = [v for v in variants if not _is_hls_url(str(v["url"]))]
                hls_vars = [v for v in variants if _is_hls_url(str(v["url"]))]
                if mp4_vars:
                    for q_idx, variant in enumerate(mp4_vars):
                        v_url = str(variant["url"])
                        res_label = _extract_resolution_label(v_url, None, None, q_idx)
                        br = variant.get("bitrate")
                        size_hint = f"{int(br) // 1000} kbps" if br else None
                        q_suffix = "" if q_idx == 0 else f"_{res_label}"
                        videos.append(
                            register_media_item(
                                token_store,
                                url=v_url,
                                filename=f"{stem}{q_suffix}",
                                ext="mp4",
                                media_type="video",
                                label=res_label,
                                headers={"User-Agent": DESKTOP_UA, "Referer": "https://x.com/"},
                                use_proxy=bool(settings.proxy_url),
                                duration=duration,
                                size_hint=size_hint,
                            )
                        )
                    from_card = True
                elif hls_vars:
                    videos.append(
                        register_media_item(
                            token_store,
                            url="",
                            filename=stem,
                            ext="mp4",
                            media_type="video",
                            label="HLS 高清 (MP4)",
                            headers={"User-Agent": DESKTOP_UA, "Referer": "https://x.com/"},
                            use_proxy=bool(settings.proxy_url),
                            duration=duration,
                            ytdlp_url=str(hls_vars[0]["url"]),
                            ytdlp_merge_ext="mp4",
                            ytdlp_cookies_header=settings.x_cookie or None,
                            preview_url_override=cover_url,
                        )
                    )
                    from_card = True

    return images, videos, cover_url, stem, author, avatar, from_card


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
        if settings.x_cookie:
            inject_cookie_header(ydl, settings.x_cookie, ".x.com")
            inject_cookie_header(ydl, settings.x_cookie, ".twitter.com")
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

    # Try Syndication API (supports unified_card and legacy VMAP video website/ad cards)
    syn_data = await _fetch_syndication_tweet(tweet_id, settings)
    if syn_data is not None:
        images, videos, cover_url, stem, author_name, avatar_url, from_card = (
            await _extract_media_from_syndication_tweet(
                syn_data,
                tweet_id=tweet_id,
                user=user,
                settings=settings,
                token_store=token_store,
            )
        )
        if images or videos:
            if images and videos:
                kind = "mixed"
                kind_label = "图 + 视频混合推文"
            elif videos:
                kind = "video"
                kind_label = "X 卡片视频" if from_card else "X 视频"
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
                author_avatar=avatar_url,
                cover_url=cover_url,
                images=images,
                videos=videos,
                notice="已从 X 视频卡片中提取原视频资源。" if from_card else None,
            )

    # Fallback to yt-dlp (supports X_COOKIE, cards, playlists, and HLS-only streams)
    try:
        info = await asyncio.to_thread(_extract_ytdlp_x, canonical_url, settings)
    except ParseError:
        raise
    except Exception as exc:
        raise ParseError(f"X 推文解析失败：{exc}（若为受限推文，请在设置中配置代理或 X Cookie）") from exc

    raw_entries = info.get("entries")
    entries = (
        [e for e in raw_entries if isinstance(e, dict)]
        if isinstance(raw_entries, list) and raw_entries
        else [info]
    )

    author = str(info.get("uploader") or info.get("uploader_id") or entries[0].get("uploader") or user)
    stem = _clean_tweet_title(info.get("description") or info.get("title") or entries[0].get("description"), author, tweet_id)
    images = []
    videos = []
    cover_url = None

    for e_idx, entry in enumerate(entries, start=1):
        entry_url = str(entry.get("webpage_url") or entry.get("url") or canonical_url)
        entry_tag = f"_{e_idx:02d}" if len(entries) > 1 else ""

        thumb = entry.get("thumbnail")
        entry_cover = cover_url
        if isinstance(thumb, str) and thumb.startswith("http"):
            t_orig, t_ext = _upgrade_pbs_image_orig(thumb)
            cover_item = register_media_item(
                token_store,
                url=t_orig,
                filename=f"{stem}{entry_tag}_封面",
                ext=t_ext,
                media_type="image",
                label="推文封面",
                headers={"User-Agent": DESKTOP_UA, "Referer": "https://x.com/"},
                use_proxy=bool(settings.proxy_url),
            )
            if cover_url is None:
                cover_url = cover_item.preview_url
            entry_cover = cover_item.preview_url
            if not entry.get("formats"):
                images.append(cover_item)

        all_formats = [f for f in (entry.get("formats") or []) if isinstance(f, dict) and f.get("url")]
        direct_mp4_formats = [
            f
            for f in all_formats
            if f.get("ext") == "mp4"
            and str(f.get("protocol") or "https").lower() in {"http", "https"}
            and not _is_hls_url(str(f["url"]))
        ]
        direct_mp4_formats.sort(key=lambda f: (int(f.get("height") or 0), float(f.get("tbr") or 0)), reverse=True)

        hls_formats = [
            f
            for f in all_formats
            if "m3u8" in str(f.get("protocol") or "").lower() or _is_hls_url(str(f["url"]))
        ]
        hls_formats.sort(key=lambda f: (int(f.get("height") or 0), float(f.get("tbr") or 0)), reverse=True)

        seen_heights: set[int] = set()
        if direct_mp4_formats:
            for f in direct_mp4_formats:
                h = int(f.get("height") or 0)
                if h in seen_heights and h > 0:
                    continue
                if h > 0:
                    seen_heights.add(h)
                res = f"{h}P" if h > 0 else "MP4"
                label = f"视频 {e_idx} · {res}" if len(entries) > 1 else res
                videos.append(
                    register_media_item(
                        token_store,
                        url=f["url"],
                        filename=f"{stem}{entry_tag}" if not seen_heights or len(seen_heights) == 1 else f"{stem}{entry_tag}_{res}",
                        ext="mp4",
                        media_type="video",
                        label=label,
                        headers={"User-Agent": DESKTOP_UA, "Referer": "https://x.com/"},
                        use_proxy=bool(settings.proxy_url),
                        width=f.get("width"),
                        height=f.get("height"),
                        duration=entry.get("duration"),
                        size_hint=format_size(f.get("filesize") or f.get("filesize_approx")),
                    )
                )
        elif hls_formats:
            for f in hls_formats[:3]:
                h = int(f.get("height") or 0)
                if h in seen_heights and h > 0:
                    continue
                if h > 0:
                    seen_heights.add(h)
                res = f"{h}P (HLS)" if h > 0 else "HLS 高清"
                label = f"视频 {e_idx} · {res}" if len(entries) > 1 else res
                videos.append(
                    register_media_item(
                        token_store,
                        url="",
                        filename=f"{stem}{entry_tag}" if len(seen_heights) <= 1 else f"{stem}{entry_tag}_{h}P",
                        ext="mp4",
                        media_type="video",
                        label=label,
                        headers={"User-Agent": DESKTOP_UA, "Referer": "https://x.com/"},
                        use_proxy=bool(settings.proxy_url),
                        width=f.get("width"),
                        height=f.get("height"),
                        duration=entry.get("duration"),
                        size_hint=format_size(f.get("filesize") or f.get("filesize_approx")),
                        ytdlp_url=entry_url,
                        ytdlp_format=f.get("format_id"),
                        ytdlp_merge_ext="mp4",
                        ytdlp_cookies_header=settings.x_cookie or None,
                        preview_url_override=entry_cover,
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
