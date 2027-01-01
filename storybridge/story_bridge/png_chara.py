from __future__ import annotations

import base64
import hashlib
import io
import json
import os
import re
import tempfile
from pathlib import Path
from typing import Any

from PIL import Image, PngImagePlugin

STANDARD_V2_DATA_KEYS = {
    "name",
    "description",
    "personality",
    "scenario",
    "first_mes",
    "mes_example",
    "alternate_greetings",
    "tags",
    "creator_notes",
    "system_prompt",
    "post_history_instructions",
    "extensions",
}

STANDARD_TOP_KEYS = {
    "spec",
    "spec_version",
    "data",
    "name",
    "description",
    "personality",
    "scenario",
    "first_mes",
    "mes_example",
}


def atomic_write_bytes(target: Path, data: bytes) -> None:
    target.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp_name = tempfile.mkstemp(prefix=f".{target.name}.", suffix=".tmp", dir=str(target.parent))
    tmp_path = Path(tmp_name)
    try:
        with os.fdopen(fd, "wb") as f:
            f.write(data)
            f.flush()
            os.fsync(f.fileno())
        os.replace(tmp_path, target)
    except Exception:
        try:
            tmp_path.unlink(missing_ok=True)
        except OSError:
            pass
        raise


def atomic_write_text(target: Path, text: str) -> None:
    atomic_write_bytes(target, text.encode("utf-8"))


def safe_filename(name: str, fallback: str = "item") -> str:
    cleaned = re.sub(r'[<>:"/\\|?*\x00-\x1f]+', "_", name.strip()).strip(". ")
    return cleaned[:80] or fallback


def sha256_hex(data: bytes | str) -> str:
    raw = data.encode("utf-8") if isinstance(data, str) else data
    return hashlib.sha256(raw).hexdigest()


def make_default_avatar_png(seed_text: str) -> bytes:
    """Create a deterministic, clean 256x256 PNG avatar when a character has none yet."""
    digest = hashlib.sha256(seed_text.encode("utf-8")).digest()
    r = 60 + (digest[0] % 120)
    g = 60 + (digest[1] % 120)
    b = 80 + (digest[2] % 120)
    img = Image.new("RGBA", (256, 256), (r, g, b, 255))
    buf = io.BytesIO()
    img.save(buf, format="PNG")
    return buf.getvalue()


def parse_v2_card_dict(raw_card: dict[str, Any]) -> dict[str, Any]:
    """Parse a SillyTavern V1 or V2 character card dict, losslessly preserving extensions & unmapped fields."""
    is_v2 = isinstance(raw_card.get("data"), dict)
    data = dict(raw_card["data"]) if is_v2 else dict(raw_card)

    extensions = dict(data.get("extensions") or {})
    extra_data = {k: v for k, v in data.items() if k not in STANDARD_V2_DATA_KEYS}
    extra_top = {k: v for k, v in raw_card.items() if k not in STANDARD_TOP_KEYS} if is_v2 else {}

    v2_preserved: dict[str, Any] = {}
    if extensions:
        v2_preserved["extensions"] = extensions
    if extra_data:
        v2_preserved["_extra_data"] = extra_data
    if extra_top:
        v2_preserved["_extra_top"] = extra_top
    if raw_card.get("spec"):
        v2_preserved["_spec"] = raw_card.get("spec")
    if raw_card.get("spec_version"):
        v2_preserved["_spec_version"] = raw_card.get("spec_version")

    return {
        "name": str(data.get("name") or raw_card.get("name") or "Unnamed"),
        "description": str(data.get("description") or ""),
        "personality": str(data.get("personality") or ""),
        "scenario": str(data.get("scenario") or ""),
        "first_mes": str(data.get("first_mes") or ""),
        "mes_example": str(data.get("mes_example") or ""),
        "alternate_greetings": [str(x) for x in (data.get("alternate_greetings") or [])],
        "tags": [str(x) for x in (data.get("tags") or [])],
        "creator_notes": str(data.get("creator_notes") or ""),
        "system_prompt": str(data.get("system_prompt") or ""),
        "post_history_instructions": str(data.get("post_history_instructions") or ""),
        "v2_extensions": v2_preserved,
    }


def build_v2_card_dict(char_data: dict[str, Any]) -> dict[str, Any]:
    """Reconstruct a lossless SillyTavern Character Card V2 JSON dict from SSOT fields."""
    preserved = dict(char_data.get("v2_extensions") or {})
    # Support both wrapped format ({extensions, _extra_data, _extra_top}) and raw extensions dict
    if any(k in preserved for k in ("extensions", "_extra_data", "_extra_top", "_spec", "_spec_version")):
        extensions = dict(preserved.get("extensions") or {})
        extra_data = dict(preserved.get("_extra_data") or {})
        extra_top = dict(preserved.get("_extra_top") or {})
        spec = preserved.get("_spec") or "chara_card_v2"
        spec_version = preserved.get("_spec_version") or "2.0"
    else:
        extensions = preserved
        extra_data = {}
        extra_top = {}
        spec = "chara_card_v2"
        spec_version = "2.0"

    data_block: dict[str, Any] = {
        **extra_data,
        "name": char_data.get("name", ""),
        "description": char_data.get("description", ""),
        "personality": char_data.get("personality", ""),
        "scenario": char_data.get("scenario", ""),
        "first_mes": char_data.get("first_mes", ""),
        "mes_example": char_data.get("mes_example", ""),
        "alternate_greetings": list(char_data.get("alternate_greetings") or []),
        "tags": list(char_data.get("tags") or []),
        "creator_notes": char_data.get("creator_notes", ""),
        "system_prompt": char_data.get("system_prompt", ""),
        "post_history_instructions": char_data.get("post_history_instructions", ""),
        "extensions": extensions,
    }

    card: dict[str, Any] = {
        **extra_top,
        "spec": spec,
        "spec_version": spec_version,
        "name": data_block["name"],
        "description": data_block["description"],
        "personality": data_block["personality"],
        "scenario": data_block["scenario"],
        "first_mes": data_block["first_mes"],
        "mes_example": data_block["mes_example"],
        "data": data_block,
    }
    return card


def read_chara_from_png_bytes(png_bytes: bytes) -> dict[str, Any]:
    """Read and decode the SillyTavern `chara` tEXt chunk from raw PNG bytes."""
    with Image.open(io.BytesIO(png_bytes)) as img:
        img.load()
        text_chunks = getattr(img, "text", {}) or {}
        raw_b64 = text_chunks.get("chara") or img.info.get("chara")
        if not raw_b64:
            raise ValueError("PNG does not contain a SillyTavern 'chara' metadata chunk")
        if isinstance(raw_b64, bytes):
            raw_b64 = raw_b64.decode("latin1")
        decoded = base64.b64decode(raw_b64.strip()).decode("utf-8")
        card_dict = json.loads(decoded)
        parsed = parse_v2_card_dict(card_dict)
        # Preserve any non-chara PNG text chunks inside v2_extensions if present
        other_png_chunks = {k: v for k, v in text_chunks.items() if k != "chara" and isinstance(v, str)}
        if other_png_chunks:
            parsed["v2_extensions"]["_png_text_chunks"] = other_png_chunks
        return parsed


def embed_chara_into_png_bytes(base_png_bytes: bytes, char_data: dict[str, Any]) -> bytes:
    """Losslessly embed V2 `chara` JSON into PNG bytes while preserving pixels & extra text chunks."""
    card_dict = build_v2_card_dict(char_data)
    encoded_chara = base64.b64encode(
        json.dumps(card_dict, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    ).decode("ascii")

    with Image.open(io.BytesIO(base_png_bytes)) as img:
        img.load()
        pnginfo = PngImagePlugin.PngInfo()
        existing_text = getattr(img, "text", {}) or {}
        for k, v in existing_text.items():
            if k != "chara" and isinstance(v, str):
                pnginfo.add_text(k, v)
        extra_chunks = (char_data.get("v2_extensions") or {}).get("_png_text_chunks")
        if isinstance(extra_chunks, dict):
            for k, v in extra_chunks.items():
                if k != "chara" and isinstance(v, str) and k not in existing_text:
                    pnginfo.add_text(k, v)
        pnginfo.add_text("chara", encoded_chara)

        out = io.BytesIO()
        img.save(out, format="PNG", pnginfo=pnginfo)
        return out.getvalue()
