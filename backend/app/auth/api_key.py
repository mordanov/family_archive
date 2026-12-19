"""Shared check for the machine-to-machine upload endpoints (X-API-Key header)."""
from __future__ import annotations

import secrets

from fastapi import HTTPException, Request, status

from app.core.errors import TooManyRequests
from app.utils.ratelimit import RateLimiter


def check_api_key(request: Request, configured_key: str, limiter: RateLimiter, scope: str) -> None:
    """Raise 429 for a blocked IP, 401 for a wrong/missing key (an empty [configured_key] disables the endpoint).

    [limiter] counts only wrong keys, per IP: a blocked IP is refused even with the right key.
    """
    ip_key = f"{scope}:{request.client.host if request.client else '-'}"
    if limiter.is_blocked(ip_key):
        raise TooManyRequests("Too many attempts")
    given = request.headers.get("X-API-Key", "")
    if not configured_key or not secrets.compare_digest(given.encode(), configured_key.encode()):
        limiter.check(ip_key)  # records the failure; raises 429 once the limit is reached
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid API key")
