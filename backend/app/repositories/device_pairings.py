"""Device pairing: a TV shows a 6-digit code, a signed-in user confirms it, the TV's poll mints the token."""
from __future__ import annotations

import hmac
import secrets
import uuid as uuid_lib
from dataclasses import dataclass
from datetime import timedelta
from typing import Literal

from sqlalchemy import select, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.time import utcnow
from app.models import DevicePairing, DeviceToken
from app.repositories import device_tokens as device_tokens_repo

PAIRING_TTL = timedelta(minutes=10)
_CODE_ATTEMPTS = 20


class CodeSpaceExhausted(RuntimeError):
    pass


class RoleNotAllowed(ValueError):
    """Guest role requested for a device kind that cannot be a guest (phones upload; only family may)."""


@dataclass
class PollOutcome:
    state: Literal["pending", "issued", "gone"]
    token: DeviceToken | None = None
    raw_token: str | None = None


def _new_code() -> str:
    return f"{secrets.randbelow(1_000_000):06d}"


async def expire_stale(db: AsyncSession) -> None:
    await db.execute(
        update(DevicePairing)
        .where(DevicePairing.status.in_(("pending", "confirmed")), DevicePairing.expires_at <= utcnow())
        .values(status="expired")
    )


async def create(
    db: AsyncSession, *, device_name: str, device_kind: str, request_ip: str | None
) -> tuple[DevicePairing, str]:
    """Create a pending pairing with a code unique among pending pairings. Returns (row, plaintext poll secret)."""
    await expire_stale(db)
    for _ in range(_CODE_ATTEMPTS):
        code = _new_code()
        taken = await db.execute(
            select(DevicePairing.id).where(DevicePairing.code == code, DevicePairing.status == "pending")
        )
        if taken.first() is None:
            break
    else:
        raise CodeSpaceExhausted("Could not allocate a unique pairing code")

    secret = secrets.token_urlsafe(32)
    now = utcnow()
    row = DevicePairing(
        id=uuid_lib.uuid4(),
        code=code,
        poll_secret_hash=device_tokens_repo.hash_token(secret),
        device_name=device_name,
        device_kind=device_kind,
        status="pending",
        request_ip=request_ip,
        created_at=now,
        expires_at=now + PAIRING_TTL,
    )
    db.add(row)
    await db.flush()
    return row, secret


async def poll(db: AsyncSession, *, pairing_id: uuid_lib.UUID, poll_secret: str) -> PollOutcome | None:
    """None for an unknown id or wrong secret. A confirmed pairing is consumed exactly once."""
    res = await db.execute(select(DevicePairing).where(DevicePairing.id == pairing_id).with_for_update())
    row = res.scalar_one_or_none()
    if row is None or not hmac.compare_digest(row.poll_secret_hash, device_tokens_repo.hash_token(poll_secret)):
        return None

    if row.status in ("pending", "confirmed") and row.expires_at <= utcnow():
        row.status = "expired"
    if row.status == "confirmed" and row.confirmed_by is None:
        row.status = "expired"

    if row.status == "pending":
        return PollOutcome("pending")
    if row.status == "confirmed":
        token, raw = await device_tokens_repo.create(
            db,
            user_id=row.confirmed_by,
            name=row.device_name,
            kind=row.device_kind,
            requested_at=row.created_at,
            request_ip=row.request_ip,
            role=row.role,
            root_folder_id=row.root_folder_id,
        )
        row.status = "consumed"
        await db.flush()
        return PollOutcome("issued", token, raw)
    await db.flush()
    return PollOutcome("gone")


async def confirm(
    db: AsyncSession,
    *,
    code: str,
    user_id: int,
    role: str = "family",
    root_folder_id: int | None = None,
) -> DevicePairing | None:
    """Mark the pending, unexpired pairing with this code as confirmed by user_id with the given role.

    Raises RoleNotAllowed (leaving the pairing pending) for a guest role on a non-TV device.
    """
    await expire_stale(db)
    res = await db.execute(
        select(DevicePairing)
        .where(DevicePairing.code == code, DevicePairing.status == "pending")
        .with_for_update()
    )
    row = res.scalar_one_or_none()
    if row is None:
        return None
    if role == "guest" and row.device_kind != "tv":
        raise RoleNotAllowed("Only TVs can be paired as guest")
    row.status = "confirmed"
    row.confirmed_by = user_id
    row.role = role
    row.root_folder_id = root_folder_id
    await db.flush()
    return row
