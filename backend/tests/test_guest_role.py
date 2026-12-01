"""TV device roles: a guest token sees only the Guest folder subtree; family tokens and sessions are unchanged."""
import uuid

import pytest

HDR = {"X-Requested-With": "fetch"}
CONFIRM = "/api/v1/auth/pairings/confirm"


async def _db():
    from app.db import session as ses
    return ses.AsyncSessionLocal()


async def _tester_id() -> int:
    from app.repositories import users as users_repo
    async with await _db() as db:
        return (await users_repo.get_by_username(db, "tester")).id


async def _folder(parent_id: int, name: str = "f", *, deleted: bool = False) -> int:
    from app.core.time import utcnow
    from app.models import Folder
    async with await _db() as db:
        f = Folder(
            parent_id=parent_id,
            name=f"{name}-{uuid.uuid4().hex[:8]}",
            deleted_at=utcnow() if deleted else None,
        )
        db.add(f)
        await db.commit()
        return f.id


async def _file(folder_id: int, name: str = "photo.jpg", content_type: str = "image/jpeg") -> int:
    from app.models import File
    async with await _db() as db:
        f = File(
            folder_id=folder_id,
            name=f"{uuid.uuid4().hex[:8]}-{name}",
            size_bytes=10,
            content_type=content_type,
            s3_key=f"test/{uuid.uuid4()}",
        )
        db.add(f)
        await db.commit()
        return f.id


async def _token(role: str = "family", root_folder_id: int | None = None, kind: str = "tv") -> str:
    from app.repositories import device_tokens as repo
    async with await _db() as db:
        _, raw = await repo.create(
            db, user_id=await _tester_id(), name=f"{role} TV", kind=kind,
            role=role, root_folder_id=root_folder_id,
        )
        await db.commit()
        return raw


def _bearer(raw: str) -> dict:
    return {"Authorization": f"Bearer {raw}"}


async def test_guest_token_requires_root_folder(client):
    from sqlalchemy.exc import IntegrityError
    with pytest.raises(IntegrityError):
        await _token(role="guest", root_folder_id=None)


async def test_guest_root_folder_delete_cascades_to_token(client):
    from sqlalchemy import delete, select
    from app.models import DeviceToken, Folder
    from app.repositories.device_tokens import hash_token
    root = await _folder(1, "Guest")
    raw = await _token(role="guest", root_folder_id=root)
    async with await _db() as db:
        await db.execute(delete(Folder).where(Folder.id == root))
        await db.commit()
        row = (await db.execute(select(DeviceToken).where(DeviceToken.token_hash == hash_token(raw)))).first()
    assert row is None
