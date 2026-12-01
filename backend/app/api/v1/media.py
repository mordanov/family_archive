"""Cross-folder media feeds for the TV: Recent (paged) and Random images (Photo frame)."""
from __future__ import annotations

from fastapi import APIRouter, Depends, Query
from sqlalchemy.ext.asyncio import AsyncSession

from app.auth.dependencies import AccessScope, Scope
from app.core.errors import BadRequest
from app.db.session import get_db
from app.repositories import files as files_repo
from app.schemas import FileOut, MediaPage
from app.utils import cursor as cursor_util

router = APIRouter()


def _root(scope: AccessScope) -> int | None:
    return scope.root_folder_id if scope.is_guest else None


@router.get("/recent", response_model=MediaPage)
async def recent_media(
    scope: Scope,
    cursor: str | None = Query(default=None),
    limit: int = Query(default=60, ge=1, le=200),
    db: AsyncSession = Depends(get_db),
):
    before = None
    if cursor:
        try:
            before = cursor_util.decode(cursor)
        except ValueError:
            raise BadRequest("Invalid cursor")
    rows = await files_repo.list_recent_media(db, limit=limit + 1, before=before, root_folder_id=_root(scope))
    page = rows[:limit]
    next_cursor = cursor_util.encode(page[-1].created_at, page[-1].id) if len(rows) > limit else None
    return MediaPage(files=[FileOut.model_validate(f) for f in page], next_cursor=next_cursor)


@router.get("/random", response_model=MediaPage)
async def random_media(
    scope: Scope,
    count: int = Query(default=50, ge=1, le=200),
    db: AsyncSession = Depends(get_db),
):
    rows = await files_repo.random_images(db, count=count, root_folder_id=_root(scope))
    return MediaPage(files=[FileOut.model_validate(f) for f in rows])
