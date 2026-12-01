# Android TV Viewer — Plan 1: Backend + Web

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Give the future TV app everything it needs on the server — code-based pairing, a family-wide Devices list with revoke, presigned media URLs, Recent and Random media feeds — plus a web Devices page where a family member enters the TV's code.

**Architecture:** A new `device_pairings` table (migration `0005`) backs three pairing endpoints under `/api/v1/auth/pairings`; the device token is minted only when the TV's poll consumes a confirmed pairing, so no plaintext token is ever stored. `device_tokens` gains `kind`, `requested_at` and `request_ip` for the new family-wide `/api/v1/devices` router. Media endpoints (`/files/{id}/stream-url`, `/media/recent`, `/media/random`) reuse `FileOut`; the web app gets a `/devices` route linked from the Topbar.

**Tech Stack:** FastAPI 0.115 + SQLAlchemy 2.0 async + Alembic + Pydantic 2.9; pytest + testcontainers Postgres + moto S3; React 18 + TanStack Query 5 + react-i18next + vitest/@testing-library/react.

**Spec:** `docs/superpowers/specs/2026-12-01-android-tv-viewer-design.md` (section "Stage 1 — Backend + web").

**Roadmap:** Plan 2 — TV app walking skeleton (`:core` extraction, `:tv` pairing + browser + photo viewer). Plan 3 — TV features (player, slideshow, Recent, Photo frame, banner, CI APK).

**Assumptions (verified against the code):**
- `get_db` commits on success and rolls back on exception (`backend/app/db/session.py`), so repositories only `flush()`. An endpoint that must persist something *and* return an error commits explicitly before raising.
- `CurrentUser` accepts a session cookie or `Authorization: Bearer`; `require_csrf` checks `X-Requested-With: fetch` and is skipped for Bearer (`backend/app/auth/dependencies.py`).
- Existing API modules import repositories directly and define a local `_ip(request)` helper (`backend/app/api/v1/auth.py`, `files.py`); this plan follows that pattern rather than the "API never imports a repository" rule in `docs/02-technical-architecture.md`, which the code does not follow.
- `RateLimiter(max_events, window_seconds).check(key)` raises `TooManyRequests` (HTTP 429) (`backend/app/utils/ratelimit.py`). Limiters are module globals, so tests can `monkeypatch.setattr` them.
- The test DB is **session-scoped**: rows from other tests remain. Tests create their own data with unique names and assert only about their own rows. `httpx.ASGITransport` reports the client IP as `127.0.0.1`. Only one bootstrap user (`tester` / `testpass`) exists; tests that need a second family member create one with `users_repo.create`.
- Root folder id is `1`. `FileOut` includes `tags`, so every `File` query that feeds `FileOut` must `selectinload(File.tags)`.
- `ObjectStore.presign_get_url(key, expires_in)` already exists (used by `_video_meta`); boto adds `response-content-type=…` to the query string when `ResponseContentType` is passed (checked locally).
- Postgres `INET` comes back from asyncpg as `IPv4Address`, not `str`; the new `request_ip` columns use `String(45)` so the Pydantic `str` field needs no conversion.
- Frontend: `api()` in `frontend/src/api/client.ts` adds `X-Requested-With: fetch` to mutations; `react-hot-toast` is used for toasts; vitest runs `tests/**/*.test.ts(x)` with jsdom and `@testing-library/react` is installed. jsdom has no `matchMedia`, so page tests mock `react-hot-toast` instead of mounting `<Toaster/>`.

**Spec ambiguities resolved in this plan:**
1. `device_pairings` also stores `request_ip` (needed to fill `device_tokens.request_ip` at consumption; not in the spec's column list).
2. `POST /auth/pairings` returns **201**. `202` poll body is `{"status": "pending"}`.
3. Any pending or confirmed pairing past `expires_at` is treated as `expired` (poll → 410, confirm → 404). A confirmed pairing whose confirming user was deleted is also treated as expired.
4. Code uniqueness: application check plus a partial unique index `WHERE status = 'pending'`; stale pendings are marked `expired` before a new code is drawn. If 20 random draws all collide, `POST /auth/pairings` returns 503.
5. Rate limits: create — `PAIRING_CREATE_PER_10MIN` (default 10) per IP; confirm — `PAIRING_CONFIRM_PER_10MIN` (default 10) per user. Poll is not rate-limited (the 32-byte secret makes guessing pointless).
6. `/media/recent` and `/media/random` both return `MediaPage {files: FileOut[], next_cursor: str | null}` (random always has `next_cursor: null`). `limit`/`count` are 1–200. The cursor is opaque (base64 of `created_at|id`); ties on `created_at` are broken by `id DESC`; a bad cursor returns 400.
7. `DELETE /devices/{id}` uses the existing `require_csrf` dependency, so a Bearer client may also call it (same as every other mutation). Server-side read-only enforcement for TV tokens is out of scope.
8. The **TV APK download link is deferred to Plan 3**, which first publishes `/android/family-archive-tv.apk`; Plan 3 must add it next to the phone APK link in the Topbar and on the Devices page.
9. Right after a code is confirmed the device token does not exist yet (it is created when the TV polls), so the Devices list refetches every 5 s to show the new TV.

---

## Commands

- Backend tests (from anywhere; the script `cd`s into `backend/` and activates the venv; Docker via Colima must be running):
  `source /Users/aleksandr/.copilot/session-state/998ee1e7-6e22-4fc1-9c47-081f413b306f/files/backend-test-env.sh && pytest -q`
  Baseline before Task 1: `37 passed`.
- Frontend (from `frontend/`): `npx tsc --noEmit -p . && npm test -- --run`
  Baseline before Task 8: `Tests  9 passed (9)`.
- Commits run from the repo root on branch `feat/tv-app` and end with the trailer
  `Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>`.

## File Structure

Backend:
- `backend/app/models/__init__.py` — modify `DeviceToken` (3 columns + check), add `DevicePairing`.
- `backend/alembic/versions/0005_device_pairings.py` — create: new table + `device_tokens` columns.
- `backend/app/schemas/__init__.py` — add pairing, device, stream-url and media-page DTOs.
- `backend/app/core/config.py` — two rate-limit settings.
- `backend/app/repositories/device_tokens.py` — `create` gains `kind/requested_at/request_ip`; add `list_all_active`, `revoke_any`.
- `backend/app/repositories/device_pairings.py` — create: code allocation, poll/consume, confirm.
- `backend/app/repositories/files.py` — add `list_recent_media`, `random_images`.
- `backend/app/utils/cursor.py` — create: opaque `(created_at, id)` cursor encode/decode.
- `backend/app/storage/object_store.py` — `presign_get_url` gains `response_content_type`.
- `backend/app/api/v1/auth.py` — pairing endpoints; phone login fills `request_ip`.
- `backend/app/api/v1/devices.py` — create: `GET /devices`, `DELETE /devices/{id}`.
- `backend/app/api/v1/files.py` — `GET /files/{id}/stream-url`.
- `backend/app/api/v1/media.py` — create: `GET /media/recent`, `GET /media/random`.
- `backend/app/api/v1/router.py` — mount `devices` and `media`.
- `backend/tests/conftest.py` — raise the new rate limits for tests.
- Tests: `backend/tests/test_device_tokens.py` (append), `test_devices.py`, `test_pairing.py`, `test_media.py` (new).

Frontend:
- `frontend/src/types/api.ts` — `DeviceKind`, `Device`, `PairingConfirmed`.
- `frontend/src/api/devices.ts` — create: `devicesApi`.
- `frontend/src/routes/DevicesPage.tsx` — create: connect form + devices table + revoke dialog.
- `frontend/src/locales/en.json`, `ru.json` — `navigation.devices`, `devices.*`.
- `frontend/src/App.tsx` — `/devices` route. `frontend/src/components/layout/Topbar.tsx` — link.
- `frontend/tests/devicesPage.test.tsx` — create.

Docs: `README.md`, `docs/02-technical-architecture.md`.

---

### Task 1: Contract — models, migration 0005, schemas, settings

**Files:**
- Modify: `backend/app/models/__init__.py` (`DeviceToken` class; add `DevicePairing` after it)
- Create: `backend/alembic/versions/0005_device_pairings.py`
- Modify: `backend/app/schemas/__init__.py` (append at end)
- Modify: `backend/app/core/config.py` (after `MAX_LOGIN_ATTEMPTS_PER_15MIN`)
- Modify: `backend/tests/conftest.py` (env block at top)

- [ ] **Step 1: Extend `DeviceToken` and add `DevicePairing`** — in `backend/app/models/__init__.py` replace the whole `DeviceToken` class with:

```python
class DeviceToken(Base):
    __tablename__ = "device_tokens"

    id: Mapped[int] = mapped_column(BigInteger, primary_key=True)
    user_id: Mapped[int] = mapped_column(BigInteger, ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True)
    name: Mapped[str] = mapped_column(String(100), nullable=False)
    token_hash: Mapped[str] = mapped_column(String(64), unique=True, nullable=False)
    kind: Mapped[str] = mapped_column(String(8), nullable=False, server_default=text("'phone'"))
    requested_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), server_default=func.now(), nullable=False)
    request_ip: Mapped[str | None] = mapped_column(String(45), nullable=True)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), server_default=func.now(), nullable=False)
    last_used_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
    revoked_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)

    __table_args__ = (CheckConstraint("kind IN ('phone', 'tv')", name="ck_device_tokens_kind"),)


class DevicePairing(Base):
    __tablename__ = "device_pairings"

    id: Mapped[uuid_lib.UUID] = mapped_column(UUID(as_uuid=True), primary_key=True, default=uuid_lib.uuid4)
    code: Mapped[str] = mapped_column(String(6), nullable=False)
    poll_secret_hash: Mapped[str] = mapped_column(String(64), nullable=False)
    device_name: Mapped[str] = mapped_column(String(100), nullable=False)
    device_kind: Mapped[str] = mapped_column(String(8), nullable=False)
    status: Mapped[str] = mapped_column(String(16), nullable=False, server_default=text("'pending'"))
    confirmed_by: Mapped[int | None] = mapped_column(
        BigInteger, ForeignKey("users.id", ondelete="SET NULL"), nullable=True
    )
    request_ip: Mapped[str | None] = mapped_column(String(45), nullable=True)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), server_default=func.now(), nullable=False)
    expires_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False)

    __table_args__ = (
        CheckConstraint("device_kind IN ('phone', 'tv')", name="ck_device_pairings_kind"),
        CheckConstraint(
            "status IN ('pending', 'confirmed', 'consumed', 'expired')", name="ck_device_pairings_status"
        ),
        Index("uq_device_pairings_code_pending", "code", unique=True, postgresql_where=text("status = 'pending'")),
        Index("ix_device_pairings_expires_at", "expires_at"),
    )
```

(`CheckConstraint`, `Index`, `text`, `UUID`, `uuid_lib` are already imported at the top of the file.)

- [ ] **Step 2: Add the migration** — create `backend/alembic/versions/0005_device_pairings.py`:

```python
"""device_pairings table; device_tokens.kind/requested_at/request_ip

Revision ID: 0005
Revises: 0004
Create Date: 2026-12-01
"""
from alembic import op
import sqlalchemy as sa
from sqlalchemy.dialects import postgresql

revision = "0005"
down_revision = "0004"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.create_table(
        "device_pairings",
        sa.Column("id", postgresql.UUID(as_uuid=True), primary_key=True),
        sa.Column("code", sa.String(6), nullable=False),
        sa.Column("poll_secret_hash", sa.String(64), nullable=False),
        sa.Column("device_name", sa.String(100), nullable=False),
        sa.Column("device_kind", sa.String(8), nullable=False),
        sa.Column("status", sa.String(16), nullable=False, server_default="pending"),
        sa.Column("confirmed_by", sa.BigInteger(), sa.ForeignKey("users.id", ondelete="SET NULL"), nullable=True),
        sa.Column("request_ip", sa.String(45), nullable=True),
        sa.Column("created_at", sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
        sa.Column("expires_at", sa.DateTime(timezone=True), nullable=False),
        sa.CheckConstraint("device_kind IN ('phone', 'tv')", name="ck_device_pairings_kind"),
        sa.CheckConstraint(
            "status IN ('pending', 'confirmed', 'consumed', 'expired')", name="ck_device_pairings_status"
        ),
    )
    op.create_index(
        "uq_device_pairings_code_pending",
        "device_pairings",
        ["code"],
        unique=True,
        postgresql_where=sa.text("status = 'pending'"),
    )
    op.create_index("ix_device_pairings_expires_at", "device_pairings", ["expires_at"])

    op.add_column("device_tokens", sa.Column("kind", sa.String(8), nullable=False, server_default="phone"))
    op.add_column(
        "device_tokens",
        sa.Column("requested_at", sa.DateTime(timezone=True), nullable=False, server_default=sa.func.now()),
    )
    op.add_column("device_tokens", sa.Column("request_ip", sa.String(45), nullable=True))
    op.execute("UPDATE device_tokens SET requested_at = created_at")
    op.create_check_constraint("ck_device_tokens_kind", "device_tokens", "kind IN ('phone', 'tv')")


def downgrade() -> None:
    op.drop_constraint("ck_device_tokens_kind", "device_tokens", type_="check")
    op.drop_column("device_tokens", "request_ip")
    op.drop_column("device_tokens", "requested_at")
    op.drop_column("device_tokens", "kind")
    op.drop_table("device_pairings")
```

- [ ] **Step 3: Add the DTOs** — append to the end of `backend/app/schemas/__init__.py`:

```python


# ---------- device pairing / devices ----------
DeviceKind = Literal["phone", "tv"]


class PairingCreate(BaseModel):
    device_name: str = Field(min_length=1, max_length=100)
    device_kind: DeviceKind


class PairingCreated(BaseModel):
    pairing_id: uuid_lib.UUID
    code: str
    poll_secret: str
    expires_at: datetime
    poll_interval: int = 3


class PairingPoll(BaseModel):
    poll_secret: str = Field(min_length=1, max_length=128)


class PairingToken(BaseModel):
    token: str
    device_token_id: int


class PairingConfirm(BaseModel):
    code: str = Field(pattern=r"^\d{6}$")


class PairingConfirmed(BaseModel):
    device_name: str
    device_kind: DeviceKind


class DeviceOut(BaseModel):
    id: int
    name: str
    kind: DeviceKind
    owner_username: str
    requested_at: datetime
    request_ip: str | None
    confirmed_at: datetime
    last_used_at: datetime | None


# ---------- media ----------
class StreamUrlOut(BaseModel):
    url: str
    expires_at: datetime


class MediaPage(BaseModel):
    files: list[FileOut]
    next_cursor: str | None = None
```

- [ ] **Step 4: Add the rate-limit settings** — in `backend/app/core/config.py`, directly after the line `MAX_LOGIN_ATTEMPTS_PER_15MIN: int = 5`, add:

```python
    PAIRING_CREATE_PER_10MIN: int = 10
    PAIRING_CONFIRM_PER_10MIN: int = 10
```

- [ ] **Step 5: Relax them for tests** — in `backend/tests/conftest.py`, directly after `os.environ.setdefault("MAX_LOGIN_ATTEMPTS_PER_15MIN", "1000")`, add:

```python
os.environ.setdefault("PAIRING_CREATE_PER_10MIN", "1000")
os.environ.setdefault("PAIRING_CONFIRM_PER_10MIN", "1000")
```

- [ ] **Step 6: Verify the contract imports and the migration applies** (conftest runs `alembic upgrade head` on a fresh Postgres):

Run: `source /Users/aleksandr/.copilot/session-state/998ee1e7-6e22-4fc1-9c47-081f413b306f/files/backend-test-env.sh && python -c "import app.main, app.schemas; print('ok')" && pytest -q`
Expected: `ok`, then `37 passed`.

- [ ] **Step 7: Commit**

```bash
git add backend/app/models/__init__.py backend/alembic/versions/0005_device_pairings.py backend/app/schemas/__init__.py backend/app/core/config.py backend/tests/conftest.py
git commit -m "feat(api): device_pairings schema and devices/media DTOs (migration 0005)

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 2: Device tokens record kind and request info; family-wide repo queries

**Files:**
- Modify: `backend/app/repositories/device_tokens.py`
- Modify: `backend/app/api/v1/auth.py` (`create_device_token`)
- Test: `backend/tests/test_device_tokens.py` (append), `backend/tests/test_devices.py` (create)

- [ ] **Step 1: Write the failing tests** — append to `backend/tests/test_device_tokens.py`:

```python


async def test_phone_login_records_kind_and_request_info(client):
    from app.models import DeviceToken
    body = await _create_token(client, name="Kind phone")
    async with await _db() as db:
        row = await db.get(DeviceToken, body["id"])
    assert row.kind == "phone"
    assert row.request_ip == "127.0.0.1"
    assert abs((row.requested_at - row.created_at).total_seconds()) < 5
```

Create `backend/tests/test_devices.py`:

```python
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
```

- [ ] **Step 2: Run them to verify they fail**

Run: `source /Users/aleksandr/.copilot/session-state/998ee1e7-6e22-4fc1-9c47-081f413b306f/files/backend-test-env.sh && pytest tests/test_device_tokens.py tests/test_devices.py -q`
Expected: 2 failed — `test_phone_login_records_kind_and_request_info` (`assert None == '127.0.0.1'`) and `test_list_all_active_includes_every_user` (`TypeError: create() got an unexpected keyword argument 'kind'`); the other 10 pass.

- [ ] **Step 3: Implement the repository changes** — replace the whole of `backend/app/repositories/device_tokens.py` with:

```python
from __future__ import annotations

import hashlib
import secrets
from datetime import datetime

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.time import utcnow
from app.models import DeviceToken, User


def hash_token(raw: str) -> str:
    return hashlib.sha256(raw.encode()).hexdigest()


async def create(
    db: AsyncSession,
    *,
    user_id: int,
    name: str,
    kind: str = "phone",
    requested_at: datetime | None = None,
    request_ip: str | None = None,
) -> tuple[DeviceToken, str]:
    raw = secrets.token_urlsafe(32)
    row = DeviceToken(
        user_id=user_id,
        name=name,
        token_hash=hash_token(raw),
        kind=kind,
        requested_at=requested_at or utcnow(),
        request_ip=request_ip,
    )
    db.add(row)
    await db.flush()
    return row, raw


async def get_active(db: AsyncSession, raw: str) -> DeviceToken | None:
    res = await db.execute(
        select(DeviceToken).where(DeviceToken.token_hash == hash_token(raw), DeviceToken.revoked_at.is_(None))
    )
    row = res.scalar_one_or_none()
    if row is not None:
        row.last_used_at = utcnow()
        await db.flush()
    return row


async def list_for_user(db: AsyncSession, user_id: int) -> list[DeviceToken]:
    res = await db.execute(
        select(DeviceToken)
        .where(DeviceToken.user_id == user_id, DeviceToken.revoked_at.is_(None))
        .order_by(DeviceToken.created_at.desc())
    )
    return list(res.scalars())


async def list_all_active(db: AsyncSession) -> list[tuple[DeviceToken, str]]:
    """Non-revoked tokens of every family member with the owner's username, newest first."""
    res = await db.execute(
        select(DeviceToken, User.username)
        .join(User, User.id == DeviceToken.user_id)
        .where(DeviceToken.revoked_at.is_(None))
        .order_by(DeviceToken.created_at.desc(), DeviceToken.id.desc())
    )
    return [(token, username) for token, username in res.all()]


async def revoke(db: AsyncSession, *, token_id: int, user_id: int) -> bool:
    row = await db.get(DeviceToken, token_id)
    if row is None or row.user_id != user_id or row.revoked_at is not None:
        return False
    row.revoked_at = utcnow()
    await db.flush()
    return True


async def revoke_any(db: AsyncSession, token_id: int) -> DeviceToken | None:
    """Revoke a token regardless of owner. Returns the row, or None if unknown or already revoked."""
    row = await db.get(DeviceToken, token_id)
    if row is None or row.revoked_at is not None:
        return None
    row.revoked_at = utcnow()
    await db.flush()
    return row
```

- [ ] **Step 4: Fill `request_ip` on phone login** — in `backend/app/api/v1/auth.py`, `create_device_token`, replace

```python
    row, raw = await device_tokens_repo.create(db, user_id=user.id, name=payload.device_name)
```

with

```python
    row, raw = await device_tokens_repo.create(
        db, user_id=user.id, name=payload.device_name, request_ip=_ip(request)
    )
```

- [ ] **Step 5: Run the tests to verify they pass**

Run: `source /Users/aleksandr/.copilot/session-state/998ee1e7-6e22-4fc1-9c47-081f413b306f/files/backend-test-env.sh && pytest -q`
Expected: `39 passed`.

- [ ] **Step 6: Commit**

```bash
git add backend/app/repositories/device_tokens.py backend/app/api/v1/auth.py backend/tests/test_device_tokens.py backend/tests/test_devices.py
git commit -m "feat(api): device tokens record kind, requested_at and request IP

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 3: Pairing — create and poll endpoints

**Files:**
- Create: `backend/app/repositories/device_pairings.py`
- Modify: `backend/app/api/v1/auth.py` (imports, limiters, two endpoints)
- Test: `backend/tests/test_pairing.py` (create)

- [ ] **Step 1: Write the failing tests** — create `backend/tests/test_pairing.py`:

```python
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
```

- [ ] **Step 2: Run them to verify they fail**

Run: `source /Users/aleksandr/.copilot/session-state/998ee1e7-6e22-4fc1-9c47-081f413b306f/files/backend-test-env.sh && pytest tests/test_pairing.py -q`
Expected: `7 failed` — no route exists yet, so creates get `404 Not Found` (`assert 404 == 201`, `assert 404 == 422`), and the monkeypatch tests fail with `AttributeError: <module 'app.api.v1.auth' …> has no attribute '_pairing_create_limiter'` / `ImportError: cannot import name 'device_pairings'`.

- [ ] **Step 3: Write the repository** — create `backend/app/repositories/device_pairings.py`:

```python
"""Device pairing: a TV shows a 6-digit code, a signed-in user confirms it, the TV's poll mints the token."""
from __future__ import annotations

import hmac
import secrets
import uuid as uuid_lib
from dataclasses import dataclass
from datetime import timedelta
from typing import Literal

from sqlalchemy import select, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.time import utcnow
from app.models import DevicePairing, DeviceToken
from app.repositories import device_tokens as device_tokens_repo

PAIRING_TTL = timedelta(minutes=10)
_CODE_ATTEMPTS = 20


class CodeSpaceExhausted(RuntimeError):
    pass


@dataclass
class PollOutcome:
    state: Literal["pending", "issued", "gone"]
    token: DeviceToken | None = None
    raw_token: str | None = None


def _new_code() -> str:
    return f"{secrets.randbelow(1_000_000):06d}"


async def expire_stale(db: AsyncSession) -> None:
    await db.execute(
        update(DevicePairing)
        .where(DevicePairing.status.in_(("pending", "confirmed")), DevicePairing.expires_at <= utcnow())
        .values(status="expired")
    )


async def create(
    db: AsyncSession, *, device_name: str, device_kind: str, request_ip: str | None
) -> tuple[DevicePairing, str]:
    """Create a pending pairing with a code unique among pending pairings. Returns (row, plaintext poll secret)."""
    await expire_stale(db)
    for _ in range(_CODE_ATTEMPTS):
        code = _new_code()
        taken = await db.execute(
            select(DevicePairing.id).where(DevicePairing.code == code, DevicePairing.status == "pending")
        )
        if taken.first() is None:
            break
    else:
        raise CodeSpaceExhausted("Could not allocate a unique pairing code")

    secret = secrets.token_urlsafe(32)
    now = utcnow()
    row = DevicePairing(
        id=uuid_lib.uuid4(),
        code=code,
        poll_secret_hash=device_tokens_repo.hash_token(secret),
        device_name=device_name,
        device_kind=device_kind,
        status="pending",
        request_ip=request_ip,
        created_at=now,
        expires_at=now + PAIRING_TTL,
    )
    db.add(row)
    await db.flush()
    return row, secret


async def poll(db: AsyncSession, *, pairing_id: uuid_lib.UUID, poll_secret: str) -> PollOutcome | None:
    """None for an unknown id or wrong secret. A confirmed pairing is consumed exactly once."""
    res = await db.execute(select(DevicePairing).where(DevicePairing.id == pairing_id).with_for_update())
    row = res.scalar_one_or_none()
    if row is None or not hmac.compare_digest(row.poll_secret_hash, device_tokens_repo.hash_token(poll_secret)):
        return None

    if row.status in ("pending", "confirmed") and row.expires_at <= utcnow():
        row.status = "expired"
    if row.status == "confirmed" and row.confirmed_by is None:
        row.status = "expired"

    if row.status == "pending":
        return PollOutcome("pending")
    if row.status == "confirmed":
        token, raw = await device_tokens_repo.create(
            db,
            user_id=row.confirmed_by,
            name=row.device_name,
            kind=row.device_kind,
            requested_at=row.created_at,
            request_ip=row.request_ip,
        )
        row.status = "consumed"
        await db.flush()
        return PollOutcome("issued", token, raw)
    await db.flush()
    return PollOutcome("gone")
```

- [ ] **Step 4: Add the endpoints** — in `backend/app/api/v1/auth.py`:

Replace the import block at the top (everything from `from __future__ import annotations` through `from app.utils.ratelimit import RateLimiter`) with:

```python
from __future__ import annotations

import uuid as uuid_lib

from fastapi import APIRouter, Depends, HTTPException, Request, Response, status
from fastapi.responses import JSONResponse
from pydantic import BaseModel
from sqlalchemy.ext.asyncio import AsyncSession

from app.auth.dependencies import CurrentUser, require_csrf
from app.auth.password import verify_password
from app.core.config import settings
from app.db.session import get_db
from app.repositories import audit as audit_repo
from app.repositories import device_pairings as device_pairings_repo
from app.repositories import device_tokens as device_tokens_repo
from app.repositories import sessions as sessions_repo
from app.repositories import users as users_repo
from app.schemas import (
    DeviceTokenCreate,
    DeviceTokenCreated,
    DeviceTokenOut,
    PairingConfirm,
    PairingConfirmed,
    PairingCreate,
    PairingCreated,
    PairingPoll,
    PairingToken,
)
from app.utils.ratelimit import RateLimiter
```

Replace the line `_login_limiter = RateLimiter(settings.MAX_LOGIN_ATTEMPTS_PER_15MIN, 900)` with:

```python
_login_limiter = RateLimiter(settings.MAX_LOGIN_ATTEMPTS_PER_15MIN, 900)
_pairing_create_limiter = RateLimiter(settings.PAIRING_CREATE_PER_10MIN, 600)
_pairing_confirm_limiter = RateLimiter(settings.PAIRING_CONFIRM_PER_10MIN, 600)
```

Append at the end of the file:

```python


# ---------- device pairing (TV sign-in by code) ----------
@router.post("/pairings", response_model=PairingCreated, status_code=status.HTTP_201_CREATED)
async def create_pairing(payload: PairingCreate, request: Request, db: AsyncSession = Depends(get_db)):
    # Anonymous and CSRF-free: the response is only useful to the device that asked for it.
    _pairing_create_limiter.check(f"pairing:{_ip(request)}")
    try:
        row, secret = await device_pairings_repo.create(
            db, device_name=payload.device_name, device_kind=payload.device_kind, request_ip=_ip(request)
        )
    except device_pairings_repo.CodeSpaceExhausted:
        raise HTTPException(status_code=status.HTTP_503_SERVICE_UNAVAILABLE, detail="No pairing codes available, try again later")
    return PairingCreated(
        pairing_id=row.id, code=row.code, poll_secret=secret, expires_at=row.expires_at, poll_interval=3
    )


@router.post(
    "/pairings/{pairing_id}/poll",
    response_model=PairingToken,
    responses={202: {"description": "Not confirmed yet"}, 404: {}, 410: {"description": "Expired or already used"}},
)
async def poll_pairing(
    pairing_id: uuid_lib.UUID, payload: PairingPoll, request: Request, db: AsyncSession = Depends(get_db)
):
    outcome = await device_pairings_repo.poll(db, pairing_id=pairing_id, poll_secret=payload.poll_secret)
    if outcome is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Pairing not found")
    if outcome.state == "pending":
        return JSONResponse(status_code=status.HTTP_202_ACCEPTED, content={"status": "pending"})
    if outcome.state == "gone":
        await db.commit()  # keep the 'expired' status despite the error response
        raise HTTPException(status_code=status.HTTP_410_GONE, detail="Pairing expired or already used")
    token = outcome.token
    await audit_repo.log(db, user_id=token.user_id, action="device_token_create", entity_type="device_token",
                         entity_id=token.id, extra={"name": token.name, "kind": token.kind, "via": "pairing"},
                         ip=_ip(request))
    await db.commit()
    return PairingToken(token=outcome.raw_token, device_token_id=token.id)
```

- [ ] **Step 5: Run the tests to verify they pass**

Run: `source /Users/aleksandr/.copilot/session-state/998ee1e7-6e22-4fc1-9c47-081f413b306f/files/backend-test-env.sh && pytest -q`
Expected: `46 passed`.

- [ ] **Step 6: Commit**

```bash
git add backend/app/repositories/device_pairings.py backend/app/api/v1/auth.py backend/tests/test_pairing.py
git commit -m "feat(api): create and poll device pairings

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 4: Pairing — confirm by code and one-time token issue

**Files:**
- Modify: `backend/app/repositories/device_pairings.py` (append `confirm`)
- Modify: `backend/app/api/v1/auth.py` (append confirm endpoint)
- Test: `backend/tests/test_pairing.py` (append)

- [ ] **Step 1: Write the failing tests** — append to `backend/tests/test_pairing.py`:

```python


async def test_pairing_lifecycle_issues_token_once(auth_client):
    from sqlalchemy import select
    from app.models import AuditLog, DevicePairing, DeviceToken
    from app.repositories.device_tokens import hash_token

    p = await _create(auth_client)
    assert (await _poll(auth_client, p)).status_code == 202

    r = await auth_client.post(CONFIRM, json={"code": p["code"]}, headers=HDR)
    assert r.status_code == 200, r.text
    assert r.json() == {"device_name": "Living room TV", "device_kind": "tv"}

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
```

- [ ] **Step 2: Run them to verify they fail**

Run: `source /Users/aleksandr/.copilot/session-state/998ee1e7-6e22-4fc1-9c47-081f413b306f/files/backend-test-env.sh && pytest tests/test_pairing.py -q`
Expected: `4 failed, 8 passed`. `POST /api/v1/auth/pairings/confirm` matches no route yet, so it returns `404`: the lifecycle test fails with `assert 404 == 200`, the session/CSRF test with `assert 404 == 401`, the malformed-code test with `assert 404 == 422`, and the rate-limit test with `assert 404 == 429`. `test_expired_code_cannot_be_confirmed_or_polled` already passes (its assertions are 404/410, and Task 3's poll handles expiry); it keeps passing for the right reason after Step 4.

- [ ] **Step 3: Add `confirm` to the repository** — append to `backend/app/repositories/device_pairings.py`:

```python


async def confirm(db: AsyncSession, *, code: str, user_id: int) -> DevicePairing | None:
    """Mark the pending, unexpired pairing with this code as confirmed by user_id."""
    await expire_stale(db)
    res = await db.execute(
        select(DevicePairing)
        .where(DevicePairing.code == code, DevicePairing.status == "pending")
        .with_for_update()
    )
    row = res.scalar_one_or_none()
    if row is None:
        return None
    row.status = "confirmed"
    row.confirmed_by = user_id
    await db.flush()
    return row
```

- [ ] **Step 4: Add the endpoint** — append to `backend/app/api/v1/auth.py`:

```python


@router.post("/pairings/confirm", response_model=PairingConfirmed, dependencies=[Depends(require_csrf)])
async def confirm_pairing(
    payload: PairingConfirm, request: Request, user: CurrentUser, db: AsyncSession = Depends(get_db)
):
    _pairing_confirm_limiter.check(f"pairing-confirm:{user.id}")
    row = await device_pairings_repo.confirm(db, code=payload.code, user_id=user.id)
    if row is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Pairing code not found")
    await audit_repo.log(db, user_id=user.id, action="device_pairing_confirm", entity_type="device_pairing",
                         entity_id=None,
                         extra={"pairing_id": str(row.id), "device_name": row.device_name,
                                "device_kind": row.device_kind},
                         ip=_ip(request))
    return PairingConfirmed(device_name=row.device_name, device_kind=row.device_kind)
```

- [ ] **Step 5: Run the tests to verify they pass**

Run: `source /Users/aleksandr/.copilot/session-state/998ee1e7-6e22-4fc1-9c47-081f413b306f/files/backend-test-env.sh && pytest -q`
Expected: `51 passed`.

- [ ] **Step 6: Commit**

```bash
git add backend/app/repositories/device_pairings.py backend/app/api/v1/auth.py backend/tests/test_pairing.py
git commit -m "feat(api): confirm pairing codes from the web session

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 5: Family-wide `/api/v1/devices` list and revoke

**Files:**
- Create: `backend/app/api/v1/devices.py`
- Modify: `backend/app/api/v1/router.py`
- Test: `backend/tests/test_devices.py` (append)

- [ ] **Step 1: Write the failing tests** — append to `backend/tests/test_devices.py`:

```python


async def test_devices_lists_all_family_devices(auth_client):
    other_id, other_name = await _make_user()
    dev_id, _ = await _token_for(other_id, "Grandma TV", kind="tv", ip="192.168.1.20")

    r = await auth_client.get("/api/v1/devices")
    assert r.status_code == 200, r.text
    item = {d["id"]: d for d in r.json()}[dev_id]
    assert set(item) == {
        "id", "name", "kind", "owner_username", "requested_at", "request_ip", "confirmed_at", "last_used_at",
    }
    assert item["name"] == "Grandma TV"
    assert item["kind"] == "tv"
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
```

- [ ] **Step 2: Run them to verify they fail**

Run: `source /Users/aleksandr/.copilot/session-state/998ee1e7-6e22-4fc1-9c47-081f413b306f/files/backend-test-env.sh && pytest tests/test_devices.py -q`
Expected: `5 failed, 1 passed` — `/api/v1/devices` does not exist (`assert 404 == 200`, `assert 404 == 401`, `assert 404 == 403`).

- [ ] **Step 3: Write the router** — create `backend/app/api/v1/devices.py`:

```python
"""Family-wide Devices: every non-revoked device token of every user; any member may revoke any device."""
from __future__ import annotations

from fastapi import APIRouter, Depends, HTTPException, Request, status
from sqlalchemy.ext.asyncio import AsyncSession

from app.auth.dependencies import CurrentUser, require_csrf
from app.db.session import get_db
from app.repositories import audit as audit_repo
from app.repositories import device_tokens as device_tokens_repo
from app.schemas import DeviceOut

router = APIRouter()


def _ip(r: Request) -> str | None:
    return r.client.host if r.client else None


@router.get("", response_model=list[DeviceOut])
async def list_devices(user: CurrentUser, db: AsyncSession = Depends(get_db)):
    rows = await device_tokens_repo.list_all_active(db)
    return [
        DeviceOut(
            id=token.id,
            name=token.name,
            kind=token.kind,
            owner_username=username,
            requested_at=token.requested_at,
            request_ip=token.request_ip,
            confirmed_at=token.created_at,
            last_used_at=token.last_used_at,
        )
        for token, username in rows
    ]


@router.delete("/{device_id}", status_code=status.HTTP_204_NO_CONTENT, dependencies=[Depends(require_csrf)])
async def revoke_device(device_id: int, request: Request, user: CurrentUser, db: AsyncSession = Depends(get_db)):
    row = await device_tokens_repo.revoke_any(db, device_id)
    if row is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Device not found")
    await audit_repo.log(db, user_id=user.id, action="device_token_revoke", entity_type="device_token",
                         entity_id=device_id, extra={"name": row.name, "owner_id": row.user_id}, ip=_ip(request))
```

- [ ] **Step 4: Mount it** — in `backend/app/api/v1/router.py`, add `devices,` to the import list (alphabetically, after `auth,`):

```python
from app.api.v1 import (
    audit,
    auth,
    devices,
    downloads,
    files,
    folders,
    health,
    previews,
    shares,
    tags,
    trash,
    uploads,
    zip as zip_router,
)
```

and append after the `downloads` include:

```python
api_router.include_router(devices.router, prefix="/devices", tags=["devices"])
```

- [ ] **Step 5: Run the tests to verify they pass**

Run: `source /Users/aleksandr/.copilot/session-state/998ee1e7-6e22-4fc1-9c47-081f413b306f/files/backend-test-env.sh && pytest -q`
Expected: `56 passed`.

- [ ] **Step 6: Commit**

```bash
git add backend/app/api/v1/devices.py backend/app/api/v1/router.py backend/tests/test_devices.py
git commit -m "feat(api): family-wide devices list and revoke

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 6: `GET /files/{id}/stream-url` — presigned S3 URL for images and videos

**Files:**
- Modify: `backend/app/storage/object_store.py` (`presign_get_url`)
- Modify: `backend/app/api/v1/files.py` (imports + new endpoint)
- Test: `backend/tests/test_media.py` (create)

- [ ] **Step 1: Write the failing tests** — create `backend/tests/test_media.py`:

```python
"""Media endpoints for the TV: presigned stream URLs, Recent feed, Random images."""
import uuid
from datetime import datetime, timedelta, timezone
from urllib.parse import parse_qs, urlparse

import httpx


async def _db():
    from app.db import session as ses
    return ses.AsyncSessionLocal()


async def _insert_file(
    name: str,
    content_type: str,
    *,
    created_at: datetime | None = None,
    deleted: bool = False,
    s3_key: str | None = None,
) -> int:
    """Insert a File row directly (no S3 object unless the caller uploads one to s3_key)."""
    from app.core.time import utcnow
    from app.models import File
    async with await _db() as db:
        f = File(
            folder_id=1,
            name=f"{uuid.uuid4().hex[:8]}-{name}",
            size_bytes=10,
            content_type=content_type,
            s3_key=s3_key or f"test/{uuid.uuid4()}",
            created_at=created_at or utcnow(),
            deleted_at=utcnow() if deleted else None,
        )
        db.add(f)
        await db.commit()
        return f.id


async def test_stream_url_is_presigned_for_images(auth_client):
    from app.storage.object_store import object_store
    key = f"test/{uuid.uuid4()}.jpg"
    await object_store.put_object(key, b"jpeg-bytes", "image/jpeg")
    fid = await _insert_file("photo.jpg", "image/jpeg", s3_key=key)

    r = await auth_client.get(f"/api/v1/files/{fid}/stream-url")
    assert r.status_code == 200, r.text
    body = r.json()
    query = parse_qs(urlparse(body["url"]).query)
    assert query["X-Amz-Expires"] == ["21600"]
    assert query["response-content-type"] == ["image/jpeg"]
    ttl = datetime.fromisoformat(body["expires_at"]) - datetime.now(timezone.utc)
    assert timedelta(hours=5, minutes=59) < ttl <= timedelta(hours=6)

    async with httpx.AsyncClient() as s3:
        got = await s3.get(body["url"])
    assert got.status_code == 200
    assert got.content == b"jpeg-bytes"


async def test_stream_url_only_for_media(auth_client):
    video = await _insert_file("clip.mp4", "video/mp4")
    pdf = await _insert_file("doc.pdf", "application/pdf")
    r = await auth_client.get(f"/api/v1/files/{video}/stream-url")
    assert r.status_code == 200
    assert parse_qs(urlparse(r.json()["url"]).query)["response-content-type"] == ["video/mp4"]
    assert (await auth_client.get(f"/api/v1/files/{pdf}/stream-url")).status_code == 415


async def test_stream_url_not_for_deleted_files(auth_client):
    fid = await _insert_file("gone.jpg", "image/jpeg", deleted=True)
    assert (await auth_client.get(f"/api/v1/files/{fid}/stream-url")).status_code == 404
```

- [ ] **Step 2: Run them to verify they fail**

Run: `source /Users/aleksandr/.copilot/session-state/998ee1e7-6e22-4fc1-9c47-081f413b306f/files/backend-test-env.sh && pytest tests/test_media.py -q`
Expected: `2 failed, 1 passed` — `test_stream_url_is_presigned_for_images` and `test_stream_url_only_for_media` get `404` from the missing route (`assert 404 == 200`); the deleted-file test already passes because no route matches (it will keep passing for the right reason after Step 4).

- [ ] **Step 3: Let presigned URLs override the response Content-Type** — in `backend/app/storage/object_store.py` replace the whole `presign_get_url` method with:

```python
    async def presign_get_url(
        self, key: str, expires_in: int = 300, response_content_type: str | None = None
    ) -> str:
        """Return a presigned GET URL for the object (client-side computation, no network call)."""
        params = {"Bucket": self.bucket, "Key": key}
        if response_content_type:
            params["ResponseContentType"] = response_content_type
        async with s3_client() as c:
            return await c.generate_presigned_url("get_object", Params=params, ExpiresIn=expires_in)
```

- [ ] **Step 4: Add the endpoint** — in `backend/app/api/v1/files.py`:

Add to the imports (after `from urllib.parse import quote`):

```python
from datetime import timedelta
```

and (after `from app.auth.dependencies import CurrentUser, require_csrf`):

```python
from app.core.time import utcnow
```

Change `from app.schemas import FileOut, FilePatch` to:

```python
from app.schemas import FileOut, FilePatch, StreamUrlOut
```

Add directly below `router = APIRouter()`:

```python

STREAM_URL_TTL = timedelta(hours=6)
```

Add directly after the `get_file` endpoint:

```python


@router.get("/{file_id}/stream-url", response_model=StreamUrlOut)
async def stream_url(file_id: int, user: CurrentUser, db: AsyncSession = Depends(get_db)):
    f = await files_repo.get(db, file_id)
    ct = (f.content_type or "").lower()
    if not (ct.startswith("image/") or ct.startswith("video/")):
        raise HTTPException(status.HTTP_415_UNSUPPORTED_MEDIA_TYPE, "Only images and videos can be streamed")
    expires_at = utcnow() + STREAM_URL_TTL
    url = await object_store.presign_get_url(
        f.s3_key, expires_in=int(STREAM_URL_TTL.total_seconds()), response_content_type=f.content_type
    )
    return StreamUrlOut(url=url, expires_at=expires_at)
```

- [ ] **Step 5: Run the tests to verify they pass**

Run: `source /Users/aleksandr/.copilot/session-state/998ee1e7-6e22-4fc1-9c47-081f413b306f/files/backend-test-env.sh && pytest -q`
Expected: `59 passed`.

- [ ] **Step 6: Commit**

```bash
git add backend/app/storage/object_store.py backend/app/api/v1/files.py backend/tests/test_media.py
git commit -m "feat(api): presigned stream-url for images and videos

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 7: `GET /media/recent` (cursor paging) and `GET /media/random`

**Files:**
- Create: `backend/app/utils/cursor.py`
- Modify: `backend/app/repositories/files.py` (imports + two functions)
- Create: `backend/app/api/v1/media.py`
- Modify: `backend/app/api/v1/router.py`
- Test: `backend/tests/test_media.py` (append)

- [ ] **Step 1: Write the failing tests** — append to `backend/tests/test_media.py`:

```python


async def _all_recent_ids(client, limit: int = 2) -> list[int]:
    ids: list[int] = []
    cursor = None
    for _ in range(1000):
        params = {"limit": limit}
        if cursor:
            params["cursor"] = cursor
        r = await client.get("/api/v1/media/recent", params=params)
        assert r.status_code == 200, r.text
        body = r.json()
        assert len(body["files"]) <= limit
        for f in body["files"]:
            assert f["content_type"].split("/")[0] in ("image", "video")
        ids += [f["id"] for f in body["files"]]
        cursor = body["next_cursor"]
        if cursor is None:
            return ids
    raise AssertionError("recent paging did not terminate")


async def test_recent_newest_first_paged_and_filtered(auth_client):
    base = datetime(2001, 1, 1, tzinfo=timezone.utc)
    old = await _insert_file("old.jpg", "image/jpeg", created_at=base)
    tie_a = await _insert_file("tie-a.jpg", "image/jpeg", created_at=base + timedelta(hours=1))
    tie_b = await _insert_file("tie-b.png", "image/png", created_at=base + timedelta(hours=1))
    video = await _insert_file("clip.mp4", "video/mp4", created_at=base + timedelta(minutes=90))
    newest = await _insert_file("new.heic", "image/heic", created_at=base + timedelta(hours=2))
    deleted = await _insert_file("deleted.jpg", "image/jpeg", created_at=base + timedelta(hours=3), deleted=True)
    pdf = await _insert_file("doc.pdf", "application/pdf", created_at=base + timedelta(hours=4))

    ids = await _all_recent_ids(auth_client, limit=2)

    assert len(ids) == len(set(ids))
    expected = [newest, video, tie_b, tie_a, old]
    assert [i for i in ids if i in set(expected)] == expected
    assert deleted not in ids
    assert pdf not in ids


async def test_recent_limits_and_bad_cursor(auth_client):
    r = await auth_client.get("/api/v1/media/recent")
    assert r.status_code == 200
    assert len(r.json()["files"]) <= 60
    assert (await auth_client.get("/api/v1/media/recent", params={"limit": 0})).status_code == 422
    assert (await auth_client.get("/api/v1/media/recent", params={"limit": 201})).status_code == 422
    assert (await auth_client.get("/api/v1/media/recent", params={"cursor": "garbage"})).status_code == 400


async def test_random_returns_only_images(auth_client):
    image = await _insert_file("frame.jpg", "image/jpeg")
    video = await _insert_file("frame.mp4", "video/mp4")
    pdf = await _insert_file("frame.pdf", "application/pdf")
    gone = await _insert_file("frame-gone.jpg", "image/jpeg", deleted=True)

    r = await auth_client.get("/api/v1/media/random", params={"count": 200})
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["next_cursor"] is None
    ids = [f["id"] for f in body["files"]]
    assert all(f["content_type"].startswith("image/") for f in body["files"])
    assert image in ids
    assert video not in ids and pdf not in ids and gone not in ids

    small = await auth_client.get("/api/v1/media/random", params={"count": 1})
    assert len(small.json()["files"]) == 1
    assert (await auth_client.get("/api/v1/media/random", params={"count": 0})).status_code == 422
```

- [ ] **Step 2: Run them to verify they fail**

Run: `source /Users/aleksandr/.copilot/session-state/998ee1e7-6e22-4fc1-9c47-081f413b306f/files/backend-test-env.sh && pytest tests/test_media.py -q`
Expected: `3 failed, 3 passed` — `/api/v1/media/*` does not exist (`assert 404 == 200`).

- [ ] **Step 3: Write the cursor helper** — create `backend/app/utils/cursor.py`:

```python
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
```

- [ ] **Step 4: Add the queries** — in `backend/app/repositories/files.py`:

Change the imports `from datetime import timedelta` and `from sqlalchemy import and_, func, select, update` to:

```python
from datetime import datetime, timedelta

from sqlalchemy import and_, func, or_, select, update
```

Append at the end of the file:

```python


def _is_media():
    ct = func.lower(File.content_type)
    return or_(ct.like("image/%"), ct.like("video/%"))


async def list_recent_media(
    db: AsyncSession, *, limit: int, before: tuple[datetime, int] | None = None
) -> list[File]:
    """Non-deleted images and videos, newest created_at first (ties: higher id first), strictly after `before`."""
    q = (
        select(File)
        .options(selectinload(File.tags))
        .where(File.deleted_at.is_(None), _is_media())
    )
    if before is not None:
        ts, row_id = before
        q = q.where(or_(File.created_at < ts, and_(File.created_at == ts, File.id < row_id)))
    q = q.order_by(File.created_at.desc(), File.id.desc()).limit(limit)
    res = await db.execute(q)
    return list(res.scalars())


async def random_images(db: AsyncSession, *, count: int) -> list[File]:
    res = await db.execute(
        select(File)
        .options(selectinload(File.tags))
        .where(File.deleted_at.is_(None), func.lower(File.content_type).like("image/%"))
        .order_by(func.random())
        .limit(count)
    )
    return list(res.scalars())
```

- [ ] **Step 5: Write the router** — create `backend/app/api/v1/media.py`:

```python
"""Cross-folder media feeds for the TV: Recent (paged) and Random images (Photo frame)."""
from __future__ import annotations

from fastapi import APIRouter, Depends, Query
from sqlalchemy.ext.asyncio import AsyncSession

from app.auth.dependencies import CurrentUser
from app.core.errors import BadRequest
from app.db.session import get_db
from app.repositories import files as files_repo
from app.schemas import FileOut, MediaPage
from app.utils import cursor as cursor_util

router = APIRouter()


@router.get("/recent", response_model=MediaPage)
async def recent_media(
    user: CurrentUser,
    cursor: str | None = Query(default=None),
    limit: int = Query(default=60, ge=1, le=200),
    db: AsyncSession = Depends(get_db),
):
    before = None
    if cursor:
        try:
            before = cursor_util.decode(cursor)
        except ValueError:
            raise BadRequest("Invalid cursor")
    rows = await files_repo.list_recent_media(db, limit=limit + 1, before=before)
    page = rows[:limit]
    next_cursor = cursor_util.encode(page[-1].created_at, page[-1].id) if len(rows) > limit else None
    return MediaPage(files=[FileOut.model_validate(f) for f in page], next_cursor=next_cursor)


@router.get("/random", response_model=MediaPage)
async def random_media(
    user: CurrentUser,
    count: int = Query(default=50, ge=1, le=200),
    db: AsyncSession = Depends(get_db),
):
    rows = await files_repo.random_images(db, count=count)
    return MediaPage(files=[FileOut.model_validate(f) for f in rows])
```

- [ ] **Step 6: Mount it** — in `backend/app/api/v1/router.py` add `media,` to the import list after `health,`:

```python
from app.api.v1 import (
    audit,
    auth,
    devices,
    downloads,
    files,
    folders,
    health,
    media,
    previews,
    shares,
    tags,
    trash,
    uploads,
    zip as zip_router,
)
```

and append:

```python
api_router.include_router(media.router, prefix="/media", tags=["media"])
```

- [ ] **Step 7: Run the tests to verify they pass**

Run: `source /Users/aleksandr/.copilot/session-state/998ee1e7-6e22-4fc1-9c47-081f413b306f/files/backend-test-env.sh && pytest -q`
Expected: `62 passed`.

- [ ] **Step 8: Commit**

```bash
git add backend/app/utils/cursor.py backend/app/repositories/files.py backend/app/api/v1/media.py backend/app/api/v1/router.py backend/tests/test_media.py
git commit -m "feat(api): recent media feed with cursor paging and random images

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 8: Web Devices page (connect by code, family devices, revoke)

**Files:**
- Modify: `frontend/src/types/api.ts` (append)
- Create: `frontend/src/api/devices.ts`
- Create: `frontend/src/routes/DevicesPage.tsx`
- Modify: `frontend/src/locales/en.json`, `frontend/src/locales/ru.json`
- Test: `frontend/tests/devicesPage.test.tsx` (create)

- [ ] **Step 1: Add the types** — append to `frontend/src/types/api.ts`:

```ts

export type DeviceKind = 'phone' | 'tv'

export interface Device {
  id: number
  name: string
  kind: DeviceKind
  owner_username: string
  requested_at: string
  request_ip: string | null
  confirmed_at: string
  last_used_at: string | null
}

export interface PairingConfirmed {
  device_name: string
  device_kind: DeviceKind
}
```

- [ ] **Step 2: Add the API module** — create `frontend/src/api/devices.ts`:

```ts
import { api } from './client'
import type { Device, PairingConfirmed } from '@/types/api'

export const devicesApi = {
  list: () => api<Device[]>('/devices'),
  revoke: (id: number) => api<void>(`/devices/${id}`, { method: 'DELETE' }),
  confirmPairing: (code: string) =>
    api<PairingConfirmed>('/auth/pairings/confirm', { method: 'POST', json: { code } }),
}
```

- [ ] **Step 3: Write the failing page test** — create `frontend/tests/devicesPage.test.tsx`:

```tsx
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import i18n from '@/i18n/config'
import { DevicesPage } from '@/routes/DevicesPage'
import type { Device } from '@/types/api'

const toastMock = vi.hoisted(() => ({ success: vi.fn(), error: vi.fn() }))
vi.mock('react-hot-toast', () => ({ default: toastMock }))

const devices: Device[] = [
  {
    id: 7,
    name: 'Living room TV',
    kind: 'tv',
    owner_username: 'alice',
    requested_at: '2026-12-01T10:00:00Z',
    request_ip: '10.0.0.5',
    confirmed_at: '2026-12-01T10:01:00Z',
    last_used_at: null,
  },
  {
    id: 3,
    name: 'Pixel 8',
    kind: 'phone',
    owner_username: 'bob',
    requested_at: '2026-11-20T09:00:00Z',
    request_ip: '10.0.0.9',
    confirmed_at: '2026-11-20T09:00:00Z',
    last_used_at: '2026-11-30T18:00:00Z',
  },
]

interface FakeResponse {
  ok: boolean
  status: number
  headers: { get: (name: string) => string | null }
  json: () => Promise<unknown>
  text: () => Promise<string>
}

function jsonResponse(status: number, body?: unknown): FakeResponse {
  return {
    ok: status >= 200 && status < 300,
    status,
    headers: {
      get: (name) => (name.toLowerCase() === 'content-type' && body !== undefined ? 'application/json' : null),
    },
    json: async () => body,
    text: async () => (body === undefined ? '' : JSON.stringify(body)),
  }
}

interface Call {
  url: string
  method: string
  body: unknown
  headers: Headers
}

let calls: Call[]
let confirmResponse: FakeResponse

beforeAll(async () => {
  await i18n.changeLanguage('en')
})

beforeEach(() => {
  calls = []
  toastMock.success.mockReset()
  toastMock.error.mockReset()
  confirmResponse = jsonResponse(200, { device_name: 'Living room TV', device_kind: 'tv' })
  vi.stubGlobal(
    'fetch',
    vi.fn(async (url: string, init: RequestInit = {}) => {
      const method = (init.method || 'GET').toUpperCase()
      calls.push({
        url,
        method,
        body: init.body ? JSON.parse(String(init.body)) : undefined,
        headers: new Headers(init.headers),
      })
      if (url === '/api/v1/devices' && method === 'GET') return jsonResponse(200, devices)
      if (url === '/api/v1/auth/pairings/confirm' && method === 'POST') return confirmResponse
      if (url.startsWith('/api/v1/devices/') && method === 'DELETE') return jsonResponse(204)
      return jsonResponse(500, { detail: 'unexpected request' })
    }),
  )
})

afterEach(() => {
  vi.unstubAllGlobals()
})

function renderPage() {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
  return render(
    <QueryClientProvider client={qc}>
      <DevicesPage />
    </QueryClientProvider>,
  )
}

describe('DevicesPage', () => {
  it('lists all family devices with owner and request info', async () => {
    renderPage()
    expect(await screen.findByText('Living room TV')).toBeInTheDocument()
    expect(screen.getByText('Pixel 8')).toBeInTheDocument()
    expect(screen.getByText(/from 10\.0\.0\.5$/)).toBeInTheDocument()
    expect(screen.getByText(/^alice, /)).toBeInTheDocument()
    expect(screen.getByText(/^bob, /)).toBeInTheDocument()
    expect(screen.getByText('never')).toBeInTheDocument()
  })

  it('confirms a pairing code and shows the device name', async () => {
    renderPage()
    await screen.findByText('Pixel 8')
    const connect = screen.getByRole('button', { name: 'Connect' })
    expect(connect).toBeDisabled()

    fireEvent.change(screen.getByLabelText('Code'), { target: { value: '12a3456' } })
    expect(screen.getByLabelText('Code')).toHaveValue('123456')
    fireEvent.click(connect)

    await waitFor(() => expect(toastMock.success).toHaveBeenCalledWith('Connected: Living room TV'))
    const call = calls.find((c) => c.url === '/api/v1/auth/pairings/confirm')
    expect(call?.method).toBe('POST')
    expect(call?.body).toEqual({ code: '123456' })
    expect(call?.headers.get('X-Requested-With')).toBe('fetch')
    expect(screen.getByLabelText('Code')).toHaveValue('')
  })

  it('explains an unknown or expired code', async () => {
    confirmResponse = jsonResponse(404, { detail: 'Pairing code not found' })
    renderPage()
    await screen.findByText('Pixel 8')
    fireEvent.change(screen.getByLabelText('Code'), { target: { value: '000000' } })
    fireEvent.click(screen.getByRole('button', { name: 'Connect' }))
    await waitFor(() =>
      expect(toastMock.error).toHaveBeenCalledWith('Code not found or expired. Check the TV for a new code.'),
    )
  })

  it('revokes a device only after confirmation', async () => {
    renderPage()
    await screen.findByText('Living room TV')
    fireEvent.click(screen.getAllByRole('button', { name: 'Revoke' })[0])

    expect(screen.getByText('Revoke device?')).toBeInTheDocument()
    expect(calls.some((c) => c.method === 'DELETE')).toBe(false)

    fireEvent.click(screen.getByRole('button', { name: 'Yes, revoke' }))
    await waitFor(() =>
      expect(calls.some((c) => c.method === 'DELETE' && c.url === '/api/v1/devices/7')).toBe(true),
    )
    await waitFor(() => expect(toastMock.success).toHaveBeenCalledWith('Device revoked'))
  })
})
```

- [ ] **Step 4: Run it to verify it fails**

Run (from `frontend/`): `npm test -- --run tests/devicesPage.test.tsx`
Expected: FAIL — `Failed to resolve import "@/routes/DevicesPage"` (`Test Files  1 failed`).

- [ ] **Step 5: Add the translations** — in `frontend/src/locales/en.json`:

add `"devices": "Devices"` to the `navigation` object (after `"androidApp"`, add a comma to the previous line), so it reads:

```json
  "navigation": {
    "trash": "Trash",
    "downloads": "Downloads",
    "home": "Home",
    "newFolder": "New folder",
    "upload": "Upload",
    "list": "List",
    "grid": "Grid",
    "androidApp": "Download Android app",
    "devices": "Devices"
  },
```

and add a new top-level `devices` object directly after the `downloads` object:

```json
  "devices": {
    "title": "Devices",
    "subtitle": "Phones and TVs of the whole family that are signed in to the archive.",
    "connectTitle": "Connect a TV",
    "connectHint": "Enter the 6-digit code shown on the TV screen.",
    "codeLabel": "Code",
    "connect": "Connect",
    "connected": "Connected: {{name}}",
    "codeNotFound": "Code not found or expired. Check the TV for a new code.",
    "listTitle": "Family devices",
    "empty": "No devices are signed in yet.",
    "colKind": "Type",
    "colName": "Name",
    "colRequested": "Requested",
    "colConfirmed": "Confirmed by",
    "colLastUsed": "Last used",
    "kindPhone": "Phone",
    "kindTv": "TV",
    "requestedFrom": "{{date}} from {{ip}}",
    "confirmedBy": "{{user}}, {{date}}",
    "revoke": "Revoke",
    "revokeTitle": "Revoke device?",
    "revokeMessage": "\"{{name}}\" will be signed out and has to be connected again.",
    "revokeConfirm": "Yes, revoke",
    "revoked": "Device revoked"
  },
```

In `frontend/src/locales/ru.json` add `"devices": "Устройства"` to `navigation` the same way (after `"androidApp"`), and after the `downloads` object:

```json
  "devices": {
    "title": "Устройства",
    "subtitle": "Телефоны и телевизоры всей семьи, подключённые к архиву.",
    "connectTitle": "Подключить телевизор",
    "connectHint": "Введите 6-значный код с экрана телевизора.",
    "codeLabel": "Код",
    "connect": "Подключить",
    "connected": "Подключено: {{name}}",
    "codeNotFound": "Код не найден или устарел. Посмотрите новый код на телевизоре.",
    "listTitle": "Устройства семьи",
    "empty": "Пока нет подключённых устройств.",
    "colKind": "Тип",
    "colName": "Название",
    "colRequested": "Запрос",
    "colConfirmed": "Подтвердил",
    "colLastUsed": "Последнее использование",
    "kindPhone": "Телефон",
    "kindTv": "Телевизор",
    "requestedFrom": "{{date}} с {{ip}}",
    "confirmedBy": "{{user}}, {{date}}",
    "revoke": "Отключить",
    "revokeTitle": "Отключить устройство?",
    "revokeMessage": "«{{name}}» выйдет из архива, и его придётся подключить заново.",
    "revokeConfirm": "Да, отключить",
    "revoked": "Устройство отключено"
  },
```

Check both files still parse: `node -e "JSON.parse(require('fs').readFileSync('src/locales/en.json'));JSON.parse(require('fs').readFileSync('src/locales/ru.json'));console.log('ok')"` → `ok`.

- [ ] **Step 6: Write the page** — create `frontend/src/routes/DevicesPage.tsx`:

```tsx
import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import toast from 'react-hot-toast'
import { Loader2, Smartphone, Tv } from 'lucide-react'
import { devicesApi } from '@/api/devices'
import { HttpError } from '@/api/client'
import { ConfirmDialog } from '@/components/dialogs/ConfirmDialog'
import { mapErrorToI18n } from '@/i18n/errors'
import { formatDateTime } from '@/lib/formatters'
import type { Device } from '@/types/api'

const CODE_RE = /^\d{6}$/

export function DevicesPage() {
  const { t } = useTranslation()
  const qc = useQueryClient()
  const [code, setCode] = useState('')
  const [toRevoke, setToRevoke] = useState<Device | null>(null)

  // The TV's token is created when it next polls (≤3 s after confirm), so keep the list fresh.
  const devices = useQuery({ queryKey: ['devices'], queryFn: devicesApi.list, refetchInterval: 5000 })

  const confirm = useMutation({
    mutationFn: (c: string) => devicesApi.confirmPairing(c),
    onSuccess: (res) => {
      toast.success(t('devices.connected', { name: res.device_name }))
      setCode('')
      qc.invalidateQueries({ queryKey: ['devices'] })
    },
    onError: (e: unknown) => {
      toast.error(e instanceof HttpError && e.status === 404 ? t('devices.codeNotFound') : mapErrorToI18n(t, e))
    },
  })

  const revoke = useMutation({
    mutationFn: (id: number) => devicesApi.revoke(id),
    onSuccess: () => {
      toast.success(t('devices.revoked'))
      qc.invalidateQueries({ queryKey: ['devices'] })
    },
    onError: (e: unknown) => toast.error(mapErrorToI18n(t, e)),
  })

  const list = devices.data ?? []

  return (
    <div className="mx-auto max-w-5xl space-y-6 p-4">
      <div>
        <h2 className="text-lg font-semibold text-ink">{t('devices.title')}</h2>
        <p className="text-xs text-ink-muted">{t('devices.subtitle')}</p>
      </div>

      <section className="space-y-2 rounded border border-surface-strong bg-surface p-4">
        <h3 className="text-sm font-semibold text-ink">{t('devices.connectTitle')}</h3>
        <p className="text-xs text-ink-muted">{t('devices.connectHint')}</p>
        <form
          className="flex flex-wrap items-end gap-2"
          onSubmit={(e) => {
            e.preventDefault()
            if (CODE_RE.test(code)) confirm.mutate(code)
          }}
        >
          <label className="flex flex-col gap-1 text-sm text-ink">
            {t('devices.codeLabel')}
            <input
              value={code}
              onChange={(e) => setCode(e.target.value.replace(/\D/g, '').slice(0, 6))}
              inputMode="numeric"
              autoComplete="one-time-code"
              placeholder="123456"
              maxLength={6}
              className="input !w-40 font-mono text-lg tracking-widest"
            />
          </label>
          <button type="submit" className="btn-primary" disabled={!CODE_RE.test(code) || confirm.isPending}>
            {t('devices.connect')}
          </button>
        </form>
      </section>

      <section className="space-y-2">
        <h3 className="text-sm font-semibold text-ink">{t('devices.listTitle')}</h3>
        <div className="overflow-x-auto rounded border border-surface-strong bg-surface">
          {devices.isLoading ? (
            <div className="flex justify-center p-6 text-ink-muted">
              <Loader2 className="animate-spin" />
            </div>
          ) : devices.isError ? (
            <div className="p-6 text-sm text-red-600">{mapErrorToI18n(t, devices.error)}</div>
          ) : list.length === 0 ? (
            <div className="p-6 text-center text-sm text-ink-muted">{t('devices.empty')}</div>
          ) : (
            <table className="w-full text-left text-sm">
              <thead className="border-b border-surface-strong bg-surface-muted text-xs text-ink-muted">
                <tr>
                  <th className="px-3 py-2 font-medium">{t('devices.colKind')}</th>
                  <th className="px-3 py-2 font-medium">{t('devices.colName')}</th>
                  <th className="px-3 py-2 font-medium">{t('devices.colRequested')}</th>
                  <th className="px-3 py-2 font-medium">{t('devices.colConfirmed')}</th>
                  <th className="px-3 py-2 font-medium">{t('devices.colLastUsed')}</th>
                  <th className="px-3 py-2" />
                </tr>
              </thead>
              <tbody>
                {list.map((d) => (
                  <tr key={d.id} className="border-b border-surface-strong last:border-b-0">
                    <td className="px-3 py-2 text-ink-muted">
                      {d.kind === 'tv' ? (
                        <Tv size={16} aria-label={t('devices.kindTv')} />
                      ) : (
                        <Smartphone size={16} aria-label={t('devices.kindPhone')} />
                      )}
                    </td>
                    <td className="px-3 py-2 font-medium text-ink">{d.name}</td>
                    <td className="px-3 py-2 text-xs text-ink-muted">
                      {t('devices.requestedFrom', { date: formatDateTime(d.requested_at), ip: d.request_ip ?? '—' })}
                    </td>
                    <td className="px-3 py-2 text-xs text-ink-muted">
                      {t('devices.confirmedBy', { user: d.owner_username, date: formatDateTime(d.confirmed_at) })}
                    </td>
                    <td className="px-3 py-2 text-xs text-ink-muted">
                      {d.last_used_at ? formatDateTime(d.last_used_at) : t('common.never')}
                    </td>
                    <td className="px-3 py-2 text-right">
                      <button className="btn-ghost text-red-600" onClick={() => setToRevoke(d)}>
                        {t('devices.revoke')}
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>
      </section>

      <ConfirmDialog
        open={toRevoke !== null}
        onClose={() => setToRevoke(null)}
        onConfirm={() => {
          if (toRevoke) revoke.mutate(toRevoke.id)
        }}
        title={t('devices.revokeTitle')}
        message={t('devices.revokeMessage', { name: toRevoke?.name ?? '' })}
        confirmText={t('devices.revokeConfirm')}
        danger
      />
    </div>
  )
}
```

- [ ] **Step 7: Run type-check and tests to verify they pass**

Run (from `frontend/`): `npx tsc --noEmit -p . && npm test -- --run`
Expected: no tsc output; `Test Files  5 passed (5)`, `Tests  13 passed (13)`.

- [ ] **Step 8: Commit**

```bash
git add frontend/src/types/api.ts frontend/src/api/devices.ts frontend/src/routes/DevicesPage.tsx frontend/src/locales/en.json frontend/src/locales/ru.json frontend/tests/devicesPage.test.tsx
git commit -m "feat(web): Devices page with pairing-code confirm and revoke

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 9: Route `/devices` and Topbar link

**Files:**
- Modify: `frontend/src/App.tsx`
- Modify: `frontend/src/components/layout/Topbar.tsx`

This is wiring only; the page behaviour is covered by Task 8's tests. Verification is type-check + production build.

- [ ] **Step 1: Add the route** — in `frontend/src/App.tsx` add the import after the `DownloadsPage` import:

```tsx
import { DevicesPage } from '@/routes/DevicesPage'
```

and add the route after `<Route path="/downloads" element={<DownloadsPage />} />`:

```tsx
        <Route path="/devices" element={<DevicesPage />} />
```

- [ ] **Step 2: Add the Topbar link** — in `frontend/src/components/layout/Topbar.tsx` change the lucide import to:

```tsx
import { LogOut, User as UserIcon, Trash2, Archive, Download, LayoutGrid, List, Smartphone, MonitorSmartphone } from 'lucide-react'
```

and insert, directly before the `<a href="/android/family-archive-uploader.apk" …>` element:

```tsx
        <Link
          to="/devices"
          className="rounded p-2 text-ink-muted hover:bg-surface-muted"
          title={t('navigation.devices')}
        >
          <MonitorSmartphone size={18} />
        </Link>
```

- [ ] **Step 3: Verify type-check, tests and build**

Run (from `frontend/`): `npx tsc --noEmit -p . && npm test -- --run && npm run build`
Expected: no tsc errors; `Tests  13 passed (13)`; Vite prints `✓ built in …` with no errors.

- [ ] **Step 4: Commit**

```bash
git add frontend/src/App.tsx frontend/src/components/layout/Topbar.tsx
git commit -m "feat(web): /devices route and Topbar link

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 10: Documentation — README and technical architecture

**Files:**
- Modify: `README.md` (new section after "## Android app (`android/`)" and before "## Documentation")
- Modify: `docs/02-technical-architecture.md` (§2.2 routes row, §2.3 ObjectStore list, new §3.5, §4 schema, §5 decision table)

- [ ] **Step 1: README** — insert this section directly before the line `## Documentation `:

```markdown
## Devices and TV pairing
The **Devices** page (`/devices`, monitor icon in the top bar) lists every phone and TV signed in to the
archive for **all** family members: name, type, when and from which IP it was requested, who confirmed it,
and when it was last used. Any family member can revoke any device; it is signed out on its next request.

**Connect a TV:** the TV app shows a 6-digit code. Enter it under "Connect a TV" on the Devices page.
Codes expire after 10 minutes; the TV then shows a new one automatically.

API (all under `/api/v1`):

| Method | Path | Auth | Purpose |
|---|---|---|---|
| `POST` | `/auth/pairings` | none, rate-limited per IP | TV asks for a code: `{device_name, device_kind}` → `201 {pairing_id, code, poll_secret, expires_at, poll_interval}` |
| `POST` | `/auth/pairings/{id}/poll` | `poll_secret` in body | `202` pending · `200 {token, device_token_id}` once after confirm · `410` expired/used · `404` |
| `POST` | `/auth/pairings/confirm` | session + CSRF, rate-limited per user | Confirm `{code}` → `{device_name, device_kind}` |
| `GET` | `/devices` | session or Bearer | All non-revoked devices of all users |
| `DELETE` | `/devices/{id}` | session + CSRF | Revoke any device |
| `GET` | `/files/{id}/stream-url` | session or Bearer | 6-hour presigned S3 URL for an image/video (`415` otherwise) |
| `GET` | `/media/recent?cursor=&limit=60` | session or Bearer | Newest images/videos across all folders, cursor-paged |
| `GET` | `/media/random?count=50` | session or Bearer | Random images (TV photo frame) |

The device token is created only when the TV's poll picks up a confirmed pairing, so the server never
stores a token in plaintext. See the [TV design spec](./docs/superpowers/specs/2026-12-01-android-tv-viewer-design.md).

```

- [ ] **Step 2: Architecture §2.2** — in `docs/02-technical-architecture.md` replace the routes row

```markdown
| Routes | `routes/` | `LoginPage`, `BrowserPage`, `TrashPage`, `SharePage`, `NotFoundPage`. |
```

with

```markdown
| Routes | `routes/` | `LoginPage`, `BrowserPage`, `TrashPage`, `DownloadsPage`, `DevicesPage`, `SharePage`, `NotFoundPage`. |
```

- [ ] **Step 3: Architecture §2.3** — replace

```markdown
  `put_object`, `get_object_stream`, `get_range_bytes`, `head_object`,
  `delete_object`, `copy_object`, `create_multipart`, `upload_part`,
  `list_parts`, `complete_multipart`, `abort_multipart`. **All other code uses
  these and only these.**
```

with

```markdown
  `put_object`, `get_object_stream`, `get_range_bytes`, `head_object`,
  `presign_get_url`, `delete_object`, `copy_object`, `create_multipart`,
  `upload_part`, `list_parts`, `complete_multipart`, `abort_multipart`.
  **All other code uses these and only these.**
```

- [ ] **Step 4: Architecture §3.5** — insert directly before the line `## 4. Database schema`:

~~~markdown
### 3.5 Device pairing (TV sign-in) and TV media
```
TV:  POST /auth/pairings {device_name, device_kind}      → 201 {pairing_id, code, poll_secret, expires_at}
TV:  POST /auth/pairings/{id}/poll {poll_secret}  (every 3 s) → 202 while pending
Web: POST /auth/pairings/confirm {code}  (session + CSRF)     → pairing.status = confirmed, confirmed_by = user
TV:  POST /auth/pairings/{id}/poll                            → device token minted now, pairing = consumed,
                                                                200 {token, device_token_id}; later polls → 410
```
- Only `sha256(poll_secret)` and `sha256(token)` are stored. Pairings expire after 10 minutes.
- Codes are unique among `pending` pairings (partial unique index).
- The TV loads originals and videos **directly from S3**: `GET /files/{id}/stream-url` returns a 6-hour
  presigned GET URL with `response-content-type` set; the VPS serves only JSON and thumbnails.
- `GET /media/recent` (keyset cursor on `created_at DESC, id DESC`) and `GET /media/random` (images only)
  feed the TV's Recent screen and Photo frame.

~~~

- [ ] **Step 5: Architecture §4 schema** — inside the schema code block, insert directly before the `audit_log` block (the line `audit_log` followed by `─────────`):

```
device_tokens                                 device_pairings
─────────────                                 ───────────────
id            BIGSERIAL PK                    id               UUID PK
user_id       BIGINT FK→users ON DELETE       code             VARCHAR(6)
              CASCADE                         poll_secret_hash VARCHAR(64)  (sha256)
name          VARCHAR(100)                    device_name      VARCHAR(100)
token_hash    VARCHAR(64) UNIQUE (sha256)     device_kind      phone | tv
kind          phone | tv                      status           pending | confirmed | consumed | expired
requested_at  TIMESTAMPTZ                     confirmed_by     BIGINT FK→users NULL
request_ip    VARCHAR(45) NULL                request_ip       VARCHAR(45) NULL
created_at    TIMESTAMPTZ (= confirmed)       created_at       TIMESTAMPTZ
last_used_at  TIMESTAMPTZ NULL                expires_at       TIMESTAMPTZ (created + 10 min)
revoked_at    TIMESTAMPTZ NULL                UNIQUE(code) WHERE status = 'pending'


```

and in the `audit_log` block replace

```
action        TEXT      (login, logout, mkdir, rename, move, delete, restore,
                         upload, download, share_create, share_revoke, share_download)
```

with

```
action        TEXT      (login, logout, mkdir, rename, move, delete, restore,
                         upload, download, share_create, share_revoke, share_download,
                         device_token_create, device_token_revoke, device_pairing_confirm)
```

- [ ] **Step 6: Architecture §5 decision** — replace the row that starts with `| **All bytes through the backend** (no presigned URLs) |` with:

```markdown
| **All bytes through the backend** (no presigned URLs) — *except TV streaming* | Single auth surface, single audit point, share links can do password / expiry / counter without trusting the storage provider. The TV viewer is the one exception: `GET /files/{id}/stream-url` hands a signed-in device a 6-hour presigned GET URL for images/videos, so 4K video does not pass through the VPS. | Presigned URLs everywhere would offload more bandwidth; rejected for the web app because traffic is small and one auth model is simpler. |
```

- [ ] **Step 7: Verify nothing else references the old wording and the full suites still pass**

Run: `grep -n "presign_get_url\|device_pairings\|/devices" README.md docs/02-technical-architecture.md | head`
Expected: hits in the new README section, §2.3, §3.5 and §4.

Run: `source /Users/aleksandr/.copilot/session-state/998ee1e7-6e22-4fc1-9c47-081f413b306f/files/backend-test-env.sh && pytest -q`
Expected: `62 passed`.

- [ ] **Step 8: Commit**

```bash
git add README.md docs/02-technical-architecture.md
git commit -m "docs: devices, TV pairing and media endpoints

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

## Self-review

**Spec coverage (Stage 1):**
- `device_pairings` table + migration `0005` → Task 1. `device_tokens.kind/requested_at/request_ip` → Task 1 (schema), Task 2 (phone login fills them), Task 3 (pairing fills them at consumption).
- `POST /auth/pairings` (no auth, per-IP limit, unique code) → Task 3. Poll 202/200-once/410/404, token created at consumption → Tasks 3–4. Confirm (session + CSRF, per-user limit, 404 unknown/expired) → Task 4.
- Audit `device_pairing_confirm`, `device_token_create` at consumption, `device_token_revoke` → Tasks 3, 4, 5.
- `GET /devices`, `DELETE /devices/{id}` family-wide; old `/auth/device-tokens` untouched → Task 5 (existing tests keep passing).
- `GET /files/{id}/stream-url` (6 h, `ResponseContentType`, 415) → Task 6.
- `GET /media/recent` (cursor, image/video, not deleted, newest first) and `GET /media/random` (images) → Task 7.
- Web Devices page: connect form + toast, family table with requested/confirmed/last used, revoke with confirmation, revoked hidden → Task 8; `/devices` route + Topbar → Task 9. TV APK link → deferred to Plan 3 (ambiguity 8).
- Spec "Testing — Backend" bullets → tests in Tasks 2–7; "Web (vitest)" → Task 8.
- README and architecture docs → Task 10.

**Placeholder scan:** every code step has full code; no TBD/TODO.

**Type consistency:** `device_tokens_repo.create(..., kind, requested_at, request_ip)` (Task 2) is what `device_pairings.poll` calls (Task 3). `list_all_active` returns `(DeviceToken, username)` tuples consumed in Task 5. `PollOutcome.state/token/raw_token` used in Task 3's endpoint. `_pairing_create_limiter` / `_pairing_confirm_limiter` / `_new_code` names match the monkeypatches. `presign_get_url(..., response_content_type=)` (Task 6) matches its call. `MediaPage`, `StreamUrlOut`, `DeviceOut`, `Pairing*` are defined in Task 1. Frontend `Device`, `PairingConfirmed`, `devicesApi.list/revoke/confirmPairing` and locale keys match between Task 8's page and test.
