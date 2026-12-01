"""Opaque keyset cursor over (created_at, id), ordered newest first."""
from __future__ import annotations

import base64
from datetime import datetime


def encode(created_at: datetime, row_id: int) -> str:
    raw = f"{created_at.isoformat()}|{row_id}".encode()
    return base64.urlsafe_b64encode(raw).decode().rstrip("=")


def decode(cursor: str) -> tuple[datetime, int]:
    """Raises ValueError for anything that is not a cursor produced by encode()."""
    try:
        padded = cursor + "=" * (-len(cursor) % 4)
        ts, sep, row_id = base64.urlsafe_b64decode(padded.encode()).decode().partition("|")
        created_at = datetime.fromisoformat(ts)
        if not sep or created_at.tzinfo is None:
            raise ValueError("malformed cursor")
        return created_at, int(row_id)
    except Exception as e:
        raise ValueError("invalid cursor") from e
