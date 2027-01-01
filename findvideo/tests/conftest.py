"""Shared pytest fixtures with isolated temporary settings storage."""

from __future__ import annotations

from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from app import config as app_config
from app.main import create_app


@pytest.fixture()
def isolated_app(tmp_path: Path, monkeypatch: pytest.MonkeyPatch):
    data_dir = tmp_path / "data"
    monkeypatch.setattr(app_config, "DATA_DIR", data_dir)
    monkeypatch.setattr(app_config, "SECRET_FILE", data_dir / ".secret")
    monkeypatch.setattr(app_config, "RUNTIME_SETTINGS_FILE", data_dir / "settings.json")

    settings = app_config.Settings(
        APP_PASSWORD="test-password-123",
        SESSION_SECRET="unit-test-secret-key",
        PROXY_URL="",
    )
    return create_app(settings=settings)


@pytest.fixture()
def client(isolated_app) -> TestClient:
    with TestClient(isolated_app) as c:
        yield c


@pytest.fixture()
def auth_client(isolated_app) -> TestClient:
    with TestClient(isolated_app) as c:
        resp = c.post("/api/auth/login", json={"password": "test-password-123"})
        assert resp.status_code == 200
        yield c
