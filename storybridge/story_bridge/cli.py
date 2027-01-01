from __future__ import annotations

import argparse
import json
import sys
import uuid

from .config import Settings
from .crypto import SecretBox, hash_password
from .db import Database, utcnow_iso
from .png_chara import (
    atomic_write_bytes,
    atomic_write_text,
    embed_chara_into_png_bytes,
    make_default_avatar_png,
    sha256_hex,
)
from .sync import load_character_full, load_preset_full, load_worldbook_full, upsert_binding
from .worldinfo import dump_world_info_json


def provision_account(
    db: Database,
    secret_box: SecretBox,
    settings: Settings,
    *,
    username: str,
    password: str,
    slot: int,
    display_name: str | None = None,
    st_handle: str | None = None,
    st_password: str | None = None,
    mumu_username: str | None = None,
    mumu_password: str | None = None,
    new_api_token: str = "",
) -> dict[str, object]:
    if slot not in (1, 2, 3):
        raise ValueError("slot must be 1, 2, or 3")

    now = utcnow_iso()
    handle = st_handle or username
    disp = display_name or username
    pw_hash = hash_password(password)
    st_pw_enc = secret_box.encrypt(st_password if st_password is not None else password)
    mumu_pw_enc = secret_box.encrypt(mumu_password if mumu_password is not None else password)
    token_enc = secret_box.encrypt(new_api_token)

    with db.session() as conn:
        existing = conn.execute(
            "SELECT id FROM accounts WHERE username = ? OR slot = ?",
            (username, slot),
        ).fetchone()
        if existing:
            account_id = existing["id"]
            conn.execute(
                """
                UPDATE accounts SET
                    username = ?, display_name = ?, password_hash = ?, slot = ?,
                    st_handle = ?, st_password_enc = ?, mumu_username = ?,
                    mumu_password_enc = ?, new_api_token_enc = ?, updated_at = ?
                WHERE id = ?
                """,
                (
                    username,
                    disp,
                    pw_hash,
                    slot,
                    handle,
                    st_pw_enc,
                    mumu_username or username,
                    mumu_pw_enc,
                    token_enc,
                    now,
                    account_id,
                ),
            )
            action = "updated"
        else:
            account_id = f"acct-slot-{slot}-{uuid.uuid4().hex[:8]}"
            conn.execute(
                """
                INSERT INTO accounts (
                    id, username, display_name, password_hash, slot,
                    st_handle, st_password_enc, mumu_username, mumu_password_enc,
                    new_api_token_enc, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (
                    account_id,
                    username,
                    disp,
                    pw_hash,
                    slot,
                    handle,
                    st_pw_enc,
                    mumu_username or username,
                    mumu_pw_enc,
                    token_enc,
                    now,
                    now,
                ),
            )
            conn.execute(
                """
                INSERT OR IGNORE INTO model_preferences (
                    account_id, planning_model, writing_model, roleplay_model, embedding_model, updated_at
                ) VALUES (?, '', '', '', '', ?)
                """,
                (account_id, now),
            )
            action = "created"

    # Pre-create SillyTavern account directory structure
    st_root = settings.st_data_root / handle
    for sub in ("characters", "worlds", "presets", "chats"):
        (st_root / sub).mkdir(parents=True, exist_ok=True)
    (settings.avatar_dir / account_id).mkdir(parents=True, exist_ok=True)

    return {"id": account_id, "username": username, "slot": slot, "st_handle": handle, "action": action}


def _seed_alice_starter_assets(db: Database, cfg: Settings, alice_id: str, st_handle: str) -> None:
    """Idempotently populate realistic starter assets & sample chat for local exploration."""
    now = utcnow_iso()
    with db.session() as conn:
        has_any = conn.execute("SELECT 1 FROM worldbooks WHERE account_id = ? LIMIT 1", (alice_id,)).fetchone()
        if not has_any:
            wb_id = "demo-wb-fogport"
            char_id = "demo-char-shen"
            preset_id = "demo-preset-cinema"
            script_id = "demo-script-bell"

            conn.execute(
                """
                INSERT OR IGNORE INTO worldbooks (
                    id, account_id, name, description, tags_json, version, extra_json, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, 1, '{}', ?, ?)
                """,
                (
                    wb_id,
                    alice_id,
                    "雾港编年史",
                    "常年被海雾笼罩的近未来港口都市设定集，供小说规划与酒馆扮演共享。",
                    json.dumps(["都市奇幻", "悬疑"], ensure_ascii=False),
                    now,
                    now,
                ),
            )
            conn.execute(
                """
                INSERT OR IGNORE INTO worldbook_entries (
                    id, worldbook_id, account_id, uid, comment, content, keys_json,
                    secondary_keys_json, constant, selective, enabled, position, sort_order,
                    extra_json, created_at, updated_at
                ) VALUES (?, ?, ?, 0, ?, ?, ?, '[]', 1, 0, 1, 0, 10, '{}', ?, ?)
                """,
                (
                    "demo-entry-fogport-geo",
                    wb_id,
                    alice_id,
                    "雾港地理与气候",
                    "雾港建于深水断崖之上，每日子夜钟声敲响后，浓雾会沿着旧船坞台阶漫进城区。",
                    json.dumps(["雾港", "旧船坞"], ensure_ascii=False),
                    now,
                    now,
                ),
            )
            conn.execute(
                """
                INSERT OR IGNORE INTO worldbook_entries (
                    id, worldbook_id, account_id, uid, comment, content, keys_json,
                    secondary_keys_json, constant, selective, enabled, position, sort_order,
                    extra_json, created_at, updated_at
                ) VALUES (?, ?, ?, 1, ?, ?, ?, ?, 0, 1, 1, 0, 20, '{}', ?, ?)
                """,
                (
                    "demo-entry-clocktower",
                    wb_id,
                    alice_id,
                    "钟楼档案室",
                    "雾港旧钟楼顶层封存着近百年的航运日志，只有持有铜钥匙的修复师才能进入。",
                    json.dumps(["钟楼", "档案室"], ensure_ascii=False),
                    json.dumps(["铜钥匙", "残卷"], ensure_ascii=False),
                    now,
                    now,
                ),
            )

            avatar_rel = f"{alice_id}/{char_id}.png"
            conn.execute(
                """
                INSERT OR IGNORE INTO characters (
                    id, account_id, name, description, personality, scenario, first_mes, mes_example,
                    alternate_greetings_json, tags_json, creator_notes, system_prompt,
                    post_history_instructions, avatar_rel_path, v2_extensions_json, version, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?)
                """,
                (
                    char_id,
                    alice_id,
                    "沈清秋",
                    "雾港旧钟楼的古籍修复师，指节修长，习惯在雨夜点一盏琥珀色煤油灯。",
                    "冷静克制、洞察力敏锐、外冷内热",
                    "子夜暴雨中的雾港钟楼档案室",
                    "雨声太大了，先把伞收在门廊吧。你带来的那页航海残卷，纸背上还沾着海盐。",
                    "<START>\n{{user}}: 这页残卷是谁留下的？\n{{char}}: 她将放大镜轻轻放下，指尖沿着泛黄的折痕停住。",
                    json.dumps(["钟声刚落，她抬眼望向推门而入的你。"], ensure_ascii=False),
                    json.dumps(["古籍修复师", "悬疑", "细腻"], ensure_ascii=False),
                    "StoryBridge 本地体验示范角色卡",
                    "注重环境光影、微表情与克制而富有张力的对白。",
                    "保持人物一贯的冷静与分寸感。",
                    avatar_rel,
                    json.dumps({"extensions": {"world": "雾港编年史"}}, ensure_ascii=False),
                    now,
                    now,
                ),
            )

            conn.execute(
                """
                INSERT OR IGNORE INTO presets (
                    id, account_id, name, system_prompt, style_guide, banned_words_json,
                    sampling_params_json, extra_json, version, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, '{}', 1, ?, ?)
                """,
                (
                    preset_id,
                    alice_id,
                    "电影镜头细腻文风",
                    "以第三人称有限视角叙事，重视感官细节与情绪留白。",
                    "多用具体动作、声音、温度与光线推进氛围；避免总结式心理旁白。",
                    json.dumps(["不禁", "一丝", "仿佛", "空气仿佛凝固"], ensure_ascii=False),
                    json.dumps({"temperature": 0.85, "top_p": 0.92}, ensure_ascii=False),
                    now,
                    now,
                ),
            )

            conn.execute(
                """
                INSERT OR IGNORE INTO scripts (
                    id, account_id, title, content, summary, bound_worldbook_ids_json,
                    bound_character_ids_json, bound_preset_id, version, created_at, updated_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?)
                """,
                (
                    script_id,
                    alice_id,
                    "雾港第七夜",
                    "# 第一幕 · 暴雨来客\n子夜钟声敲响，一名失忆旅人带着半张浸水的航海图闯入钟楼档案室。\n\n# 第二幕 · 失踪船号\n沈清秋辨认出图背暗纹，指向十年前在海雾中消失的“北辰号”。",
                    "子夜暴雨中，失忆旅人携残缺航海图闯入雾港钟楼，引出十年前失踪船只的秘密。",
                    json.dumps([wb_id], ensure_ascii=False),
                    json.dumps([char_id], ensure_ascii=False),
                    preset_id,
                    now,
                    now,
                ),
            )

            # Push starter assets to Alice's local ST directory and record bindings
            wb_full = load_worldbook_full(conn, alice_id, wb_id)
            char_full = load_character_full(conn, alice_id, char_id)
            preset_full = load_preset_full(conn, alice_id, preset_id)
            st_dir = cfg.st_data_root / st_handle
            if wb_full:
                wb_text = dump_world_info_json(wb_full)
                atomic_write_text(st_dir / "worlds" / "雾港编年史.json", wb_text)
                upsert_binding(conn, alice_id, "worldbook", wb_id, "sillytavern", "雾港编年史.json", 1, sha256_hex(wb_text))
            if char_full:
                png_bytes = embed_chara_into_png_bytes(make_default_avatar_png(char_id), char_full)
                atomic_write_bytes(cfg.avatar_dir / avatar_rel, png_bytes)
                atomic_write_bytes(st_dir / "characters" / "沈清秋.png", png_bytes)
                upsert_binding(conn, alice_id, "character", char_id, "sillytavern", "沈清秋.png", 1, sha256_hex(png_bytes))
            if preset_full:
                pr_text = json.dumps(preset_full, ensure_ascii=False, indent=2)
                atomic_write_text(st_dir / "presets" / "电影镜头细腻文风.json", pr_text)
                upsert_binding(conn, alice_id, "preset", preset_id, "sillytavern", "电影镜头细腻文风.json", 1, sha256_hex(pr_text))

    # Ensure a sample tavern chat exists for testing "Tavern -> Novel" polish workflow out of the box
    sample_chat = cfg.st_data_root / st_handle / "chats" / "沈清秋" / "2027-01-01@fogport_demo.jsonl"
    if not sample_chat.exists():
        chat_lines = [
            json.dumps({"chat_metadata": {"note": "StoryBridge local demo chat"}}, ensure_ascii=False),
            json.dumps(
                {"name": "旅人", "is_user": True, "mes": "外面的雾越来越浓了，这半张海图上的坐标，你真的见过吗？", "send_date": now},
                ensure_ascii=False,
            ),
            json.dumps(
                {
                    "name": "沈清秋",
                    "is_user": False,
                    "mes": "煤油灯焰微微晃了一下。她没有立刻回答，而是将残卷贴近灯罩，纸纤维间立刻浮出一条淡青色水印——那是北辰号当年专用的暗记。",
                    "send_date": now,
                },
                ensure_ascii=False,
            ),
        ]
        atomic_write_text(sample_chat, "\n".join(chat_lines))


def seed_local_demo_accounts(settings: Settings | None = None) -> list[dict[str, object]]:
    """Create 3 fixed local test accounts (alice/bob/carol) for local verification."""
    cfg = settings or Settings()
    cfg.ensure_dirs()
    db = Database(cfg.db_path)
    box = SecretBox(cfg.resolved_fernet_key())
    specs = [
        ("alice", "alice123", 1, "创作者一号 (Alice)", "sk-local-alice-token"),
        ("bob", "bob123", 2, "创作者二号 (Bob)", "sk-local-bob-token"),
        ("carol", "carol123", 3, "创作者三号 (Carol)", "sk-local-carol-token"),
    ]
    results = [
        provision_account(
            db,
            box,
            cfg,
            username=u,
            password=p,
            slot=s,
            display_name=d,
            st_handle=u,
            new_api_token=t,
        )
        for u, p, s, d, t in specs
    ]
    alice_rec = next((r for r in results if r["username"] == "alice"), None)
    if alice_rec:
        _seed_alice_starter_assets(db, cfg, str(alice_rec["id"]), str(alice_rec["st_handle"]))
    return results


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="StoryBridge account administration CLI (no public registration)")
    sub = parser.add_subparsers(dest="cmd", required=True)

    p_add = sub.add_parser("provision", help="Create or update a fixed slot (1..3) account")
    p_add.add_argument("--username", required=True)
    p_add.add_argument("--password", required=True)
    p_add.add_argument("--slot", type=int, choices=[1, 2, 3], required=True)
    p_add.add_argument("--display-name", default=None)
    p_add.add_argument("--st-handle", default=None)
    p_add.add_argument("--st-password", default=None)
    p_add.add_argument("--mumu-username", default=None)
    p_add.add_argument("--mumu-password", default=None)
    p_add.add_argument("--new-api-token", default="")

    sub.add_parser("seed-local", help="Initialize 3 local test accounts (alice/bob/carol)")

    args = parser.parse_args(argv)
    settings = Settings()
    settings.ensure_dirs()
    db = Database(settings.db_path)
    box = SecretBox(settings.resolved_fernet_key())

    if args.cmd == "seed-local":
        res = seed_local_demo_accounts(settings)
        for item in res:
            print(f"[{item['action']}] slot={item['slot']} username={item['username']} id={item['id']}")
        return 0

    if args.cmd == "provision":
        res = provision_account(
            db,
            box,
            settings,
            username=args.username,
            password=args.password,
            slot=args.slot,
            display_name=args.display_name,
            st_handle=args.st_handle,
            st_password=args.st_password,
            mumu_username=args.mumu_username,
            mumu_password=args.mumu_password,
            new_api_token=args.new_api_token,
        )
        print(f"[{res['action']}] slot={res['slot']} username={res['username']} id={res['id']}")
        return 0

    return 1


if __name__ == "__main__":
    sys.exit(main())
