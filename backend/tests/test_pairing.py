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
