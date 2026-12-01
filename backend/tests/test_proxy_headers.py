"""Client IP behind the reverse proxy: X-Forwarded-For is honoured only from trusted peers."""
import uuid

from httpx import ASGITransport, AsyncClient

from app.core.proxy_headers import ProxyHeadersMiddleware


async def _echo(scope, receive, send):
    host = scope["client"][0] if scope.get("client") else ""
    await send({"type": "http.response.start", "status": 200, "headers": []})
    await send({"type": "http.response.body", "body": f"{scope['scheme']} {host}".encode()})


async def _get(peer: str, headers: dict, trusted: str = "10.0.0.0/8,172.16.0.0/12") -> str:
    app = ProxyHeadersMiddleware(_echo, trusted=trusted)
    async with AsyncClient(transport=ASGITransport(app=app, client=(peer, 1234)), base_url="http://t") as c:
        return (await c.get("/", headers=headers)).text


async def test_trusted_proxy_uses_rightmost_untrusted_hop():
    # Host nginx appends the real peer to whatever the client sent, so the leftmost entry is spoofable.
    hdrs = {"X-Forwarded-For": "6.6.6.6, 203.0.113.7", "X-Forwarded-Proto": "https"}
    assert await _get("172.18.0.5", hdrs) == "https 203.0.113.7"


async def test_skips_trusted_hops_in_chain():
    assert await _get("172.18.0.5", {"X-Forwarded-For": "203.0.113.7, 10.1.2.3"}) == "http 203.0.113.7"


async def test_untrusted_peer_headers_ignored():
    hdrs = {"X-Forwarded-For": "6.6.6.6", "X-Forwarded-Proto": "https"}
    assert await _get("198.51.100.9", hdrs) == "http 198.51.100.9"


async def test_no_forwarded_header_keeps_peer():
    assert await _get("172.18.0.5", {}) == "http 172.18.0.5"


async def test_wildcard_trusts_any_peer():
    assert await _get("198.51.100.9", {"X-Forwarded-For": "203.0.113.7"}, trusted="*") == "http 203.0.113.7"


async def test_app_records_forwarded_client_ip(client):
    from app.models import DevicePairing
    from app.db import session as ses

    r = await client.post(
        "/api/v1/auth/pairings",
        json={"device_name": "Proxy TV", "device_kind": "tv"},
        headers={"X-Forwarded-For": "6.6.6.6, 203.0.113.7"},
    )
    assert r.status_code == 201, r.text
    async with ses.AsyncSessionLocal() as db:
        row = await db.get(DevicePairing, uuid.UUID(r.json()["pairing_id"]))
    assert row.request_ip == "203.0.113.7"
