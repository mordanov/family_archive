"""Family-wide Devices: every non-revoked device token of every user; any member may revoke any device."""
from __future__ import annotations

from fastapi import APIRouter, Depends, HTTPException, Request, status
from sqlalchemy.ext.asyncio import AsyncSession

from app.auth.dependencies import CurrentUser, SessionUser, require_csrf
from app.db.session import get_db
from app.repositories import audit as audit_repo
from app.repositories import device_tokens as device_tokens_repo
from app.schemas import DeviceOut

router = APIRouter()


def _ip(r: Request) -> str | None:
    return r.client.host if r.client else None


@router.get("", response_model=list[DeviceOut])
async def list_devices(user: CurrentUser, db: AsyncSession = Depends(get_db)):
    rows = await device_tokens_repo.list_all_active(db)
    return [
        DeviceOut(
            id=token.id,
            name=token.name,
            kind=token.kind,
            role=token.role,
            owner_username=username,
            requested_at=token.requested_at,
            request_ip=token.request_ip,
            confirmed_at=token.created_at,
            last_used_at=token.last_used_at,
        )
        for token, username in rows
    ]


@router.delete("/{device_id}", status_code=status.HTTP_204_NO_CONTENT, dependencies=[Depends(require_csrf)])
async def revoke_device(device_id: int, request: Request, user: SessionUser, db: AsyncSession = Depends(get_db)):
    row = await device_tokens_repo.revoke_any(db, device_id)
    if row is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Device not found")
    await audit_repo.log(db, user_id=user.id, action="device_token_revoke", entity_type="device_token",
                         entity_id=device_id, extra={"name": row.name, "owner_id": row.user_id}, ip=_ip(request))
