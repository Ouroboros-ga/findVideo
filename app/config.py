"""Application configuration and runtime settings persistence."""

from __future__ import annotations

import json
import secrets
from pathlib import Path
from typing import Any

from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict

BASE_DIR = Path(__file__).resolve().parent.parent
DATA_DIR = BASE_DIR / "data"
SECRET_FILE = DATA_DIR / ".secret"
RUNTIME_SETTINGS_FILE = DATA_DIR / "settings.json"


def _load_or_create_secret() -> str:
    DATA_DIR.mkdir(parents=True, exist_ok=True)
    if SECRET_FILE.exists():
        stored = SECRET_FILE.read_text(encoding="utf-8").strip()
        if stored:
            return stored
    generated = secrets.token_hex(32)
    SECRET_FILE.write_text(generated, encoding="utf-8")
    return generated


class Settings(BaseSettings):
    """Configuration loaded from environment variables / .env with runtime overrides."""

    model_config = SettingsConfigDict(
        env_file=str(BASE_DIR / ".env"),
        env_file_encoding="utf-8",
        extra="ignore",
    )

    app_password: str = Field(default="findvideo2026", alias="APP_PASSWORD")
    session_secret: str = Field(default="", alias="SESSION_SECRET")
    session_ttl_days: int = Field(default=30, alias="SESSION_TTL_DAYS")
    host: str = Field(default="0.0.0.0", alias="HOST")
    port: int = Field(default=8000, alias="PORT")

    proxy_url: str = Field(default="", alias="PROXY_URL")
    bilibili_cookie: str = Field(default="", alias="BILIBILI_COOKIE")
    douyin_cookie: str = Field(default="", alias="DOUYIN_COOKIE")
    xhs_cookie: str = Field(default="", alias="XHS_COOKIE")
    x_cookie: str = Field(default="", alias="X_COOKIE")
    douyin_api_url: str = Field(default="", alias="DOUYIN_API_URL")
    xhs_api_url: str = Field(default="", alias="XHS_API_URL")

    def model_post_init(self, __context: Any) -> None:
        if not self.session_secret:
            self.session_secret = _load_or_create_secret()
        self.load_runtime_overrides()

    def load_runtime_overrides(self) -> None:
        if not RUNTIME_SETTINGS_FILE.exists():
            return
        try:
            payload = json.loads(RUNTIME_SETTINGS_FILE.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError):
            return
        if not isinstance(payload, dict):
            return
        for field_name in (
            "proxy_url",
            "bilibili_cookie",
            "douyin_cookie",
            "xhs_cookie",
            "x_cookie",
            "douyin_api_url",
            "xhs_api_url",
        ):
            if field_name in payload and isinstance(payload[field_name], str):
                setattr(self, field_name, payload[field_name].strip())

    def save_runtime_overrides(self, updates: dict[str, str | None]) -> None:
        DATA_DIR.mkdir(parents=True, exist_ok=True)
        existing: dict[str, str] = {}
        if RUNTIME_SETTINGS_FILE.exists():
            try:
                loaded = json.loads(RUNTIME_SETTINGS_FILE.read_text(encoding="utf-8"))
                if isinstance(loaded, dict):
                    existing = {k: str(v) for k, v in loaded.items() if isinstance(v, str)}
            except (OSError, json.JSONDecodeError):
                existing = {}

        allowed = (
            "proxy_url",
            "bilibili_cookie",
            "douyin_cookie",
            "xhs_cookie",
            "x_cookie",
            "douyin_api_url",
            "xhs_api_url",
        )
        for key in allowed:
            if key in updates and updates[key] is not None:
                cleaned = updates[key].strip()
                existing[key] = cleaned
                setattr(self, key, cleaned)

        RUNTIME_SETTINGS_FILE.write_text(
            json.dumps(existing, ensure_ascii=False, indent=2),
            encoding="utf-8",
        )

    def public_summary(self) -> dict[str, Any]:
        """Return safe settings state for the frontend settings modal."""
        return {
            "proxy_url": self.proxy_url,
            "has_bilibili_cookie": bool(self.bilibili_cookie),
            "has_douyin_cookie": bool(self.douyin_cookie),
            "has_xhs_cookie": bool(self.xhs_cookie),
            "has_x_cookie": bool(self.x_cookie),
            "douyin_api_url": self.douyin_api_url,
            "xhs_api_url": self.xhs_api_url,
        }
