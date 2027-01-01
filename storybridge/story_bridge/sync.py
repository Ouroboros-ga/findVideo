from __future__ import annotations

import json
import uuid
from pathlib import Path
from typing import Any

from .config import Settings
from .db import Database, utcnow_iso
from .png_chara import (
    atomic_write_bytes,
    atomic_write_text,
    embed_chara_into_png_bytes,
    make_default_avatar_png,
    read_chara_from_png_bytes,
    safe_filename,
    sha256_hex,
)
from .upstreams import UpstreamClients
from .worldinfo import dump_world_info_json, parse_world_info_json


def st_account_dir(settings: Settings, st_handle: str) -> Path:
    return settings.st_data_root / st_handle


def load_worldbook_full(conn: Any, account_id: str, wb_id: str) -> dict[str, Any] | None:
    row = conn.execute(
        "SELECT * FROM worldbooks WHERE id = ? AND account_id = ?",
        (wb_id, account_id),
    ).fetchone()
    if not row:
        return None
    entry_rows = conn.execute(
        "SELECT * FROM worldbook_entries WHERE worldbook_id = ? AND account_id = ? ORDER BY sort_order ASC, uid ASC",
        (wb_id, account_id),
    ).fetchall()
    return {
        "id": row["id"],
        "name": row["name"],
        "description": row["description"],
        "tags": json.loads(row["tags_json"]),
        "version": row["version"],
        "extra": json.loads(row["extra_json"]),
        "created_at": row["created_at"],
        "updated_at": row["updated_at"],
        "entries": [
            {
                "id": er["id"],
                "worldbook_id": er["worldbook_id"],
                "uid": er["uid"],
                "comment": er["comment"],
                "content": er["content"],
                "keys": json.loads(er["keys_json"]),
                "secondary_keys": json.loads(er["secondary_keys_json"]),
                "constant": bool(er["constant"]),
                "selective": bool(er["selective"]),
                "enabled": bool(er["enabled"]),
                "position": er["position"],
                "sort_order": er["sort_order"],
                "extra": json.loads(er["extra_json"]),
                "created_at": er["created_at"],
                "updated_at": er["updated_at"],
            }
            for er in entry_rows
        ],
    }


def load_character_full(conn: Any, account_id: str, char_id: str) -> dict[str, Any] | None:
    row = conn.execute(
        "SELECT * FROM characters WHERE id = ? AND account_id = ?",
        (char_id, account_id),
    ).fetchone()
    if not row:
        return None
    return {
        "id": row["id"],
        "name": row["name"],
        "description": row["description"],
        "personality": row["personality"],
        "scenario": row["scenario"],
        "first_mes": row["first_mes"],
        "mes_example": row["mes_example"],
        "alternate_greetings": json.loads(row["alternate_greetings_json"]),
        "tags": json.loads(row["tags_json"]),
        "creator_notes": row["creator_notes"],
        "system_prompt": row["system_prompt"],
        "post_history_instructions": row["post_history_instructions"],
        "avatar_rel_path": row["avatar_rel_path"],
        "v2_extensions": json.loads(row["v2_extensions_json"]),
        "version": row["version"],
        "created_at": row["created_at"],
        "updated_at": row["updated_at"],
    }


def load_preset_full(conn: Any, account_id: str, preset_id: str) -> dict[str, Any] | None:
    row = conn.execute(
        "SELECT * FROM presets WHERE id = ? AND account_id = ?",
        (preset_id, account_id),
    ).fetchone()
    if not row:
        return None
    return {
        "id": row["id"],
        "name": row["name"],
        "system_prompt": row["system_prompt"],
        "style_guide": row["style_guide"],
        "banned_words": json.loads(row["banned_words_json"]),
        "sampling_params": json.loads(row["sampling_params_json"]),
        "extra": json.loads(row["extra_json"]),
        "version": row["version"],
        "created_at": row["created_at"],
        "updated_at": row["updated_at"],
    }


def upsert_binding(
    conn: Any,
    account_id: str,
    asset_type: str,
    asset_id: str,
    target_system: str,
    external_ref: str,
    synced_version: int,
    checksum: str,
) -> None:
    now = utcnow_iso()
    existing = conn.execute(
        """
        SELECT id FROM asset_bindings
        WHERE account_id = ? AND asset_type = ? AND asset_id = ? AND target_system = ? AND external_ref = ?
        """,
        (account_id, asset_type, asset_id, target_system, external_ref),
    ).fetchone()
    if existing:
        conn.execute(
            "UPDATE asset_bindings SET synced_version = ?, checksum = ?, updated_at = ? WHERE id = ?",
            (synced_version, checksum, now, existing["id"]),
        )
    else:
        conn.execute(
            """
            INSERT INTO asset_bindings (
                id, account_id, asset_type, asset_id, target_system, external_ref, synced_version, checksum, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            (
                str(uuid.uuid4()),
                account_id,
                asset_type,
                asset_id,
                target_system,
                external_ref,
                synced_version,
                checksum,
                now,
            ),
        )


def resolve_character_png_bytes(settings: Settings, char_data: dict[str, Any]) -> bytes:
    avatar_rel = char_data.get("avatar_rel_path") or ""
    base_bytes: bytes | None = None
    if avatar_rel:
        avatar_path = settings.avatar_dir / avatar_rel
        if avatar_path.exists():
            base_bytes = avatar_path.read_bytes()
    if base_bytes is None:
        base_bytes = make_default_avatar_png(f"{char_data.get('id')}:{char_data.get('name')}")
    return embed_chara_into_png_bytes(base_bytes, char_data)


class SyncEngine:
    """Handles forward atomic push (SSOT -> ST & bound MuMu) and reverse manual scan/pull."""

    def __init__(self, settings: Settings, db: Database, clients: UpstreamClients) -> None:
        self.settings = settings
        self.db = db
        self.clients = clients

    async def push_worldbook(self, account: dict[str, Any], wb_id: str) -> None:
        with self.db.session() as conn:
            wb = load_worldbook_full(conn, account["id"], wb_id)
            if not wb:
                return
            existing_st = conn.execute(
                """
                SELECT external_ref FROM asset_bindings
                WHERE account_id = ? AND asset_type = 'worldbook' AND asset_id = ? AND target_system = 'sillytavern'
                ORDER BY updated_at DESC LIMIT 1
                """,
                (account["id"], wb_id),
            ).fetchone()
            filename = existing_st["external_ref"] if existing_st else f"{safe_filename(wb['name'], wb_id)}.json"
            mumu_bindings = conn.execute(
                """
                SELECT external_ref FROM asset_bindings
                WHERE account_id = ? AND asset_type = 'worldbook' AND asset_id = ? AND target_system = 'mumu'
                """,
                (account["id"], wb_id),
            ).fetchall()
            mumu_refs = [r["external_ref"] for r in mumu_bindings]

        payload_text = dump_world_info_json(wb)
        target_path = st_account_dir(self.settings, account["st_handle"]) / "worlds" / filename
        atomic_write_text(target_path, payload_text)
        checksum = sha256_hex(payload_text)

        with self.db.session() as conn:
            upsert_binding(conn, account["id"], "worldbook", wb_id, "sillytavern", filename, wb["version"], checksum)

        for ref in mumu_refs:
            project_id = ref.split(":", 1)[0]
            try:
                await self.clients.mumu.sync_worldbook(account["slot"], project_id, wb)
                with self.db.session() as conn:
                    upsert_binding(conn, account["id"], "worldbook", wb_id, "mumu", ref, wb["version"], checksum)
            except Exception:
                # Forward push to MuMu is best-effort if an optional remote project is offline
                pass

    async def push_character(self, account: dict[str, Any], char_id: str) -> None:
        with self.db.session() as conn:
            char = load_character_full(conn, account["id"], char_id)
            if not char:
                return
            existing_st = conn.execute(
                """
                SELECT external_ref FROM asset_bindings
                WHERE account_id = ? AND asset_type = 'character' AND asset_id = ? AND target_system = 'sillytavern'
                ORDER BY updated_at DESC LIMIT 1
                """,
                (account["id"], char_id),
            ).fetchone()
            filename = existing_st["external_ref"] if existing_st else f"{safe_filename(char['name'], char_id)}.png"
            mumu_bindings = conn.execute(
                """
                SELECT external_ref FROM asset_bindings
                WHERE account_id = ? AND asset_type = 'character' AND asset_id = ? AND target_system = 'mumu'
                """,
                (account["id"], char_id),
            ).fetchall()
            mumu_refs = [r["external_ref"] for r in mumu_bindings]

        png_bytes = resolve_character_png_bytes(self.settings, char)
        target_path = st_account_dir(self.settings, account["st_handle"]) / "characters" / filename
        atomic_write_bytes(target_path, png_bytes)
        checksum = sha256_hex(png_bytes)

        with self.db.session() as conn:
            upsert_binding(conn, account["id"], "character", char_id, "sillytavern", filename, char["version"], checksum)

        for ref in mumu_refs:
            project_id = ref.split(":", 1)[0]
            try:
                await self.clients.mumu.sync_character(account["slot"], project_id, char)
                with self.db.session() as conn:
                    upsert_binding(conn, account["id"], "character", char_id, "mumu", ref, char["version"], checksum)
            except Exception:
                pass

    async def push_preset(self, account: dict[str, Any], preset_id: str) -> None:
        with self.db.session() as conn:
            preset = load_preset_full(conn, account["id"], preset_id)
            if not preset:
                return
            existing_st = conn.execute(
                """
                SELECT external_ref FROM asset_bindings
                WHERE account_id = ? AND asset_type = 'preset' AND asset_id = ? AND target_system = 'sillytavern'
                ORDER BY updated_at DESC LIMIT 1
                """,
                (account["id"], preset_id),
            ).fetchone()
            filename = existing_st["external_ref"] if existing_st else f"{safe_filename(preset['name'], preset_id)}.json"
            mumu_bindings = conn.execute(
                """
                SELECT external_ref FROM asset_bindings
                WHERE account_id = ? AND asset_type = 'preset' AND asset_id = ? AND target_system = 'mumu'
                """,
                (account["id"], preset_id),
            ).fetchall()
            mumu_refs = [r["external_ref"] for r in mumu_bindings]

        st_preset_json = json.dumps(
            {
                "name": preset["name"],
                "system_prompt": preset["system_prompt"],
                "style_guide": preset["style_guide"],
                "banned_words": preset["banned_words"],
                **preset["sampling_params"],
                **preset["extra"],
            },
            ensure_ascii=False,
            indent=2,
        )
        target_path = st_account_dir(self.settings, account["st_handle"]) / "presets" / filename
        atomic_write_text(target_path, st_preset_json)
        checksum = sha256_hex(st_preset_json)

        with self.db.session() as conn:
            upsert_binding(conn, account["id"], "preset", preset_id, "sillytavern", filename, preset["version"], checksum)

        for ref in mumu_refs:
            project_id = ref.split(":", 1)[0]
            try:
                await self.clients.mumu.sync_preset(account["slot"], project_id, preset)
                with self.db.session() as conn:
                    upsert_binding(conn, account["id"], "preset", preset_id, "mumu", ref, preset["version"], checksum)
            except Exception:
                pass

    def scan_sillytavern(self, account: dict[str, Any]) -> list[dict[str, Any]]:
        """Compare ST data dir (characters/*.png, worlds/*.json) against SSOT without modifying SSOT."""
        base_dir = st_account_dir(self.settings, account["st_handle"])
        items: list[dict[str, Any]] = []

        with self.db.session() as conn:
            bindings = conn.execute(
                """
                SELECT asset_type, asset_id, external_ref, checksum FROM asset_bindings
                WHERE account_id = ? AND target_system = 'sillytavern'
                """,
                (account["id"],),
            ).fetchall()
            binding_map = {(b["asset_type"], b["external_ref"]): (b["asset_id"], b["checksum"]) for b in bindings}

            chars_dir = base_dir / "characters"
            if chars_dir.exists():
                for png_path in sorted(chars_dir.glob("*.png")):
                    try:
                        raw_bytes = png_path.read_bytes()
                        parsed = read_chara_from_png_bytes(raw_bytes)
                    except Exception:
                        continue
                    checksum = sha256_hex(raw_bytes)
                    bound = binding_map.get(("character", png_path.name))
                    if bound:
                        asset_id, last_cs = bound
                        status = "unchanged" if last_cs == checksum else "modified"
                    else:
                        asset_id = None
                        status = "new"
                    items.append(
                        {
                            "item_key": f"character:{png_path.name}",
                            "asset_type": "character",
                            "name": parsed["name"],
                            "status": status,
                            "existing_asset_id": asset_id,
                            "summary": (parsed["description"] or parsed["personality"])[:120],
                            "external_ref": png_path.name,
                        }
                    )

            worlds_dir = base_dir / "worlds"
            if worlds_dir.exists():
                for json_path in sorted(worlds_dir.glob("*.json")):
                    try:
                        raw_text = json_path.read_text(encoding="utf-8")
                        parsed = parse_world_info_json(json.loads(raw_text), default_name=json_path.stem)
                    except Exception:
                        continue
                    checksum = sha256_hex(raw_text)
                    bound = binding_map.get(("worldbook", json_path.name))
                    if bound:
                        asset_id, last_cs = bound
                        status = "unchanged" if last_cs == checksum else "modified"
                    else:
                        asset_id = None
                        status = "new"
                    items.append(
                        {
                            "item_key": f"worldbook:{json_path.name}",
                            "asset_type": "worldbook",
                            "name": parsed["name"],
                            "status": status,
                            "existing_asset_id": asset_id,
                            "summary": f"{len(parsed['entries'])} 条世界书条目",
                            "external_ref": json_path.name,
                        }
                    )
        return items

    def pull_from_sillytavern(self, account: dict[str, Any], item_keys: list[str]) -> list[dict[str, Any]]:
        """Pull ONLY user-selected items from ST data dir into SSOT, incrementing version & updating bindings."""
        base_dir = st_account_dir(self.settings, account["st_handle"])
        results: list[dict[str, Any]] = []
        now = utcnow_iso()

        with self.db.session() as conn:
            for key in item_keys:
                if ":" not in key:
                    continue
                asset_type, filename = key.split(":", 1)
                if "/" in filename or "\\" in filename or ".." in filename:
                    continue

                if asset_type == "character":
                    png_path = base_dir / "characters" / filename
                    if not png_path.exists():
                        continue
                    raw_bytes = png_path.read_bytes()
                    parsed = read_chara_from_png_bytes(raw_bytes)
                    checksum = sha256_hex(raw_bytes)
                    bound = conn.execute(
                        """
                        SELECT asset_id FROM asset_bindings
                        WHERE account_id = ? AND asset_type = 'character'
                          AND target_system = 'sillytavern' AND external_ref = ?
                        """,
                        (account["id"], filename),
                    ).fetchone()

                    if bound:
                        char_id = bound["asset_id"]
                        row = conn.execute(
                            "SELECT version FROM characters WHERE id = ? AND account_id = ?",
                            (char_id, account["id"]),
                        ).fetchone()
                        new_version = (row["version"] + 1) if row else 1
                        avatar_rel = f"{account['id']}/{char_id}.png"
                        atomic_write_bytes(self.settings.avatar_dir / avatar_rel, raw_bytes)
                        conn.execute(
                            """
                            UPDATE characters SET
                                name = ?, description = ?, personality = ?, scenario = ?,
                                first_mes = ?, mes_example = ?, alternate_greetings_json = ?,
                                tags_json = ?, creator_notes = ?, system_prompt = ?,
                                post_history_instructions = ?, avatar_rel_path = ?,
                                v2_extensions_json = ?, version = ?, updated_at = ?
                            WHERE id = ? AND account_id = ?
                            """,
                            (
                                parsed["name"],
                                parsed["description"],
                                parsed["personality"],
                                parsed["scenario"],
                                parsed["first_mes"],
                                parsed["mes_example"],
                                json.dumps(parsed["alternate_greetings"], ensure_ascii=False),
                                json.dumps(parsed["tags"], ensure_ascii=False),
                                parsed["creator_notes"],
                                parsed["system_prompt"],
                                parsed["post_history_instructions"],
                                avatar_rel,
                                json.dumps(parsed["v2_extensions"], ensure_ascii=False),
                                new_version,
                                now,
                                char_id,
                                account["id"],
                            ),
                        )
                        action = "updated"
                    else:
                        char_id = str(uuid.uuid4())
                        new_version = 1
                        avatar_rel = f"{account['id']}/{char_id}.png"
                        atomic_write_bytes(self.settings.avatar_dir / avatar_rel, raw_bytes)
                        conn.execute(
                            """
                            INSERT INTO characters (
                                id, account_id, name, description, personality, scenario,
                                first_mes, mes_example, alternate_greetings_json, tags_json,
                                creator_notes, system_prompt, post_history_instructions,
                                avatar_rel_path, v2_extensions_json, version, created_at, updated_at
                            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                            """,
                            (
                                char_id,
                                account["id"],
                                parsed["name"],
                                parsed["description"],
                                parsed["personality"],
                                parsed["scenario"],
                                parsed["first_mes"],
                                parsed["mes_example"],
                                json.dumps(parsed["alternate_greetings"], ensure_ascii=False),
                                json.dumps(parsed["tags"], ensure_ascii=False),
                                parsed["creator_notes"],
                                parsed["system_prompt"],
                                parsed["post_history_instructions"],
                                avatar_rel,
                                json.dumps(parsed["v2_extensions"], ensure_ascii=False),
                                new_version,
                                now,
                                now,
                            ),
                        )
                        action = "created"

                    upsert_binding(conn, account["id"], "character", char_id, "sillytavern", filename, new_version, checksum)
                    results.append(
                        {
                            "item_key": key,
                            "asset_type": "character",
                            "asset_id": char_id,
                            "action": action,
                            "version": new_version,
                        }
                    )

                elif asset_type == "worldbook":
                    json_path = base_dir / "worlds" / filename
                    if not json_path.exists():
                        continue
                    raw_text = json_path.read_text(encoding="utf-8")
                    parsed = parse_world_info_json(json.loads(raw_text), default_name=json_path.stem)
                    checksum = sha256_hex(raw_text)
                    bound = conn.execute(
                        """
                        SELECT asset_id FROM asset_bindings
                        WHERE account_id = ? AND asset_type = 'worldbook'
                          AND target_system = 'sillytavern' AND external_ref = ?
                        """,
                        (account["id"], filename),
                    ).fetchone()

                    if bound:
                        wb_id = bound["asset_id"]
                        row = conn.execute(
                            "SELECT version FROM worldbooks WHERE id = ? AND account_id = ?",
                            (wb_id, account["id"]),
                        ).fetchone()
                        new_version = (row["version"] + 1) if row else 1
                        conn.execute(
                            """
                            UPDATE worldbooks SET
                                name = ?, description = ?, tags_json = ?, extra_json = ?,
                                version = ?, updated_at = ?
                            WHERE id = ? AND account_id = ?
                            """,
                            (
                                parsed["name"],
                                parsed["description"],
                                json.dumps(parsed["tags"], ensure_ascii=False),
                                json.dumps(parsed["extra"], ensure_ascii=False),
                                new_version,
                                now,
                                wb_id,
                                account["id"],
                            ),
                        )
                        conn.execute(
                            "DELETE FROM worldbook_entries WHERE worldbook_id = ? AND account_id = ?",
                            (wb_id, account["id"]),
                        )
                        action = "updated"
                    else:
                        wb_id = str(uuid.uuid4())
                        new_version = 1
                        conn.execute(
                            """
                            INSERT INTO worldbooks (
                                id, account_id, name, description, tags_json, version, extra_json, created_at, updated_at
                            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                            """,
                            (
                                wb_id,
                                account["id"],
                                parsed["name"],
                                parsed["description"],
                                json.dumps(parsed["tags"], ensure_ascii=False),
                                new_version,
                                json.dumps(parsed["extra"], ensure_ascii=False),
                                now,
                                now,
                            ),
                        )
                        action = "created"

                    for entry in parsed["entries"]:
                        conn.execute(
                            """
                            INSERT INTO worldbook_entries (
                                id, worldbook_id, account_id, uid, comment, content,
                                keys_json, secondary_keys_json, constant, selective, enabled,
                                position, sort_order, extra_json, created_at, updated_at
                            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                            """,
                            (
                                str(uuid.uuid4()),
                                wb_id,
                                account["id"],
                                entry["uid"],
                                entry["comment"],
                                entry["content"],
                                json.dumps(entry["keys"], ensure_ascii=False),
                                json.dumps(entry["secondary_keys"], ensure_ascii=False),
                                int(entry["constant"]),
                                int(entry["selective"]),
                                int(entry["enabled"]),
                                entry["position"],
                                entry["sort_order"],
                                json.dumps(entry["extra"], ensure_ascii=False),
                                now,
                                now,
                            ),
                        )

                    upsert_binding(conn, account["id"], "worldbook", wb_id, "sillytavern", filename, new_version, checksum)
                    results.append(
                        {
                            "item_key": key,
                            "asset_type": "worldbook",
                            "asset_id": wb_id,
                            "action": action,
                            "version": new_version,
                        }
                    )

        return results

    async def scan_mumu_project(self, account: dict[str, Any], project_id: str) -> list[dict[str, Any]]:
        entities = await self.clients.mumu.get_project_entities(account["slot"], project_id)
        items: list[dict[str, Any]] = []

        with self.db.session() as conn:
            bindings = conn.execute(
                """
                SELECT asset_type, asset_id, external_ref, checksum FROM asset_bindings
                WHERE account_id = ? AND target_system = 'mumu'
                """,
                (account["id"],),
            ).fetchall()
            binding_map = {(b["asset_type"], b["external_ref"]): (b["asset_id"], b["checksum"]) for b in bindings}

        for char in entities.get("characters", []):
            ext_id = str(char.get("id") or char.get("name"))
            ext_ref = f"{project_id}:{ext_id}"
            checksum = sha256_hex(json.dumps(char, sort_keys=True, ensure_ascii=False))
            bound = binding_map.get(("character", ext_ref))
            if bound:
                asset_id, last_cs = bound
                status = "unchanged" if last_cs == checksum else "modified"
            else:
                asset_id = None
                status = "new"
            items.append(
                {
                    "item_key": f"character:{ext_id}",
                    "asset_type": "character",
                    "name": str(char.get("name") or ext_id),
                    "status": status,
                    "existing_asset_id": asset_id,
                    "summary": str(char.get("description") or "")[:120],
                    "external_ref": ext_ref,
                }
            )

        for wb in entities.get("world_settings", []):
            ext_id = str(wb.get("id") or wb.get("name"))
            ext_ref = f"{project_id}:{ext_id}"
            checksum = sha256_hex(json.dumps(wb, sort_keys=True, ensure_ascii=False))
            bound = binding_map.get(("worldbook", ext_ref))
            if bound:
                asset_id, last_cs = bound
                status = "unchanged" if last_cs == checksum else "modified"
            else:
                asset_id = None
                status = "new"
            items.append(
                {
                    "item_key": f"worldbook:{ext_id}",
                    "asset_type": "worldbook",
                    "name": str(wb.get("name") or ext_id),
                    "status": status,
                    "existing_asset_id": asset_id,
                    "summary": f"{len(wb.get('entries') or [])} 条设定条目",
                    "external_ref": ext_ref,
                }
            )

        return items

    async def pull_from_mumu_project(
        self,
        account: dict[str, Any],
        project_id: str,
        item_keys: list[str],
    ) -> list[dict[str, Any]]:
        entities = await self.clients.mumu.get_project_entities(account["slot"], project_id)
        char_by_key = {f"character:{c.get('id') or c.get('name')}": c for c in entities.get("characters", [])}
        wb_by_key = {f"worldbook:{w.get('id') or w.get('name')}": w for w in entities.get("world_settings", [])}

        selected = set(item_keys)
        results: list[dict[str, Any]] = []
        now = utcnow_iso()
        pushed_chars: list[str] = []
        pushed_wbs: list[str] = []

        with self.db.session() as conn:
            for key in item_keys:
                if key not in selected:
                    continue
                if key in char_by_key:
                    c = char_by_key[key]
                    ext_id = str(c.get("id") or c.get("name"))
                    ext_ref = f"{project_id}:{ext_id}"
                    checksum = sha256_hex(json.dumps(c, sort_keys=True, ensure_ascii=False))
                    bound = conn.execute(
                        """
                        SELECT asset_id FROM asset_bindings
                        WHERE account_id = ? AND asset_type = 'character'
                          AND target_system = 'mumu' AND external_ref = ?
                        """,
                        (account["id"], ext_ref),
                    ).fetchone()
                    if bound:
                        char_id = bound["asset_id"]
                        row = conn.execute(
                            "SELECT version FROM characters WHERE id = ? AND account_id = ?",
                            (char_id, account["id"]),
                        ).fetchone()
                        new_version = (row["version"] + 1) if row else 1
                        conn.execute(
                            """
                            UPDATE characters SET
                                name = ?, description = ?, personality = ?, scenario = ?,
                                version = ?, updated_at = ?
                            WHERE id = ? AND account_id = ?
                            """,
                            (
                                str(c.get("name") or ext_id),
                                str(c.get("description") or ""),
                                str(c.get("personality") or ""),
                                str(c.get("scenario") or ""),
                                new_version,
                                now,
                                char_id,
                                account["id"],
                            ),
                        )
                        action = "updated"
                    else:
                        char_id = str(uuid.uuid4())
                        new_version = 1
                        conn.execute(
                            """
                            INSERT INTO characters (
                                id, account_id, name, description, personality, scenario,
                                first_mes, mes_example, alternate_greetings_json, tags_json,
                                creator_notes, system_prompt, post_history_instructions,
                                avatar_rel_path, v2_extensions_json, version, created_at, updated_at
                            ) VALUES (?, ?, ?, ?, ?, ?, '', '', '[]', '[]', '', '', '', '', '{}', ?, ?, ?)
                            """,
                            (
                                char_id,
                                account["id"],
                                str(c.get("name") or ext_id),
                                str(c.get("description") or ""),
                                str(c.get("personality") or ""),
                                str(c.get("scenario") or ""),
                                new_version,
                                now,
                                now,
                            ),
                        )
                        action = "created"
                    upsert_binding(conn, account["id"], "character", char_id, "mumu", ext_ref, new_version, checksum)
                    pushed_chars.append(char_id)
                    results.append(
                        {
                            "item_key": key,
                            "asset_type": "character",
                            "asset_id": char_id,
                            "action": action,
                            "version": new_version,
                        }
                    )

                elif key in wb_by_key:
                    w = wb_by_key[key]
                    ext_id = str(w.get("id") or w.get("name"))
                    ext_ref = f"{project_id}:{ext_id}"
                    checksum = sha256_hex(json.dumps(w, sort_keys=True, ensure_ascii=False))
                    bound = conn.execute(
                        """
                        SELECT asset_id FROM asset_bindings
                        WHERE account_id = ? AND asset_type = 'worldbook'
                          AND target_system = 'mumu' AND external_ref = ?
                        """,
                        (account["id"], ext_ref),
                    ).fetchone()
                    if bound:
                        wb_id = bound["asset_id"]
                        row = conn.execute(
                            "SELECT version FROM worldbooks WHERE id = ? AND account_id = ?",
                            (wb_id, account["id"]),
                        ).fetchone()
                        new_version = (row["version"] + 1) if row else 1
                        conn.execute(
                            "UPDATE worldbooks SET name = ?, description = ?, version = ?, updated_at = ? WHERE id = ? AND account_id = ?",
                            (str(w.get("name") or ext_id), str(w.get("description") or ""), new_version, now, wb_id, account["id"]),
                        )
                        conn.execute(
                            "DELETE FROM worldbook_entries WHERE worldbook_id = ? AND account_id = ?",
                            (wb_id, account["id"]),
                        )
                        action = "updated"
                    else:
                        wb_id = str(uuid.uuid4())
                        new_version = 1
                        conn.execute(
                            """
                            INSERT INTO worldbooks (
                                id, account_id, name, description, tags_json, version, extra_json, created_at, updated_at
                            ) VALUES (?, ?, ?, ?, '[]', ?, '{}', ?, ?)
                            """,
                            (wb_id, account["id"], str(w.get("name") or ext_id), str(w.get("description") or ""), new_version, now, now),
                        )
                        action = "created"

                    for idx, e in enumerate(w.get("entries") or []):
                        conn.execute(
                            """
                            INSERT INTO worldbook_entries (
                                id, worldbook_id, account_id, uid, comment, content,
                                keys_json, secondary_keys_json, constant, selective, enabled,
                                position, sort_order, extra_json, created_at, updated_at
                            ) VALUES (?, ?, ?, ?, ?, ?, ?, '[]', ?, 1, 1, 0, ?, '{}', ?, ?)
                            """,
                            (
                                str(uuid.uuid4()),
                                wb_id,
                                account["id"],
                                int(e.get("uid", idx)),
                                str(e.get("comment") or e.get("title") or ""),
                                str(e.get("content") or ""),
                                json.dumps(list(e.get("keys") or e.get("key") or []), ensure_ascii=False),
                                int(bool(e.get("constant", False))),
                                int(e.get("sort_order", 100 + idx)),
                                now,
                                now,
                            ),
                        )

                    upsert_binding(conn, account["id"], "worldbook", wb_id, "mumu", ext_ref, new_version, checksum)
                    pushed_wbs.append(wb_id)
                    results.append(
                        {
                            "item_key": key,
                            "asset_type": "worldbook",
                            "asset_id": wb_id,
                            "action": action,
                            "version": new_version,
                        }
                    )

        # Push newly pulled MuMu updates downstream to SillyTavern so tavern sees evolved novel lore
        for cid in pushed_chars:
            await self.push_character(account, cid)
        for wid in pushed_wbs:
            await self.push_worldbook(account, wid)

        return results
