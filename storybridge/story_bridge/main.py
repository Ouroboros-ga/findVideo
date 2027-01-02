from __future__ import annotations

from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import HTMLResponse

from .config import Settings
from .console_page import LOCAL_CONSOLE_HTML
from .crypto import SecretBox, TokenManager
from .db import Database
from .deps import AppServices
from .routers import assets, auth, models, providers, proxy, sync_routes, workflows
from .sync import SyncEngine
from .upstreams import UpstreamClients


def create_app(
    settings: Settings | None = None,
    clients: UpstreamClients | None = None,
) -> FastAPI:
    cfg = settings or Settings()
    cfg.ensure_dirs()

    db = Database(cfg.db_path)
    secret_box = SecretBox(cfg.resolved_fernet_key())
    token_mgr = TokenManager(
        jwt_secret=cfg.jwt_secret,
        slot_cookie_secret=cfg.slot_cookie_secret,
        access_ttl=cfg.access_token_ttl_seconds,
        refresh_ttl=cfg.refresh_token_ttl_seconds,
        slot_cookie_ttl=cfg.slot_cookie_ttl_seconds,
    )
    upstream_clients = clients or UpstreamClients.from_settings(cfg)
    sync_engine = SyncEngine(cfg, db, upstream_clients)

    docs_url = None if cfg.disable_docs else "/docs"
    redoc_url = None if cfg.disable_docs else "/redoc"
    openapi_url = None if cfg.disable_docs else "/openapi.json"

    app = FastAPI(
        title="StoryBridge",
        version="0.1.0",
        description="小说工坊 (MuMuAINovel) + NativeTavern (SillyTavern) 跨端资产枢纽与模型配置中心",
        docs_url=docs_url,
        redoc_url=redoc_url,
        openapi_url=openapi_url,
    )
    app.state.services = AppServices(
        settings=cfg,
        db=db,
        secrets=secret_box,
        tokens=token_mgr,
        clients=upstream_clients,
        sync=sync_engine,
    )

    app.add_middleware(
        CORSMiddleware,
        allow_origins=["*"],
        allow_credentials=True,
        allow_methods=["*"],
        allow_headers=["*"],
    )

    @app.get("/", response_class=HTMLResponse, include_in_schema=False)
    async def local_console() -> HTMLResponse:
        return HTMLResponse(
            LOCAL_CONSOLE_HTML,
            headers={
                "Cache-Control": "no-store",
                "X-Content-Type-Options": "nosniff",
                "X-Frame-Options": "DENY",
                "Referrer-Policy": "no-referrer",
            },
        )

    @app.get("/health")
    async def health() -> dict[str, str]:
        return {"status": "ok", "service": "story-bridge"}

    app.include_router(auth.router)
    app.include_router(models.router)
    app.include_router(providers.router)
    app.include_router(assets.router)
    app.include_router(sync_routes.router)
    app.include_router(workflows.router)
    app.include_router(proxy.router)

    return app


app = create_app()
