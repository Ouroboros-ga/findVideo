from __future__ import annotations

import base64
import hashlib
import hmac
import json
import secrets
import time
from dataclasses import dataclass
from typing import Any

import jwt
from cryptography.fernet import Fernet


def hash_password(password: str) -> str:
    salt = secrets.token_bytes(16)
    dk = hashlib.scrypt(password.encode("utf-8"), salt=salt, n=2**14, r=8, p=1, dklen=32)
    return f"scrypt${base64.b64encode(salt).decode()}${base64.b64encode(dk).decode()}"


def verify_password(password: str, stored_hash: str) -> bool:
    try:
        scheme, salt_b64, dk_b64 = stored_hash.split("$", 2)
        if scheme != "scrypt":
            return False
        salt = base64.b64decode(salt_b64)
        expected = base64.b64decode(dk_b64)
        actual = hashlib.scrypt(password.encode("utf-8"), salt=salt, n=2**14, r=8, p=1, dklen=32)
        return hmac.compare_digest(actual, expected)
    except Exception:
        return False


class SecretBox:
    """Fernet symmetric encryption wrapper for upstream credentials & tokens."""

    def __init__(self, fernet_key: bytes) -> None:
        self._fernet = Fernet(fernet_key)

    def encrypt(self, plaintext: str) -> str:
        return self._fernet.encrypt(plaintext.encode("utf-8")).decode("utf-8")

    def decrypt(self, token: str) -> str:
        if not token:
            return ""
        return self._fernet.decrypt(token.encode("utf-8")).decode("utf-8")


@dataclass(frozen=True)
class SlotCookiePayload:
    account_id: str
    slot: int
    exp: int


class TokenManager:
    def __init__(
        self,
        jwt_secret: str,
        slot_cookie_secret: str,
        access_ttl: int = 3600,
        refresh_ttl: int = 2592000,
        slot_cookie_ttl: int = 43200,
    ) -> None:
        self._jwt_secret = jwt_secret
        self._slot_secret = slot_cookie_secret.encode("utf-8")
        self._access_ttl = access_ttl
        self._refresh_ttl = refresh_ttl
        self._slot_cookie_ttl = slot_cookie_ttl

    def mint_access_token(self, account_id: str, username: str, slot: int) -> str:
        now = int(time.time())
        payload = {
            "sub": account_id,
            "username": username,
            "slot": slot,
            "typ": "access",
            "iat": now,
            "exp": now + self._access_ttl,
        }
        return jwt.encode(payload, self._jwt_secret, algorithm="HS256")

    def mint_refresh_token(self, account_id: str, username: str, slot: int) -> str:
        now = int(time.time())
        payload = {
            "sub": account_id,
            "username": username,
            "slot": slot,
            "typ": "refresh",
            "jti": secrets.token_urlsafe(16),
            "iat": now,
            "exp": now + self._refresh_ttl,
        }
        return jwt.encode(payload, self._jwt_secret, algorithm="HS256")

    def verify_jwt(self, token: str, expected_type: str) -> dict[str, Any]:
        payload = jwt.decode(token, self._jwt_secret, algorithms=["HS256"])
        if payload.get("typ") != expected_type:
            raise jwt.InvalidTokenError(f"Expected token type {expected_type}")
        return payload

    def mint_slot_cookie(self, account_id: str, slot: int, ttl_seconds: int | None = None) -> str:
        exp = int(time.time()) + (ttl_seconds if ttl_seconds is not None else self._slot_cookie_ttl)
        raw = json.dumps({"aid": account_id, "slot": slot, "exp": exp}, separators=(",", ":")).encode("utf-8")
        body = base64.urlsafe_b64encode(raw).decode("ascii").rstrip("=")
        sig = base64.urlsafe_b64encode(
            hmac.new(self._slot_secret, body.encode("ascii"), hashlib.sha256).digest()
        ).decode("ascii").rstrip("=")
        return f"{body}.{sig}"

    def verify_slot_cookie(self, cookie_value: str) -> SlotCookiePayload | None:
        if not cookie_value or "." not in cookie_value:
            return None
        try:
            body, sig = cookie_value.split(".", 1)
            expected_sig = base64.urlsafe_b64encode(
                hmac.new(self._slot_secret, body.encode("ascii"), hashlib.sha256).digest()
            ).decode("ascii").rstrip("=")
            if not hmac.compare_digest(sig, expected_sig):
                return None
            padded = body + "=" * (-len(body) % 4)
            data = json.loads(base64.urlsafe_b64decode(padded).decode("utf-8"))
            exp = int(data["exp"])
            if exp <= int(time.time()):
                return None
            slot = int(data["slot"])
            if slot not in (1, 2, 3):
                return None
            return SlotCookiePayload(account_id=str(data["aid"]), slot=slot, exp=exp)
        except Exception:
            return None
