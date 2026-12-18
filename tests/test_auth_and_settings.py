"""Tests for password authentication, rate limiting, cookies, and runtime settings persistence."""

from __future__ import annotations

import json

from app import config as app_config


def test_protected_routes_require_auth(client):
    assert client.get("/api/auth/status").json() == {"authenticated": False}
    assert client.post("/api/parse", json={"text": "https://x.com/i/status/1"}).status_code == 401
    assert client.get("/api/settings").status_code == 401
    assert client.get("/api/media/nonexistent").status_code == 401
    assert client.get("/api/download/nonexistent").status_code == 401


def test_login_logout_and_httponly_cookie(client):
    bad = client.post("/api/auth/login", json={"password": "wrong"})
    assert bad.status_code == 401

    ok = client.post("/api/auth/login", json={"password": "test-password-123"})
    assert ok.status_code == 200
    assert ok.json() == {"authenticated": True}
    set_cookie = ok.headers.get("set-cookie", "")
    assert "fv_session=" in set_cookie
    assert "httponly" in set_cookie.lower()

    assert client.get("/api/auth/status").json() == {"authenticated": True}
    assert client.get("/api/settings").status_code == 200

    out = client.post("/api/auth/logout")
    assert out.status_code == 200
    assert client.get("/api/auth/status").json() == {"authenticated": False}
    assert client.get("/api/settings").status_code == 401


def test_login_rate_limiter_blocks_after_10_failures(client):
    for _ in range(10):
        resp = client.post("/api/auth/login", json={"password": "bad-password"})
        assert resp.status_code == 401

    blocked = client.post("/api/auth/login", json={"password": "test-password-123"})
    assert blocked.status_code == 429


def test_settings_update_and_persistence(auth_client):
    resp = auth_client.put(
        "/api/settings",
        json={
            "proxy_url": "http://127.0.0.1:20808",
            "bilibili_cookie": "SESSDATA=demo_bili",
            "douyin_api_url": "http://127.0.0.1:8080",
            "xhs_api_url": "http://127.0.0.1:5556",
        },
    )
    assert resp.status_code == 200
    data = resp.json()
    assert data["proxy_url"] == "http://127.0.0.1:20808"
    assert data["has_bilibili_cookie"] is True
    assert data["has_douyin_cookie"] is False
    assert data["douyin_api_url"] == "http://127.0.0.1:8080"
    assert data["xhs_api_url"] == "http://127.0.0.1:5556"

    saved = json.loads(app_config.RUNTIME_SETTINGS_FILE.read_text(encoding="utf-8"))
    assert saved["proxy_url"] == "http://127.0.0.1:20808"
    assert saved["bilibili_cookie"] == "SESSDATA=demo_bili"
