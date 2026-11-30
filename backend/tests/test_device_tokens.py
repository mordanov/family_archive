"""Device tokens: repository, endpoints, Bearer auth."""
HDR = {"X-Requested-With": "fetch"}


async def _db():
    from app.db import session as ses
    return ses.AsyncSessionLocal()


async def test_repo_create_and_lookup(client):
    from app.repositories import device_tokens as repo
    from app.repositories import users as users_repo
    async with await _db() as db:
        user = await users_repo.get_by_username(db, "tester")
        row, raw = await repo.create(db, user_id=user.id, name="Pixel")
        await db.commit()
        assert row.token_hash != raw
        assert len(raw) >= 40

        found = await repo.get_active(db, raw)
        assert found is not None and found.id == row.id
        assert found.last_used_at is not None
        assert await repo.get_active(db, raw + "x") is None


async def test_repo_revoke(client):
    from app.repositories import device_tokens as repo
    from app.repositories import users as users_repo
    async with await _db() as db:
        user = await users_repo.get_by_username(db, "tester")
        row, raw = await repo.create(db, user_id=user.id, name="Old phone")
        assert await repo.revoke(db, token_id=row.id, user_id=user.id) is True
        assert await repo.get_active(db, raw) is None
        assert await repo.revoke(db, token_id=row.id, user_id=user.id + 999) is False
