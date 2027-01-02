"""Local mock upstream servers (SillyTavern, 3x MuMuAINovel slots, new-api) for local dev & E2E verification."""

from __future__ import annotations

import asyncio
import json
import secrets
import uuid
from datetime import datetime, timezone
from typing import Any

import uvicorn
from fastapi import FastAPI, Header, HTTPException, Request, Response
from fastapi.responses import HTMLResponse


def _now_iso() -> str:
    return datetime.now(timezone.utc).isoformat(timespec="seconds")


def create_mock_sillytavern_app() -> FastAPI:
    app = FastAPI(title="Mock SillyTavern")
    csrf_tokens: set[str] = set()
    sessions: dict[str, str] = {}

    @app.get("/csrf-token")
    async def get_csrf() -> dict[str, str]:
        tok = secrets.token_hex(16)
        csrf_tokens.add(tok)
        return {"token": tok}

    @app.post("/api/users/login")
    async def login(request: Request, response: Response) -> dict[str, Any]:
        csrf = request.headers.get("X-CSRF-Token", "")
        if csrf not in csrf_tokens:
            raise HTTPException(status_code=403, detail="Invalid CSRF token")
        body = await request.json()
        handle = str(body.get("handle", ""))
        password = str(body.get("password", ""))
        if not handle or not password:
            raise HTTPException(status_code=401, detail="Missing credentials")
        sid = f"st-sess-{handle}-{secrets.token_hex(8)}"
        sessions[sid] = handle
        response.set_cookie("st_session", sid, httponly=True, samesite="lax", path="/")
        return {"handle": handle, "ok": True}

    @app.get("/", response_class=HTMLResponse)
    async def index(request: Request) -> str:
        sid = request.cookies.get("st_session", "")
        handle = sessions.get(sid, "未登录")
        badge_color = "#e58db5" if handle != "未登录" else "#888"
        return f"""
        <!doctype html>
        <html lang="zh-CN"><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>
        <title>NativeTavern · 本地工作台</title>
        <style>
          body{{margin:0;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',sans-serif;background:#140f18;color:#f5effa;padding:24px;line-height:1.6}}
          .card{{max-width:680px;margin:0 auto;background:#1f1626;border:1px solid #382847;border-radius:16px;padding:24px;box-shadow:0 12px 32px rgba(0,0,0,.35)}}
          .pill{{display:inline-block;padding:4px 12px;border-radius:999px;background:{badge_color};color:#1d0d17;font-weight:600;font-size:13px}}
          .box{{margin-top:16px;padding:14px;background:#281c33;border-radius:12px}}
          input[type=file]{{margin-top:8px;color:#e8dcf2}}
        </style></head>
        <body>
          <div class="card">
            <span class="pill">SillyTavern 本地模拟会话：{handle}</span>
            <h1 style="margin:14px 0 6px;font-size:22px">NativeTavern · 角色互动工作台</h1>
            <p style="color:#c8b7d6;margin-top:0">SSO 同源 Cookie 已透传。你在「共享资产库」编辑的世界书、角色卡与预设均会自动原子写入当前账号目录。</p>
            <div class="box">
              <strong>文件上传通道验证（PNG 角色卡 / JSON 世界书）：</strong><br/>
              <input type="file" accept=".png,.json,image/png,application/json" multiple />
            </div>
          </div>
        </body></html>
        """

    return app


def create_mock_mumu_app(slot: int) -> FastAPI:
    app = FastAPI(title=f"Mock MuMuAINovel Slot {slot}")
    projects: dict[str, dict[str, Any]] = {
        f"slot{slot}-demo-proj": {
            "id": f"slot{slot}-demo-proj",
            "title": f"槽位{slot}示范长篇《星海微光》",
            "summary": "用于本地测试与离线阅读器验证的示例小说项目。",
            "status": "writing",
            "updated_at": _now_iso(),
            "world_settings": [
                {
                    "id": f"mumu-wb-{slot}-1",
                    "name": f"星海纪年设定（槽位{slot}）",
                    "description": "在小说推演中演化出的最新设定",
                    "entries": [
                        {"uid": 0, "comment": "折跃炉", "content": "依赖星核晶石维持跃迁稳定性。", "keys": ["折跃炉", "星核"]}
                    ],
                }
            ],
            "characters": [
                {
                    "id": f"mumu-char-{slot}-1",
                    "name": f"林岚（槽位{slot}）",
                    "description": "冷静克制的星舰领航员，左腕戴着旧怀表。",
                    "personality": "理性、内敛、重诺",
                    "scenario": "深空哨站夜班值守",
                }
            ],
            "chapters": [
                {
                    "id": f"slot{slot}-ch-1",
                    "chapter_number": 1,
                    "title": "第一章 雨夜启航",
                    "outline": "林岚在暴雨中的港区收到神秘加密信标，决定提前启航。",
                    "content": "雨点砸在穹顶玻璃上，发出沉闷的节拍。林岚低头看了一眼怀表，指针正停在午夜前三分。",
                    "updated_at": _now_iso(),
                }
            ],
            "synced_worldbooks": [],
            "synced_characters": [],
            "synced_presets": [],
        }
    }

    @app.get("/", response_class=HTMLResponse)
    async def home(request: Request) -> str:
        acct = request.headers.get("X-StoryBridge-Account", "unknown")
        proj_cards = "".join(
            f"<div class='proj'><div class='pt'>{p['title']}</div>"
            f"<div class='meta'>状态：{p['status']} · 章节：{len(p['chapters'])} · 已同步设定：{len(p['synced_worldbooks'])} 世界书 / {len(p['synced_characters'])} 角色</div>"
            f"<div class='sum'>{p['summary']}</div></div>"
            for p in projects.values()
        )
        return f"""
        <!doctype html>
        <html lang="zh-CN"><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>
        <title>小说工坊 · 槽位 {slot}</title>
        <style>
          body{{margin:0;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',sans-serif;background:#0f141e;color:#eef3fb;padding:24px;line-height:1.6}}
          .card{{max-width:720px;margin:0 auto;background:#171f2e;border:1px solid #2a3750;border-radius:16px;padding:24px}}
          .pill{{display:inline-block;padding:4px 12px;border-radius:999px;background:#f5c469;color:#1a2233;font-weight:700;font-size:13px}}
          .proj{{margin-top:12px;padding:14px;background:#202b40;border-radius:12px;border:1px solid #30405e}}
          .pt{{font-weight:600;font-size:16px;color:#f5c469}}
          .meta{{font-size:12px;color:#9eb3d4;margin:4px 0}}
          .sum{{font-size:13px;color:#d6e1f2}}
        </style></head>
        <body>
          <div class="card">
            <span class="pill">MuMuAINovel 隔离槽位 #{slot}</span>
            <h1 style="margin:14px 0 6px;font-size:22px">小说工坊 · 长篇创作工作台</h1>
            <p style="color:#9eb3d4;margin-top:0">当前路由账号：<code>{acct}</code>（严格槽位 Cookie 物理隔离）</p>
            {proj_cards}
            <div style="margin-top:16px;padding:12px;background:#1d273b;border-radius:10px">
              <strong>剧本 / 资料上传通道验证：</strong><br/>
              <input type="file" accept=".txt,.md,.json" multiple style="margin-top:6px;color:#eef3fb" />
            </div>
          </div>
        </body></html>
        """

    @app.get("/api/slot-info")
    async def slot_info(request: Request) -> dict[str, Any]:
        return {
            "slot": slot,
            "account": request.headers.get("X-StoryBridge-Account", ""),
            "project_count": len(projects),
        }

    @app.get("/api/projects")
    async def list_projects() -> list[dict[str, Any]]:
        return [
            {
                "id": p["id"],
                "title": p["title"],
                "summary": p["summary"],
                "status": p["status"],
                "chapter_count": len(p["chapters"]),
                "updated_at": p["updated_at"],
            }
            for p in projects.values()
        ]

    @app.post("/api/projects")
    async def create_project(request: Request) -> dict[str, Any]:
        body = await request.json()
        pid = f"slot{slot}-proj-{uuid.uuid4().hex[:6]}"
        projects[pid] = {
            "id": pid,
            "title": body.get("title", "未命名小说"),
            "summary": body.get("summary", ""),
            "status": "planning",
            "updated_at": _now_iso(),
            "world_settings": list(body.get("worldbooks") or []),
            "characters": list(body.get("characters") or []),
            "chapters": [
                {
                    "id": f"{pid}-ch-1",
                    "chapter_number": 1,
                    "title": "第一章 序幕",
                    "outline": str(body.get("script_content", ""))[:200],
                    "content": "",
                    "updated_at": _now_iso(),
                }
            ],
            "synced_worldbooks": [],
            "synced_characters": [],
            "synced_presets": [],
        }
        return {"id": pid, "title": projects[pid]["title"], "status": "planning"}

    @app.put("/api/projects/{project_id}/worldbook")
    async def sync_wb(project_id: str, request: Request) -> dict[str, Any]:
        if project_id not in projects:
            raise HTTPException(status_code=404, detail="Project not found")
        wb = await request.json()
        projects[project_id]["synced_worldbooks"].append(wb)
        return {"ok": True, "project_id": project_id, "worldbook_id": wb.get("id")}

    @app.put("/api/projects/{project_id}/characters")
    async def sync_char(project_id: str, request: Request) -> dict[str, Any]:
        if project_id not in projects:
            raise HTTPException(status_code=404, detail="Project not found")
        ch = await request.json()
        projects[project_id]["synced_characters"].append(ch)
        return {"ok": True, "project_id": project_id, "character_id": ch.get("id")}

    @app.put("/api/projects/{project_id}/preset")
    async def sync_preset(project_id: str, request: Request) -> dict[str, Any]:
        if project_id not in projects:
            raise HTTPException(status_code=404, detail="Project not found")
        pr = await request.json()
        projects[project_id]["synced_presets"].append(pr)
        return {"ok": True, "project_id": project_id, "preset_id": pr.get("id")}

    @app.post("/api/projects/{project_id}/outline/generate")
    async def trigger_outline(project_id: str, request: Request) -> dict[str, Any]:
        if project_id not in projects:
            raise HTTPException(status_code=404, detail="Project not found")
        projects[project_id]["status"] = "outline_ready"
        return {"task_id": f"outline-{project_id}", "status": "outline_ready"}

    @app.get("/api/projects/{project_id}/entities")
    async def get_entities(project_id: str) -> dict[str, Any]:
        if project_id not in projects:
            raise HTTPException(status_code=404, detail="Project not found")
        p = projects[project_id]
        return {"characters": p["characters"], "world_settings": p["world_settings"]}

    @app.get("/api/projects/{project_id}/chapters")
    async def list_chapters(project_id: str) -> list[dict[str, Any]]:
        if project_id not in projects:
            raise HTTPException(status_code=404, detail="Project not found")
        return projects[project_id]["chapters"]

    @app.get("/api/projects/{project_id}/chapters/{chapter_id}/context")
    async def chapter_context(project_id: str, chapter_id: str) -> dict[str, Any]:
        if project_id not in projects:
            raise HTTPException(status_code=404, detail="Project not found")
        p = projects[project_id]
        ch = next((c for c in p["chapters"] if c["id"] == chapter_id), None)
        if not ch:
            raise HTTPException(status_code=404, detail="Chapter not found")
        world_entries = []
        for ws in p["world_settings"]:
            world_entries.extend(ws.get("entries") or [])
        return {
            "project_id": project_id,
            "project_title": p["title"],
            "chapter_id": chapter_id,
            "chapter_title": ch["title"],
            "outline": ch["outline"],
            "prior_summary": p["summary"],
            "world_entries": world_entries,
            "characters": p["characters"],
            "opening_line": ch["content"][:200] if ch["content"] else "",
        }

    @app.post("/api/projects/{project_id}/chapters/{chapter_id}/writeback")
    async def writeback(project_id: str, chapter_id: str, request: Request) -> dict[str, Any]:
        if project_id not in projects:
            raise HTTPException(status_code=404, detail="Project not found")
        p = projects[project_id]
        ch = next((c for c in p["chapters"] if c["id"] == chapter_id), None)
        if not ch:
            raise HTTPException(status_code=404, detail="Chapter not found")
        body = await request.json()
        content = str(body.get("content") or "")
        mode = str(body.get("mode") or "append")
        if mode == "replace":
            ch["content"] = content
        else:
            ch["content"] = f"{ch['content']}\n\n{content}".strip() if ch["content"] else content
        ch["updated_at"] = _now_iso()
        return {"id": ch["id"], "title": ch["title"], "content": ch["content"], "mode": mode}

    return app


def create_mock_new_api_app() -> FastAPI:
    app = FastAPI(title="Mock new-api")
    models = [
        {"id": "deepseek-chat", "object": "model", "owned_by": "deepseek"},
        {"id": "deepseek-reasoner", "object": "model", "owned_by": "deepseek"},
        {"id": "claude-3-7-sonnet", "object": "model", "owned_by": "anthropic"},
        {"id": "gemini-2.5-pro", "object": "model", "owned_by": "google"},
        {"id": "text-embedding-3-large", "object": "model", "owned_by": "openai"},
    ]

    @app.get("/v1/models")
    async def list_models(authorization: str | None = Header(default=None)) -> dict[str, Any]:
        if not authorization or not authorization.startswith("Bearer "):
            raise HTTPException(status_code=401, detail="Missing new-api Bearer token")
        return {"object": "list", "data": models}

    @app.post("/v1/chat/completions")
    async def completions(request: Request, authorization: str | None = Header(default=None)) -> dict[str, Any]:
        if not authorization or not authorization.startswith("Bearer "):
            raise HTTPException(status_code=401, detail="Missing new-api Bearer token")
        body = await request.json()
        model = body.get("model", "deepseek-chat")
        user_msg = ""
        for m in body.get("messages") or []:
            if m.get("role") == "user":
                user_msg = str(m.get("content", ""))
        polished = (
            f"夜色渐沉，灯光在窗棂上投下柔和的影。（本地模拟 {model} 润色输出）\n"
            f"他们之间的每一句试探都像落在水面上的细雨，漾开克制而绵长的波纹。\n"
            f"【取材摘录】{user_msg[-180:]}"
        )
        return {
            "id": f"chatcmpl-{uuid.uuid4().hex[:8]}",
            "object": "chat.completion",
            "model": model,
            "choices": [{"index": 0, "message": {"role": "assistant", "content": polished}, "finish_reason": "stop"}],
        }

    return app


async def run_all_local_stubs() -> None:
    servers = [
        uvicorn.Server(uvicorn.Config(create_mock_sillytavern_app(), host="127.0.0.1", port=18001, log_level="warning")),
        uvicorn.Server(uvicorn.Config(create_mock_mumu_app(1), host="127.0.0.1", port=18101, log_level="warning")),
        uvicorn.Server(uvicorn.Config(create_mock_mumu_app(2), host="127.0.0.1", port=18102, log_level="warning")),
        uvicorn.Server(uvicorn.Config(create_mock_mumu_app(3), host="127.0.0.1", port=18103, log_level="warning")),
        uvicorn.Server(uvicorn.Config(create_mock_new_api_app(), host="127.0.0.1", port=18200, log_level="warning")),
    ]
    print("Local mock upstreams running:")
    print("  SillyTavern : http://127.0.0.1:18001")
    print("  MuMu Slot 1 : http://127.0.0.1:18101")
    print("  MuMu Slot 2 : http://127.0.0.1:18102")
    print("  MuMu Slot 3 : http://127.0.0.1:18103")
    print("  new-api     : http://127.0.0.1:18200")
    await asyncio.gather(*(s.serve() for s in servers))


if __name__ == "__main__":
    asyncio.run(run_all_local_stubs())
