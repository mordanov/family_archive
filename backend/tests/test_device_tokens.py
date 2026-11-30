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


async def _create_token(client, name="Test phone") -> dict:
    r = await client.post(
        "/api/v1/auth/device-tokens",
        json={"username": "tester", "password": "testpass", "device_name": name},
    )
    assert r.status_code == 201, r.text
    return r.json()


async def test_create_device_token_endpoint(client):
    body = await _create_token(client)
    assert body["name"] == "Test phone"
    assert isinstance(body["id"], int)
    assert len(body["token"]) >= 40


async def test_create_device_token_bad_password(client):
    r = await client.post(
        "/api/v1/auth/device-tokens",
        json={"username": "tester", "password": "wrong", "device_name": "x"},
    )
    assert r.status_code == 401


async def test_list_and_revoke_device_tokens(auth_client):
    created = await _create_token(auth_client, name="To revoke")

    listed = await auth_client.get("/api/v1/auth/device-tokens")
    assert listed.status_code == 200
    items = {t["id"]: t for t in listed.json()}
    assert created["id"] in items
    assert "token" not in items[created["id"]]
    assert "token_hash" not in items[created["id"]]

    r = await auth_client.delete(f"/api/v1/auth/device-tokens/{created['id']}", headers=HDR)
    assert r.status_code == 204
    listed = await auth_client.get("/api/v1/auth/device-tokens")
    assert created["id"] not in {t["id"] for t in listed.json()}

    r = await auth_client.delete(f"/api/v1/auth/device-tokens/{created['id']}", headers=HDR)
    assert r.status_code == 404
