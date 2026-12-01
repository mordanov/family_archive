"""TV pairing: create -> poll -> confirm -> poll issues a device token once."""
import re
import uuid
from datetime import datetime, timedelta, timezone

HDR = {"X-Requested-With": "fetch"}
CONFIRM = "/api/v1/auth/pairings/confirm"


async def _db():
    from app.db import session as ses
    return ses.AsyncSessionLocal()


async def _create(client, name: str = "Living room TV", kind: str = "tv") -> dict:
    r = await client.post("/api/v1/auth/pairings", json={"device_name": name, "device_kind": kind})
    assert r.status_code == 201, r.text
    return r.json()


async def _poll(client, pairing: dict, secret: str | None = None):
    return await client.post(
        f"/api/v1/auth/pairings/{pairing['pairing_id']}/poll",
        json={"poll_secret": secret or pairing["poll_secret"]},
    )


async def test_create_pairing_returns_code_and_secret(client):
    from app.models import DevicePairing
    from app.repositories.device_tokens import hash_token
    p = await _create(client)
    assert re.fullmatch(r"\d{6}", p["code"])
    assert p["poll_interval"] == 3
    assert len(p["poll_secret"]) >= 40
    ttl = datetime.fromisoformat(p["expires_at"]) - datetime.now(timezone.utc)
    assert timedelta(minutes=9) < ttl <= timedelta(minutes=10)

    async with await _db() as db:
        row = await db.get(DevicePairing, uuid.UUID(p["pairing_id"]))
    assert row.status == "pending"
    assert row.device_kind == "tv"
    assert row.request_ip == "127.0.0.1"
    assert row.poll_secret_hash == hash_token(p["poll_secret"])


async def test_create_pairing_rejects_unknown_kind(client):
    r = await client.post("/api/v1/auth/pairings", json={"device_name": "Fridge", "device_kind": "fridge"})
    assert r.status_code == 422


async def test_create_pairing_rate_limited_per_ip(client, monkeypatch):
    from app.api.v1 import auth
    from app.utils.ratelimit import RateLimiter
    monkeypatch.setattr(auth, "_pairing_create_limiter", RateLimiter(2, 600))
    await _create(client)
    await _create(client)
    r = await client.post("/api/v1/auth/pairings", json={"device_name": "TV", "device_kind": "tv"})
    assert r.status_code == 429


async def test_code_unique_among_pending(client, monkeypatch):
    from app.repositories import device_pairings
    codes = iter(["482910", "482910", "573019"])
    monkeypatch.setattr(device_pairings, "_new_code", lambda: next(codes))
    first = await _create(client)
    second = await _create(client)
    assert first["code"] == "482910"
    assert second["code"] == "573019"


async def test_code_space_exhausted_returns_503(client, monkeypatch):
    from app.repositories import device_pairings
    monkeypatch.setattr(device_pairings, "_new_code", lambda: "640117")
    await _create(client)
    r = await client.post("/api/v1/auth/pairings", json={"device_name": "TV", "device_kind": "tv"})
    assert r.status_code == 503


async def test_poll_pending_returns_202(client):
    p = await _create(client)
    r = await _poll(client, p)
    assert r.status_code == 202
    assert r.json() == {"status": "pending"}


async def test_poll_wrong_secret_or_id_is_404(client):
    p = await _create(client)
    assert (await _poll(client, p, secret="wrong")).status_code == 404
    r = await client.post(
        f"/api/v1/auth/pairings/{uuid.uuid4()}/poll", json={"poll_secret": p["poll_secret"]}
    )
    assert r.status_code == 404


async def test_pairing_lifecycle_issues_token_once(auth_client):
    from sqlalchemy import select
    from app.models import AuditLog, DevicePairing, DeviceToken
    from app.repositories.device_tokens import hash_token

    p = await _create(auth_client)
    assert (await _poll(auth_client, p)).status_code == 202

    r = await auth_client.post(CONFIRM, json={"code": p["code"]}, headers=HDR)
    assert r.status_code == 200, r.text
    assert r.json() == {"device_name": "Living room TV", "device_kind": "tv", "role": "family"}

    r = await _poll(auth_client, p)
    assert r.status_code == 200, r.text
    issued = r.json()
    me = await auth_client.get("/api/v1/auth/me", headers={"Authorization": f"Bearer {issued['token']}"})
    assert me.status_code == 200
    assert me.json()["username"] == "tester"

    assert (await _poll(auth_client, p)).status_code == 410
    assert (await auth_client.post(CONFIRM, json={"code": p["code"]}, headers=HDR)).status_code == 404

    async with await _db() as db:
        pairing = await db.get(DevicePairing, uuid.UUID(p["pairing_id"]))
        token = await db.get(DeviceToken, issued["device_token_id"])
        confirm_logs = (await db.execute(
            select(AuditLog).where(
                AuditLog.action == "device_pairing_confirm",
                AuditLog.extra_data["pairing_id"].astext == p["pairing_id"],
            )
        )).scalars().all()
        create_logs = (await db.execute(
            select(AuditLog).where(
                AuditLog.action == "device_token_create", AuditLog.entity_id == issued["device_token_id"]
            )
        )).scalars().all()
    assert pairing.status == "consumed"
    assert token.kind == "tv"
    assert token.name == "Living room TV"
    assert token.request_ip == "127.0.0.1"
    assert token.requested_at == pairing.created_at
    assert token.token_hash == hash_token(issued["token"])
    assert len(confirm_logs) == 1
    assert len(create_logs) == 1


async def test_confirm_requires_session_and_csrf(client):
    p = await _create(client)
    assert (await client.post(CONFIRM, json={"code": p["code"]}, headers=HDR)).status_code == 401

    login = await client.post(
        "/api/v1/auth/login", json={"username": "tester", "password": "testpass"}, headers=HDR
    )
    assert login.status_code == 204
    assert (await client.post(CONFIRM, json={"code": p["code"]})).status_code == 403
    assert (await _poll(client, p)).status_code == 202


async def test_expired_code_cannot_be_confirmed_or_polled(auth_client):
    from sqlalchemy import update
    from app.core.time import utcnow
    from app.models import DevicePairing

    p = await _create(auth_client)
    async with await _db() as db:
        await db.execute(
            update(DevicePairing)
            .where(DevicePairing.id == uuid.UUID(p["pairing_id"]))
            .values(expires_at=utcnow() - timedelta(minutes=1))
        )
        await db.commit()

    assert (await auth_client.post(CONFIRM, json={"code": p["code"]}, headers=HDR)).status_code == 404
    assert (await _poll(auth_client, p)).status_code == 410
    assert (await auth_client.post(CONFIRM, json={"code": "000000"}, headers=HDR)).status_code == 404


async def test_confirm_rejects_malformed_code(auth_client):
    for bad in ("12ab56", "1234567", "12345"):
        r = await auth_client.post(CONFIRM, json={"code": bad}, headers=HDR)
        assert r.status_code == 422, bad


async def test_confirm_rate_limited_per_user(auth_client, monkeypatch):
    from app.api.v1 import auth
    from app.utils.ratelimit import RateLimiter
    monkeypatch.setattr(auth, "_pairing_confirm_limiter", RateLimiter(1, 600))
    assert (await auth_client.post(CONFIRM, json={"code": "000000"}, headers=HDR)).status_code == 404
    assert (await auth_client.post(CONFIRM, json={"code": "000000"}, headers=HDR)).status_code == 429


async def test_confirm_rejects_bearer_token(client):
    from app.repositories import device_tokens as repo
    from app.repositories import users as users_repo
    async with await _db() as db:
        tester = await users_repo.get_by_username(db, "tester")
        _, raw = await repo.create(db, user_id=tester.id, name="Rogue TV", kind="tv", request_ip=None)
        await db.commit()

    p = await _create(client)
    r = await client.post(CONFIRM, json={"code": p["code"]}, headers={"Authorization": f"Bearer {raw}"})
    assert r.status_code == 401
    assert (await _poll(client, p)).status_code == 202
