from __future__ import annotations

from pathlib import Path
from typing import Any

import httpx
import pytest
import pytest_asyncio

from story_bridge.cli import provision_account
from story_bridge.config import Settings
from story_bridge.crypto import SecretBox
from story_bridge.db import Database
from story_bridge.local_stubs import (
    create_mock_mumu_app,
    create_mock_new_api_app,
    create_mock_sillytavern_app,
)
from story_bridge.main import create_app
from story_bridge.upstreams import MuMuClient, NewApiClient, SillyTavernClient, UpstreamClients


@pytest.fixture
def test_env(tmp_path: Path) -> dict[str, Any]:
    settings = Settings(
        jwt_secret="test-jwt-secret-0123456789abcdef",
        slot_cookie_secret="test-slot-secret-0123456789abcdef",
        db_path=tmp_path / "story_bridge.db",
        avatar_dir=tmp_path / "avatars",
        st_data_root=tmp_path / "st_data",
        cookie_secure=False,
        sso_ticket_ttl_seconds=30,
        new_api_admin_url="https://llm.example.test",
    )
    settings.ensure_dirs()

    st_app = create_mock_sillytavern_app()
    mumu_apps = {
        1: create_mock_mumu_app(1),
        2: create_mock_mumu_app(2),
        3: create_mock_mumu_app(3),
    }
    new_api_app = create_mock_new_api_app()

    clients = UpstreamClients(
        sillytavern=SillyTavernClient("http://st.local", transport=httpx.ASGITransport(app=st_app)),
        mumu=MuMuClient(
            slot_urls={1: "http://mumu1.local", 2: "http://mumu2.local", 3: "http://mumu3.local"},
            transports={slot: httpx.ASGITransport(app=m_app) for slot, m_app in mumu_apps.items()},
        ),
        new_api=NewApiClient("http://newapi.local", transport=httpx.ASGITransport(app=new_api_app)),
    )

    app = create_app(settings=settings, clients=clients)
    db = Database(settings.db_path)
    box = SecretBox(settings.resolved_fernet_key())

    accounts = {}
    for username, pw, slot, token in [
        ("alice", "alice-pass", 1, "sk-alice-token"),
        ("bob", "bob-pass", 2, "sk-bob-token"),
        ("carol", "carol-pass", 3, "sk-carol-token"),
    ]:
        accounts[username] = provision_account(
            db,
            box,
            settings,
            username=username,
            password=pw,
            slot=slot,
            display_name=username.title(),
            st_handle=username,
            st_password=f"st-{pw}",
            new_api_token=token,
        )

    return {
        "app": app,
        "settings": settings,
        "accounts": accounts,
        "mumu_apps": mumu_apps,
    }


@pytest_asyncio.fixture
async def api_client(test_env: dict[str, Any]):
    transport = httpx.ASGITransport(app=test_env["app"])
    async with httpx.AsyncClient(transport=transport, base_url="http://api.local") as client:
        yield client


async def login_headers(client: httpx.AsyncClient, username: str, password: str) -> dict[str, str]:
    resp = await client.post("/api/auth/login", json={"username": username, "password": password})
    assert resp.status_code == 200, resp.text
    token = resp.json()["access_token"]
    return {"Authorization": f"Bearer {token}"}
