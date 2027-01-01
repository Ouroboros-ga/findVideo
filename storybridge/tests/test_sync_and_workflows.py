from __future__ import annotations

import json
from pathlib import Path

import httpx
import pytest

from story_bridge.png_chara import embed_chara_into_png_bytes, make_default_avatar_png, read_chara_from_png_bytes
from tests.conftest import login_headers


@pytest.mark.asyncio
async def test_reverse_scan_and_selective_pull_prevents_overwrite(
    api_client: httpx.AsyncClient,
    test_env: dict,
) -> None:
    alice_h = await login_headers(api_client, "alice", "alice-pass")
    bob_h = await login_headers(api_client, "bob", "bob-pass")

    # 1. Create an SSOT character first (pushed to Alice's ST dir)
    c_resp = await api_client.post(
        "/api/characters",
        json={"name": "顾川", "description": "主源设定-版本1"},
        headers=alice_h,
    )
    assert c_resp.status_code == 201
    gu_id = c_resp.json()["id"]

    # 2. Simulate user editing Gu Chuan AND importing a brand-new card inside SillyTavern
    alice_st = Path(test_env["settings"].st_data_root) / "alice"
    gu_png_path = alice_st / "characters" / "顾川.png"
    assert gu_png_path.exists()
    modified_gu_png = embed_chara_into_png_bytes(
        make_default_avatar_png("gu2"),
        {"name": "顾川", "description": "酒馆里临时改动的设定-不应被自动覆盖"},
    )
    gu_png_path.write_bytes(modified_gu_png)

    new_st_png = embed_chara_into_png_bytes(
        make_default_avatar_png("new-card"),
        {"name": "苏棠", "description": "社区新导入角色卡", "tags": ["社区导入"]},
    )
    (alice_st / "characters" / "苏棠.png").write_bytes(new_st_png)

    # 3. Scan shows diff without mutating SSOT
    scan = await api_client.post("/api/sync/sillytavern/scan", headers=alice_h)
    assert scan.status_code == 200
    items_by_key = {i["item_key"]: i for i in scan.json()["items"]}
    assert items_by_key["character:顾川.png"]["status"] == "modified"
    assert items_by_key["character:苏棠.png"]["status"] == "new"

    # Bob's scan sees nothing from Alice's ST directory
    bob_scan = await api_client.post("/api/sync/sillytavern/scan", headers=bob_h)
    assert bob_scan.json()["items"] == []

    # 4. Pull ONLY 苏棠; 顾川 MUST remain untouched at version 1!
    pull = await api_client.post(
        "/api/sync/sillytavern/pull",
        json={"item_keys": ["character:苏棠.png"]},
        headers=alice_h,
    )
    assert pull.status_code == 200
    assert len(pull.json()["pulled"]) == 1
    assert pull.json()["pulled"][0]["action"] == "created"

    gu_after = (await api_client.get(f"/api/characters/{gu_id}", headers=alice_h)).json()
    assert gu_after["description"] == "主源设定-版本1"
    assert gu_after["version"] == 1

    # 5. Reverse scan & selective pull from MuMuAINovel Slot 1 demo project
    mumu_scan = await api_client.post("/api/sync/mumu/slot1-demo-proj/scan", headers=alice_h)
    assert mumu_scan.status_code == 200
    mumu_keys = [i["item_key"] for i in mumu_scan.json()["items"]]
    assert "character:mumu-char-1-1" in mumu_keys
    assert "worldbook:mumu-wb-1-1" in mumu_keys

    mumu_pull = await api_client.post(
        "/api/sync/mumu/slot1-demo-proj/pull",
        json={"item_keys": ["character:mumu-char-1-1", "worldbook:mumu-wb-1-1"]},
        headers=alice_h,
    )
    assert mumu_pull.status_code == 200
    assert len(mumu_pull.json()["pulled"]) == 2
    # Pulled MuMu entities are also pushed downstream to Alice's ST dir
    assert any("林岚" in p.name for p in (alice_st / "characters").glob("*.png"))
    assert any("星海纪年" in p.name for p in (alice_st / "worlds").glob("*.json"))


@pytest.mark.asyncio
async def test_three_cross_end_workflows_and_offline_bundle(
    api_client: httpx.AsyncClient,
    test_env: dict,
) -> None:
    alice_h = await login_headers(api_client, "alice", "alice-pass")
    bob_h = await login_headers(api_client, "bob", "bob-pass")

    # Prepare shared assets for Alice
    wb = (
        await api_client.post(
            "/api/worldbooks",
            json={
                "name": "长夜灯塔世界观",
                "entries": [{"uid": 0, "comment": "潮汐历", "content": "海面每七日抬升一次。", "keys": ["潮汐"], "constant": True}],
            },
            headers=alice_h,
        )
    ).json()
    char = (
        await api_client.post(
            "/api/characters",
            json={"name": "陆沉", "description": "守塔人", "personality": "寡言稳重"},
            headers=alice_h,
        )
    ).json()
    preset = (
        await api_client.post(
            "/api/presets",
            json={
                "name": "冷峻悬疑风",
                "system_prompt": "保持克制冷静的第三人称叙事",
                "style_guide": "短句为主，突出海风与湿冷质感",
                "banned_words": ["突然", "不禁"],
                "sampling_params": {"temperature": 0.7},
            },
            headers=alice_h,
        )
    ).json()
    script = (
        await api_client.post(
            "/api/scripts",
            json={
                "title": "灯塔第七夜",
                "summary": "守塔人在暴风雨夜救起失忆旅人。",
                "content": "第一幕：潮水拍打礁石，陆沉在灯塔底层发现了浑身湿透的来客。",
                "bound_worldbook_ids": [wb["id"]],
                "bound_character_ids": [char["id"]],
                "bound_preset_id": preset["id"],
            },
            headers=alice_h,
        )
    ).json()

    # === Workflow 1: Script -> Novel ===
    s2n = await api_client.post(
        "/api/workflows/script-to-novel",
        json={"script_id": script["id"]},
        headers=alice_h,
    )
    assert s2n.status_code == 200, s2n.text
    s2n_data = s2n.json()
    project_id = s2n_data["project_id"]
    assert project_id.startswith("slot1-proj-")
    assert s2n_data["status"] == "outline_ready"

    # Verify Bob (Slot 2) does NOT see Alice's new project
    bob_projects = (await api_client.get("/api/novel/projects", headers=bob_h)).json()
    assert all(p["id"] != project_id for p in bob_projects)

    # Editing bound character in SSOT auto-pushes to bound MuMu project
    upd_char = await api_client.put(
        f"/api/characters/{char['id']}",
        json={"description": "守塔人（已更新伤疤设定）"},
        headers=alice_h,
    )
    assert upd_char.status_code == 200

    # === Workflow 2: Novel chapter -> Tavern scene card + dedicated worldbook ===
    n2t = await api_client.post(
        "/api/workflows/novel-to-tavern",
        json={"project_id": "slot1-demo-proj", "chapter_id": "slot1-ch-1"},
        headers=alice_h,
    )
    assert n2t.status_code == 200, n2t.text
    n2t_data = n2t.json()
    alice_st = Path(test_env["settings"].st_data_root) / "alice"
    scene_png = alice_st / "characters" / n2t_data["character_file"]
    scene_wb = alice_st / "worlds" / n2t_data["worldbook_file"]
    assert scene_png.exists()
    assert scene_wb.exists()

    parsed_scene_card = read_chara_from_png_bytes(scene_png.read_bytes())
    assert parsed_scene_card["v2_extensions"]["extensions"]["world"] == n2t_data["worldbook_name"]
    parsed_scene_wb = json.loads(scene_wb.read_text(encoding="utf-8"))
    assert parsed_scene_wb["entries"]["0"]["constant"] is True

    # === Workflow 3: Tavern chat -> Polish preview -> Confirm writeback (append & replace) ===
    chat_dir = alice_st / "chats" / "林岚"
    chat_dir.mkdir(parents=True, exist_ok=True)
    chat_file = chat_dir / "2027-01-01@night.jsonl"
    chat_lines = [
        json.dumps({"chat_metadata": {"note": "demo"}}),
        json.dumps({"name": "User", "is_user": True, "mes": "你确定要在暴雨里起飞吗？", "send_date": "2027-01-01 23:00"}),
        json.dumps({"name": "林岚", "is_user": False, "mes": "再等十分钟，信标就会彻底沉寂。", "send_date": "2027-01-01 23:01"}),
    ]
    chat_file.write_text("\n".join(chat_lines), encoding="utf-8")

    sessions = (await api_client.get("/api/workflows/tavern/sessions", headers=alice_h)).json()
    assert len(sessions) == 1
    assert sessions[0]["character_name"] == "林岚"
    session_id = sessions[0]["session_id"]

    # Bob must not see Alice's tavern chat sessions
    assert (await api_client.get("/api/workflows/tavern/sessions", headers=bob_h)).json() == []

    # Preview via new-api (does NOT modify MuMu chapter yet)
    preview = await api_client.post(
        "/api/workflows/tavern-to-novel/preview",
        json={"session_id": session_id, "last_n_turns": 2, "preset_id": preset["id"]},
        headers=alice_h,
    )
    assert preview.status_code == 200, preview.text
    draft = preview.json()["draft_content"]
    assert "润色输出" in draft

    # Commit with append mode
    commit_append = await api_client.post(
        "/api/workflows/tavern-to-novel/commit",
        json={
            "project_id": "slot1-demo-proj",
            "chapter_id": "slot1-ch-1",
            "content": draft,
            "mode": "append",
        },
        headers=alice_h,
    )
    assert commit_append.status_code == 200
    assert "雨点砸在穹顶玻璃上" in commit_append.json()["content"]
    assert draft in commit_append.json()["content"]

    # Commit with replace mode
    commit_replace = await api_client.post(
        "/api/workflows/tavern-to-novel/commit",
        json={
            "project_id": "slot1-demo-proj",
            "chapter_id": "slot1-ch-1",
            "content": "全新定稿正文内容。",
            "mode": "replace",
        },
        headers=alice_h,
    )
    assert commit_replace.status_code == 200
    assert commit_replace.json()["content"] == "全新定稿正文内容。"

    # Offline novel bundle strictly scoped to current account's slot
    bundle = (await api_client.get("/api/novel/offline-bundle", headers=alice_h)).json()
    assert any(p["id"] == "slot1-demo-proj" for p in bundle["projects"])
    ch1 = next(c for c in bundle["chapters"] if c["id"] == "slot1-ch-1")
    assert ch1["content"] == "全新定稿正文内容。"

    bob_bundle = (await api_client.get("/api/novel/offline-bundle", headers=bob_h)).json()
    assert all(p["id"].startswith("slot2-") for p in bob_bundle["projects"])


@pytest.mark.asyncio
async def test_list_project_chapters_and_seed_local_idempotency(
    api_client: httpx.AsyncClient,
    tmp_path: Path,
) -> None:
    alice_h = await login_headers(api_client, "alice", "alice-pass")
    bob_h = await login_headers(api_client, "bob", "bob-pass")

    ch_resp = await api_client.get("/api/novel/projects/slot1-demo-proj/chapters", headers=alice_h)
    assert ch_resp.status_code == 200
    chapters = ch_resp.json()
    assert len(chapters) >= 1
    assert chapters[0]["id"] == "slot1-ch-1"
    assert chapters[0]["title"] == "第一章 雨夜启航"

    # Bob (slot 2) cannot query Alice's slot 1 project
    bob_ch = await api_client.get("/api/novel/projects/slot1-demo-proj/chapters", headers=bob_h)
    assert bob_ch.status_code in (404, 502)

    # Local demo seed populates starter assets + tavern chat idempotently
    from story_bridge.cli import seed_local_demo_accounts
    from story_bridge.config import Settings
    from story_bridge.db import Database

    local_cfg = Settings(
        db_path=tmp_path / "seed.db",
        avatar_dir=tmp_path / "seed_avatars",
        st_data_root=tmp_path / "seed_st",
    )
    seed_local_demo_accounts(local_cfg)
    seed_local_demo_accounts(local_cfg)  # Second run must not duplicate starter assets

    db = Database(local_cfg.db_path)
    with db.session() as conn:
        alice = conn.execute("SELECT id FROM accounts WHERE username = 'alice'").fetchone()
        bob = conn.execute("SELECT id FROM accounts WHERE username = 'bob'").fetchone()
        assert conn.execute("SELECT COUNT(*) FROM worldbooks WHERE account_id = ?", (alice["id"],)).fetchone()[0] == 1
        assert conn.execute("SELECT COUNT(*) FROM characters WHERE account_id = ?", (alice["id"],)).fetchone()[0] == 1
        assert conn.execute("SELECT COUNT(*) FROM scripts WHERE account_id = ?", (alice["id"],)).fetchone()[0] == 1
        assert conn.execute("SELECT COUNT(*) FROM presets WHERE account_id = ?", (alice["id"],)).fetchone()[0] == 1
        assert conn.execute("SELECT COUNT(*) FROM worldbooks WHERE account_id = ?", (bob["id"],)).fetchone()[0] == 0

    assert list((local_cfg.st_data_root / "alice" / "chats").rglob("*.jsonl"))

