from __future__ import annotations

import json
import uuid
from typing import Any
from urllib.parse import quote

from fastapi import APIRouter, Depends, File, Form, HTTPException, Query, Response, UploadFile, status

from ..db import utcnow_iso
from ..deps import AppServices, get_current_account, get_services
from ..models import (
    AssetSnapshotOut,
    CharacterCreate,
    CharacterOut,
    CharacterUpdate,
    PresetCreate,
    PresetOut,
    PresetUpdate,
    ScriptCreate,
    ScriptOut,
    ScriptUpdate,
    WorldbookCreate,
    WorldbookEntryIn,
    WorldbookEntryOut,
    WorldbookOut,
    WorldbookUpdate,
)
from ..png_chara import (
    atomic_write_bytes,
    build_v2_card_dict,
    parse_v2_card_dict,
    read_chara_from_png_bytes,
    safe_filename,
)
from ..sync import load_character_full, load_preset_full, load_worldbook_full, resolve_character_png_bytes, st_account_dir
from ..worldinfo import dump_world_info_json, parse_world_info_json

router = APIRouter(tags=["assets"])


def _char_to_out(char: dict[str, Any]) -> CharacterOut:
    has_avatar = bool(char.get("avatar_rel_path"))
    return CharacterOut(
        id=char["id"],
        name=char["name"],
        description=char["description"],
        personality=char["personality"],
        scenario=char["scenario"],
        first_mes=char["first_mes"],
        mes_example=char["mes_example"],
        alternate_greetings=char["alternate_greetings"],
        tags=char["tags"],
        creator_notes=char["creator_notes"],
        system_prompt=char["system_prompt"],
        post_history_instructions=char["post_history_instructions"],
        has_avatar=has_avatar,
        avatar_url=f"/api/characters/{char['id']}/avatar" if has_avatar else "",
        v2_extensions=char["v2_extensions"],
        version=char["version"],
        created_at=char["created_at"],
        updated_at=char["updated_at"],
    )


def _script_row_to_out(row: Any) -> ScriptOut:
    return ScriptOut(
        id=row["id"],
        title=row["title"],
        content=row["content"],
        summary=row["summary"],
        bound_worldbook_ids=json.loads(row["bound_worldbook_ids_json"]),
        bound_character_ids=json.loads(row["bound_character_ids_json"]),
        bound_preset_id=row["bound_preset_id"],
        version=row["version"],
        created_at=row["created_at"],
        updated_at=row["updated_at"],
    )


# ==================== WORLDBOOKS ====================

@router.get("/api/worldbooks", response_model=list[WorldbookOut])
async def list_worldbooks(
    q: str = Query(default=""),
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> list[WorldbookOut]:
    with services.db.session() as conn:
        rows = conn.execute(
            "SELECT id FROM worldbooks WHERE account_id = ? ORDER BY updated_at DESC",
            (account["id"],),
        ).fetchall()
        wbs = [load_worldbook_full(conn, account["id"], r["id"]) for r in rows]
    result = [WorldbookOut(**wb) for wb in wbs if wb]
    if q.strip():
        needle = q.strip().lower()
        result = [
            w for w in result
            if needle in w.name.lower()
            or needle in w.description.lower()
            or any(needle in e.comment.lower() or needle in e.content.lower() for e in w.entries)
        ]
    return result


@router.post("/api/worldbooks", response_model=WorldbookOut, status_code=status.HTTP_201_CREATED)
async def create_worldbook(
    body: WorldbookCreate,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> WorldbookOut:
    wb_id = str(uuid.uuid4())
    now = utcnow_iso()
    with services.db.session() as conn:
        conn.execute(
            """
            INSERT INTO worldbooks (id, account_id, name, description, tags_json, version, extra_json, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, 1, ?, ?, ?)
            """,
            (
                wb_id,
                account["id"],
                body.name,
                body.description,
                json.dumps(body.tags, ensure_ascii=False),
                json.dumps(body.extra, ensure_ascii=False),
                now,
                now,
            ),
        )
        for idx, entry in enumerate(body.entries):
            conn.execute(
                """
                INSERT INTO worldbook_entries (
                    id, worldbook_id, account_id, uid, comment, content, keys_json,
                    secondary_keys_json, constant, selective, enabled, position, sort_order,
                    extra_json, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (
                    str(uuid.uuid4()),
                    wb_id,
                    account["id"],
                    entry.uid if entry.uid or idx == 0 else idx,
                    entry.comment,
                    entry.content,
                    json.dumps(entry.keys, ensure_ascii=False),
                    json.dumps(entry.secondary_keys, ensure_ascii=False),
                    int(entry.constant),
                    int(entry.selective),
                    int(entry.enabled),
                    entry.position,
                    entry.sort_order,
                    json.dumps(entry.extra, ensure_ascii=False),
                    now,
                    now,
                ),
            )
        wb = load_worldbook_full(conn, account["id"], wb_id)

    await services.sync.push_worldbook(account, wb_id)
    assert wb is not None
    return WorldbookOut(**wb)


@router.get("/api/worldbooks/{wb_id}", response_model=WorldbookOut)
async def get_worldbook(
    wb_id: str,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> WorldbookOut:
    with services.db.session() as conn:
        wb = load_worldbook_full(conn, account["id"], wb_id)
    if not wb:
        raise HTTPException(status_code=404, detail="Worldbook not found")
    return WorldbookOut(**wb)


@router.put("/api/worldbooks/{wb_id}", response_model=WorldbookOut)
async def update_worldbook(
    wb_id: str,
    body: WorldbookUpdate,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> WorldbookOut:
    now = utcnow_iso()
    with services.db.session() as conn:
        existing = load_worldbook_full(conn, account["id"], wb_id)
        if not existing:
            raise HTTPException(status_code=404, detail="Worldbook not found")
        conn.execute(
            """
            UPDATE worldbooks SET
                name = ?, description = ?, tags_json = ?, extra_json = ?,
                version = version + 1, updated_at = ?
            WHERE id = ? AND account_id = ?
            """,
            (
                body.name if body.name is not None else existing["name"],
                body.description if body.description is not None else existing["description"],
                json.dumps(body.tags if body.tags is not None else existing["tags"], ensure_ascii=False),
                json.dumps(body.extra if body.extra is not None else existing["extra"], ensure_ascii=False),
                now,
                wb_id,
                account["id"],
            ),
        )
        if body.entries is not None:
            conn.execute(
                "DELETE FROM worldbook_entries WHERE worldbook_id = ? AND account_id = ?",
                (wb_id, account["id"]),
            )
            for idx, entry in enumerate(body.entries):
                conn.execute(
                    """
                    INSERT INTO worldbook_entries (
                        id, worldbook_id, account_id, uid, comment, content, keys_json,
                        secondary_keys_json, constant, selective, enabled, position, sort_order,
                        extra_json, created_at, updated_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    (
                        str(uuid.uuid4()),
                        wb_id,
                        account["id"],
                        entry.uid if entry.uid or idx == 0 else idx,
                        entry.comment,
                        entry.content,
                        json.dumps(entry.keys, ensure_ascii=False),
                        json.dumps(entry.secondary_keys, ensure_ascii=False),
                        int(entry.constant),
                        int(entry.selective),
                        int(entry.enabled),
                        entry.position,
                        entry.sort_order,
                        json.dumps(entry.extra, ensure_ascii=False),
                        now,
                        now,
                    ),
                )
        wb = load_worldbook_full(conn, account["id"], wb_id)

    await services.sync.push_worldbook(account, wb_id)
    assert wb is not None
    return WorldbookOut(**wb)


def _unlink_st_bindings(services: AppServices, account: dict[str, Any], subdir: str, refs: list[str]) -> None:
    st_sub = st_account_dir(services.settings, account["st_handle"]) / subdir
    for ref in refs:
        if not ref or "/" in ref or "\\" in ref or ".." in ref:
            continue
        (st_sub / ref).unlink(missing_ok=True)


@router.delete("/api/worldbooks/{wb_id}", status_code=status.HTTP_204_NO_CONTENT)
async def delete_worldbook(
    wb_id: str,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> Response:
    with services.db.session() as conn:
        st_rows = conn.execute(
            """
            SELECT external_ref FROM asset_bindings
            WHERE account_id = ? AND asset_type = 'worldbook' AND asset_id = ? AND target_system = 'sillytavern'
            """,
            (account["id"], wb_id),
        ).fetchall()
        cur = conn.execute("DELETE FROM worldbooks WHERE id = ? AND account_id = ?", (wb_id, account["id"]))
        if cur.rowcount == 0:
            raise HTTPException(status_code=404, detail="Worldbook not found")
        conn.execute(
            "DELETE FROM asset_bindings WHERE account_id = ? AND asset_type = 'worldbook' AND asset_id = ?",
            (account["id"], wb_id),
        )
    _unlink_st_bindings(services, account, "worlds", [r["external_ref"] for r in st_rows])
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.post("/api/worldbooks/{wb_id}/entries", response_model=WorldbookEntryOut, status_code=status.HTTP_201_CREATED)
async def create_worldbook_entry(
    wb_id: str,
    body: WorldbookEntryIn,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> WorldbookEntryOut:
    entry_id = str(uuid.uuid4())
    now = utcnow_iso()
    with services.db.session() as conn:
        wb = conn.execute("SELECT id FROM worldbooks WHERE id = ? AND account_id = ?", (wb_id, account["id"])).fetchone()
        if not wb:
            raise HTTPException(status_code=404, detail="Worldbook not found")
        conn.execute(
            """
            INSERT INTO worldbook_entries (
                id, worldbook_id, account_id, uid, comment, content, keys_json,
                secondary_keys_json, constant, selective, enabled, position, sort_order,
                extra_json, created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            (
                entry_id,
                wb_id,
                account["id"],
                body.uid,
                body.comment,
                body.content,
                json.dumps(body.keys, ensure_ascii=False),
                json.dumps(body.secondary_keys, ensure_ascii=False),
                int(body.constant),
                int(body.selective),
                int(body.enabled),
                body.position,
                body.sort_order,
                json.dumps(body.extra, ensure_ascii=False),
                now,
                now,
            ),
        )
        conn.execute(
            "UPDATE worldbooks SET version = version + 1, updated_at = ? WHERE id = ? AND account_id = ?",
            (now, wb_id, account["id"]),
        )
    await services.sync.push_worldbook(account, wb_id)
    return WorldbookEntryOut(id=entry_id, worldbook_id=wb_id, created_at=now, updated_at=now, **body.model_dump())


@router.put("/api/worldbooks/{wb_id}/entries/{entry_id}", response_model=WorldbookEntryOut)
async def update_worldbook_entry(
    wb_id: str,
    entry_id: str,
    body: WorldbookEntryIn,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> WorldbookEntryOut:
    now = utcnow_iso()
    with services.db.session() as conn:
        row = conn.execute(
            "SELECT created_at FROM worldbook_entries WHERE id = ? AND worldbook_id = ? AND account_id = ?",
            (entry_id, wb_id, account["id"]),
        ).fetchone()
        if not row:
            raise HTTPException(status_code=404, detail="Worldbook entry not found")
        conn.execute(
            """
            UPDATE worldbook_entries SET
                uid = ?, comment = ?, content = ?, keys_json = ?, secondary_keys_json = ?,
                constant = ?, selective = ?, enabled = ?, position = ?, sort_order = ?,
                extra_json = ?, updated_at = ?
            WHERE id = ? AND worldbook_id = ? AND account_id = ?
            """,
            (
                body.uid,
                body.comment,
                body.content,
                json.dumps(body.keys, ensure_ascii=False),
                json.dumps(body.secondary_keys, ensure_ascii=False),
                int(body.constant),
                int(body.selective),
                int(body.enabled),
                body.position,
                body.sort_order,
                json.dumps(body.extra, ensure_ascii=False),
                now,
                entry_id,
                wb_id,
                account["id"],
            ),
        )
        conn.execute(
            "UPDATE worldbooks SET version = version + 1, updated_at = ? WHERE id = ? AND account_id = ?",
            (now, wb_id, account["id"]),
        )
        created_at = row["created_at"]
    await services.sync.push_worldbook(account, wb_id)
    return WorldbookEntryOut(id=entry_id, worldbook_id=wb_id, created_at=created_at, updated_at=now, **body.model_dump())


@router.delete("/api/worldbooks/{wb_id}/entries/{entry_id}", status_code=status.HTTP_204_NO_CONTENT)
async def delete_worldbook_entry(
    wb_id: str,
    entry_id: str,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> Response:
    now = utcnow_iso()
    with services.db.session() as conn:
        cur = conn.execute(
            "DELETE FROM worldbook_entries WHERE id = ? AND worldbook_id = ? AND account_id = ?",
            (entry_id, wb_id, account["id"]),
        )
        if cur.rowcount == 0:
            raise HTTPException(status_code=404, detail="Worldbook entry not found")
        conn.execute(
            "UPDATE worldbooks SET version = version + 1, updated_at = ? WHERE id = ? AND account_id = ?",
            (now, wb_id, account["id"]),
        )
    await services.sync.push_worldbook(account, wb_id)
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.post("/api/worldbooks/import", response_model=WorldbookOut, status_code=status.HTTP_201_CREATED)
async def import_worldbook_json(
    file: UploadFile = File(...),
    name: str | None = Form(default=None),
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> WorldbookOut:
    raw_bytes = await file.read()
    try:
        parsed_json = json.loads(raw_bytes.decode("utf-8"))
    except Exception as exc:
        raise HTTPException(status_code=400, detail=f"Invalid World Info JSON: {exc}") from exc

    stem = (file.filename or "ImportedWorld").rsplit(".", 1)[0]
    parsed = parse_world_info_json(parsed_json, default_name=name or stem)
    if name:
        parsed["name"] = name

    wb_create = WorldbookCreate(
        name=parsed["name"],
        description=parsed["description"],
        tags=parsed["tags"],
        extra=parsed["extra"],
        entries=[WorldbookEntryIn(**e) for e in parsed["entries"]],
    )
    return await create_worldbook(wb_create, account=account, services=services)


@router.get("/api/worldbooks/{wb_id}/export")
async def export_worldbook_json(
    wb_id: str,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> Response:
    with services.db.session() as conn:
        wb = load_worldbook_full(conn, account["id"], wb_id)
    if not wb:
        raise HTTPException(status_code=404, detail="Worldbook not found")
    payload = dump_world_info_json(wb)
    filename = f"{safe_filename(wb['name'], wb_id)}.json"
    return Response(
        content=payload.encode("utf-8"),
        media_type="application/json; charset=utf-8",
        headers={"Content-Disposition": f"attachment; filename*=UTF-8''{quote(filename)}"},
    )


# ==================== CHARACTERS ====================

@router.get("/api/characters", response_model=list[CharacterOut])
async def list_characters(
    q: str = Query(default=""),
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> list[CharacterOut]:
    with services.db.session() as conn:
        rows = conn.execute(
            "SELECT id FROM characters WHERE account_id = ? ORDER BY updated_at DESC",
            (account["id"],),
        ).fetchall()
        chars = [load_character_full(conn, account["id"], r["id"]) for r in rows]
    result = [_char_to_out(c) for c in chars if c]
    if q.strip():
        needle = q.strip().lower()
        result = [
            c for c in result
            if needle in c.name.lower()
            or needle in c.description.lower()
            or any(needle in t.lower() for t in c.tags)
        ]
    return result


@router.post("/api/characters", response_model=CharacterOut, status_code=status.HTTP_201_CREATED)
async def create_character(
    body: CharacterCreate,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> CharacterOut:
    char_id = str(uuid.uuid4())
    now = utcnow_iso()
    with services.db.session() as conn:
        conn.execute(
            """
            INSERT INTO characters (
                id, account_id, name, description, personality, scenario, first_mes, mes_example,
                alternate_greetings_json, tags_json, creator_notes, system_prompt,
                post_history_instructions, avatar_rel_path, v2_extensions_json, version, created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, '', ?, 1, ?, ?)
            """,
            (
                char_id,
                account["id"],
                body.name,
                body.description,
                body.personality,
                body.scenario,
                body.first_mes,
                body.mes_example,
                json.dumps(body.alternate_greetings, ensure_ascii=False),
                json.dumps(body.tags, ensure_ascii=False),
                body.creator_notes,
                body.system_prompt,
                body.post_history_instructions,
                json.dumps(body.v2_extensions, ensure_ascii=False),
                now,
                now,
            ),
        )
        char = load_character_full(conn, account["id"], char_id)

    await services.sync.push_character(account, char_id)
    assert char is not None
    return _char_to_out(char)


@router.get("/api/characters/{char_id}", response_model=CharacterOut)
async def get_character(
    char_id: str,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> CharacterOut:
    with services.db.session() as conn:
        char = load_character_full(conn, account["id"], char_id)
    if not char:
        raise HTTPException(status_code=404, detail="Character not found")
    return _char_to_out(char)


@router.put("/api/characters/{char_id}", response_model=CharacterOut)
async def update_character(
    char_id: str,
    body: CharacterUpdate,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> CharacterOut:
    now = utcnow_iso()
    with services.db.session() as conn:
        existing = load_character_full(conn, account["id"], char_id)
        if not existing:
            raise HTTPException(status_code=404, detail="Character not found")
        conn.execute(
            """
            UPDATE characters SET
                name = ?, description = ?, personality = ?, scenario = ?, first_mes = ?,
                mes_example = ?, alternate_greetings_json = ?, tags_json = ?,
                creator_notes = ?, system_prompt = ?, post_history_instructions = ?,
                v2_extensions_json = ?, version = version + 1, updated_at = ?
            WHERE id = ? AND account_id = ?
            """,
            (
                body.name if body.name is not None else existing["name"],
                body.description if body.description is not None else existing["description"],
                body.personality if body.personality is not None else existing["personality"],
                body.scenario if body.scenario is not None else existing["scenario"],
                body.first_mes if body.first_mes is not None else existing["first_mes"],
                body.mes_example if body.mes_example is not None else existing["mes_example"],
                json.dumps(
                    body.alternate_greetings if body.alternate_greetings is not None else existing["alternate_greetings"],
                    ensure_ascii=False,
                ),
                json.dumps(body.tags if body.tags is not None else existing["tags"], ensure_ascii=False),
                body.creator_notes if body.creator_notes is not None else existing["creator_notes"],
                body.system_prompt if body.system_prompt is not None else existing["system_prompt"],
                body.post_history_instructions
                if body.post_history_instructions is not None
                else existing["post_history_instructions"],
                json.dumps(
                    body.v2_extensions if body.v2_extensions is not None else existing["v2_extensions"],
                    ensure_ascii=False,
                ),
                now,
                char_id,
                account["id"],
            ),
        )
        char = load_character_full(conn, account["id"], char_id)

    await services.sync.push_character(account, char_id)
    assert char is not None
    return _char_to_out(char)


@router.delete("/api/characters/{char_id}", status_code=status.HTTP_204_NO_CONTENT)
async def delete_character(
    char_id: str,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> Response:
    with services.db.session() as conn:
        row = conn.execute(
            "SELECT avatar_rel_path FROM characters WHERE id = ? AND account_id = ?",
            (char_id, account["id"]),
        ).fetchone()
        if not row:
            raise HTTPException(status_code=404, detail="Character not found")
        st_rows = conn.execute(
            """
            SELECT external_ref FROM asset_bindings
            WHERE account_id = ? AND asset_type = 'character' AND asset_id = ? AND target_system = 'sillytavern'
            """,
            (account["id"], char_id),
        ).fetchall()
        conn.execute("DELETE FROM characters WHERE id = ? AND account_id = ?", (char_id, account["id"]))
        conn.execute(
            "DELETE FROM asset_bindings WHERE account_id = ? AND asset_type = 'character' AND asset_id = ?",
            (account["id"], char_id),
        )
        avatar_rel = row["avatar_rel_path"]
    if avatar_rel:
        (services.settings.avatar_dir / avatar_rel).unlink(missing_ok=True)
    _unlink_st_bindings(services, account, "characters", [r["external_ref"] for r in st_rows])
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.post("/api/characters/import", response_model=CharacterOut, status_code=status.HTTP_201_CREATED)
async def import_character_card(
    file: UploadFile = File(...),
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> CharacterOut:
    raw_bytes = await file.read()
    filename_lower = (file.filename or "").lower()
    is_png = raw_bytes[:8] == b"\x89PNG\r\n\x1a\n" or filename_lower.endswith(".png")

    avatar_bytes: bytes | None = None
    if is_png:
        try:
            parsed = read_chara_from_png_bytes(raw_bytes)
        except Exception as exc:
            raise HTTPException(status_code=400, detail=f"Invalid SillyTavern V2 PNG card: {exc}") from exc
        avatar_bytes = raw_bytes
    else:
        try:
            raw_card = json.loads(raw_bytes.decode("utf-8"))
            parsed = parse_v2_card_dict(raw_card)
        except Exception as exc:
            raise HTTPException(status_code=400, detail=f"Invalid character JSON card: {exc}") from exc

    char_id = str(uuid.uuid4())
    now = utcnow_iso()
    avatar_rel = ""
    if avatar_bytes is not None:
        avatar_rel = f"{account['id']}/{char_id}.png"
        atomic_write_bytes(services.settings.avatar_dir / avatar_rel, avatar_bytes)

    with services.db.session() as conn:
        conn.execute(
            """
            INSERT INTO characters (
                id, account_id, name, description, personality, scenario, first_mes, mes_example,
                alternate_greetings_json, tags_json, creator_notes, system_prompt,
                post_history_instructions, avatar_rel_path, v2_extensions_json, version, created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?)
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
                now,
                now,
            ),
        )
        char = load_character_full(conn, account["id"], char_id)

    await services.sync.push_character(account, char_id)
    assert char is not None
    return _char_to_out(char)


@router.get("/api/characters/{char_id}/avatar")
async def get_character_avatar(
    char_id: str,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> Response:
    with services.db.session() as conn:
        char = load_character_full(conn, account["id"], char_id)
    if not char:
        raise HTTPException(status_code=404, detail="Character not found")
    png_bytes = resolve_character_png_bytes(services.settings, char)
    return Response(content=png_bytes, media_type="image/png")


@router.get("/api/characters/{char_id}/export/png")
async def export_character_png(
    char_id: str,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> Response:
    with services.db.session() as conn:
        char = load_character_full(conn, account["id"], char_id)
    if not char:
        raise HTTPException(status_code=404, detail="Character not found")
    png_bytes = resolve_character_png_bytes(services.settings, char)
    filename = f"{safe_filename(char['name'], char_id)}.png"
    return Response(
        content=png_bytes,
        media_type="image/png",
        headers={"Content-Disposition": f"attachment; filename*=UTF-8''{quote(filename)}"},
    )


@router.get("/api/characters/{char_id}/export/json")
async def export_character_json(
    char_id: str,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> Response:
    with services.db.session() as conn:
        char = load_character_full(conn, account["id"], char_id)
    if not char:
        raise HTTPException(status_code=404, detail="Character not found")
    card_json = json.dumps(build_v2_card_dict(char), ensure_ascii=False, indent=2)
    filename = f"{safe_filename(char['name'], char_id)}.json"
    return Response(
        content=card_json.encode("utf-8"),
        media_type="application/json; charset=utf-8",
        headers={"Content-Disposition": f"attachment; filename*=UTF-8''{quote(filename)}"},
    )


# ==================== SCRIPTS ====================

@router.get("/api/scripts", response_model=list[ScriptOut])
async def list_scripts(
    q: str = Query(default=""),
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> list[ScriptOut]:
    with services.db.session() as conn:
        rows = conn.execute(
            "SELECT * FROM scripts WHERE account_id = ? ORDER BY updated_at DESC",
            (account["id"],),
        ).fetchall()
    result = [_script_row_to_out(r) for r in rows]
    if q.strip():
        needle = q.strip().lower()
        result = [s for s in result if needle in s.title.lower() or needle in s.summary.lower() or needle in s.content.lower()]
    return result


@router.post("/api/scripts", response_model=ScriptOut, status_code=status.HTTP_201_CREATED)
async def create_script(
    body: ScriptCreate,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> ScriptOut:
    script_id = str(uuid.uuid4())
    now = utcnow_iso()
    with services.db.session() as conn:
        conn.execute(
            """
            INSERT INTO scripts (
                id, account_id, title, content, summary, bound_worldbook_ids_json,
                bound_character_ids_json, bound_preset_id, version, created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?)
            """,
            (
                script_id,
                account["id"],
                body.title,
                body.content,
                body.summary,
                json.dumps(body.bound_worldbook_ids, ensure_ascii=False),
                json.dumps(body.bound_character_ids, ensure_ascii=False),
                body.bound_preset_id,
                now,
                now,
            ),
        )
        row = conn.execute("SELECT * FROM scripts WHERE id = ?", (script_id,)).fetchone()
    return _script_row_to_out(row)


@router.get("/api/scripts/{script_id}", response_model=ScriptOut)
async def get_script(
    script_id: str,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> ScriptOut:
    with services.db.session() as conn:
        row = conn.execute(
            "SELECT * FROM scripts WHERE id = ? AND account_id = ?",
            (script_id, account["id"]),
        ).fetchone()
    if not row:
        raise HTTPException(status_code=404, detail="Script not found")
    return _script_row_to_out(row)


@router.put("/api/scripts/{script_id}", response_model=ScriptOut)
async def update_script(
    script_id: str,
    body: ScriptUpdate,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> ScriptOut:
    now = utcnow_iso()
    with services.db.session() as conn:
        row = conn.execute(
            "SELECT * FROM scripts WHERE id = ? AND account_id = ?",
            (script_id, account["id"]),
        ).fetchone()
        if not row:
            raise HTTPException(status_code=404, detail="Script not found")
        cur = _script_row_to_out(row)
        conn.execute(
            """
            UPDATE scripts SET
                title = ?, content = ?, summary = ?, bound_worldbook_ids_json = ?,
                bound_character_ids_json = ?, bound_preset_id = ?,
                version = version + 1, updated_at = ?
            WHERE id = ? AND account_id = ?
            """,
            (
                body.title if body.title is not None else cur.title,
                body.content if body.content is not None else cur.content,
                body.summary if body.summary is not None else cur.summary,
                json.dumps(
                    body.bound_worldbook_ids if body.bound_worldbook_ids is not None else cur.bound_worldbook_ids,
                    ensure_ascii=False,
                ),
                json.dumps(
                    body.bound_character_ids if body.bound_character_ids is not None else cur.bound_character_ids,
                    ensure_ascii=False,
                ),
                body.bound_preset_id if body.bound_preset_id is not None else cur.bound_preset_id,
                now,
                script_id,
                account["id"],
            ),
        )
        updated = conn.execute("SELECT * FROM scripts WHERE id = ?", (script_id,)).fetchone()
    return _script_row_to_out(updated)


@router.delete("/api/scripts/{script_id}", status_code=status.HTTP_204_NO_CONTENT)
async def delete_script(
    script_id: str,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> Response:
    with services.db.session() as conn:
        cur = conn.execute("DELETE FROM scripts WHERE id = ? AND account_id = ?", (script_id, account["id"]))
        if cur.rowcount == 0:
            raise HTTPException(status_code=404, detail="Script not found")
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.post("/api/scripts/import", response_model=ScriptOut, status_code=status.HTTP_201_CREATED)
async def import_script_file(
    file: UploadFile = File(...),
    title: str | None = Form(default=None),
    summary: str = Form(default=""),
    bound_worldbook_ids: str = Form(default="[]"),
    bound_character_ids: str = Form(default="[]"),
    bound_preset_id: str | None = Form(default=None),
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> ScriptOut:
    raw = await file.read()
    try:
        content = raw.decode("utf-8")
    except UnicodeDecodeError:
        content = raw.decode("gb18030", errors="replace")

    stem = (file.filename or "ImportedScript").rsplit(".", 1)[0]
    try:
        wb_ids = json.loads(bound_worldbook_ids) if bound_worldbook_ids else []
        char_ids = json.loads(bound_character_ids) if bound_character_ids else []
    except Exception:
        wb_ids, char_ids = [], []

    return await create_script(
        ScriptCreate(
            title=title or stem,
            content=content,
            summary=summary or content[:140].replace("\n", " "),
            bound_worldbook_ids=wb_ids,
            bound_character_ids=char_ids,
            bound_preset_id=bound_preset_id or None,
        ),
        account=account,
        services=services,
    )


# ==================== PRESETS ====================

@router.get("/api/presets", response_model=list[PresetOut])
async def list_presets(
    q: str = Query(default=""),
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> list[PresetOut]:
    with services.db.session() as conn:
        rows = conn.execute(
            "SELECT id FROM presets WHERE account_id = ? ORDER BY updated_at DESC",
            (account["id"],),
        ).fetchall()
        items = [load_preset_full(conn, account["id"], r["id"]) for r in rows]
    result = [PresetOut(**p) for p in items if p]
    if q.strip():
        needle = q.strip().lower()
        result = [p for p in result if needle in p.name.lower() or needle in p.style_guide.lower()]
    return result


@router.post("/api/presets", response_model=PresetOut, status_code=status.HTTP_201_CREATED)
async def create_preset(
    body: PresetCreate,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> PresetOut:
    preset_id = str(uuid.uuid4())
    now = utcnow_iso()
    with services.db.session() as conn:
        conn.execute(
            """
            INSERT INTO presets (
                id, account_id, name, system_prompt, style_guide, banned_words_json,
                sampling_params_json, extra_json, version, created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?)
            """,
            (
                preset_id,
                account["id"],
                body.name,
                body.system_prompt,
                body.style_guide,
                json.dumps(body.banned_words, ensure_ascii=False),
                json.dumps(body.sampling_params, ensure_ascii=False),
                json.dumps(body.extra, ensure_ascii=False),
                now,
                now,
            ),
        )
        preset = load_preset_full(conn, account["id"], preset_id)

    await services.sync.push_preset(account, preset_id)
    assert preset is not None
    return PresetOut(**preset)


@router.get("/api/presets/{preset_id}", response_model=PresetOut)
async def get_preset(
    preset_id: str,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> PresetOut:
    with services.db.session() as conn:
        preset = load_preset_full(conn, account["id"], preset_id)
    if not preset:
        raise HTTPException(status_code=404, detail="Preset not found")
    return PresetOut(**preset)


@router.put("/api/presets/{preset_id}", response_model=PresetOut)
async def update_preset(
    preset_id: str,
    body: PresetUpdate,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> PresetOut:
    now = utcnow_iso()
    with services.db.session() as conn:
        existing = load_preset_full(conn, account["id"], preset_id)
        if not existing:
            raise HTTPException(status_code=404, detail="Preset not found")
        conn.execute(
            """
            UPDATE presets SET
                name = ?, system_prompt = ?, style_guide = ?, banned_words_json = ?,
                sampling_params_json = ?, extra_json = ?, version = version + 1, updated_at = ?
            WHERE id = ? AND account_id = ?
            """,
            (
                body.name if body.name is not None else existing["name"],
                body.system_prompt if body.system_prompt is not None else existing["system_prompt"],
                body.style_guide if body.style_guide is not None else existing["style_guide"],
                json.dumps(
                    body.banned_words if body.banned_words is not None else existing["banned_words"],
                    ensure_ascii=False,
                ),
                json.dumps(
                    body.sampling_params if body.sampling_params is not None else existing["sampling_params"],
                    ensure_ascii=False,
                ),
                json.dumps(body.extra if body.extra is not None else existing["extra"], ensure_ascii=False),
                now,
                preset_id,
                account["id"],
            ),
        )
        preset = load_preset_full(conn, account["id"], preset_id)

    await services.sync.push_preset(account, preset_id)
    assert preset is not None
    return PresetOut(**preset)


@router.delete("/api/presets/{preset_id}", status_code=status.HTTP_204_NO_CONTENT)
async def delete_preset(
    preset_id: str,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> Response:
    with services.db.session() as conn:
        st_rows = conn.execute(
            """
            SELECT external_ref FROM asset_bindings
            WHERE account_id = ? AND asset_type = 'preset' AND asset_id = ? AND target_system = 'sillytavern'
            """,
            (account["id"], preset_id),
        ).fetchall()
        cur = conn.execute("DELETE FROM presets WHERE id = ? AND account_id = ?", (preset_id, account["id"]))
        if cur.rowcount == 0:
            raise HTTPException(status_code=404, detail="Preset not found")
        conn.execute(
            "DELETE FROM asset_bindings WHERE account_id = ? AND asset_type = 'preset' AND asset_id = ?",
            (account["id"], preset_id),
        )
    _unlink_st_bindings(services, account, "presets", [r["external_ref"] for r in st_rows])
    return Response(status_code=status.HTTP_204_NO_CONTENT)


# ==================== FULL OFFLINE SNAPSHOT ====================

@router.get("/api/assets/snapshot", response_model=AssetSnapshotOut)
async def get_assets_snapshot(
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> AssetSnapshotOut:
    worldbooks = await list_worldbooks(q="", account=account, services=services)
    characters = await list_characters(q="", account=account, services=services)
    scripts = await list_scripts(q="", account=account, services=services)
    presets = await list_presets(q="", account=account, services=services)
    return AssetSnapshotOut(
        account_id=account["id"],
        generated_at=utcnow_iso(),
        worldbooks=worldbooks,
        characters=characters,
        scripts=scripts,
        presets=presets,
    )
