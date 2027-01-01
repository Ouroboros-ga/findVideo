from __future__ import annotations

import time

import httpx
import pytest

from tests.conftest import login_headers


@pytest.mark.asyncio
async def test_no_public_registration_and_basic_auth_flow(api_client: httpx.AsyncClient) -> None:
    # Public registration must not exist
    for path in ("/api/auth/register", "/api/register", "/register"):
        r = await api_client.post(path, json={"username": "hacker", "password": "123"})
        assert r.status_code in (404, 405)

    # Bad password rejected
    bad = await api_client.post("/api/auth/login", json={"username": "alice", "password": "wrong"})
    assert bad.status_code == 401

    # Valid login + refresh + /me
    login = await api_client.post("/api/auth/login", json={"username": "alice", "password": "alice-pass"})
    assert login.status_code == 200
    data = login.json()
    assert data["account"]["username"] == "alice"
    assert data["account"]["slot"] == 1
    assert data["account"]["new_api_admin_url"] == "https://llm.example.test"

    me = await api_client.get("/api/auth/me", headers={"Authorization": f"Bearer {data['access_token']}"})
    assert me.status_code == 200
    assert me.json()["username"] == "alice"

    refreshed = await api_client.post("/api/auth/refresh", json={"refresh_token": data["refresh_token"]})
    assert refreshed.status_code == 200
    assert refreshed.json()["access_token"]


@pytest.mark.asyncio
async def test_sso_ticket_single_use_and_tavern_cookie_handoff(
    api_client: httpx.AsyncClient,
    test_env: dict,
) -> None:
    headers = await login_headers(api_client, "alice", "alice-pass")

    t_resp = await api_client.post("/api/sso/tickets", json={"target": "tavern"}, headers=headers)
    assert t_resp.status_code == 200
    ticket = t_resp.json()["ticket"]
    assert t_resp.json()["expires_in"] == 30

    # Target mismatch rejected AND destroys the ticket
    wrong_target = await api_client.get(f"/sso/novel/callback?ticket={ticket}", follow_redirects=False)
    assert wrong_target.status_code == 401

    # Issue a fresh tavern ticket
    t_resp2 = await api_client.post("/api/sso/tickets", json={"target": "tavern"}, headers=headers)
    ticket2 = t_resp2.json()["ticket"]
    cb = await api_client.get(f"/sso/tavern/callback?ticket={ticket2}", follow_redirects=False)
    assert cb.status_code == 302
    assert cb.headers["location"] == "/"
    set_cookies = cb.headers.get_list("set-cookie")
    assert any("st_session=st-sess-alice-" in c for c in set_cookies)

    # Replay attempt must fail
    replay = await api_client.get(f"/sso/tavern/callback?ticket={ticket2}", follow_redirects=False)
    assert replay.status_code == 401

    # Expired ticket must fail
    t_resp3 = await api_client.post("/api/sso/tickets", json={"target": "tavern"}, headers=headers)
    ticket3 = t_resp3.json()["ticket"]
    services = test_env["app"].state.services
    with services.db.session() as conn:
        conn.execute("UPDATE sso_tickets SET expires_at = ? WHERE ticket = ?", (time.time() - 5, ticket3))
    expired = await api_client.get(f"/sso/tavern/callback?ticket={ticket3}", follow_redirects=False)
    assert expired.status_code == 401


@pytest.mark.asyncio
async def test_novel_sso_cookie_and_slot_proxy_isolation(
    api_client: httpx.AsyncClient,
    test_env: dict,
) -> None:
    # Unauthenticated proxy access returns 401 so WebView can renew SSO
    no_cookie = await api_client.get("/novel/api/slot-info")
    assert no_cookie.status_code == 401

    # Tampered cookie returns 401
    api_client.cookies.set("sb_novel_slot", "forged.signature")
    tampered = await api_client.get("/novel/api/slot-info")
    assert tampered.status_code == 401
    api_client.cookies.clear()

    # Alice -> Slot 1, Bob -> Slot 2, Carol -> Slot 3
    for username, password, expected_slot in [
        ("alice", "alice-pass", 1),
        ("bob", "bob-pass", 2),
        ("carol", "carol-pass", 3),
    ]:
        api_client.cookies.clear()
        headers = await login_headers(api_client, username, password)
        t_resp = await api_client.post("/api/sso/tickets", json={"target": "novel"}, headers=headers)
        ticket = t_resp.json()["ticket"]
        cb = await api_client.get(f"/sso/novel/callback?ticket={ticket}", follow_redirects=False)
        assert cb.status_code == 302
        sc = "; ".join(cb.headers.get_list("set-cookie"))
        assert "sb_novel_slot=" in sc
        assert "HttpOnly" in sc
        assert "SameSite=lax" in sc or "SameSite=Lax" in sc

        proxied = await api_client.get("/novel/api/slot-info")
        assert proxied.status_code == 200
        assert proxied.json()["slot"] == expected_slot
        assert proxied.json()["account"] == test_env["accounts"][username]["id"]

        # Replay of novel ticket must also fail
        replay = await api_client.get(f"/sso/novel/callback?ticket={ticket}", follow_redirects=False)
        assert replay.status_code == 401


@pytest.mark.asyncio
async def test_local_tavern_proxy_and_sso_redirect_flow(
    api_client: httpx.AsyncClient,
) -> None:
    headers = await login_headers(api_client, "alice", "alice-pass")

    # In local single-host mode (tavern_public_base_url unset), ticket callback redirects to /tavern/
    t_resp = await api_client.post("/api/sso/tickets", json={"target": "tavern"}, headers=headers)
    assert t_resp.status_code == 200
    payload = t_resp.json()
    assert "/sso/tavern/callback?ticket=" in payload["callback_path"]
    assert "redirect=%2Ftavern%2F" in payload["callback_path"] or "redirect=/tavern/" in payload["callback_path"]

    cb = await api_client.get(payload["callback_path"], follow_redirects=False)
    assert cb.status_code == 302
    assert cb.headers["location"] == "/tavern/"

    # Following redirect through local /tavern/ proxy forwards st_session cookie to SillyTavern
    page = await api_client.get("/tavern/")
    assert page.status_code == 200
    assert "alice" in page.text


@pytest.mark.asyncio
async def test_root_local_console_is_accessible(api_client: httpx.AsyncClient) -> None:
    resp = await api_client.get("/")
    assert resp.status_code == 200
    assert "text/html" in resp.headers.get("content-type", "")
    assert "StoryBridge" in resp.text


@pytest.mark.asyncio
async def test_proxy_strips_content_encoding_on_gzip_upstream(
    api_client: httpx.AsyncClient,
    test_env: dict[str, object],
) -> None:
    import gzip

    raw_html = b"<html><body>gzip-sillytavern-ok</body></html>"
    compressed = gzip.compress(raw_html)

    def _gzip_handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(
            200,
            content=compressed,
            headers={
                "Content-Type": "text/html; charset=utf-8",
                "Content-Encoding": "gzip",
                "Content-Length": str(len(compressed)),
            },
        )

    app = test_env["app"]
    orig_transport = app.state.services.clients.sillytavern._transport
    app.state.services.clients.sillytavern._transport = httpx.MockTransport(_gzip_handler)
    try:
        resp = await api_client.get("/tavern/gzip-check")
        assert resp.status_code == 200
        assert "content-encoding" not in {k.lower() for k in resp.headers.keys()}
        assert "gzip-sillytavern-ok" in resp.text
    finally:
        app.state.services.clients.sillytavern._transport = orig_transport



