"""Family-wide Devices: repository queries and /api/v1/devices endpoints."""
import uuid

HDR = {"X-Requested-With": "fetch"}


async def _db():
    from app.db import session as ses
    return ses.AsyncSessionLocal()


async def _make_user(prefix: str = "member") -> tuple[int, str]:
    from app.auth.password import hash_password
    from app.repositories import users as users_repo
    username = f"{prefix}-{uuid.uuid4().hex[:8]}"
    async with await _db() as db:
        user = await users_repo.create(db, username, hash_password("pw-" + username))
        await db.commit()
        return user.id, username


async def _tester_id() -> int:
    from app.repositories import users as users_repo
    async with await _db() as db:
        return (await users_repo.get_by_username(db, "tester")).id


async def _token_for(user_id: int, name: str, kind: str = "phone", ip: str | None = None) -> tuple[int, str]:
    from app.repositories import device_tokens as repo
    async with await _db() as db:
        row, raw = await repo.create(db, user_id=user_id, name=name, kind=kind, request_ip=ip)
        await db.commit()
        return row.id, raw


async def test_list_all_active_includes_every_user(client):
    from app.repositories import device_tokens as repo
    other_id, other_name = await _make_user()
    mine_id, _ = await _token_for(await _tester_id(), "Tester TV", kind="tv", ip="10.0.0.1")
    theirs_id, _ = await _token_for(other_id, "Member phone", ip="10.0.0.2")
    gone_id, _ = await _token_for(other_id, "Gone phone")

    async with await _db() as db:
        assert await repo.revoke_any(db, gone_id) is not None
        assert await repo.revoke_any(db, gone_id) is None
        await db.commit()
        rows = await repo.list_all_active(db)

    by_id = {token.id: (token, username) for token, username in rows}
    assert by_id[mine_id][1] == "tester"
    assert by_id[mine_id][0].kind == "tv"
    assert by_id[theirs_id][1] == other_name
    assert by_id[theirs_id][0].request_ip == "10.0.0.2"
    assert gone_id not in by_id
    ids = [token.id for token, _ in rows]
    assert ids.index(theirs_id) < ids.index(mine_id)
