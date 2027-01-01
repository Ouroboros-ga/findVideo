from __future__ import annotations

import base64
import json
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

from fastapi import APIRouter, Depends, HTTPException, status

from ..deps import AppServices, get_current_account, get_services
from ..llm_gateway import chat_completion_via_provider, resolve_provider_for_model
from ..models import (
    NovelToTavernRequest,
    NovelToTavernResponse,
    ScriptToNovelRequest,
    ScriptToNovelResponse,
    TavernSessionOut,
    TavernToNovelCommitRequest,
    TavernToNovelCommitResponse,
    TavernToNovelPreviewRequest,
    TavernToNovelPreviewResponse,
)
from ..png_chara import (
    atomic_write_bytes,
    atomic_write_text,
    embed_chara_into_png_bytes,
    make_default_avatar_png,
    safe_filename,
    sha256_hex,
)
from ..sync import (
    load_character_full,
    load_preset_full,
    load_worldbook_full,
    st_account_dir,
    upsert_binding,
)
from ..worldinfo import dump_world_info_json

router = APIRouter(tags=["workflows"])


def _encode_session_id(rel_path: str) -> str:
    return base64.urlsafe_b64encode(rel_path.encode("utf-8")).decode("ascii").rstrip("=")


def _decode_session_id(session_id: str) -> str:
    padded = session_id + "=" * (-len(session_id) % 4)
    return base64.urlsafe_b64decode(padded.encode("ascii")).decode("utf-8")


def _parse_st_chat_jsonl(path: Path) -> list[dict[str, Any]]:
    messages: list[dict[str, Any]] = []
    for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
        line = line.strip()
        if not line:
            continue
        try:
            obj = json.loads(line)
        except json.JSONDecodeError:
            continue
        if isinstance(obj, dict) and "mes" in obj:
            messages.append(
                {
                    "name": str(obj.get("name") or ("User" if obj.get("is_user") else "Character")),
                    "is_user": bool(obj.get("is_user", False)),
                    "mes": str(obj.get("mes") or ""),
                    "send_date": str(obj.get("send_date") or ""),
                }
            )
    return messages


@router.post("/api/workflows/script-to-novel", response_model=ScriptToNovelResponse)
async def script_to_novel(
    body: ScriptToNovelRequest,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> ScriptToNovelResponse:
    with services.db.session() as conn:
        script_row = conn.execute(
            "SELECT * FROM scripts WHERE id = ? AND account_id = ?",
            (body.script_id, account["id"]),
        ).fetchone()
        if not script_row:
            raise HTTPException(status_code=404, detail="Script not found")

        wb_ids = body.worldbook_ids if body.worldbook_ids is not None else json.loads(script_row["bound_worldbook_ids_json"])
        char_ids = body.character_ids if body.character_ids is not None else json.loads(script_row["bound_character_ids_json"])
        preset_id = body.preset_id if body.preset_id is not None else script_row["bound_preset_id"]

        worldbooks = [wb for wid in wb_ids if (wb := load_worldbook_full(conn, account["id"], wid))]
        characters = [ch for cid in char_ids if (ch := load_character_full(conn, account["id"], cid))]
        preset = load_preset_full(conn, account["id"], preset_id) if preset_id else None

        pref_row = conn.execute(
            "SELECT planning_model, writing_model FROM model_preferences WHERE account_id = ?",
            (account["id"],),
        ).fetchone()
        planning_model = body.planning_model or (pref_row["planning_model"] if pref_row else "")

    project_title = body.title or script_row["title"]
    create_payload = {
        "title": project_title,
        "summary": script_row["summary"],
        "script_content": script_row["content"],
        "worldbooks": worldbooks,
        "characters": characters,
        "preset": preset,
        "planning_model": planning_model,
    }
    try:
        created = await services.clients.mumu.create_project(account["slot"], create_payload)
        project_id = str(created["id"])
        for wb in worldbooks:
            await services.clients.mumu.sync_worldbook(account["slot"], project_id, wb)
        for ch in characters:
            await services.clients.mumu.sync_character(account["slot"], project_id, ch)
        if preset:
            await services.clients.mumu.sync_preset(account["slot"], project_id, preset)

        outline_resp = await services.clients.mumu.trigger_outline(
            account["slot"],
            project_id,
            {"model": planning_model, "script_id": body.script_id},
        )
    except Exception as exc:
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail=f"Script-to-Novel workflow failed: {exc}",
        ) from exc

    # Record bindings so future SSOT edits push automatically to this MuMu project
    with services.db.session() as conn:
        for wb in worldbooks:
            upsert_binding(
                conn,
                account["id"],
                "worldbook",
                wb["id"],
                "mumu",
                f"{project_id}:{wb['id']}",
                wb["version"],
                sha256_hex(dump_world_info_json(wb)),
            )
        for ch in characters:
            upsert_binding(
                conn,
                account["id"],
                "character",
                ch["id"],
                "mumu",
                f"{project_id}:{ch['id']}",
                ch["version"],
                sha256_hex(json.dumps(ch, sort_keys=True, ensure_ascii=False)),
            )
        if preset:
            upsert_binding(
                conn,
                account["id"],
                "preset",
                preset["id"],
                "mumu",
                f"{project_id}:{preset['id']}",
                preset["version"],
                sha256_hex(json.dumps(preset, sort_keys=True, ensure_ascii=False)),
            )

    return ScriptToNovelResponse(
        project_id=project_id,
        title=project_title,
        outline_task_id=str(outline_resp.get("task_id", "")),
        status=str(outline_resp.get("status", "queued")),
        bound_worldbook_ids=[wb["id"] for wb in worldbooks],
        bound_character_ids=[ch["id"] for ch in characters],
        bound_preset_id=preset["id"] if preset else None,
    )


@router.post("/api/workflows/novel-to-tavern", response_model=NovelToTavernResponse)
async def novel_to_tavern(
    body: NovelToTavernRequest,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> NovelToTavernResponse:
    try:
        ctx = await services.clients.mumu.get_chapter_context(account["slot"], body.project_id, body.chapter_id)
    except Exception as exc:
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail=f"Failed to fetch chapter context from MuMuAINovel: {exc}",
        ) from exc

    project_title = str(ctx.get("project_title") or body.project_id)
    chapter_title = str(ctx.get("chapter_title") or body.chapter_id)
    outline = str(ctx.get("outline") or "")
    prior_summary = str(ctx.get("prior_summary") or "")
    world_entries = list(ctx.get("world_entries") or [])
    characters = list(ctx.get("characters") or [])

    scene_slug = safe_filename(f"scene_{body.project_id}_{body.chapter_id}", "scene_card")
    wb_name = f"[场景设定] {project_title} - {chapter_title}"
    wb_filename = f"{scene_slug}_world.json"
    char_name = f"[场景推演] {chapter_title}"
    char_filename = f"{scene_slug}.png"

    entries: list[dict[str, Any]] = [
        {
            "uid": 0,
            "comment": "本章细纲",
            "content": outline or "（无细纲）",
            "keys": ["细纲", chapter_title],
            "secondary_keys": [],
            "constant": True,
            "selective": False,
            "enabled": True,
            "position": 0,
            "sort_order": 10,
            "extra": {},
        },
        {
            "uid": 1,
            "comment": "前文摘要",
            "content": prior_summary or "（开篇）",
            "keys": ["前文", "摘要"],
            "secondary_keys": [],
            "constant": True,
            "selective": False,
            "enabled": True,
            "position": 0,
            "sort_order": 20,
            "extra": {},
        },
    ]
    for idx, we in enumerate(world_entries, start=2):
        entries.append(
            {
                "uid": idx,
                "comment": str(we.get("comment") or we.get("title") or f"设定-{idx}"),
                "content": str(we.get("content") or ""),
                "keys": list(we.get("keys") or []),
                "secondary_keys": [],
                "constant": bool(we.get("constant", False)),
                "selective": True,
                "enabled": True,
                "position": 0,
                "sort_order": 50 + idx,
                "extra": {},
            }
        )

    scene_wb = {
        "name": wb_name,
        "description": f"由小说项目《{project_title}》{chapter_title} 自动打包的场景专属世界书",
        "tags": ["novel-scene", body.project_id],
        "extra": {"storybridge_project_id": body.project_id, "storybridge_chapter_id": body.chapter_id},
        "entries": entries,
    }

    cast_lines = "\n".join(
        f"- {c.get('name', '未命名')}: {c.get('description', '')}（性格：{c.get('personality', '')}）"
        for c in characters
    )
    opening = (
        body.custom_opening
        or str(ctx.get("opening_line") or "")
        or f"【场景已载入：《{project_title}》{chapter_title}】\n\n{outline[:240]}"
    )

    scene_card_data = {
        "name": char_name,
        "description": f"所属小说：《{project_title}》\n当前章节：{chapter_title}\n\n出场角色：\n{cast_lines}",
        "personality": "沉浸式细腻描写与人物心理推演，忠实承接前文脉络与本章细纲。",
        "scenario": f"前文摘要：{prior_summary}\n\n本章细纲：{outline}",
        "first_mes": opening,
        "mes_example": "",
        "alternate_greetings": [],
        "tags": ["novel-scene", body.project_id, body.chapter_id],
        "creator_notes": f"StoryBridge scene card for {body.project_id}/{body.chapter_id}",
        "system_prompt": "",
        "post_history_instructions": "",
        "v2_extensions": {
            "extensions": {
                "world": wb_name,
                "storybridge": {
                    "project_id": body.project_id,
                    "chapter_id": body.chapter_id,
                    "worldbook_file": wb_filename,
                },
            }
        },
    }

    base_png = make_default_avatar_png(f"{body.project_id}:{body.chapter_id}:{char_name}")
    scene_png_bytes = embed_chara_into_png_bytes(base_png, scene_card_data)

    st_dir = st_account_dir(services.settings, account["st_handle"])
    atomic_write_text(st_dir / "worlds" / wb_filename, dump_world_info_json(scene_wb))
    atomic_write_bytes(st_dir / "characters" / char_filename, scene_png_bytes)

    return NovelToTavernResponse(
        scene_card_id=scene_slug,
        character_file=char_filename,
        worldbook_file=wb_filename,
        character_name=char_name,
        worldbook_name=wb_name,
    )


@router.get("/api/workflows/tavern/sessions", response_model=list[TavernSessionOut])
async def list_tavern_sessions(
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> list[TavernSessionOut]:
    chats_dir = st_account_dir(services.settings, account["st_handle"]) / "chats"
    if not chats_dir.exists():
        return []

    found: list[tuple[float, TavernSessionOut]] = []
    for jsonl_path in chats_dir.rglob("*.jsonl"):
        if not jsonl_path.is_file():
            continue
        rel = jsonl_path.relative_to(chats_dir).as_posix()
        char_name = jsonl_path.parent.name if jsonl_path.parent != chats_dir else jsonl_path.stem
        msgs = _parse_st_chat_jsonl(jsonl_path)
        mtime = jsonl_path.stat().st_mtime
        updated_iso = datetime.fromtimestamp(mtime, tz=timezone.utc).isoformat(timespec="seconds")
        preview = msgs[-1]["mes"][:100] if msgs else ""
        found.append(
            (
                mtime,
                TavernSessionOut(
                    session_id=_encode_session_id(rel),
                    character_name=char_name,
                    file_name=jsonl_path.name,
                    message_count=len(msgs),
                    last_message_preview=preview,
                    updated_at=updated_iso,
                ),
            )
        )

    found.sort(key=lambda pair: pair[0], reverse=True)
    return [item for _, item in found]


@router.post("/api/workflows/tavern-to-novel/preview", response_model=TavernToNovelPreviewResponse)
async def tavern_to_novel_preview(
    body: TavernToNovelPreviewRequest,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> TavernToNovelPreviewResponse:
    chats_dir = (st_account_dir(services.settings, account["st_handle"]) / "chats").resolve()
    try:
        rel_path = _decode_session_id(body.session_id)
    except Exception as exc:
        raise HTTPException(status_code=400, detail="Invalid session_id") from exc

    target_file = (chats_dir / rel_path).resolve()
    if chats_dir not in target_file.parents or not target_file.exists():
        raise HTTPException(status_code=404, detail="Tavern chat session not found")

    all_msgs = _parse_st_chat_jsonl(target_file)
    if not all_msgs:
        raise HTTPException(status_code=400, detail="Chat session contains no messages")

    selected_msgs = all_msgs[-body.last_n_turns :]
    transcript = "\n\n".join(f"{m['name']}：{m['mes']}" for m in selected_msgs)

    with services.db.session() as conn:
        preset = load_preset_full(conn, account["id"], body.preset_id) if body.preset_id else None
        pref_row = conn.execute(
            "SELECT writing_model, roleplay_model FROM model_preferences WHERE account_id = ?",
            (account["id"],),
        ).fetchone()

    chosen_model = (
        body.model
        or (pref_row["writing_model"] if pref_row and pref_row["writing_model"] else "")
        or (pref_row["roleplay_model"] if pref_row and pref_row["roleplay_model"] else "")
        or "gpt-4o"
    )

    system_parts = [
        "你是一位专业长篇小说润色编辑。请将下面的角色扮演对话记录改写为连贯、细腻、富有画面感的第三人称长篇小说正文。",
        "不要输出多余解释或标题，只输出润色后的小说正文段落。",
    ]
    sampling_params: dict[str, Any] = {}
    if preset:
        if preset["system_prompt"]:
            system_parts.append(f"【系统要求】\n{preset['system_prompt']}")
        if preset["style_guide"]:
            system_parts.append(f"【文风指导】\n{preset['style_guide']}")
        if preset["banned_words"]:
            system_parts.append("【禁用词/防AI味词表】：" + "、".join(preset["banned_words"]))
        sampling_params = dict(preset["sampling_params"] or {})

    if body.extra_instructions.strip():
        system_parts.append(f"【补充要求】\n{body.extra_instructions.strip()}")

    messages = [
        {"role": "system", "content": "\n\n".join(system_parts)},
        {"role": "user", "content": f"以下是最近 {len(selected_msgs)} 轮酒馆演出对话：\n\n{transcript}"},
    ]

    resolved_provider = resolve_provider_for_model(services.db, account["id"], chosen_model)
    if resolved_provider:
        prov_row, upstream_model = resolved_provider
        try:
            draft, _ = await chat_completion_via_provider(
                row=prov_row,
                secrets_box=services.secrets,
                model=upstream_model,
                messages=messages,
                override_params=sampling_params,
            )
        except Exception as exc:
            raise HTTPException(
                status_code=status.HTTP_502_BAD_GATEWAY,
                detail=f"Failed to polish dialogue via configured provider: {exc}",
            ) from exc
    else:
        token = services.secrets.decrypt(account["new_api_token_enc"])
        try:
            draft = await services.clients.new_api.chat_completion(
                token=token,
                model=chosen_model,
                messages=messages,
                sampling_params=sampling_params,
            )
        except Exception as exc:
            raise HTTPException(
                status_code=status.HTTP_502_BAD_GATEWAY,
                detail=f"Failed to polish dialogue via new-api: {exc}",
            ) from exc

    return TavernToNovelPreviewResponse(
        session_id=body.session_id,
        used_turns=len(selected_msgs),
        model=chosen_model,
        draft_content=draft,
        source_excerpt=transcript[:500],
    )


@router.post("/api/workflows/tavern-to-novel/commit", response_model=TavernToNovelCommitResponse)
async def tavern_to_novel_commit(
    body: TavernToNovelCommitRequest,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> TavernToNovelCommitResponse:
    try:
        res = await services.clients.mumu.write_chapter(
            slot=account["slot"],
            project_id=body.project_id,
            chapter_id=body.chapter_id,
            content=body.content,
            mode=body.mode,
        )
    except Exception as exc:
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail=f"Failed to write polished draft back to MuMuAINovel: {exc}",
        ) from exc

    final_content = str(res.get("content", body.content))
    return TavernToNovelCommitResponse(
        project_id=body.project_id,
        chapter_id=body.chapter_id,
        mode=body.mode,
        chapter_title=str(res.get("title", body.chapter_id)),
        final_length=len(final_content),
        content=final_content,
    )
