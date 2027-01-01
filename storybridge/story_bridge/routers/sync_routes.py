from __future__ import annotations

from typing import Any

import httpx
from fastapi import APIRouter, Depends, HTTPException, status

from ..db import utcnow_iso
from ..deps import AppServices, get_current_account, get_services
from ..models import (
    NovelChapterOut,
    NovelProjectOut,
    OfflineNovelBundleOut,
    SyncDiffItem,
    SyncPullRequest,
    SyncPullResponse,
    SyncPullResultItem,
    SyncScanResponse,
)

router = APIRouter(tags=["sync"])


@router.post("/api/sync/sillytavern/scan", response_model=SyncScanResponse)
async def scan_sillytavern(
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> SyncScanResponse:
    raw_items = services.sync.scan_sillytavern(account)
    return SyncScanResponse(source="sillytavern", items=[SyncDiffItem(**i) for i in raw_items])


@router.post("/api/sync/sillytavern/pull", response_model=SyncPullResponse)
async def pull_sillytavern(
    body: SyncPullRequest,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> SyncPullResponse:
    pulled = services.sync.pull_from_sillytavern(account, body.item_keys)
    return SyncPullResponse(pulled=[SyncPullResultItem(**p) for p in pulled])


@router.get("/api/novel/projects", response_model=list[NovelProjectOut])
async def list_novel_projects(
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> list[NovelProjectOut]:
    try:
        projects = await services.clients.mumu.list_projects(account["slot"])
    except Exception as exc:
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail=f"Failed to list MuMuAINovel projects: {exc}",
        ) from exc

    return [
        NovelProjectOut(
            id=str(p.get("id", "")),
            title=str(p.get("title", "")),
            summary=str(p.get("summary", "")),
            status=str(p.get("status", "")),
            chapter_count=int(p.get("chapter_count", 0) or 0),
            updated_at=str(p.get("updated_at", "")),
        )
        for p in projects
    ]


@router.get("/api/novel/projects/{project_id}/chapters", response_model=list[NovelChapterOut])
async def list_novel_project_chapters(
    project_id: str,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> list[NovelChapterOut]:
    try:
        raw_chapters = await services.clients.mumu.list_chapters(account["slot"], project_id)
    except httpx.HTTPStatusError as exc:
        if exc.response.status_code == 404:
            raise HTTPException(status_code=404, detail=f"Novel project {project_id} not found") from exc
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail=f"Failed to list chapters for project {project_id}: {exc}",
        ) from exc
    except Exception as exc:
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail=f"Failed to list chapters for project {project_id}: {exc}",
        ) from exc

    return [
        NovelChapterOut(
            id=str(ch.get("id", f"{project_id}-ch-{idx}")),
            project_id=project_id,
            chapter_number=int(ch.get("chapter_number", idx) or idx),
            title=str(ch.get("title", f"第{idx}章")),
            outline=str(ch.get("outline", "")),
            content=str(ch.get("content", "")),
            updated_at=str(ch.get("updated_at", "")),
        )
        for idx, ch in enumerate(raw_chapters, start=1)
    ]


@router.post("/api/sync/mumu/{project_id}/scan", response_model=SyncScanResponse)
async def scan_mumu_project(
    project_id: str,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> SyncScanResponse:
    try:
        raw_items = await services.sync.scan_mumu_project(account, project_id)
    except Exception as exc:
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail=f"Failed to scan MuMuAINovel project {project_id}: {exc}",
        ) from exc
    return SyncScanResponse(source=f"mumu:{project_id}", items=[SyncDiffItem(**i) for i in raw_items])


@router.post("/api/sync/mumu/{project_id}/pull", response_model=SyncPullResponse)
async def pull_mumu_project(
    project_id: str,
    body: SyncPullRequest,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> SyncPullResponse:
    try:
        pulled = await services.sync.pull_from_mumu_project(account, project_id, body.item_keys)
    except Exception as exc:
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail=f"Failed to pull MuMuAINovel project {project_id}: {exc}",
        ) from exc
    return SyncPullResponse(pulled=[SyncPullResultItem(**p) for p in pulled])


@router.get("/api/novel/offline-bundle", response_model=OfflineNovelBundleOut)
async def get_novel_offline_bundle(
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> OfflineNovelBundleOut:
    try:
        raw_projects = await services.clients.mumu.list_projects(account["slot"])
    except Exception as exc:
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail=f"Failed to fetch MuMuAINovel offline bundle: {exc}",
        ) from exc

    projects: list[NovelProjectOut] = []
    chapters: list[NovelChapterOut] = []
    for p in raw_projects:
        pid = str(p.get("id", ""))
        raw_chapters = await services.clients.mumu.list_chapters(account["slot"], pid)
        projects.append(
            NovelProjectOut(
                id=pid,
                title=str(p.get("title", "")),
                summary=str(p.get("summary", "")),
                status=str(p.get("status", "")),
                chapter_count=len(raw_chapters),
                updated_at=str(p.get("updated_at", "")),
            )
        )
        for idx, ch in enumerate(raw_chapters, start=1):
            chapters.append(
                NovelChapterOut(
                    id=str(ch.get("id", f"{pid}-ch-{idx}")),
                    project_id=pid,
                    chapter_number=int(ch.get("chapter_number", idx) or idx),
                    title=str(ch.get("title", f"第{idx}章")),
                    outline=str(ch.get("outline", "")),
                    content=str(ch.get("content", "")),
                    updated_at=str(ch.get("updated_at", "")),
                )
            )

    return OfflineNovelBundleOut(
        account_id=account["id"],
        generated_at=utcnow_iso(),
        projects=projects,
        chapters=chapters,
    )
