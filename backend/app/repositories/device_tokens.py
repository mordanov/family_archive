from __future__ import annotations

import hashlib
import secrets
from datetime import datetime

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.time import utcnow
from app.models import DeviceToken, User


def hash_token(raw: str) -> str:
    return hashlib.sha256(raw.encode()).hexdigest()


async def create(
    db: AsyncSession,
    *,
    user_id: int,
    name: str,
    kind: str = "phone",
    requested_at: datetime | None = None,
    request_ip: str | None = None,
    role: str = "family",
    root_folder_id: int | None = None,
) -> tuple[DeviceToken, str]:
    raw = secrets.token_urlsafe(32)
    row = DeviceToken(
        user_id=user_id,
        name=name,
        token_hash=hash_token(raw),
        kind=kind,
        requested_at=requested_at or utcnow(),
        request_ip=request_ip,
        role=role,
        root_folder_id=root_folder_id,
    )
    db.add(row)
    await db.flush()
    return row, raw


async def get_active(db: AsyncSession, raw: str) -> DeviceToken | None:
    res = await db.execute(
        select(DeviceToken).where(DeviceToken.token_hash == hash_token(raw), DeviceToken.revoked_at.is_(None))
    )
    row = res.scalar_one_or_none()
    if row is not None:
        row.last_used_at = utcnow()
        await db.flush()
    return row


async def list_for_user(db: AsyncSession, user_id: int) -> list[DeviceToken]:
    res = await db.execute(
        select(DeviceToken)
        .where(DeviceToken.user_id == user_id, DeviceToken.revoked_at.is_(None))
        .order_by(DeviceToken.created_at.desc())
    )
    return list(res.scalars())


async def list_all_active(db: AsyncSession) -> list[tuple[DeviceToken, str]]:
    """Non-revoked tokens of every family member with the owner's username, newest first."""
    res = await db.execute(
        select(DeviceToken, User.username)
        .join(User, User.id == DeviceToken.user_id)
        .where(DeviceToken.revoked_at.is_(None))
        .order_by(DeviceToken.created_at.desc(), DeviceToken.id.desc())
    )
    return [(token, username) for token, username in res.all()]


async def revoke(db: AsyncSession, *, token_id: int, user_id: int) -> bool:
    row = await db.get(DeviceToken, token_id)
    if row is None or row.user_id != user_id or row.revoked_at is not None:
        return False
    row.revoked_at = utcnow()
    await db.flush()
    return True


async def revoke_any(db: AsyncSession, token_id: int) -> DeviceToken | None:
    """Revoke a token regardless of owner. Returns the row, or None if unknown or already revoked."""
    row = await db.get(DeviceToken, token_id)
    if row is None or row.revoked_at is not None:
        return None
    row.revoked_at = utcnow()
    await db.flush()
    return row
