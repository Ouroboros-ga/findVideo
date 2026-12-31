"""Streaming media proxy, yt-dlp/FFmpeg muxing download, and zipstream-ng batch ZIP streaming."""

from __future__ import annotations

import asyncio
import mimetypes
import shutil
import tempfile
from pathlib import Path
from typing import AsyncIterator, Iterator
from urllib.parse import urlparse

import httpx
import yt_dlp
from fastapi import HTTPException, status
from fastapi.responses import StreamingResponse
from starlette.background import BackgroundTask
from starlette.concurrency import iterate_in_threadpool
from zipstream import ZIP_STORED, ZipStream

from app.config import Settings
from app.parsers.base import inject_cookie_header
from app.token_store import MediaResource
from app.utils import build_content_disposition, make_http_client, sanitize_filename

_DEFAULT_UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
    "AppleWebKit/537.36 (KHTML, like Gecko) "
    "Chrome/134.0.0.0 Safari/537.36"
)


def _guess_media_type(ext: str) -> str:
    guessed, _ = mimetypes.guess_type(f"file.{ext}")
    if guessed:
        return guessed
    fallback = {
        "mp4": "video/mp4",
        "webm": "video/webm",
        "m4a": "audio/mp4",
        "mp3": "audio/mpeg",
        "jpg": "image/jpeg",
        "png": "image/png",
        "webp": "image/webp",
        "gif": "image/gif",
    }
    return fallback.get(ext.lower(), "application/octet-stream")


def _cleanup_dir(path: Path) -> None:
    shutil.rmtree(path, ignore_errors=True)


def _infer_cookie_domain(url: str) -> str:
    host = urlparse(url).netloc.lower().split(":", 1)[0]
    if "bilibili.com" in host or "b23.tv" in host:
        return ".bilibili.com"
    if "youtube.com" in host or "youtu.be" in host:
        return ".youtube.com"
    if "x.com" in host or "twitter.com" in host:
        return ".x.com"
    return f".{host}" if host else ".bilibili.com"


def _download_with_ytdlp_to_dir(resource: MediaResource, tmp_dir: Path, settings: Settings) -> Path:
    outtmpl = str(tmp_dir / "output.%(ext)s")
    headers = {"User-Agent": _DEFAULT_UA}
    headers.update(resource.headers)
    if resource.ytdlp_cookies_header:
        headers["Cookie"] = resource.ytdlp_cookies_header

    opts: dict = {
        "quiet": True,
        "no_warnings": True,
        "noplaylist": True,
        "outtmpl": outtmpl,
        "http_headers": headers,
    }
    if resource.ytdlp_format:
        opts["format"] = resource.ytdlp_format
    if resource.ytdlp_merge_ext in {"mp4", "mkv", "webm"}:
        opts["merge_output_format"] = resource.ytdlp_merge_ext
    elif resource.ytdlp_merge_ext in {"m4a", "mp3"}:
        opts["postprocessors"] = [
            {
                "key": "FFmpegExtractAudio",
                "preferredcodec": resource.ytdlp_merge_ext,
            }
        ]
    if resource.use_proxy and settings.proxy_url:
        opts["proxy"] = settings.proxy_url

    target_url = resource.ytdlp_url or resource.url
    with yt_dlp.YoutubeDL(opts) as ydl:
        if resource.ytdlp_cookies_header:
            inject_cookie_header(ydl, resource.ytdlp_cookies_header, _infer_cookie_domain(target_url))
        ydl.download([target_url])

    files = [p for p in tmp_dir.iterdir() if p.is_file() and not p.name.endswith(".part")]
    if not files:
        raise RuntimeError("yt-dlp 未产出有效媒体文件。")
    files.sort(key=lambda p: p.stat().st_size, reverse=True)
    return files[0]


async def stream_direct_resource(
    resource: MediaResource,
    settings: Settings,
    *,
    inline: bool,
    range_header: str | None = None,
) -> StreamingResponse:
    """Proxy an upstream media stream with custom headers and Range 206 pass-through."""
    proxy = settings.proxy_url if resource.use_proxy else ""
    req_headers = {"User-Agent": _DEFAULT_UA}
    req_headers.update(resource.headers)
    if range_header:
        req_headers["Range"] = range_header

    client = make_http_client(proxy_url=proxy, timeout=60.0, follow_redirects=True)
    req = client.build_request("GET", resource.url, headers=req_headers)
    try:
        upstream = await client.send(req, stream=True)
    except Exception as exc:
        await client.aclose()
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail=f"拉取上游媒体流失败：{exc}",
        ) from exc

    if upstream.status_code >= 400:
        code = upstream.status_code
        await upstream.aclose()
        await client.aclose()
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail=f"上游媒体服务器返回异常状态码：{code}",
        )

    resp_headers: dict[str, str] = {
        "Content-Disposition": build_content_disposition(resource.filename, inline=inline),
        "Cache-Control": "private, max-age=1800",
    }
    for passthrough in ("content-length", "content-range", "accept-ranges"):
        if passthrough in upstream.headers:
            resp_headers[passthrough.title()] = upstream.headers[passthrough]
    if "Accept-Ranges" not in resp_headers:
        resp_headers["Accept-Ranges"] = "bytes"

    content_type = upstream.headers.get("content-type") or _guess_media_type(resource.ext)

    async def body_iterator() -> AsyncIterator[bytes]:
        try:
            async for chunk in upstream.aiter_bytes(chunk_size=65536):
                if chunk:
                    yield chunk
        finally:
            await upstream.aclose()
            await client.aclose()

    return StreamingResponse(
        body_iterator(),
        status_code=upstream.status_code,
        headers=resp_headers,
        media_type=content_type,
    )


async def stream_ytdlp_resource(
    resource: MediaResource,
    settings: Settings,
) -> StreamingResponse:
    """Download/mux a yt-dlp resource into an isolated temp dir, stream it, and delete afterwards."""
    tmp_dir = Path(tempfile.mkdtemp(prefix="fv_ytdlp_"))
    try:
        output_file = await asyncio.to_thread(_download_with_ytdlp_to_dir, resource, tmp_dir, settings)
    except Exception as exc:
        _cleanup_dir(tmp_dir)
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail=f"视频混流/提取失败：{exc}",
        ) from exc

    file_size = output_file.stat().st_size
    actual_ext = output_file.suffix.lstrip(".").lower() or resource.ext
    stem = resource.filename.rsplit(".", 1)[0] if "." in resource.filename else resource.filename
    download_name = f"{stem}.{actual_ext}"

    def file_iterator() -> iter:
        with output_file.open("rb") as fh:
            while True:
                chunk = fh.read(65536)
                if not chunk:
                    break
                yield chunk

    headers = {
        "Content-Disposition": build_content_disposition(download_name, inline=False),
        "Content-Length": str(file_size),
    }
    return StreamingResponse(
        file_iterator(),
        headers=headers,
        media_type=_guess_media_type(actual_ext),
        background=BackgroundTask(_cleanup_dir, tmp_dir),
    )


def _deduplicate_filename(filename: str, seen_names: set[str]) -> str:
    if filename not in seen_names:
        seen_names.add(filename)
        return filename
    if "." in filename:
        stem, ext = filename.rsplit(".", 1)
        dot_ext = f".{ext}"
    else:
        stem, dot_ext = filename, ""
    counter = 2
    while True:
        candidate = f"{stem} ({counter}){dot_ext}"
        if candidate not in seen_names:
            seen_names.add(candidate)
            return candidate
        counter += 1


async def stream_batch_zip(
    resources: list[MediaResource],
    archive_name: str,
    settings: Settings,
) -> StreamingResponse:
    """Stream multiple upstream media files into a single ZIP via zipstream-ng without temp ZIP files."""
    clean_archive = sanitize_filename(archive_name or "findvideo_bundle", max_len=60, fallback="findvideo_bundle")
    if not clean_archive.lower().endswith(".zip"):
        clean_archive = f"{clean_archive}.zip"

    zs = ZipStream(compress_type=ZIP_STORED)
    seen_names: set[str] = set()
    temp_dirs: list[Path] = []

    for res in resources:
        arc_name = _deduplicate_filename(res.filename, seen_names)
        if res.ytdlp_url and (not res.url.startswith("http") or ".m3u8" in res.url.lower()):
            # Fallback for ytdlp-only items included in batch
            tmp_dir = Path(tempfile.mkdtemp(prefix="fv_zip_yt_"))
            temp_dirs.append(tmp_dir)
            local_file = await asyncio.to_thread(_download_with_ytdlp_to_dir, res, tmp_dir, settings)
            zs.add_path(str(local_file), arcname=arc_name)
        else:
            def _make_sync_fetcher(item: MediaResource) -> Iterator[bytes]:
                proxy = settings.proxy_url if item.use_proxy else ""
                req_headers = {"User-Agent": _DEFAULT_UA}
                req_headers.update(item.headers)
                kwargs: dict = {
                    "follow_redirects": True,
                    "timeout": httpx.Timeout(60.0, connect=10.0),
                }
                if proxy and proxy.strip():
                    kwargs["proxy"] = proxy.strip()
                with httpx.Client(**kwargs) as client:
                    with client.stream("GET", item.url, headers=req_headers) as resp:
                        if resp.status_code >= 400:
                            return
                        for chunk in resp.iter_bytes(chunk_size=65536):
                            if chunk:
                                yield chunk

            zs.add(_make_sync_fetcher(res), arcname=arc_name)

    def _cleanup_all() -> None:
        for d in temp_dirs:
            _cleanup_dir(d)

    headers = {
        "Content-Disposition": build_content_disposition(clean_archive, inline=False),
        "Cache-Control": "no-store",
    }
    return StreamingResponse(
        iterate_in_threadpool(zs),
        headers=headers,
        media_type="application/zip",
        background=BackgroundTask(_cleanup_all),
    )
