from __future__ import annotations

import json
from pathlib import Path

import httpx
import pytest

from story_bridge.png_chara import embed_chara_into_png_bytes, make_default_avatar_png, read_chara_from_png_bytes
from tests.conftest import login_headers


@pytest.mark.asyncio
async def test_models_pool_and_per_account_preferences(api_client: httpx.AsyncClient) -> None:
    alice_h = await login_headers(api_client, "alice", "alice-pass")
    bob_h = await login_headers(api_client, "bob", "bob-pass")

    models_resp = await api_client.get("/api/models", headers=alice_h)
    assert models_resp.status_code == 200
    model_ids = [m["id"] for m in models_resp.json()["models"]]
    assert "deepseek-chat" in model_ids
    assert "claude-3-7-sonnet" in model_ids

    upd = await api_client.put(
        "/api/preferences/models",
        json={
            "planning_model": "deepseek-reasoner",
            "writing_model": "claude-3-7-sonnet",
            "roleplay_model": "gemini-2.5-pro",
            "embedding_model": "text-embedding-3-large",
        },
        headers=alice_h,
    )
    assert upd.status_code == 200
    assert upd.json()["writing_model"] == "claude-3-7-sonnet"

    # Bob's preferences remain isolated and empty
    bob_pref = await api_client.get("/api/preferences/models", headers=bob_h)
    assert bob_pref.status_code == 200
    assert bob_pref.json()["writing_model"] == ""


@pytest.mark.asyncio
async def test_worldbook_roundtrip_atomic_push_and_isolation(
    api_client: httpx.AsyncClient,
    test_env: dict,
) -> None:
    alice_h = await login_headers(api_client, "alice", "alice-pass")
    bob_h = await login_headers(api_client, "bob", "bob-pass")

    st_world_json = {
        "name": "幽影都市设定集",
        "custom_world_flag": "keep-me",
        "entries": {
            "0": {
                "uid": 0,
                "key": ["雾港", "旧城"],
                "keysecondary": ["钟楼"],
                "comment": "雾港地理",
                "content": "常年被灰白海雾笼罩的旧工业港。",
                "constant": True,
                "selective": False,
                "order": 10,
                "position": 0,
                "disable": False,
                "selectiveLogic": 2,
                "probability": 95,
            },
            "1": {
                "uid": 1,
                "key": ["禁忌档案"],
                "keysecondary": [],
                "comment": "停用条目",
                "content": "默认禁用",
                "constant": False,
                "selective": True,
                "order": 50,
                "position": 1,
                "disable": True,
            },
        },
    }

    imp = await api_client.post(
        "/api/worldbooks/import",
        files={"file": ("fogport.json", json.dumps(st_world_json, ensure_ascii=False).encode("utf-8"), "application/json")},
        headers=alice_h,
    )
    assert imp.status_code == 201, imp.text
    wb = imp.json()
    wb_id = wb["id"]
    assert len(wb["entries"]) == 2
    assert wb["entries"][0]["constant"] is True
    assert wb["entries"][1]["enabled"] is False

    # Forward atomic push wrote JSON into Alice's ST dir (and no leftover .tmp files)
    alice_worlds = Path(test_env["settings"].st_data_root) / "alice" / "worlds"
    written_files = list(alice_worlds.glob("*.json"))
    assert len(written_files) == 1
    assert not list(alice_worlds.glob("*.tmp"))

    # Export matches SillyTavern World Info JSON fidelity including extra fields
    exp = await api_client.get(f"/api/worldbooks/{wb_id}/export", headers=alice_h)
    assert exp.status_code == 200
    exported = exp.json()
    assert exported["custom_world_flag"] == "keep-me"
    assert exported["entries"]["0"]["key"] == ["雾港", "旧城"]
    assert exported["entries"]["0"]["keysecondary"] == ["钟楼"]
    assert exported["entries"]["0"]["selectiveLogic"] == 2
    assert exported["entries"]["0"]["disable"] is False
    assert exported["entries"]["1"]["disable"] is True

    # Entry update triggers version bump and re-pushes to ST dir
    entry_id = wb["entries"][0]["id"]
    upd_entry = await api_client.put(
        f"/api/worldbooks/{wb_id}/entries/{entry_id}",
        json={
            "uid": 0,
            "comment": "雾港地理（修订）",
            "content": "修订后的港口描述。",
            "keys": ["雾港"],
            "secondary_keys": ["钟楼"],
            "constant": True,
            "selective": False,
            "enabled": True,
            "position": 0,
            "sort_order": 5,
            "extra": {"selectiveLogic": 2},
        },
        headers=alice_h,
    )
    assert upd_entry.status_code == 200
    pushed_json = json.loads(written_files[0].read_text(encoding="utf-8"))
    assert pushed_json["entries"]["0"]["content"] == "修订后的港口描述。"

    # Strict cross-account isolation: Bob cannot see, read, edit, export, or delete Alice's worldbook
    assert (await api_client.get("/api/worldbooks", headers=bob_h)).json() == []
    assert (await api_client.get(f"/api/worldbooks/{wb_id}", headers=bob_h)).status_code == 404
    assert (await api_client.get(f"/api/worldbooks/{wb_id}/export", headers=bob_h)).status_code == 404
    assert (await api_client.delete(f"/api/worldbooks/{wb_id}", headers=bob_h)).status_code == 404


@pytest.mark.asyncio
async def test_character_v2_png_lossless_roundtrip_and_snapshot(
    api_client: httpx.AsyncClient,
    test_env: dict,
) -> None:
    alice_h = await login_headers(api_client, "alice", "alice-pass")
    carol_h = await login_headers(api_client, "carol", "carol-pass")

    source_card = {
        "name": "沈清秋",
        "description": "温雅克制的古籍修复师。",
        "personality": "冷静、敏锐",
        "scenario": "暴雨夜的古籍库房",
        "first_mes": "雨声太大，先坐下喝杯热茶吧。",
        "mes_example": "<START>\n{{user}}: 你认识这本残卷吗？\n{{char}}: 指尖拂过泛黄的宣纸。",
        "alternate_greetings": ["窗外雷声滚过，她抬头望向门口。"],
        "tags": ["古风", "悬疑"],
        "creator_notes": "保留所有 V2 扩展字段",
        "system_prompt": "注重感官与环境描写",
        "post_history_instructions": "避免说教语气",
        "v2_extensions": {
            "extensions": {
                "talkativeness": "0.75",
                "depth_prompt": {"prompt": "keep-depth", "depth": 4},
                "custom_plugin": {"nested": [1, 2, 3]},
            },
            "_extra_data": {"character_version": "v2.4-custom"},
            "_extra_top": {"creatorcomment": "top-level-preserved"},
        },
    }
    raw_png = embed_chara_into_png_bytes(make_default_avatar_png("shen"), source_card)

    imp = await api_client.post(
        "/api/characters/import",
        files={"file": ("shen.png", raw_png, "image/png")},
        headers=alice_h,
    )
    assert imp.status_code == 201, imp.text
    char = imp.json()
    char_id = char["id"]
    assert char["name"] == "沈清秋"
    assert char["has_avatar"] is True

    # Edit a standard field; unmapped V2 extensions MUST survive untouched!
    upd = await api_client.put(
        f"/api/characters/{char_id}",
        json={"personality": "冷静、敏锐、暗藏锋芒"},
        headers=alice_h,
    )
    assert upd.status_code == 200
    assert upd.json()["version"] == 2

    # Export PNG and verify lossless round-trip of all V2 extensions & unmapped keys
    exp_png = await api_client.get(f"/api/characters/{char_id}/export/png", headers=alice_h)
    assert exp_png.status_code == 200
    decoded = read_chara_from_png_bytes(exp_png.content)
    assert decoded["personality"] == "冷静、敏锐、暗藏锋芒"
    assert decoded["v2_extensions"]["extensions"]["talkativeness"] == "0.75"
    assert decoded["v2_extensions"]["extensions"]["depth_prompt"] == {"prompt": "keep-depth", "depth": 4}
    assert decoded["v2_extensions"]["extensions"]["custom_plugin"] == {"nested": [1, 2, 3]}
    assert decoded["v2_extensions"]["_extra_data"]["character_version"] == "v2.4-custom"
    assert decoded["v2_extensions"]["_extra_top"]["creatorcomment"] == "top-level-preserved"

    # Verify atomic push into Alice's ST characters dir
    alice_chars = Path(test_env["settings"].st_data_root) / "alice" / "characters"
    pushed_pngs = list(alice_chars.glob("*.png"))
    assert len(pushed_pngs) == 1
    assert read_chara_from_png_bytes(pushed_pngs[0].read_bytes())["personality"] == "冷静、敏锐、暗藏锋芒"

    # Create a script & preset, then verify full offline snapshot isolation
    preset_r = await api_client.post(
        "/api/presets",
        json={
            "name": "细腻电影感文风",
            "system_prompt": "使用克制、具象的镜头语言",
            "style_guide": "少用抽象形容词，多用动作与光影",
            "banned_words": ["不禁", "一丝", "仿佛"],
            "sampling_params": {"temperature": 0.85, "top_p": 0.92},
        },
        headers=alice_h,
    )
    assert preset_r.status_code == 201
    preset_id = preset_r.json()["id"]

    script_r = await api_client.post(
        "/api/scripts/import",
        files={"file": ("rainy_manuscript.md", "# 雨夜残卷\n第一幕：雾港钟声响起。".encode("utf-8"), "text/markdown")},
        data={
            "bound_character_ids": json.dumps([char_id]),
            "bound_preset_id": preset_id,
        },
        headers=alice_h,
    )
    assert script_r.status_code == 201

    alice_snap = (await api_client.get("/api/assets/snapshot", headers=alice_h)).json()
    assert len(alice_snap["characters"]) == 1
    assert len(alice_snap["scripts"]) == 1
    assert len(alice_snap["presets"]) == 1

    carol_snap = (await api_client.get("/api/assets/snapshot", headers=carol_h)).json()
    assert carol_snap["characters"] == []
    assert carol_snap["scripts"] == []
    assert carol_snap["presets"] == []
    assert (await api_client.get(f"/api/characters/{char_id}/avatar", headers=carol_h)).status_code == 404


@pytest.mark.asyncio
async def test_delete_assets_cleans_up_sillytavern_files_preventing_ghost_rescan(
    api_client: httpx.AsyncClient,
    test_env: dict,
) -> None:
    alice_h = await login_headers(api_client, "alice", "alice-pass")
    wb = (await api_client.post("/api/worldbooks", json={"name": "临时世界书"}, headers=alice_h)).json()
    ch = (await api_client.post("/api/characters", json={"name": "临时角色"}, headers=alice_h)).json()
    pr = (await api_client.post("/api/presets", json={"name": "临时预设"}, headers=alice_h)).json()

    alice_st = Path(test_env["settings"].st_data_root) / "alice"
    assert (alice_st / "worlds" / "临时世界书.json").exists()
    assert (alice_st / "characters" / "临时角色.png").exists()
    assert (alice_st / "presets" / "临时预设.json").exists()

    assert (await api_client.delete(f"/api/worldbooks/{wb['id']}", headers=alice_h)).status_code == 204
    assert (await api_client.delete(f"/api/characters/{ch['id']}", headers=alice_h)).status_code == 204
    assert (await api_client.delete(f"/api/presets/{pr['id']}", headers=alice_h)).status_code == 204

    assert not (alice_st / "worlds" / "临时世界书.json").exists()
    assert not (alice_st / "characters" / "临时角色.png").exists()
    assert not (alice_st / "presets" / "临时预设.json").exists()

    # Subsequent reverse scan must not resurrect deleted SSOT items as "new"
    scan = (await api_client.post("/api/sync/sillytavern/scan", headers=alice_h)).json()
    assert scan["items"] == []


@pytest.mark.asyncio
async def test_put_worldbook_replaces_entries_atomically_and_omission_preserves(
    api_client: httpx.AsyncClient,
    test_env: dict,
) -> None:
    alice_h = await login_headers(api_client, "alice", "alice-pass")
    created = (
        await api_client.post(
            "/api/worldbooks",
            headers=alice_h,
            json={
                "name": "同步测试世界书",
                "description": "初始描述",
                "entries": [
                    {"uid": 0, "comment": "条目A", "content": "内容A", "keys": ["A"], "sort_order": 10},
                    {"uid": 1, "comment": "条目B", "content": "内容B", "keys": ["B"], "sort_order": 20},
                ],
            },
        )
    ).json()
    wb_id = created["id"]
    assert len(created["entries"]) == 2

    # PUT without entries preserves existing entries
    meta_upd = (
        await api_client.put(
            f"/api/worldbooks/{wb_id}",
            headers=alice_h,
            json={"description": "仅更新描述"},
        )
    ).json()
    assert meta_upd["description"] == "仅更新描述"
    assert len(meta_upd["entries"]) == 2

    # PUT with entries atomically replaces (edits A, deletes B, adds C) and pushes to ST file
    full_upd = (
        await api_client.put(
            f"/api/worldbooks/{wb_id}",
            headers=alice_h,
            json={
                "name": "同步测试世界书",
                "description": "已更新条目",
                "entries": [
                    {"uid": 0, "comment": "条目A-修订", "content": "新内容A", "keys": ["A"], "sort_order": 10},
                    {"uid": 2, "comment": "条目C", "content": "新内容C", "keys": ["C"], "sort_order": 30},
                ],
            },
        )
    ).json()
    assert len(full_upd["entries"]) == 2
    comments = [e["comment"] for e in full_upd["entries"]]
    assert comments == ["条目A-修订", "条目C"]

    st_file = Path(test_env["settings"].st_data_root) / "alice" / "worlds" / "同步测试世界书.json"
    assert st_file.exists()
    st_json = json.loads(st_file.read_text(encoding="utf-8"))
    st_comments = [v["comment"] for v in st_json["entries"].values()]
    assert sorted(st_comments) == ["条目A-修订", "条目C"]


