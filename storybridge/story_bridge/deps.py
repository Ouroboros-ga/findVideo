from __future__ import annotations

from dataclasses import dataclass
from typing import Any

import jwt
from fastapi import Depends, HTTPException, Request, status

from .config import Settings
from .crypto import SecretBox, TokenManager
from .db import Database
from .sync import SyncEngine
from .upstreams import UpstreamClients


@dataclass
class AppServices:
    settings: Settings
    db: Database
    secrets: SecretBox
    tokens: TokenManager
    clients: UpstreamClients
    sync: SyncEngine


def get_services(request: Request) -> AppServices:
    return request.app.state.services


def get_current_account(
    request: Request,
    services: AppServices = Depends(get_services),
) -> dict[str, Any]:
    auth_header = request.headers.get("Authorization", "")
    if not auth_header.startswith("Bearer "):
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Missing bearer token")
    raw_token = auth_header[7:].strip()
    try:
        payload = services.tokens.verify_jwt(raw_token, expected_type="access")
    except jwt.InvalidTokenError as exc:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail=f"Invalid token: {exc}") from exc

    account_id = payload.get("sub")
    with services.db.session() as conn:
        row = conn.execute("SELECT * FROM accounts WHERE id = ?", (account_id,)).fetchone()
    if not row:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Account not found")
    return dict(row)
