from __future__ import annotations

from typing import Any

from fastapi import APIRouter, Depends, HTTPException, status

from ..db import utcnow_iso
from ..deps import AppServices, get_current_account, get_services
from ..llm_gateway import collect_account_models, list_account_provider_rows
from ..models import ModelItem, ModelListResponse, ModelPreferencesIn, ModelPreferencesOut

router = APIRouter(tags=["models"])


@router.get("/api/models", response_model=ModelListResponse)
async def list_available_models(
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> ModelListResponse:
    # 1. Prefer user-configured LLM providers in StoryBridge Panel (Scheme A)
    provider_items = collect_account_models(services.db, account["id"])
    has_any_provider = bool(list_account_provider_rows(services.db, account["id"], only_enabled=False))

    token = services.secrets.decrypt(account["new_api_token_enc"])
    if provider_items or (has_any_provider and not token):
        return ModelListResponse(models=provider_items)

    # 2. Fallback to new-api if account has a configured new-api token
    if not token:
        return ModelListResponse(models=[])

    try:
        raw_models = await services.clients.new_api.list_models(token)
    except Exception as exc:
        raise HTTPException(
            status_code=status.HTTP_502_BAD_GATEWAY,
            detail=f"Failed to query new-api models: {exc}",
        ) from exc

    items = [
        ModelItem(id=str(m.get("id", "")), owned_by=str(m.get("owned_by", "")))
        for m in raw_models
        if m.get("id")
    ]
    return ModelListResponse(models=items)


@router.get("/api/preferences/models", response_model=ModelPreferencesOut)
async def get_model_preferences(
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> ModelPreferencesOut:
    with services.db.session() as conn:
        row = conn.execute(
            "SELECT * FROM model_preferences WHERE account_id = ?",
            (account["id"],),
        ).fetchone()
    if not row:
        return ModelPreferencesOut(account_id=account["id"])
    return ModelPreferencesOut(
        account_id=row["account_id"],
        planning_model=row["planning_model"],
        writing_model=row["writing_model"],
        roleplay_model=row["roleplay_model"],
        embedding_model=row["embedding_model"],
        updated_at=row["updated_at"],
    )


@router.put("/api/preferences/models", response_model=ModelPreferencesOut)
async def update_model_preferences(
    body: ModelPreferencesIn,
    account: dict[str, Any] = Depends(get_current_account),
    services: AppServices = Depends(get_services),
) -> ModelPreferencesOut:
    now = utcnow_iso()
    with services.db.session() as conn:
        conn.execute(
            """
            INSERT INTO model_preferences (
                account_id, planning_model, writing_model, roleplay_model, embedding_model, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?)
            ON CONFLICT(account_id) DO UPDATE SET
                planning_model = excluded.planning_model,
                writing_model = excluded.writing_model,
                roleplay_model = excluded.roleplay_model,
                embedding_model = excluded.embedding_model,
                updated_at = excluded.updated_at
            """,
            (
                account["id"],
                body.planning_model,
                body.writing_model,
                body.roleplay_model,
                body.embedding_model,
                now,
            ),
        )
    return ModelPreferencesOut(
        account_id=account["id"],
        planning_model=body.planning_model,
        writing_model=body.writing_model,
        roleplay_model=body.roleplay_model,
        embedding_model=body.embedding_model,
        updated_at=now,
    )
