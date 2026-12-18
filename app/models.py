"""Pydantic schemas for parsing, media items, auth, and settings."""

from __future__ import annotations

from typing import Literal

from pydantic import BaseModel, Field

Platform = Literal["x", "youtube", "bilibili", "douyin", "xiaohongshu"]
MediaType = Literal["image", "video", "audio", "live_photo"]
ContentKind = Literal["video", "gallery", "slideshow", "mixed"]


class MediaItem(BaseModel):
    token: str
    type: MediaType
    label: str
    preview_url: str
    download_url: str
    filename: str
    ext: str
    width: int | None = None
    height: int | None = None
    duration: float | None = None
    size_hint: str | None = None
    live_video_token: str | None = None
    live_video_download_url: str | None = None


class ParseResult(BaseModel):
    platform: Platform
    platform_label: str
    source_url: str
    content_kind: ContentKind
    content_kind_label: str
    title: str
    author: str = ""
    author_avatar: str | None = None
    cover_url: str | None = None
    images: list[MediaItem] = Field(default_factory=list)
    videos: list[MediaItem] = Field(default_factory=list)
    audios: list[MediaItem] = Field(default_factory=list)
    notice: str | None = None


class ParseRequest(BaseModel):
    text: str = Field(min_length=1, max_length=4000)


class LoginRequest(BaseModel):
    password: str = Field(min_length=1, max_length=512)


class BatchDownloadRequest(BaseModel):
    tokens: list[str] = Field(min_length=1, max_length=100)
    archive_name: str | None = None


class SettingsUpdateRequest(BaseModel):
    proxy_url: str | None = None
    bilibili_cookie: str | None = None
    douyin_cookie: str | None = None
    xhs_cookie: str | None = None
    x_cookie: str | None = None
    douyin_api_url: str | None = None
    xhs_api_url: str | None = None
