"""Tests for URL extraction, filename sanitization, RFC 5987 headers, and TokenStore."""

from __future__ import annotations

import pytest

from app.token_store import MediaResource, TokenStore
from app.utils import build_content_disposition, extract_url, format_size, sanitize_filename


def test_extract_url_from_messy_share_copy():
    raw = "8.92 复制打开抖音，看看【测试作者】的作品！ https://v.douyin.com/iRNBxyz/ 复制此链接，打开Dou音搜索"
    assert extract_url(raw) == "https://v.douyin.com/iRNBxyz/"

    raw_punct = "快来看这个视频（https://www.bilibili.com/video/BV1xx411c7mD）。"
    assert extract_url(raw_punct) == "https://www.bilibili.com/video/BV1xx411c7mD"

    with pytest.raises(ValueError):
        extract_url("这里没有任何链接")


def test_sanitize_filename_and_rfc5987_header():
    cleaned = sanitize_filename('  小红书/测试:视频*<2026>?\n标题  ', max_len=30)
    assert "/" not in cleaned
    assert ":" not in cleaned
    assert "*" not in cleaned
    assert "<" not in cleaned
    assert "\n" not in cleaned

    header = build_content_disposition("拾光测试_01.jpg")
    # Starlette encodes headers with latin-1; verify entire header is pure latin-1/ASCII safe
    header.encode("latin-1")
    assert "filename*=" in header
    assert "UTF-8''" in header


def test_format_size():
    assert format_size(500) == "500 B"
    assert format_size(2048) == "2.00 KB"
    assert format_size(5 * 1024 * 1024) == "5.00 MB"
    assert format_size(None) is None


def test_token_store_ttl_and_lru_eviction(monkeypatch: pytest.MonkeyPatch):
    now = [100.0]
    monkeypatch.setattr("app.token_store.time.monotonic", lambda: now[0])

    store = TokenStore(ttl_seconds=10.0, max_entries=2)
    t1 = store.register(MediaResource(url="https://example.com/1.jpg", filename="1.jpg", ext="jpg", media_type="image"))
    now[0] = 102.0
    t2 = store.register(MediaResource(url="https://example.com/2.jpg", filename="2.jpg", ext="jpg", media_type="image"))
    now[0] = 103.0
    t3 = store.register(MediaResource(url="https://example.com/3.jpg", filename="3.jpg", ext="jpg", media_type="image"))

    # max_entries=2 evicts oldest (t1)
    assert store.get(t1) is None
    assert store.get(t2) is not None
    assert store.get(t3) is not None

    # Advance past TTL for t2 and t3
    now[0] = 120.0
    assert store.get(t2) is None
    assert store.get(t3) is None
