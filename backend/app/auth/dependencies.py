"""Auth dependencies — session cookie based."""
from __future__ import annotations

import uuid as uuid_lib
from typing import Annotated

from fastapi import Depends, HTTPException, Request, status

from app.db.session import get_db
from app.models import User
from app.repositories import device_tokens as device_tokens_repo
from app.repositories import sessions as sessions_repo
from app.repositories import users as users_repo
from sqlalchemy.ext.asyncio import AsyncSession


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


async def _user_from_bearer(db: AsyncSession, raw: str) -> User:
    token = await device_tokens_repo.get_active(db, raw)
    if not token:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid device token")
    user = await users_repo.get_by_id(db, token.user_id)
    if not user:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="User not found")
    return user


async def _get_current_user(
    request: Request,
    db: AsyncSession = Depends(get_db),
) -> User:
    bearer = _bearer_token(request)
    if bearer is not None:
        return await _user_from_bearer(db, bearer)
    return await _user_from_session(request, db)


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


CurrentUser = Annotated[User, Depends(_get_current_user)]
# Browser-session only: for actions a device token must not perform (pairing new devices, revoking devices).
SessionUser = Annotated[User, Depends(_get_session_user)]
