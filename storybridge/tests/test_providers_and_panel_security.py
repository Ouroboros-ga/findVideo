from __future__ import annotations

import json
from pathlib import Path

import httpx
import pytest

from story_bridge import llm_gateway
from story_bridge.cli import provision_account
from story_bridge.config import Settings
from story_bridge.crypto import SecretBox
from story_bridge.db import Database
from story_bridge.main import create_app
from story_bridge.routers.auth import reset_login_rate_limits
from story_bridge.upstreams import MuMuClient, NewApiClient, SillyTavernClient, UpstreamClients

from conftest import login_headers


@pytest.fixture(autouse=True)
def _clean_auth_and_transport():
    reset_login_rate_limits()
    llm_gateway.set_test_transport(None)
    yield
    reset_login_rate_limits()
    llm_gateway.set_test_transport(None)


@pytest.mark.asyncio
async def test_provider_crud_encryption_isolation_and_model_aggregation(
    api_client: httpx.AsyncClient,
) -> None:
    alice_h = await login_headers(api_client, "alice", "alice-pass")
    bob_h = await login_headers(api_client, "bob", "bob-pass")

    # Create provider with bare domain (should auto-normalize /v1) and default long-text params
    create_resp = await api_client.post(
        "/api/providers",
        headers=alice_h,
        json={
            "name": "DeepSeek 官方",
            "provider_type": "deepseek",
            "base_url": "https://api.deepseek.com",
            "api_key": "sk-secret-deepseek-99887766",
            "models": ["deepseek-chat", "deepseek-reasoner"],
        },
    )
    assert create_resp.status_code == 201, create_resp.text
    prov = create_resp.json()
    assert prov["base_url"] == "https://api.deepseek.com/v1"
    assert "99887766" not in prov["api_key_masked"]
    assert prov["api_key_masked"].endswith("7766")
    assert prov["has_api_key"] is True
    # Anti-truncation long-text defaults (Scheme B: 256K / 32K)
    assert prov["params"]["context_window"] == 262144
    assert prov["params"]["max_tokens"] == 32768
    assert prov["params"]["temperature"] == pytest.approx(0.8)
    assert prov["params"]["top_p"] == pytest.approx(0.95)
    assert prov["params"]["timeout_seconds"] == 180

    # Alice's /api/models immediately exposes configured models with generation metadata
    models_resp = await api_client.get("/api/models", headers=alice_h)
    assert models_resp.status_code == 200
    models = models_resp.json()["models"]
    ids = [m["id"] for m in models]
    assert ids == ["deepseek-chat", "deepseek-reasoner"]
    assert models[0]["owned_by"] == "DeepSeek 官方"
    assert models[0]["context_window"] == 262144
    assert models[0]["max_tokens"] == 32768
    assert models[0]["temperature"] == pytest.approx(0.8)
    assert models[0]["top_p"] == pytest.approx(0.95)
    assert models[0]["presence_penalty"] == pytest.approx(0.0)
    assert models[0]["frequency_penalty"] == pytest.approx(0.0)

    # /v1/models exposes the exact same full parameter metadata for native mobile clients
    v1_models_resp = await api_client.get("/v1/models", headers=alice_h)
    assert v1_models_resp.status_code == 200
    v1_models = v1_models_resp.json()["data"]
    assert v1_models[0]["id"] == "deepseek-chat"
    assert v1_models[0]["context_window"] == 262144
    assert v1_models[0]["max_tokens"] == 32768
    assert v1_models[0]["temperature"] == pytest.approx(0.8)
    assert v1_models[0]["top_p"] == pytest.approx(0.95)
    assert v1_models[0]["presence_penalty"] == pytest.approx(0.0)
    assert v1_models[0]["frequency_penalty"] == pytest.approx(0.0)

    # Update params while leaving api_key empty preserves the encrypted secret
    upd_resp = await api_client.put(
        f"/api/providers/{prov['id']}",
        headers=alice_h,
        json={
            "api_key": "",
            "params": {
                "context_window": 200000,
                "max_tokens": 16384,
                "temperature": 0.9,
                "top_p": 0.92,
                "presence_penalty": 0.2,
                "frequency_penalty": 0.1,
                "timeout_seconds": 240,
            },
        },
    )
    assert upd_resp.status_code == 200
    updated = upd_resp.json()
    assert updated["api_key_masked"] == prov["api_key_masked"]
    assert updated["params"]["context_window"] == 200000
    assert updated["params"]["max_tokens"] == 16384

    # Cross-account isolation: Bob cannot see, edit, or delete Alice's provider
    bob_list = await api_client.get("/api/providers", headers=bob_h)
    assert bob_list.status_code == 200
    assert bob_list.json() == []
    assert (await api_client.delete(f"/api/providers/{prov['id']}", headers=bob_h)).status_code == 404

    # Disabling provider removes its models from /api/models (falls back or empty)
    dis = await api_client.put(
        f"/api/providers/{prov['id']}",
        headers=alice_h,
        json={"enabled": False},
    )
    assert dis.status_code == 200 and dis.json()["enabled"] is False
    del_resp = await api_client.delete(f"/api/providers/{prov['id']}", headers=alice_h)
    assert del_resp.status_code == 200 and del_resp.json()["deleted"] is True


@pytest.mark.asyncio
async def test_probe_chat_test_and_openai_v1_gateway_param_merging(
    api_client: httpx.AsyncClient,
) -> None:
    captured_bodies: list[dict] = []

    def _mock_upstream(request: httpx.Request) -> httpx.Response:
        assert request.headers.get("authorization") == "Bearer sk-upstream-real-key-1234"
        if request.url.path.endswith("/models"):
            return httpx.Response(
                200,
                json={"data": [{"id": "gpt-4.1"}, {"id": "o3-mini"}]},
            )
        if request.url.path.endswith("/chat/completions"):
            body = json.loads(request.content.decode("utf-8"))
            captured_bodies.append(body)
            if body.get("stream"):
                sse = 'data: {"choices":[{"delta":{"content":"流式长文"}}]}\n\ndata: [DONE]\n\n'
                return httpx.Response(200, content=sse.encode("utf-8"), headers={"content-type": "text/event-stream"})
            return httpx.Response(
                200,
                json={"choices": [{"message": {"role": "assistant", "content": "连接正常"}}]},
            )
        return httpx.Response(404)

    llm_gateway.set_test_transport(httpx.MockTransport(_mock_upstream))
    alice_h = await login_headers(api_client, "alice", "alice-pass")

    # 1. Probe upstream models
    probe = await api_client.post(
        "/api/providers/probe",
        headers=alice_h,
        json={"base_url": "https://api.example-llm.com", "api_key": "sk-upstream-real-key-1234"},
    )
    assert probe.status_code == 200
    assert probe.json()["ok"] is True
    assert probe.json()["models"] == ["gpt-4.1", "o3-mini"]

    # 2. Save provider with anti-truncation defaults (max_tokens=16384, temp=0.85)
    prov = (
        await api_client.post(
            "/api/providers",
            headers=alice_h,
            json={
                "name": "测试聚合平台",
                "base_url": "https://api.example-llm.com/v1",
                "api_key": "sk-upstream-real-key-1234",
                "models": ["gpt-4.1", "o3-mini"],
                "params": {
                    "context_window": 128000,
                    "max_tokens": 16384,
                    "temperature": 0.85,
                    "top_p": 0.95,
                    "presence_penalty": 0.0,
                    "frequency_penalty": 0.0,
                    "timeout_seconds": 180,
                },
            },
        )
    ).json()

    # 3. Chat test verifies real parameter injection
    test_res = await api_client.post(
        f"/api/providers/{prov['id']}/chat-test",
        headers=alice_h,
        json={"model": "gpt-4.1"},
    )
    assert test_res.status_code == 200
    assert test_res.json()["ok"] is True
    assert test_res.json()["reply"] == "连接正常"
    assert captured_bodies[-1]["max_tokens"] == 16384
    assert captured_bodies[-1]["temperature"] == pytest.approx(0.85)
    assert captured_bodies[-1]["top_p"] == pytest.approx(0.95)

    # 4. Reveal & rotate OpenAI-compatible gateway key and call /v1/models & /v1/chat/completions
    gw_get = (
        await api_client.get(
            "/api/providers/gateway-key",
            headers={**alice_h, "X-Forwarded-Proto": "https", "X-Forwarded-Host": "story.zsitai.xyz"},
        )
    ).json()
    assert gw_get["openai_base_url"] == "https://story.zsitai.xyz/v1"
    assert gw_get["full_key"] == ""

    # Unauthenticated reveal must be rejected
    unauth_reveal = await api_client.post("/api/providers/gateway-key/reveal")
    assert unauth_reveal.status_code == 401

    # Authenticated reveal returns stable non-rotating sbk- key usable against /v1/models
    reveal_headers = {**alice_h, "X-Forwarded-Proto": "https", "X-Forwarded-Host": "story.zsitai.xyz"}
    gw_rev1 = (await api_client.post("/api/providers/gateway-key/reveal", headers=reveal_headers)).json()
    gw_rev2 = (await api_client.post("/api/providers/gateway-key/reveal", headers=reveal_headers)).json()
    assert gw_rev1["full_key"].startswith("sbk-")
    assert gw_rev1["full_key"] == gw_rev2["full_key"]
    assert gw_rev1["openai_base_url"] == "https://story.zsitai.xyz/v1"
    v1_models_rev = await api_client.get("/v1/models", headers={"Authorization": f"Bearer {gw_rev1['full_key']}"})
    assert v1_models_rev.status_code == 200
    assert [m["id"] for m in v1_models_rev.json()["data"]] == ["gpt-4.1", "o3-mini"]

    gw = (await api_client.post("/api/providers/gateway-key/rotate", headers=alice_h)).json()
    assert gw["full_key"].startswith("sbk-")
    assert gw["full_key"] != gw_rev1["full_key"]
    gw_h = {"Authorization": f"Bearer {gw['full_key']}"}

    v1_models = await api_client.get("/v1/models", headers=gw_h)
    assert v1_models.status_code == 200
    assert [m["id"] for m in v1_models.json()["data"]] == ["gpt-4.1", "o3-mini"]

    # Reasoning model o3-mini automatically maps max_tokens -> max_completion_tokens & omits temperature
    r_o3 = await api_client.post(
        "/v1/chat/completions",
        headers=gw_h,
        json={"model": "o3-mini", "messages": [{"role": "user", "content": "hi"}]},
    )
    assert r_o3.status_code == 200
    assert captured_bodies[-1]["max_completion_tokens"] == 16384
    assert "max_tokens" not in captured_bodies[-1]
    assert "temperature" not in captured_bodies[-1]

    # Streaming SSE passthrough
    r_stream = await api_client.post(
        "/v1/chat/completions",
        headers=gw_h,
        json={"model": "gpt-4.1", "stream": True, "messages": [{"role": "user", "content": "write"}]},
    )
    assert r_stream.status_code == 200
    assert "流式长文" in r_stream.text


@pytest.mark.asyncio
async def test_panel_access_code_rate_limit_and_disable_docs(tmp_path: Path) -> None:
    settings = Settings(
        jwt_secret="sec-jwt-secret-test-32bytes-minimum!!",
        slot_cookie_secret="sec-slot-cookie-secret-test-32bytes!",
        db_path=tmp_path / "sec.db",
        avatar_dir=tmp_path / "avatars",
        st_data_root=tmp_path / "st",
        panel_access_code="my-vault-pass-99",
        disable_docs=True,
        login_max_attempts=3,
        login_window_seconds=300,
    )
    settings.ensure_dirs()
    db = Database(settings.db_path)
    box = SecretBox(settings.resolved_fernet_key())
    provision_account(db, box, settings, username="owner", password="owner-strong-password", slot=1)

    dummy_transport = httpx.MockTransport(lambda req: httpx.Response(200, json={}))
    clients = UpstreamClients(
        sillytavern=SillyTavernClient("http://st.local", transport=dummy_transport),
        mumu=MuMuClient({1: "http://m1.local", 2: "http://m2.local", 3: "http://m3.local"}),
        new_api=NewApiClient("http://newapi.local", transport=dummy_transport),
    )
    app = create_app(settings=settings, clients=clients)

    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=app), base_url="http://sec.local") as c:
        # Docs disabled in hardened mode
        assert (await c.get("/docs")).status_code == 404
        assert (await c.get("/openapi.json")).status_code == 404

        # Security headers on panel root and valid JS syntax check (no broken regex newlines)
        root = await c.get("/")
        assert root.status_code == 200
        assert root.headers.get("x-frame-options") == "DENY"
        assert root.headers.get("x-content-type-options") == "nosniff"
        assert "/[,\\n]+/" in root.text

        # Panel config indicates access code is required without leaking it
        cfg = (await c.get("/api/auth/panel-config")).json()
        assert cfg["require_access_code"] is True
        assert cfg["docs_enabled"] is False
        assert "my-vault-pass-99" not in json.dumps(cfg)

        # Android App login (without X-StoryBridge-Panel header) stays compatible
        app_login = await c.post(
            "/api/auth/login",
            json={"username": "owner", "password": "owner-strong-password"},
        )
        assert app_login.status_code == 200

        # Web panel login without access_code is rejected (403)
        bad_panel = await c.post(
            "/api/auth/login",
            headers={"X-StoryBridge-Panel": "1", "X-Real-IP": "203.0.113.10"},
            json={"username": "owner", "password": "owner-strong-password", "access_code": "wrong"},
        )
        assert bad_panel.status_code == 403

        # Web panel login with correct access_code succeeds
        ok_panel = await c.post(
            "/api/auth/login",
            headers={"X-StoryBridge-Panel": "1", "X-Real-IP": "203.0.113.10"},
            json={"username": "owner", "password": "owner-strong-password", "access_code": "my-vault-pass-99"},
        )
        assert ok_panel.status_code == 200

        # Brute-force rate limiting triggers 429 after 3 consecutive failures from an IP
        for _ in range(3):
            r = await c.post(
                "/api/auth/login",
                headers={"X-Real-IP": "198.51.100.77"},
                json={"username": "owner", "password": "bad-password"},
            )
            assert r.status_code == 401
        locked = await c.post(
            "/api/auth/login",
            headers={"X-Real-IP": "198.51.100.77"},
            json={"username": "owner", "password": "owner-strong-password"},
        )
        assert locked.status_code == 429
        assert "retry-after" in {k.lower() for k in locked.headers.keys()}


@pytest.mark.asyncio
async def test_v1_chat_completions_sanitizes_extended_samplers_and_honors_max_completion_tokens(
    api_client: httpx.AsyncClient,
) -> None:
    captured: list[dict] = []

    def _mock_upstream(request: httpx.Request) -> httpx.Response:
        if request.url.path.endswith("/chat/completions"):
            captured.append(json.loads(request.content.decode("utf-8")))
            return httpx.Response(
                200,
                json={"choices": [{"message": {"role": "assistant", "content": "ok"}}]},
            )
        return httpx.Response(404)

    llm_gateway.set_test_transport(httpx.MockTransport(_mock_upstream))
    alice_h = await login_headers(api_client, "alice", "alice-pass")

    # 1. Strict OpenAI-compatible provider (deepseek)
    await api_client.post(
        "/api/providers",
        headers=alice_h,
        json={
            "name": "DeepSeek",
            "provider_type": "deepseek",
            "base_url": "https://api.deepseek.com/v1",
            "api_key": "sk-ds-test",
            "models": ["deepseek-chat", "o3-mini"],
        },
    )
    # 2. Extended-sampler provider (openrouter)
    await api_client.post(
        "/api/providers",
        headers=alice_h,
        json={
            "name": "OpenRouter",
            "provider_type": "openrouter",
            "base_url": "https://openrouter.ai/api/v1",
            "api_key": "sk-or-test",
            "models": ["or-model"],
        },
    )

    rev = (await api_client.post("/api/providers/gateway-key/reveal", headers=alice_h)).json()
    gw_h = {"Authorization": f"Bearer {rev['full_key']}"}

    # DeepSeek: extended samplers stripped, max_completion_tokens honored as max_tokens
    r1 = await api_client.post(
        "/v1/chat/completions",
        headers=gw_h,
        json={
            "model": "deepseek-chat",
            "messages": [{"role": "user", "content": "hi"}],
            "max_completion_tokens": 4096,
            "top_k": 40,
            "min_p": 0.05,
            "repetition_penalty": 1.1,
            "tfs_z": 0.9,
        },
    )
    assert r1.status_code == 200
    body1 = captured[-1]
    assert body1["max_tokens"] == 4096
    for field in ("top_k", "min_p", "repetition_penalty", "tfs_z", "max_completion_tokens"):
        assert field not in body1

    # Reasoning model (o3-mini): max_completion_tokens honored and forwarded as max_completion_tokens
    r2 = await api_client.post(
        "/v1/chat/completions",
        headers=gw_h,
        json={
            "model": "o3-mini",
            "messages": [{"role": "user", "content": "hi"}],
            "max_completion_tokens": 8192,
            "top_k": 40,
        },
    )
    assert r2.status_code == 200
    body2 = captured[-1]
    assert body2["max_completion_tokens"] == 8192
    assert "max_tokens" not in body2
    assert "top_k" not in body2

    # OpenRouter: extended samplers preserved
    r3 = await api_client.post(
        "/v1/chat/completions",
        headers=gw_h,
        json={
            "model": "or-model",
            "messages": [{"role": "user", "content": "hi"}],
            "top_k": 40,
            "min_p": 0.05,
        },
    )
    assert r3.status_code == 200
    body3 = captured[-1]
    assert body3["top_k"] == 40
    assert body3["min_p"] == pytest.approx(0.05)

