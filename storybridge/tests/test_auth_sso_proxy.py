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


@pytest.mark.asyncio
async def test_sso_public_base_url_supports_dynamic_host_template(
    api_client: httpx.AsyncClient,
    test_env: dict[str, object],
) -> None:
    app = test_env["app"]
    settings = app.state.services.settings
    orig_tavern = settings.tavern_public_base_url
    orig_novel = settings.novel_public_base_url
    orig_admin = settings.new_api_admin_url
    settings.tavern_public_base_url = "{scheme}://{host}:8081"
    settings.novel_public_base_url = "{scheme}://{host}:8082"
    settings.new_api_admin_url = "{scheme}://{host}:8083"
    try:
        login = await api_client.post(
            "/api/auth/login",
            json={"username": "alice", "password": "alice-pass"},
            headers={"Host": "192.168.137.1:8080"},
        )
        assert login.status_code == 200
        assert login.json()["account"]["new_api_admin_url"] == "http://192.168.137.1:8083"
        token = login.json()["access_token"]
        headers = {"Authorization": f"Bearer {token}", "Host": "192.168.137.1:8080"}

        tavern_t = await api_client.post("/api/sso/tickets", json={"target": "tavern"}, headers=headers)
        novel_t = await api_client.post("/api/sso/tickets", json={"target": "novel"}, headers=headers)
        assert tavern_t.status_code == 200
        assert novel_t.status_code == 200
        assert tavern_t.json()["callback_url"].startswith("http://192.168.137.1:8081/sso/tavern/callback?ticket=")
        assert novel_t.json()["callback_url"].startswith("http://192.168.137.1:8082/sso/novel/callback?ticket=")
    finally:
        settings.tavern_public_base_url = orig_tavern
        settings.novel_public_base_url = orig_novel
        settings.new_api_admin_url = orig_admin


@pytest.mark.asyncio
async def test_proxy_forces_identity_accept_encoding_to_prevent_brotli_garbage(
    api_client: httpx.AsyncClient,
    test_env: dict[str, object],
) -> None:
    seen_accept_encoding: list[str | None] = []

    def _br_handler(request: httpx.Request) -> httpx.Response:
        ae = request.headers.get("accept-encoding")
        seen_accept_encoding.append(ae)
        if ae and "br" in ae.lower():
            # Simulate SillyTavern returning raw Brotli bytes that httpx cannot decode without brotli installed
            return httpx.Response(
                200,
                content=b"\x1b(\x13\x00raw-brotli-binary-bytes",
                headers={
                    "Content-Type": "text/html; charset=utf-8",
                    "Content-Encoding": "br",
                },
            )
        return httpx.Response(
            200,
            content=b"<!doctype html><html><head><base href=\"/\"></head><body>sillytavern-clean-html</body></html>",
            headers={"Content-Type": "text/html; charset=utf-8"},
        )

    app = test_env["app"]
    orig_transport = app.state.services.clients.sillytavern._transport
    app.state.services.clients.sillytavern._transport = httpx.MockTransport(_br_handler)
    try:
        resp = await api_client.get(
            "/tavern/",
            headers={"Accept-Encoding": "gzip, deflate, br, zstd"},
        )
        assert resp.status_code == 200
        assert seen_accept_encoding == ["identity"]
        assert "content-encoding" not in {k.lower() for k in resp.headers.keys()}
        assert "sillytavern-clean-html" in resp.text
    finally:
        app.state.services.clients.sillytavern._transport = orig_transport


@pytest.mark.asyncio
async def test_subpath_proxy_rewrites_tavern_html_css_redirects_and_login_js(
    api_client: httpx.AsyncClient,
    test_env: dict[str, object],
) -> None:
    def _tavern_handler(request: httpx.Request) -> httpx.Response:
        if request.url.path == "/redirect-me":
            return httpx.Response(302, headers={"Location": "/login"})
        if request.url.path == "/style.css":
            return httpx.Response(
                200,
                content=(
                    "body{background-image:url('/img/down-arrow.svg');}"
                    "@import url('/lib/dialog-polyfill.css');"
                    ".ext{background:url('https://cdn.example/a.png');}"
                ).encode("utf-8"),
                headers={"Content-Type": "text/css; charset=utf-8"},
            )
        if request.url.path == "/scripts/login.js":
            return httpx.Response(
                200,
                content=b"function redirectToHome(){ currentUrl.pathname = '/'; window.location.href = currentUrl.toString(); }",
                headers={"Content-Type": "application/javascript; charset=utf-8"},
            )
        return httpx.Response(
            200,
            content=(
                b'<!DOCTYPE html><html><head><base href="/">'
                b'<link rel="stylesheet" href="style.css">'
                b'<img src="/img/logo.png">'
                b'</head><body>tavern-ok</body></html>'
            ),
            headers={"Content-Type": "text/html; charset=utf-8"},
        )

    app = test_env["app"]
    orig_transport = app.state.services.clients.sillytavern._transport
    app.state.services.clients.sillytavern._transport = httpx.MockTransport(_tavern_handler)
    try:
        # Bare /tavern redirects to /tavern/ so relative URLs resolve inside subpath
        bare = await api_client.get("/tavern", follow_redirects=False)
        assert bare.status_code == 302
        assert bare.headers["location"] == "/tavern/"

        # Upstream 302 Location: /login -> /tavern/login
        redir = await api_client.get("/tavern/redirect-me", follow_redirects=False)
        assert redir.status_code == 302
        assert redir.headers["location"] == "/tavern/login"

        # HTML rewrites <base href="/">, root-relative src/href, and injects importmap + runtime shim
        html = await api_client.get("/tavern/")
        assert html.status_code == 200
        assert '<base href="/tavern/">' in html.text
        assert 'src="/tavern/img/logo.png"' in html.text
        assert '<script type="importmap" data-sb-importmap="1">{"imports":{"/tavern/":"/tavern/","/":"/tavern/"}}</script>' in html.text
        assert 'data-sb-subpath-shim="1"' in html.text

        # CSS rewrites root-relative url('/...') without touching external https:// URLs
        css = await api_client.get("/tavern/style.css")
        assert css.status_code == 200
        assert "url('/tavern/img/down-arrow.svg')" in css.text
        assert "url('/tavern/lib/dialog-polyfill.css')" in css.text
        assert "url('https://cdn.example/a.png')" in css.text

        # scripts/login.js rewrites post-login redirect root pathname
        login_js = await api_client.get("/tavern/scripts/login.js")
        assert login_js.status_code == 200
        assert "currentUrl.pathname = '/tavern/';" in login_js.text
    finally:
        app.state.services.clients.sillytavern._transport = orig_transport


@pytest.mark.asyncio
async def test_subpath_proxy_rewrites_novel_html_and_router_basename(
    api_client: httpx.AsyncClient,
    test_env: dict[str, object],
) -> None:
    # Acquire valid slot 1 cookie
    headers = await login_headers(api_client, "alice", "alice-pass")
    t_resp = await api_client.post("/api/sso/tickets", json={"target": "novel"}, headers=headers)
    ticket = t_resp.json()["ticket"]
    cb = await api_client.get(f"/sso/novel/callback?ticket={ticket}", follow_redirects=False)
    assert cb.status_code == 302

    def _mumu_handler(request: httpx.Request) -> httpx.Response:
        if request.url.path == "/assets/index-DkiF7m_7.js":
            js = (
                'e.jsx(gS,{future:{v7_startTransition:!0,v7_relativeSplatPath:!0},children:[]});'
                'window.location.pathname!=="/login"&&(window.location.href="/login");'
                'window.location.href=`/login?redirect=${x}`;'
                'if(!(r==="/login"||r==="/auth/"))return;'
            )
            return httpx.Response(
                200,
                content=js.encode("utf-8"),
                headers={"Content-Type": "application/javascript; charset=utf-8"},
            )
        return httpx.Response(
            200,
            content=(
                b'<!doctype html><html><head>'
                b'<link rel="icon" href="/logo.svg" />'
                b'<script type="module" crossorigin src="/assets/index-DkiF7m_7.js"></script>'
                b'<link rel="stylesheet" crossorigin href="/assets/index-DXNTk99V.css">'
                b'</head><body><div id="root"></div></body></html>'
            ),
            headers={"Content-Type": "text/html; charset=utf-8"},
        )

    app = test_env["app"]
    orig_transport = app.state.services.clients.mumu._transports.get(1)
    app.state.services.clients.mumu._transports[1] = httpx.MockTransport(_mumu_handler)
    try:
        bare = await api_client.get("/novel", follow_redirects=False)
        assert bare.status_code == 302
        assert bare.headers["location"] == "/novel/"

        html = await api_client.get("/novel/")
        assert html.status_code == 200
        assert 'href="/novel/logo.svg"' in html.text
        assert 'src="/novel/assets/index-DkiF7m_7.js"' in html.text
        assert 'href="/novel/assets/index-DXNTk99V.css"' in html.text
        assert 'data-sb-subpath-shim="1"' in html.text

        bundle = await api_client.get("/novel/assets/index-DkiF7m_7.js")
        assert bundle.status_code == 200
        assert 'basename:"/novel",future:{v7_startTransition:' in bundle.text
        assert 'window.location.href="/novel/login"' in bundle.text
        assert 'window.location.href=`/novel/login?redirect=' in bundle.text
        assert 'window.location.pathname!=="/novel/login"' in bundle.text
        assert 'r==="/novel/login"||r==="/novel/auth/' in bundle.text
    finally:
        if orig_transport is not None:
            app.state.services.clients.mumu._transports[1] = orig_transport
        else:
            app.state.services.clients.mumu._transports.pop(1, None)


@pytest.mark.asyncio
async def test_proxy_skips_subpath_rewrite_when_public_base_url_configured(
    api_client: httpx.AsyncClient,
    test_env: dict[str, object],
) -> None:
    app = test_env["app"]
    settings = app.state.services.settings
    orig_tavern = settings.tavern_public_base_url
    orig_transport = app.state.services.clients.sillytavern._transport
    settings.tavern_public_base_url = "https://tavern.example.test"

    def _root_handler(request: httpx.Request) -> httpx.Response:
        assert request.headers.get("accept-encoding") == "identity"
        return httpx.Response(
            200,
            content=b'<html><head><base href="/"></head><body><img src="/img/logo.png"></body></html>',
            headers={"Content-Type": "text/html; charset=utf-8"},
        )

    app.state.services.clients.sillytavern._transport = httpx.MockTransport(_root_handler)
    try:
        resp = await api_client.get("/tavern/")
        assert resp.status_code == 200
        assert '<base href="/">' in resp.text
        assert 'src="/img/logo.png"' in resp.text
        assert 'data-sb-subpath-shim="1"' not in resp.text
    finally:
        settings.tavern_public_base_url = orig_tavern
        app.state.services.clients.sillytavern._transport = orig_transport




