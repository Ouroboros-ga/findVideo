from __future__ import annotations

import base64
import hashlib
from pathlib import Path

from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_prefix="SB_",
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore",
    )

    jwt_secret: str = "local-dev-jwt-secret-change-in-production-32bytes"
    slot_cookie_secret: str = "local-dev-slot-cookie-secret-change-in-prod"
    fernet_key: str = ""

    db_path: Path = Path("data/story_bridge.db")
    avatar_dir: Path = Path("data/avatars")
    st_data_root: Path = Path("data/sillytavern_data")

    sillytavern_url: str = "http://127.0.0.1:18001"
    mumu_slot_1_url: str = "http://127.0.0.1:18101"
    mumu_slot_2_url: str = "http://127.0.0.1:18102"
    mumu_slot_3_url: str = "http://127.0.0.1:18103"
    new_api_url: str = "http://127.0.0.1:18200"

    cookie_secure: bool = False
    slot_cookie_name: str = "sb_novel_slot"
    sso_ticket_ttl_seconds: int = 30
    access_token_ttl_seconds: int = 3600
    refresh_token_ttl_seconds: int = 2592000
    slot_cookie_ttl_seconds: int = 43200

    tavern_public_base_url: str = ""
    novel_public_base_url: str = ""
    new_api_admin_url: str = ""

    # Panel & login security hardening
    panel_access_code: str = ""
    show_demo_hints: bool = False
    disable_docs: bool = False
    login_max_attempts: int = 8
    login_window_seconds: int = 300

    def resolved_fernet_key(self) -> bytes:
        if self.fernet_key.strip():
            return self.fernet_key.strip().encode("utf-8")
        digest = hashlib.sha256(self.jwt_secret.encode("utf-8")).digest()
        return base64.urlsafe_b64encode(digest)

    def mumu_url_for_slot(self, slot: int) -> str:
        mapping = {
            1: self.mumu_slot_1_url,
            2: self.mumu_slot_2_url,
            3: self.mumu_slot_3_url,
        }
        if slot not in mapping:
            raise ValueError(f"Unsupported account slot: {slot}")
        return mapping[slot].rstrip("/")

    def ensure_dirs(self) -> None:
        self.db_path.parent.mkdir(parents=True, exist_ok=True)
        self.avatar_dir.mkdir(parents=True, exist_ok=True)
        self.st_data_root.mkdir(parents=True, exist_ok=True)
