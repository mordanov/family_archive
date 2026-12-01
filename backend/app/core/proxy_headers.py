"""Resolve the real client IP behind the reverse proxy.

uvicorn's own --proxy-headers (0.30) only trusts exact IPs, and the host nginx's
Docker IP is dynamic; with "*" it takes the *leftmost* X-Forwarded-For entry,
which the client controls. This middleware trusts CIDR ranges and picks the
rightmost hop that is not a trusted proxy.
"""
from __future__ import annotations

import ipaddress
from typing import Any

_Network = ipaddress.IPv4Network | ipaddress.IPv6Network


def _parse(trusted: str) -> tuple[bool, list[_Network]]:
    items = [s.strip() for s in trusted.split(",") if s.strip()]
    return "*" in items, [ipaddress.ip_network(s, strict=False) for s in items if s != "*"]


class ProxyHeadersMiddleware:
    def __init__(self, app: Any, trusted: str) -> None:
        self.app = app
        self.always_trust, self.networks = _parse(trusted)

    def _is_trusted(self, host: str) -> bool:
        if self.always_trust:
            return True
        try:
            ip = ipaddress.ip_address(host)
        except ValueError:
            return False
        return any(ip in net for net in self.networks)

    def _client_from(self, forwarded_for: str) -> str | None:
        hops = [h.strip() for h in forwarded_for.split(",") if h.strip()]
        for host in reversed(hops):
            if not self._is_trusted(host):
                return host
        return hops[0] if hops else None

    async def __call__(self, scope: dict, receive: Any, send: Any) -> None:
        if scope["type"] in ("http", "websocket"):
            peer = scope.get("client")
            if peer and self._is_trusted(peer[0]):
                headers = {k.decode("latin1").lower(): v.decode("latin1") for k, v in scope["headers"]}
                proto = headers.get("x-forwarded-proto", "").split(",")[-1].strip().lower()
                if proto in ("http", "https", "ws", "wss"):
                    if scope["type"] == "websocket":
                        proto = proto.replace("http", "ws")
                    scope["scheme"] = proto
                client = self._client_from(headers.get("x-forwarded-for", ""))
                if client:
                    scope["client"] = (client, 0)
        await self.app(scope, receive, send)
