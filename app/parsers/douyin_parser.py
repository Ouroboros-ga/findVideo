"""Douyin parser with slideshow (images + separate BGM) decomposition, LivePhoto, and watermark-free video."""

from __future__ import annotations

import json
import re
from typing import Any
from urllib.parse import parse_qs, urlparse

from app.config import Settings
from app.models import ContentKind, MediaItem, ParseResult
from app.parsers.base import MOBILE_UA, ParseError, register_media_item, resolve_redirect
from app.token_store import TokenStore
from app.utils import make_http_client, normalize_url_ext, sanitize_filename

_DOUYIN_ID_RE = re.compile(r"/(?:video|note|slides)/(\d+)", re.IGNORECASE)
_ROUTER_DATA_RE = re.compile(
    r"window\._ROUTER_DATA\s*=\s*(\{.*?\})\s*</script>",
    re.DOTALL,
)


def _douyin_headers(settings: Settings) -> dict[str, str]:
    headers = {
        "User-Agent": MOBILE_UA,
        "Referer": "https://www.iesdouyin.com/",
        "Accept-Language": "zh-CN,zh;q=0.9",
    }
    if settings.douyin_cookie:
        headers["Cookie"] = settings.douyin_cookie
    return headers


def _extract_aweme_id(url: str) -> str | None:
    match = _DOUYIN_ID_RE.search(url)
    if match:
        return match.group(1)
    qs = parse_qs(urlparse(url).query)
    for key in ("modal_id", "aweme_id", "item_ids"):
        val = qs.get(key)
        if val and val[0].isdigit():
            return val[0]
    return None


def _pick_image_url(url_list: list[Any]) -> str | None:
    urls = [str(u) for u in url_list if isinstance(u, str) and u.startswith("http")]
    if not urls:
        return None
    for u in urls:
        if ".webp" not in u.lower():
            return u
    return urls[0]


def _pick_no_watermark_video_url(play_addr: dict[str, Any] | None) -> str | None:
    if not isinstance(play_addr, dict):
        return None
    url_list = play_addr.get("url_list") or []
    for u in url_list:
        if isinstance(u, str) and u.startswith("http"):
            return u.replace("/playwm/", "/play/")
    return None


def _find_aweme_item_in_router_data(router_data: dict[str, Any]) -> dict[str, Any] | None:
    loader = router_data.get("loaderData") or {}
    if isinstance(loader, dict):
        for page_val in loader.values():
            if not isinstance(page_val, dict):
                continue
            video_info_res = page_val.get("videoInfoRes") or {}
            item_list = video_info_res.get("item_list")
            if isinstance(item_list, list) and item_list:
                return item_list[0]
            if isinstance(page_val.get("aweme_detail"), dict):
                return page_val["aweme_detail"]
    return None


def _build_result_from_aweme(
    item: dict[str, Any],
    *,
    canonical_url: str,
    aweme_id: str,
    settings: Settings,
    token_store: TokenStore,
) -> ParseResult:
    author_info = item.get("author") or {}
    author = str(author_info.get("nickname") or author_info.get("unique_id") or "")
    avatar = _pick_image_url((author_info.get("avatar_thumb") or {}).get("url_list") or [])
    desc = str(item.get("desc") or "").strip()
    stem = sanitize_filename(desc or f"Douyin_{author or 'user'}_{aweme_id[-6:]}", max_len=50)

    dl_headers = {
        "User-Agent": MOBILE_UA,
        "Referer": "https://www.douyin.com/",
    }
    if settings.douyin_cookie:
        dl_headers["Cookie"] = settings.douyin_cookie

    images: list[MediaItem] = []
    videos: list[MediaItem] = []
    audios: list[MediaItem] = []
    cover_url: str | None = None

    raw_images = item.get("images") or []
    is_slideshow = isinstance(raw_images, list) and len(raw_images) > 0

    if is_slideshow:
        has_live = False
        total = len(raw_images)
        for idx, img in enumerate(raw_images, start=1):
            if not isinstance(img, dict):
                continue
            img_url = _pick_image_url(img.get("url_list") or [])
            if not img_url:
                continue
            ext = normalize_url_ext(img_url, default="jpg")
            suffix = f"_{idx:02d}" if total > 1 else ""

            live_token: str | None = None
            live_dl: str | None = None
            live_video_url = _pick_no_watermark_video_url((img.get("video") or {}).get("play_addr"))
            media_type: str = "image"
            if live_video_url:
                has_live = True
                media_type = "live_photo"
                live_item = register_media_item(
                    token_store,
                    url=live_video_url,
                    filename=f"{stem}{suffix}_实况",
                    ext="mp4",
                    media_type="video",
                    label=f"实况动图 {idx}",
                    headers=dl_headers,
                    use_proxy=bool(settings.proxy_url),
                )
                live_token = live_item.token
                live_dl = live_item.download_url

            img_item = register_media_item(
                token_store,
                url=img_url,
                filename=f"{stem}{suffix}",
                ext=ext,
                media_type=media_type,  # type: ignore[arg-type]
                label=f"实况图 {idx}" if live_video_url else (f"原图 {idx}" if total > 1 else "高清原图"),
                headers=dl_headers,
                use_proxy=bool(settings.proxy_url),
                width=img.get("width"),
                height=img.get("height"),
                live_video_token=live_token,
                live_video_download_url=live_dl,
            )
            images.append(img_item)
            if cover_url is None:
                cover_url = img_item.preview_url

    # Extract BGM audio (for slideshows, and also as optional audio for regular videos)
    music = item.get("music") or {}
    music_url = _pick_image_url((music.get("play_url") or {}).get("url_list") or [])
    if music_url:
        music_ext = normalize_url_ext(music_url, default="mp3")
        music_title = str(music.get("title") or "").strip()
        bgm_label = f"独立 BGM · {music_title}" if music_title else "独立 BGM 音频"
        audios.append(
            register_media_item(
                token_store,
                url=music_url,
                filename=f"{stem}_BGM",
                ext=music_ext,
                media_type="audio",
                label=bgm_label,
                headers=dl_headers,
                use_proxy=bool(settings.proxy_url),
            )
        )

    if not is_slideshow:
        video_obj = item.get("video") or {}
        cover_list = (
            (video_obj.get("origin_cover") or {}).get("url_list")
            or (video_obj.get("cover") or {}).get("url_list")
            or []
        )
        raw_cover = _pick_image_url(cover_list)
        if raw_cover:
            cover_item = register_media_item(
                token_store,
                url=raw_cover,
                filename=f"{stem}_封面",
                ext=normalize_url_ext(raw_cover, default="jpg"),
                media_type="image",
                label="视频封面原图",
                headers=dl_headers,
                use_proxy=bool(settings.proxy_url),
            )
            images.append(cover_item)
            cover_url = cover_item.preview_url

        play_url = _pick_no_watermark_video_url(video_obj.get("play_addr"))
        if play_url:
            dur = video_obj.get("duration")
            dur_sec = round(float(dur) / 1000.0, 2) if isinstance(dur, (int, float)) and dur > 100 else (float(dur) if dur else None)
            videos.append(
                register_media_item(
                    token_store,
                    url=play_url,
                    filename=stem,
                    ext="mp4",
                    media_type="video",
                    label="无水印原画 MP4",
                    headers=dl_headers,
                    use_proxy=bool(settings.proxy_url),
                    width=video_obj.get("width"),
                    height=video_obj.get("height"),
                    duration=dur_sec,
                )
            )

    if not images and not videos and not audios:
        raise ParseError("未能在该抖音作品中提取到可用媒体。")

    if is_slideshow:
        content_kind: ContentKind = "slideshow"
        kind_label = "图文 + BGM（已拆解原图）"
        notice = "已自动将抖音图片形式视频拆解为高清原图与独立 BGM 音频，支持逐张或一键打包下载。"
    else:
        content_kind = "video"
        kind_label = "抖音无水印视频"
        notice = None

    return ParseResult(
        platform="douyin",
        platform_label="抖音",
        source_url=canonical_url,
        content_kind=content_kind,
        content_kind_label=kind_label,
        title=stem,
        author=author,
        author_avatar=avatar,
        cover_url=cover_url,
        images=images,
        videos=videos,
        audios=audios,
        notice=notice,
    )


async def _try_external_douyin_api(
    url: str,
    settings: Settings,
    token_store: TokenStore,
) -> ParseResult | None:
    base = settings.douyin_api_url.rstrip("/")
    if not base:
        return None
    try:
        async with make_http_client(proxy_url=settings.proxy_url, timeout=20.0) as client:
            resp = await client.get(f"{base}/api/hybrid/video_data", params={"url": url, "minimal": "false"})
            if resp.status_code != 200:
                return None
            payload = resp.json()
            data = payload.get("data") if isinstance(payload, dict) else None
            if not isinstance(data, dict):
                return None
            aweme_id = str(data.get("aweme_id") or _extract_aweme_id(url) or "douyin")
            return _build_result_from_aweme(
                data,
                canonical_url=url,
                aweme_id=aweme_id,
                settings=settings,
                token_store=token_store,
            )
    except Exception:
        return None


async def parse_douyin(url: str, settings: Settings, token_store: TokenStore) -> ParseResult:
    ext_result = await _try_external_douyin_api(url, settings, token_store)
    if ext_result is not None:
        return ext_result

    resolved_url = url
    host = urlparse(url).netloc.lower()
    if "v.douyin.com" in host or "v.iesdouyin.com" in host:
        resolved_url = await resolve_redirect(
            url,
            proxy_url=settings.proxy_url,
            headers=_douyin_headers(settings),
        )

    aweme_id = _extract_aweme_id(resolved_url)
    if not aweme_id:
        raise ParseError("未能从抖音链接中识别作品 ID。")

    headers = _douyin_headers(settings)
    candidates = [
        f"https://www.iesdouyin.com/share/video/{aweme_id}/",
        f"https://www.iesdouyin.com/share/note/{aweme_id}/",
    ]
    item: dict[str, Any] | None = None
    async with make_http_client(proxy_url=settings.proxy_url, timeout=20.0) as client:
        for share_url in candidates:
            resp = await client.get(share_url, headers=headers)
            if resp.status_code != 200:
                continue
            match = _ROUTER_DATA_RE.search(resp.text)
            if not match:
                continue
            try:
                router_data = json.loads(match.group(1))
            except json.JSONDecodeError:
                continue
            item = _find_aweme_item_in_router_data(router_data)
            if item is not None:
                break

    if item is None:
        raise ParseError("未能从抖音分享页提取作品数据（如遇风控请在设置中配置 DOUYIN_COOKIE 或外接 DOUYIN_API_URL）。")

    return _build_result_from_aweme(
        item,
        canonical_url=f"https://www.douyin.com/video/{aweme_id}",
        aweme_id=aweme_id,
        settings=settings,
        token_store=token_store,
    )
