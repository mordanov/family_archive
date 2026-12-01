from __future__ import annotations

from fastapi import APIRouter, Depends, HTTPException, Request, Response, status
from pydantic import BaseModel
from sqlalchemy.ext.asyncio import AsyncSession

from app.auth.dependencies import CurrentUser, require_csrf
from app.auth.password import verify_password
from app.core.config import settings
from app.db.session import get_db
from app.repositories import audit as audit_repo
from app.repositories import device_tokens as device_tokens_repo
from app.repositories import sessions as sessions_repo
from app.repositories import users as users_repo
from app.schemas import DeviceTokenCreate, DeviceTokenCreated, DeviceTokenOut
from app.utils.ratelimit import RateLimiter

router = APIRouter()

_login_limiter = RateLimiter(settings.MAX_LOGIN_ATTEMPTS_PER_15MIN, 900)


def _ip(r: Request) -> str | None:
    return r.client.host if r.client else None


class LoginRequest(BaseModel):
    username: str
    password: str


@router.post("/login", status_code=status.HTTP_204_NO_CONTENT, dependencies=[Depends(require_csrf)])
async def login(payload: LoginRequest, request: Request, response: Response, db: AsyncSession = Depends(get_db)):
    _login_limiter.check(f"login:{_ip(request)}")
    user = await users_repo.get_by_username(db, payload.username)
    if not user or not verify_password(user.password_hash, payload.password):
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid credentials")
    session = await sessions_repo.create(db, user_id=user.id, ttl_seconds=settings.SESSION_TTL_SECONDS, ip=_ip(request))
    await db.commit()
    response.set_cookie(
        "session_id",
        str(session.id),
        httponly=True,
        secure=settings.COOKIE_SECURE,
        samesite="lax",
        max_age=settings.SESSION_TTL_SECONDS,
    )


@router.post("/logout", status_code=status.HTTP_204_NO_CONTENT, dependencies=[Depends(require_csrf)])
async def logout(request: Request, response: Response, db: AsyncSession = Depends(get_db)):
    import uuid as uuid_lib
    raw = request.cookies.get("session_id")
    if raw:
        try:
            await sessions_repo.delete(db, uuid_lib.UUID(raw))
            await db.commit()
        except Exception:
            pass
    response.delete_cookie("session_id")


@router.get("/me")
async def me(user: CurrentUser):
    return {"id": user.id, "username": user.username}


@router.post("/device-tokens", response_model=DeviceTokenCreated, status_code=status.HTTP_201_CREATED)
async def create_device_token(payload: DeviceTokenCreate, request: Request, db: AsyncSession = Depends(get_db)):
    # No CSRF check: credentials are in the body, so a cross-site request cannot forge it.
    _login_limiter.check(f"device-token:{_ip(request)}")
    user = await users_repo.get_by_username(db, payload.username)
    if not user or not verify_password(user.password_hash, payload.password):
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid credentials")
    row, raw = await device_tokens_repo.create(
        db, user_id=user.id, name=payload.device_name, request_ip=_ip(request)
    )
    await audit_repo.log(db, user_id=user.id, action="device_token_create", entity_type="device_token",
                         entity_id=row.id, extra={"name": row.name}, ip=_ip(request))
    return DeviceTokenCreated(id=row.id, name=row.name, token=raw)


@router.get("/device-tokens", response_model=list[DeviceTokenOut])
async def list_device_tokens(user: CurrentUser, db: AsyncSession = Depends(get_db)):
    return await device_tokens_repo.list_for_user(db, user.id)


@router.delete("/device-tokens/{token_id}", status_code=status.HTTP_204_NO_CONTENT, dependencies=[Depends(require_csrf)])
async def revoke_device_token(token_id: int, request: Request, user: CurrentUser, db: AsyncSession = Depends(get_db)):
    if not await device_tokens_repo.revoke(db, token_id=token_id, user_id=user.id):
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Device token not found")
    await audit_repo.log(db, user_id=user.id, action="device_token_revoke", entity_type="device_token",
                         entity_id=token_id, extra=None, ip=_ip(request))
