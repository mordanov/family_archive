"""Auth dependencies — session cookie based."""
from __future__ import annotations

import uuid as uuid_lib
from dataclasses import dataclass
from typing import Annotated, Literal

from fastapi import Depends, HTTPException, Request, status

from app.core.errors import Forbidden, NotFound
from app.db.session import get_db
from app.models import User
from app.repositories import device_tokens as device_tokens_repo
from app.repositories import files as files_repo
from app.repositories import folders as folders_repo
from app.repositories import sessions as sessions_repo
from app.repositories import users as users_repo
from sqlalchemy.ext.asyncio import AsyncSession


@dataclass(frozen=True)
class AccessScope:
    """What the caller may see: family sees the whole archive, guest only the subtree under root_folder_id."""

    role: Literal["family", "guest"]
    root_folder_id: int

    @property
    def is_guest(self) -> bool:
        return self.role == "guest"


FAMILY_SCOPE = AccessScope("family", folders_repo.ROOT_ID)

# The only routes (full mounted paths, GET only) a guest token may call. Everything else is denied.
GUEST_ROUTES = frozenset({
    "/api/v1/auth/me",
    "/api/v1/folders/{folder_id}",
    "/api/v1/folders/{folder_id}/children",
    "/api/v1/files/{file_id}",
    "/api/v1/files/{file_id}/stream-url",
    "/api/v1/files/{file_id}/thumbnail",
    "/api/v1/files/{file_id}/poster",
    "/api/v1/files/{file_id}/meta",
    "/api/v1/files/{file_id}/pdf/info",
    "/api/v1/files/{file_id}/pdf/page/{page_num}",
    "/api/v1/media/recent",
    "/api/v1/media/random",
})


def _int_param(request: Request, name: str) -> int | None:
    try:
        return int(request.path_params[name])
    except (KeyError, ValueError):
        return None


async def _enforce_guest(request: Request, db: AsyncSession, scope: AccessScope) -> None:
    route = request.scope.get("route")
    if request.method != "GET" or getattr(route, "path_format", None) not in GUEST_ROUTES:
        raise Forbidden("Guest access is limited to the Guest folder")
    if "folder_id" in request.path_params:
        folder_id = _int_param(request, "folder_id")
        if folder_id is None or not await folders_repo.in_subtree(db, folder_id, scope.root_folder_id):
            raise NotFound("Folder not found")
    if "file_id" in request.path_params:
        file_id = _int_param(request, "file_id")
        folder_id = await files_repo.folder_id_of(db, file_id) if file_id is not None else None
        if folder_id is None or not await folders_repo.in_subtree(db, folder_id, scope.root_folder_id):
            raise NotFound("File not found")


def _bearer_token(request: Request) -> str | None:
    scheme, _, value = request.headers.get("Authorization", "").partition(" ")
    value = value.strip()
    return value if scheme.lower() == "bearer" and value else None


async def require_csrf(request: Request) -> None:
    # Browsers never attach Authorization automatically, so Bearer requests are not CSRF-able.
    if _bearer_token(request) is not None:
        return
    if request.headers.get("X-Requested-With") != "fetch":
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="CSRF check failed")


async def _user_from_bearer(request: Request, db: AsyncSession, raw: str) -> User:
    token = await device_tokens_repo.get_active(db, raw)
    if not token:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid device token")
    user = await users_repo.get_by_id(db, token.user_id)
    if not user:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="User not found")
    if token.role == "family":
        request.state.access_scope = FAMILY_SCOPE
        return user
    scope = AccessScope("guest", token.root_folder_id)
    await _enforce_guest(request, db, scope)
    request.state.access_scope = scope
    return user


async def _get_current_user(
    request: Request,
    db: AsyncSession = Depends(get_db),
) -> User:
    bearer = _bearer_token(request)
    if bearer is not None:
        return await _user_from_bearer(request, db, bearer)
    user = await _user_from_session(request, db)
    request.state.access_scope = FAMILY_SCOPE
    return user


async def _get_session_user(
    request: Request,
    db: AsyncSession = Depends(get_db),
) -> User:
    if _bearer_token(request) is not None:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Session login required")
    return await _user_from_session(request, db)


async def _user_from_session(request: Request, db: AsyncSession) -> User:
    raw = request.cookies.get("session_id")
    if not raw:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Not authenticated")
    try:
        session_id = uuid_lib.UUID(raw)
    except ValueError:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid session")

    session = await sessions_repo.get_valid(db, session_id)
    if not session:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Session expired")

    user = await users_repo.get_by_id(db, session.user_id)
    if not user:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="User not found")
    return user


async def _get_access_scope(request: Request, user: User = Depends(_get_current_user)) -> AccessScope:
    return request.state.access_scope


CurrentUser = Annotated[User, Depends(_get_current_user)]
# Scope of the authenticated caller (implies CurrentUser); endpoints use it to filter what a guest sees.
Scope = Annotated[AccessScope, Depends(_get_access_scope)]
# Browser-session only: for actions a device token must not perform (pairing new devices, revoking devices).
SessionUser = Annotated[User, Depends(_get_session_user)]
