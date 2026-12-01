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


async def test_devices_lists_all_family_devices(auth_client):
    other_id, other_name = await _make_user()
    dev_id, _ = await _token_for(other_id, "Grandma TV", kind="tv", ip="192.168.1.20")

    r = await auth_client.get("/api/v1/devices")
    assert r.status_code == 200, r.text
    item = {d["id"]: d for d in r.json()}[dev_id]
    assert set(item) == {
        "id", "name", "kind", "role", "owner_username", "requested_at", "request_ip", "confirmed_at", "last_used_at",
    }
    assert item["name"] == "Grandma TV"
    assert item["kind"] == "tv"
    assert item["role"] == "family"
    assert item["owner_username"] == other_name
    assert item["request_ip"] == "192.168.1.20"
    assert item["requested_at"] is not None
    assert item["confirmed_at"] is not None
    assert item["last_used_at"] is None


async def test_any_member_can_revoke_any_device(auth_client):
    from sqlalchemy import select
    from app.models import AuditLog

    other_id, _ = await _make_user()
    dev_id, raw = await _token_for(other_id, "Member phone")
    bearer = {"Authorization": f"Bearer {raw}"}
    assert (await auth_client.get("/api/v1/auth/me", headers=bearer)).status_code == 200

    r = await auth_client.delete(f"/api/v1/devices/{dev_id}", headers=HDR)
    assert r.status_code == 204, r.text
    assert (await auth_client.get("/api/v1/auth/me", headers=bearer)).status_code == 401
    assert dev_id not in {d["id"] for d in (await auth_client.get("/api/v1/devices")).json()}
    assert (await auth_client.delete(f"/api/v1/devices/{dev_id}", headers=HDR)).status_code == 404

    async with await _db() as db:
        logs = (await db.execute(
            select(AuditLog).where(AuditLog.action == "device_token_revoke", AuditLog.entity_id == dev_id)
        )).scalars().all()
    assert len(logs) == 1
    assert logs[0].user_id == await _tester_id()


async def test_devices_requires_auth(client):
    assert (await client.get("/api/v1/devices")).status_code == 401


async def test_revoke_device_requires_csrf(auth_client):
    dev_id, _ = await _token_for(await _tester_id(), "CSRF phone")
    assert (await auth_client.delete(f"/api/v1/devices/{dev_id}")).status_code == 403


async def test_devices_list_with_bearer(client):
    _, raw = await _token_for(await _tester_id(), "Bearer TV", kind="tv")
    r = await client.get("/api/v1/devices", headers={"Authorization": f"Bearer {raw}"})
    assert r.status_code == 200
    assert "Bearer TV" in {d["name"] for d in r.json()}


async def test_revoke_device_rejects_bearer_token(client):
    from app.repositories import device_tokens as repo
    tester = await _tester_id()
    target_id, _ = await _token_for(tester, "Victim phone")
    _, raw = await _token_for(tester, "Attacker TV", kind="tv")

    r = await client.delete(f"/api/v1/devices/{target_id}", headers={"Authorization": f"Bearer {raw}"})
    assert r.status_code == 401
    async with await _db() as db:
        assert target_id in {t.id for t, _ in await repo.list_all_active(db)}
