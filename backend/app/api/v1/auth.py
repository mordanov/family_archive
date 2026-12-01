from __future__ import annotations

import uuid as uuid_lib

from fastapi import APIRouter, Depends, HTTPException, Request, Response, status
from fastapi.responses import JSONResponse
from pydantic import BaseModel
from sqlalchemy.ext.asyncio import AsyncSession

from app.auth.dependencies import CurrentUser, Scope, SessionUser, require_csrf
from app.auth.password import verify_password
from app.core.config import settings
from app.core.errors import Conflict, NotFound
from app.db.session import get_db
from app.repositories import audit as audit_repo
from app.repositories import device_pairings as device_pairings_repo
from app.repositories import device_tokens as device_tokens_repo
from app.repositories import folders as folders_repo
from app.repositories import sessions as sessions_repo
from app.repositories import users as users_repo
from app.schemas import (
    DeviceTokenCreate,
    DeviceTokenCreated,
    DeviceTokenOut,
    PairingConfirm,
    PairingConfirmed,
    PairingCreate,
    PairingCreated,
    PairingPoll,
    PairingToken,
)
from app.utils.ratelimit import RateLimiter

router = APIRouter()

_login_limiter = RateLimiter(settings.MAX_LOGIN_ATTEMPTS_PER_15MIN, 900)
_pairing_create_limiter = RateLimiter(settings.PAIRING_CREATE_PER_10MIN, 600)
_pairing_confirm_limiter = RateLimiter(settings.PAIRING_CONFIRM_PER_10MIN, 600)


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
async def me(user: CurrentUser, scope: Scope):
    return {"id": user.id, "username": user.username, "role": scope.role, "root_folder_id": scope.root_folder_id}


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
                         entity_id=row.id, extra={"name": row.name, "role": row.role}, ip=_ip(request))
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


# ---------- device pairing (TV sign-in by code) ----------
@router.post("/pairings", response_model=PairingCreated, status_code=status.HTTP_201_CREATED)
async def create_pairing(payload: PairingCreate, request: Request, db: AsyncSession = Depends(get_db)):
    # Anonymous and CSRF-free: the response is only useful to the device that asked for it.
    _pairing_create_limiter.check(f"pairing:{_ip(request)}")
    try:
        row, secret = await device_pairings_repo.create(
            db, device_name=payload.device_name, device_kind=payload.device_kind, request_ip=_ip(request)
        )
    except device_pairings_repo.CodeSpaceExhausted:
        raise HTTPException(status_code=status.HTTP_503_SERVICE_UNAVAILABLE, detail="No pairing codes available, try again later")
    return PairingCreated(
        pairing_id=row.id, code=row.code, poll_secret=secret, expires_at=row.expires_at, poll_interval=3
    )


@router.post(
    "/pairings/{pairing_id}/poll",
    response_model=PairingToken,
    responses={202: {"description": "Not confirmed yet"}, 404: {}, 410: {"description": "Expired or already used"}},
)
async def poll_pairing(
    pairing_id: uuid_lib.UUID, payload: PairingPoll, request: Request, db: AsyncSession = Depends(get_db)
):
    outcome = await device_pairings_repo.poll(db, pairing_id=pairing_id, poll_secret=payload.poll_secret)
    if outcome is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Pairing not found")
    if outcome.state == "pending":
        return JSONResponse(status_code=status.HTTP_202_ACCEPTED, content={"status": "pending"})
    if outcome.state == "gone":
        await db.commit()  # keep the 'expired' status despite the error response
        raise HTTPException(status_code=status.HTTP_410_GONE, detail="Pairing expired or already used")
    token = outcome.token
    await audit_repo.log(db, user_id=token.user_id, action="device_token_create", entity_type="device_token",
                         entity_id=token.id, extra={"name": token.name, "kind": token.kind, "role": token.role, "via": "pairing"},
                         ip=_ip(request))
    await db.commit()
    return PairingToken(token=outcome.raw_token, device_token_id=token.id)


@router.post("/pairings/confirm", response_model=PairingConfirmed, dependencies=[Depends(require_csrf)])
async def confirm_pairing(
    payload: PairingConfirm, request: Request, user: SessionUser, db: AsyncSession = Depends(get_db)
):
    _pairing_confirm_limiter.check(f"pairing-confirm:{user.id}")
    root_folder_id = None
    if payload.role == "guest":
        try:
            root_folder_id = (await folders_repo.get(db, settings.GUEST_FOLDER_ID)).id
        except NotFound:
            raise Conflict("Guest folder is not available")
    try:
        row = await device_pairings_repo.confirm(
            db, code=payload.code, user_id=user.id, role=payload.role, root_folder_id=root_folder_id
        )
    except device_pairings_repo.RoleNotAllowed as e:
        raise HTTPException(status_code=status.HTTP_422_UNPROCESSABLE_ENTITY, detail=str(e))
    if row is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Pairing code not found")
    await audit_repo.log(db, user_id=user.id, action="device_pairing_confirm", entity_type="device_pairing",
                         entity_id=None,
                         extra={"pairing_id": str(row.id), "device_name": row.device_name,
                                "device_kind": row.device_kind, "role": row.role},
                         ip=_ip(request))
    return PairingConfirmed(device_name=row.device_name, device_kind=row.device_kind, role=row.role)
