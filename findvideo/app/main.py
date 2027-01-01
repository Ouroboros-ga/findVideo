"""FastAPI entrypoint for 拾光 · FindVideo."""

from __future__ import annotations

import shutil
from pathlib import Path

import httpx
from fastapi import Depends, FastAPI, HTTPException, Request, Response, status
from fastapi.responses import FileResponse, JSONResponse
from fastapi.staticfiles import StaticFiles

from app.auth import (
    LoginRateLimiter,
    clear_session_cookie,
    get_client_ip,
    get_settings_dep,
    is_authenticated,
    require_auth,
    set_session_cookie,
    verify_password,
)
from app.config import Settings
from app.downloader import stream_batch_zip, stream_direct_resource, stream_ytdlp_resource
from app.models import (
    BatchDownloadRequest,
    LoginRequest,
    ParseRequest,
    ParseResult,
    SettingsUpdateRequest,
)
from app.parsers import parse_media
from app.parsers.base import ParseError
from app.token_store import TokenStore

STATIC_DIR = Path(__file__).resolve().parent / "static"


def create_app(settings: Settings | None = None) -> FastAPI:
    app = FastAPI(title="拾光 · FindVideo", version="0.1.0")
    app.state.settings = settings or Settings()
    app.state.token_store = TokenStore()
    app.state.rate_limiter = LoginRateLimiter()

    STATIC_DIR.mkdir(parents=True, exist_ok=True)
    app.mount("/static", StaticFiles(directory=str(STATIC_DIR)), name="static")

    @app.get("/", include_in_schema=False)
    async def index() -> FileResponse:
        return FileResponse(
            STATIC_DIR / "index.html",
            headers={"Cache-Control": "no-store"},
        )

    @app.get("/api/health")
    async def health() -> dict[str, object]:
        return {
            "status": "ok",
            "ffmpeg": bool(shutil.which("ffmpeg")),
        }

    @app.get("/api/auth/status")
    async def auth_status(
        request: Request,
        cfg: Settings = Depends(get_settings_dep),
    ) -> dict[str, bool]:
        return {"authenticated": is_authenticated(request, cfg)}

    @app.post("/api/auth/login")
    async def login(
        payload: LoginRequest,
        request: Request,
        response: Response,
        cfg: Settings = Depends(get_settings_dep),
    ) -> dict[str, bool]:
        limiter: LoginRateLimiter = request.app.state.rate_limiter
        client_ip = get_client_ip(request)
        if limiter.is_blocked(client_ip):
            raise HTTPException(
                status_code=status.HTTP_429_TOO_MANY_REQUESTS,
                detail="尝试次数过多，请 5 分钟后再试。",
            )

        if not verify_password(payload.password, cfg.app_password):
            limiter.record_failure(client_ip)
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="访问密码不正确。",
            )

        limiter.reset(client_ip)
        set_session_cookie(response, request, cfg)
        return {"authenticated": True}

    @app.post("/api/auth/logout")
    async def logout(response: Response) -> dict[str, bool]:
        clear_session_cookie(response)
        return {"authenticated": False}

    @app.post("/api/parse", response_model=ParseResult, dependencies=[Depends(require_auth)])
    async def parse_endpoint(
        payload: ParseRequest,
        request: Request,
        cfg: Settings = Depends(get_settings_dep),
    ) -> ParseResult:
        store: TokenStore = request.app.state.token_store
        try:
            return await parse_media(payload.text, cfg, store)
        except ValueError as exc:
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc
        except ParseError as exc:
            raise HTTPException(status_code=exc.status_code, detail=exc.message) from exc
        except httpx.HTTPError as exc:
            raise HTTPException(
                status_code=status.HTTP_502_BAD_GATEWAY,
                detail=f"请求目标平台网络异常：{exc}",
            ) from exc

    @app.get("/api/media/{token}", dependencies=[Depends(require_auth)])
    async def preview_media(
        token: str,
        request: Request,
        cfg: Settings = Depends(get_settings_dep),
    ):
        store: TokenStore = request.app.state.token_store
        resource = store.get(token)
        if resource is None:
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="媒体令牌已过期或不存在，请重新解析。")
        if resource.ytdlp_url and not resource.url.startswith("http"):
            return await stream_ytdlp_resource(resource, cfg)
        return await stream_direct_resource(
            resource,
            cfg,
            inline=True,
            range_header=request.headers.get("range"),
        )

    @app.get("/api/download/{token}", dependencies=[Depends(require_auth)])
    async def download_media(
        token: str,
        request: Request,
        cfg: Settings = Depends(get_settings_dep),
    ):
        store: TokenStore = request.app.state.token_store
        resource = store.get(token)
        if resource is None:
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="下载令牌已过期或不存在，请重新解析。")
        if resource.ytdlp_url:
            return await stream_ytdlp_resource(resource, cfg)
        return await stream_direct_resource(
            resource,
            cfg,
            inline=False,
            range_header=request.headers.get("range"),
        )

    @app.post("/api/download/batch", dependencies=[Depends(require_auth)])
    async def batch_download(
        payload: BatchDownloadRequest,
        request: Request,
        cfg: Settings = Depends(get_settings_dep),
    ):
        store: TokenStore = request.app.state.token_store
        resources = store.get_many(payload.tokens)
        if not resources:
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="所选媒体令牌均已失效，请重新解析。")
        return await stream_batch_zip(resources, payload.archive_name or "findvideo_bundle", cfg)

    @app.get("/api/settings", dependencies=[Depends(require_auth)])
    async def get_settings(cfg: Settings = Depends(get_settings_dep)) -> dict:
        return cfg.public_summary()

    @app.put("/api/settings", dependencies=[Depends(require_auth)])
    async def update_settings(
        payload: SettingsUpdateRequest,
        cfg: Settings = Depends(get_settings_dep),
    ) -> dict:
        cfg.save_runtime_overrides(payload.model_dump(exclude_none=True))
        return cfg.public_summary()

    @app.exception_handler(Exception)
    async def unhandled_exception_handler(_request: Request, exc: Exception) -> JSONResponse:
        return JSONResponse(
            status_code=status.HTTP_500_INTERNAL_SERVER_ERROR,
            content={"detail": f"服务器内部错误：{exc}"},
        )

    return app


app = create_app()
