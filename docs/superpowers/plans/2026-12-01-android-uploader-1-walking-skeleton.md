# Android Uploader — Plan 1: Walking Skeleton

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Prove the end-to-end wiring: an Android app logs in, obtains a device token, and uploads one hardcoded file into the archive root folder via a WorkManager worker using Bearer auth.

**Architecture:** Backend gets a `device_tokens` table, `POST/GET/DELETE /auth/device-tokens`, and `CurrentUser` that accepts `Authorization: Bearer` (Bearer requests skip CSRF). A new Gradle project in `android/` (Kotlin, Compose, Room, WorkManager, Retrofit) contains the seams from the spec — `ArchiveApi`, `UploadQueue`, `MediaSource`, `TokenStore`, `UploadWorker` — with only trivial behaviour.

**Tech Stack:** FastAPI + SQLAlchemy async + Alembic + pytest/testcontainers (existing); Kotlin 2.1, AGP 8.7, Jetpack Compose, Room 2.6, WorkManager 2.10, Retrofit 2.11 + kotlinx.serialization, OkHttp MockWebServer, Robolectric 4.14.

**Spec:** `docs/superpowers/specs/2026-12-01-android-uploader-design.md`

**Roadmap (separate plans, written after this one is done):**
- Plan 2 — Auto-upload: `on_conflict=rename`, MediaStore scanner with watermarks, album/folder settings, resume via `GET /uploads/{id}`, foreground notification, 401 handling.
- Plan 3 — Share target + web "Devices" page.

**Assumptions (verified):**
- Root folder has id `1` (seeded in `backend/alembic/versions/0001_initial.py:181`).
- `get_db` commits on success (`backend/app/db/session.py`), so repo functions only `flush()`.
- Backend tests need Docker (testcontainers Postgres). Run from `backend/`: `pytest -q`.
- `PUT /uploads/{id}/parts/{n}` reads the raw request body (`backend/app/api/v1/uploads.py:65-78`).
- No Android SDK on the dev Mac; installed JDK is 24 (AGP needs 17). Task 5 installs the toolchain.

---

## File Structure

Backend (modify/create):
- `backend/app/models/__init__.py` — add `DeviceToken` model.
- `backend/alembic/versions/0003_device_tokens.py` — migration.
- `backend/app/repositories/device_tokens.py` — create / lookup / list / revoke; token hashing.
- `backend/app/schemas/__init__.py` — `DeviceTokenCreate`, `DeviceTokenCreated`, `DeviceTokenOut`.
- `backend/app/api/v1/auth.py` — device-token endpoints.
- `backend/app/auth/dependencies.py` — Bearer support in `CurrentUser` and `require_csrf`.
- `backend/tests/test_device_tokens.py` — tests incl. the backend acceptance test.

Android (all new, under `android/`):
- `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`, `app/build.gradle.kts` — build.
- `app/src/main/AndroidManifest.xml`, `app/src/debug/AndroidManifest.xml`, `app/src/debug/res/xml/network_security_config.xml`.
- `app/src/main/java/com/familyarchive/uploader/`
  - `api/ApiModels.kt` — DTOs. `api/ArchiveApi.kt` — Retrofit interface. `api/ApiFactory.kt` — OkHttp + Bearer.
  - `auth/TokenStore.kt` — interface + `EncryptedTokenStore`. `auth/AuthRepository.kt` — login → device token.
  - `queue/UploadItem.kt` — Room entity + status/source constants. `queue/UploadQueue.kt` — DAO. `queue/AppDatabase.kt`.
  - `media/MediaSource.kt` — interface + `SkeletonMediaSource`.
  - `upload/Uploader.kt` — init → parts → complete. `upload/UploadWorker.kt` — worker + factory + scheduler.
  - `AppGraph.kt`, `UploaderApp.kt` — wiring. `ui/MainActivity.kt` — Compose login + home.
- `app/src/test/...` — `UploadWorkerTest.kt`, `AuthRepositoryTest.kt`, `InMemoryTokenStore.kt`, `robolectric.properties`.
- `.github/workflows/tests.yml` — add Android job.

---

### Task 1: DeviceToken model + migration (contract)

**Files:**
- Modify: `backend/app/models/__init__.py` (append after `Session` class)
- Create: `backend/alembic/versions/0003_device_tokens.py`

- [ ] **Step 1: Add the model** — insert after the `Session` class in `backend/app/models/__init__.py`:

```python
class DeviceToken(Base):
    __tablename__ = "device_tokens"

    id: Mapped[int] = mapped_column(BigInteger, primary_key=True)
    user_id: Mapped[int] = mapped_column(BigInteger, ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True)
    name: Mapped[str] = mapped_column(String(100), nullable=False)
    token_hash: Mapped[str] = mapped_column(String(64), unique=True, nullable=False)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), server_default=func.now(), nullable=False)
    last_used_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
    revoked_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
```

- [ ] **Step 2: Add the migration** — `backend/alembic/versions/0003_device_tokens.py`:

```python
"""add device_tokens table

Revision ID: 0003
Revises: 0002
Create Date: 2026-12-01
"""
from alembic import op
import sqlalchemy as sa

revision = "0003"
down_revision = "0002"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.create_table(
        "device_tokens",
        sa.Column("id", sa.BigInteger(), primary_key=True),
        sa.Column("user_id", sa.BigInteger(), sa.ForeignKey("users.id", ondelete="CASCADE"), nullable=False),
        sa.Column("name", sa.String(100), nullable=False),
        sa.Column("token_hash", sa.String(64), nullable=False, unique=True),
        sa.Column("created_at", sa.DateTime(timezone=True), server_default=sa.func.now(), nullable=False),
        sa.Column("last_used_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("revoked_at", sa.DateTime(timezone=True), nullable=True),
    )
    op.create_index("ix_device_tokens_user_id", "device_tokens", ["user_id"])


def downgrade() -> None:
    op.drop_table("device_tokens")
```

- [ ] **Step 3: Verify migration applies** — the test fixture runs `alembic upgrade head`:

Run: `cd backend && pytest tests/test_auth.py -q`
Expected: 4 passed.

- [ ] **Step 4: Commit**

```bash
git add backend/app/models/__init__.py backend/alembic/versions/0003_device_tokens.py
git commit -m "feat(backend): add device_tokens model and migration"
```

---

### Task 2: Device token repository

**Files:**
- Create: `backend/app/repositories/device_tokens.py`
- Test: `backend/tests/test_device_tokens.py`

- [ ] **Step 1: Write the failing tests** — create `backend/tests/test_device_tokens.py`:

```python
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
```

Note: `_db()` reads `app.db.session.AsyncSessionLocal` at call time because the `setup_db` fixture rebinds it; do not import it at module top.

- [ ] **Step 2: Run to verify failure**

Run: `cd backend && pytest tests/test_device_tokens.py -q`
Expected: FAIL — `ImportError: cannot import name 'device_tokens' from 'app.repositories'`.

- [ ] **Step 3: Implement** — `backend/app/repositories/device_tokens.py`:

```python
from __future__ import annotations

import hashlib
import secrets

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.core.time import utcnow
from app.models import DeviceToken


def hash_token(raw: str) -> str:
    return hashlib.sha256(raw.encode()).hexdigest()


async def create(db: AsyncSession, *, user_id: int, name: str) -> tuple[DeviceToken, str]:
    raw = secrets.token_urlsafe(32)
    row = DeviceToken(user_id=user_id, name=name, token_hash=hash_token(raw))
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


async def revoke(db: AsyncSession, *, token_id: int, user_id: int) -> bool:
    row = await db.get(DeviceToken, token_id)
    if row is None or row.user_id != user_id or row.revoked_at is not None:
        return False
    row.revoked_at = utcnow()
    await db.flush()
    return True
```

- [ ] **Step 4: Run tests**

Run: `cd backend && pytest tests/test_device_tokens.py -q`
Expected: 2 passed.

- [ ] **Step 5: Commit**

```bash
git add backend/app/repositories/device_tokens.py backend/tests/test_device_tokens.py
git commit -m "feat(backend): device token repository"
```

---

### Task 3: Device token endpoints

**Files:**
- Modify: `backend/app/schemas/__init__.py` (add a `# ---------- device tokens ----------` section at the end)
- Modify: `backend/app/api/v1/auth.py`
- Test: `backend/tests/test_device_tokens.py`

- [ ] **Step 1: Write failing tests** — append to `backend/tests/test_device_tokens.py`:

```python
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
```

- [ ] **Step 2: Run to verify failure**

Run: `cd backend && pytest tests/test_device_tokens.py -q`
Expected: the 3 new tests FAIL with 404/405 (route missing).

- [ ] **Step 3: Add schemas** — append to `backend/app/schemas/__init__.py`:

```python
# ---------- device tokens ----------
class DeviceTokenCreate(BaseModel):
    username: str
    password: str
    device_name: str = Field(min_length=1, max_length=100)


class DeviceTokenCreated(BaseModel):
    id: int
    name: str
    token: str


class DeviceTokenOut(_ORM):
    id: int
    name: str
    created_at: datetime
    last_used_at: datetime | None
```

- [ ] **Step 4: Add endpoints** — in `backend/app/api/v1/auth.py` add imports:

```python
from app.repositories import audit as audit_repo
from app.repositories import device_tokens as device_tokens_repo
from app.schemas import DeviceTokenCreate, DeviceTokenCreated, DeviceTokenOut
```

and append:

```python
@router.post("/device-tokens", response_model=DeviceTokenCreated, status_code=status.HTTP_201_CREATED)
async def create_device_token(payload: DeviceTokenCreate, request: Request, db: AsyncSession = Depends(get_db)):
    # No CSRF check: credentials are in the body, so a cross-site request cannot forge it.
    _login_limiter.check(f"device-token:{_ip(request)}")
    user = await users_repo.get_by_username(db, payload.username)
    if not user or not verify_password(user.password_hash, payload.password):
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid credentials")
    row, raw = await device_tokens_repo.create(db, user_id=user.id, name=payload.device_name)
    await audit_repo.log(db, user_id=user.id, action="device_token_create", entity_type="device_token",
                         entity_id=row.id, extra={"name": row.name}, ip=_ip(request))
    return DeviceTokenCreated(id=row.id, name=row.name, token=raw)


@router.get("/device-tokens", response_model=list[DeviceTokenOut])
async def list_device_tokens(user: CurrentUser, db: AsyncSession = Depends(get_db)):
    return await device_tokens_repo.list_for_user(db, user.id)


@router.delete("/device-tokens/{token_id}", status_code=status.HTTP_204_NO_CONTENT, dependencies=[Depends(require_csrf)])
async def revoke_device_token(token_id: int, request: Request, user: CurrentUser, db: AsyncSession = Depends(get_db)):
    if not await device_tokens_repo.revoke(db, token_id=token_id, user_id=user.id):
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Device token not found")
    await audit_repo.log(db, user_id=user.id, action="device_token_revoke", entity_type="device_token",
                         entity_id=token_id, extra=None, ip=_ip(request))
```

- [ ] **Step 5: Run tests**

Run: `cd backend && pytest tests/test_device_tokens.py tests/test_auth.py -q`
Expected: all pass (5 device-token + 4 auth).

- [ ] **Step 6: Commit**

```bash
git add backend/app/schemas/__init__.py backend/app/api/v1/auth.py backend/tests/test_device_tokens.py
git commit -m "feat(backend): device token create/list/revoke endpoints"
```

---

### Task 4: Bearer auth in CurrentUser + CSRF bypass (backend acceptance test)

**Files:**
- Modify: `backend/app/auth/dependencies.py`
- Test: `backend/tests/test_device_tokens.py`

- [ ] **Step 1: Write failing tests** — append to `backend/tests/test_device_tokens.py`:

```python
async def test_bearer_authenticates(client):
    token = (await _create_token(client))["token"]
    r = await client.get("/api/v1/auth/me", headers={"Authorization": f"Bearer {token}"})
    assert r.status_code == 200
    assert r.json()["username"] == "tester"


async def test_invalid_bearer_rejected(client):
    r = await client.get("/api/v1/auth/me", headers={"Authorization": "Bearer nope"})
    assert r.status_code == 401


async def test_revoked_bearer_rejected(auth_client):
    created = await _create_token(auth_client)
    await auth_client.delete(f"/api/v1/auth/device-tokens/{created['id']}", headers=HDR)
    r = await auth_client.get("/api/v1/auth/me", headers={"Authorization": f"Bearer {created['token']}"})
    assert r.status_code == 401


async def test_cookie_requests_still_require_csrf(auth_client):
    r = await auth_client.post("/api/v1/folders", json={"parent_id": 1, "name": "csrf-check"})
    assert r.status_code == 403


async def test_acceptance_upload_via_bearer_without_csrf(client):
    """Walking-skeleton acceptance: device token -> init -> part -> complete -> file in folder."""
    token = (await _create_token(client))["token"]
    auth = {"Authorization": f"Bearer {token}"}
    body = b"hello from android"

    init = await client.post(
        "/api/v1/uploads",
        json={"folder_id": 1, "filename": "bearer-skeleton.txt", "size_bytes": len(body), "content_type": "text/plain"},
        headers=auth,
    )
    assert init.status_code == 200, init.text
    up = init.json()["upload"]

    r = await client.put(f"/api/v1/uploads/{up['id']}/parts/1", content=body,
                         headers={**auth, "Content-Type": "application/octet-stream"})
    assert r.status_code == 200, r.text

    done = await client.post(f"/api/v1/uploads/{up['id']}/complete", headers=auth)
    assert done.status_code == 200, done.text

    listing = await client.get("/api/v1/folders/1/children", headers=auth)
    assert "bearer-skeleton.txt" in {f["name"] for f in listing.json()["files"]}
```

- [ ] **Step 2: Run to verify failure**

Run: `cd backend && pytest tests/test_device_tokens.py -q`
Expected: `test_bearer_authenticates`, `test_revoked_bearer_rejected` (gets 200 via cookie instead of 401) and `test_acceptance_upload_via_bearer_without_csrf` FAIL; `test_invalid_bearer_rejected` and `test_cookie_requests_still_require_csrf` may already pass.

- [ ] **Step 3: Implement** — replace `require_csrf` and `_get_current_user` in `backend/app/auth/dependencies.py`:

```python
from app.repositories import device_tokens as device_tokens_repo


def _bearer_token(request: Request) -> str | None:
    scheme, _, value = request.headers.get("Authorization", "").partition(" ")
    value = value.strip()
    return value if scheme.lower() == "bearer" and value else None


async def require_csrf(request: Request) -> None:
    # Browsers never attach Authorization automatically, so Bearer requests are not CSRF-able.
    if _bearer_token(request) is not None:
        return
    if request.headers.get("X-Requested-With") != "fetch":
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="CSRF check failed")


async def _user_from_bearer(db: AsyncSession, raw: str) -> User:
    token = await device_tokens_repo.get_active(db, raw)
    if not token:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid device token")
    user = await users_repo.get_by_id(db, token.user_id)
    if not user:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="User not found")
    return user


async def _get_current_user(
    request: Request,
    db: AsyncSession = Depends(get_db),
) -> User:
    bearer = _bearer_token(request)
    if bearer is not None:
        return await _user_from_bearer(db, bearer)

    raw = request.cookies.get("session_id")
    # ... existing cookie logic unchanged below this line ...
```

Keep the existing cookie-session body of `_get_current_user` after the Bearer branch exactly as it is.

- [ ] **Step 4: Run the full backend suite** (CSRF/auth changes touch every endpoint)

Run: `cd backend && pytest -q`
Expected: all pass.

- [ ] **Step 5: Commit**

```bash
git add backend/app/auth/dependencies.py backend/tests/test_device_tokens.py
git commit -m "feat(backend): accept Bearer device tokens; skip CSRF for Bearer"
```

---

### Task 5: Android toolchain + empty Gradle project that builds

**Files:**
- Create: `android/settings.gradle.kts`, `android/build.gradle.kts`, `android/gradle.properties`, `android/gradle/libs.versions.toml`, `android/app/build.gradle.kts`, `android/app/src/main/AndroidManifest.xml`, `android/.gitignore`, Gradle wrapper files.

- [ ] **Step 1: Install toolchain (macOS, one-time)**

```bash
brew install openjdk@17 gradle
brew install --cask android-commandlinetools
export JAVA_HOME="$(brew --prefix openjdk@17)/libexec/openjdk.jdk/Contents/Home"
export ANDROID_HOME="$(brew --prefix)/share/android-commandlinetools"
yes | sdkmanager --licenses >/dev/null
sdkmanager "platforms;android-35" "build-tools;35.0.0" "platform-tools"
```

Add the two `export` lines to `~/.zshrc`. (Alternative: install Android Studio, which bundles JDK 17 and SDK; also gives an emulator for Task 11.)

Verify: `java -version` → `17.x`; `ls $ANDROID_HOME/platforms` → `android-35`.

- [ ] **Step 2: `android/gradle/libs.versions.toml`**

```toml
[versions]
agp = "8.7.3"
kotlin = "2.1.0"
ksp = "2.1.0-1.0.29"
composeBom = "2024.12.01"
activityCompose = "1.9.3"
lifecycle = "2.8.7"
room = "2.6.1"
work = "2.10.0"
retrofit = "2.11.0"
okhttp = "4.12.0"
serialization = "1.7.3"
coroutines = "1.9.0"
securityCrypto = "1.1.0-alpha06"
junit = "4.13.2"
robolectric = "4.14.1"
androidxTestCore = "1.6.1"

[libraries]
compose-bom = { group = "androidx.compose", name = "compose-bom", version.ref = "composeBom" }
compose-material3 = { group = "androidx.compose.material3", name = "material3" }
compose-ui = { group = "androidx.compose.ui", name = "ui" }
activity-compose = { group = "androidx.activity", name = "activity-compose", version.ref = "activityCompose" }
lifecycle-runtime-compose = { group = "androidx.lifecycle", name = "lifecycle-runtime-compose", version.ref = "lifecycle" }
room-runtime = { group = "androidx.room", name = "room-runtime", version.ref = "room" }
room-ktx = { group = "androidx.room", name = "room-ktx", version.ref = "room" }
room-compiler = { group = "androidx.room", name = "room-compiler", version.ref = "room" }
work-runtime = { group = "androidx.work", name = "work-runtime-ktx", version.ref = "work" }
work-testing = { group = "androidx.work", name = "work-testing", version.ref = "work" }
retrofit = { group = "com.squareup.retrofit2", name = "retrofit", version.ref = "retrofit" }
retrofit-kotlinx = { group = "com.squareup.retrofit2", name = "converter-kotlinx-serialization", version.ref = "retrofit" }
okhttp = { group = "com.squareup.okhttp3", name = "okhttp", version.ref = "okhttp" }
okhttp-mockwebserver = { group = "com.squareup.okhttp3", name = "mockwebserver", version.ref = "okhttp" }
serialization-json = { group = "org.jetbrains.kotlinx", name = "kotlinx-serialization-json", version.ref = "serialization" }
coroutines-test = { group = "org.jetbrains.kotlinx", name = "kotlinx-coroutines-test", version.ref = "coroutines" }
security-crypto = { group = "androidx.security", name = "security-crypto", version.ref = "securityCrypto" }
junit = { group = "junit", name = "junit", version.ref = "junit" }
robolectric = { group = "org.robolectric", name = "robolectric", version.ref = "robolectric" }
androidx-test-core = { group = "androidx.test", name = "core-ktx", version.ref = "androidxTestCore" }

[plugins]
android-application = { id = "com.android.application", version.ref = "agp" }
kotlin-android = { id = "org.jetbrains.kotlin.android", version.ref = "kotlin" }
kotlin-compose = { id = "org.jetbrains.kotlin.plugin.compose", version.ref = "kotlin" }
kotlin-serialization = { id = "org.jetbrains.kotlin.plugin.serialization", version.ref = "kotlin" }
ksp = { id = "com.google.devtools.ksp", version.ref = "ksp" }
```

- [ ] **Step 3: Root build files**

`android/settings.gradle.kts`:

```kotlin
pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "FamilyArchiveUploader"
include(":app")
```

`android/build.gradle.kts`:

```kotlin
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
}
```

`android/gradle.properties`:

```properties
org.gradle.jvmargs=-Xmx2g -Dfile.encoding=UTF-8
android.useAndroidX=true
kotlin.code.style=official
android.nonTransitiveRClass=true
```

`android/.gitignore`:

```gitignore
.gradle/
build/
local.properties
*.iml
.idea/
captures/
```

- [ ] **Step 4: `android/app/build.gradle.kts`**

```kotlin
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.familyarchive.uploader"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.familyarchive.uploader"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.ui)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.work.runtime)
    implementation(libs.retrofit)
    implementation(libs.retrofit.kotlinx)
    implementation(libs.okhttp)
    implementation(libs.serialization.json)
    implementation(libs.security.crypto)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.work.testing)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.coroutines.test)
}
```

- [ ] **Step 5: Minimal manifest** — `android/app/src/main/AndroidManifest.xml` (replaced in Task 10):

```xml
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <uses-permission android:name="android.permission.INTERNET" />
    <application android:label="Family Archive" />
</manifest>
```

- [ ] **Step 6: Generate wrapper and build**

```bash
cd android
gradle wrapper --gradle-version 8.11.1
echo "sdk.dir=$ANDROID_HOME" > local.properties
./gradlew :app:assembleDebug
```

Expected: `BUILD SUCCESSFUL`; `app/build/outputs/apk/debug/app-debug.apk` exists.

- [ ] **Step 7: Commit** (wrapper jar and scripts are committed; `local.properties` is ignored)

```bash
git add android
git commit -m "chore(android): Gradle project skeleton"
```

---

### Task 6: Android contracts (interfaces, DTOs, entity) — compile only

**Files:** create under `android/app/src/main/java/com/familyarchive/uploader/`:
`api/ApiModels.kt`, `api/ArchiveApi.kt`, `auth/TokenStore.kt`, `queue/UploadItem.kt`, `queue/UploadQueue.kt`, `queue/AppDatabase.kt`, `media/MediaSource.kt`

- [ ] **Step 1: `api/ApiModels.kt`**

```kotlin
package com.familyarchive.uploader.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class DeviceTokenCreateDto(
    val username: String,
    val password: String,
    @SerialName("device_name") val deviceName: String,
)

@Serializable
data class DeviceTokenCreatedDto(val id: Long, val name: String, val token: String)

@Serializable
data class UploadCreateDto(
    @SerialName("folder_id") val folderId: Long,
    val filename: String,
    @SerialName("size_bytes") val sizeBytes: Long,
    @SerialName("content_type") val contentType: String,
)

@Serializable
data class UploadPartDto(@SerialName("part_number") val partNumber: Int, val size: Long, val etag: String)

@Serializable
data class UploadDto(
    val id: String,
    @SerialName("folder_id") val folderId: Long,
    val filename: String,
    @SerialName("size_bytes") val sizeBytes: Long,
    @SerialName("chunk_size") val chunkSize: Int,
    @SerialName("total_parts") val totalParts: Int,
    val status: String,
    val parts: List<UploadPartDto> = emptyList(),
)

@Serializable
data class FileDto(
    val id: Long,
    @SerialName("folder_id") val folderId: Long,
    val name: String,
    @SerialName("size_bytes") val sizeBytes: Long,
)

@Serializable
data class UploadInitDto(val action: String, val upload: UploadDto? = null, val file: FileDto? = null)

@Serializable
data class UploadCompleteDto(val file: FileDto)

@Serializable
data class FolderDto(val id: Long, @SerialName("parent_id") val parentId: Long? = null, val name: String)

@Serializable
data class FolderListingDto(val folders: List<FolderDto>, val files: List<FileDto>)

@Serializable
data class FolderCreateDto(@SerialName("parent_id") val parentId: Long, val name: String)
```

- [ ] **Step 2: `api/ArchiveApi.kt`**

```kotlin
package com.familyarchive.uploader.api

import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path

/** Relative paths; base URL is `<server>/api/v1/`. */
interface ArchiveApi {
    @POST("auth/device-tokens")
    suspend fun createDeviceToken(@Body body: DeviceTokenCreateDto): DeviceTokenCreatedDto

    @POST("uploads")
    suspend fun initUpload(@Body body: UploadCreateDto): UploadInitDto

    @PUT("uploads/{id}/parts/{n}")
    suspend fun putPart(@Path("id") uploadId: String, @Path("n") partNumber: Int, @Body body: RequestBody): ResponseBody

    @GET("uploads/{id}")
    suspend fun getUpload(@Path("id") uploadId: String): UploadDto

    @POST("uploads/{id}/complete")
    suspend fun completeUpload(@Path("id") uploadId: String): UploadCompleteDto

    @GET("folders/{id}/children")
    suspend fun listChildren(@Path("id") folderId: Long): FolderListingDto

    @POST("folders")
    suspend fun createFolder(@Body body: FolderCreateDto): FolderDto
}
```

- [ ] **Step 3: `auth/TokenStore.kt`** (interface only now; impl in Task 9)

```kotlin
package com.familyarchive.uploader.auth

/** Persists the server base URL (`.../api/v1/`) and the device token. */
interface TokenStore {
    val serverUrl: String?
    val token: String?
    fun save(serverUrl: String, token: String)
    fun clear()
}
```

- [ ] **Step 4: `queue/UploadItem.kt`**

```kotlin
package com.familyarchive.uploader.queue

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

object UploadStatus {
    const val PENDING = "PENDING"
    const val UPLOADING = "UPLOADING"
    const val DONE = "DONE"
    const val SKIPPED = "SKIPPED"
    const val FAILED = "FAILED"
}

object UploadSource {
    const val AUTO = "AUTO"
    const val SHARE = "SHARE"
}

@Entity(tableName = "upload_items", indices = [Index(value = ["media_id"], unique = true)])
data class UploadItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "media_id") val mediaId: Long? = null,
    val uri: String,
    val name: String,
    val size: Long,
    val mime: String,
    val source: String,
    @ColumnInfo(name = "folder_id") val folderId: Long,
    val status: String = UploadStatus.PENDING,
    @ColumnInfo(name = "upload_id") val uploadId: String? = null,
    val attempts: Int = 0,
    val error: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long = System.currentTimeMillis(),
)
```

- [ ] **Step 5: `queue/UploadQueue.kt`**

```kotlin
package com.familyarchive.uploader.queue

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface UploadQueue {
    /** Returns -1 when an item with the same media_id already exists. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun enqueue(item: UploadItem): Long

    @Query("SELECT * FROM upload_items WHERE status IN ('PENDING','UPLOADING') ORDER BY id LIMIT 1")
    suspend fun next(): UploadItem?

    @Query("SELECT * FROM upload_items WHERE id = :id")
    suspend fun get(id: Long): UploadItem?

    @Query("UPDATE upload_items SET status = 'UPLOADING', upload_id = :uploadId WHERE id = :id")
    suspend fun markUploading(id: Long, uploadId: String)

    @Query("UPDATE upload_items SET status = :status, error = NULL WHERE id = :id")
    suspend fun markFinished(id: Long, status: String)

    @Query("UPDATE upload_items SET status = 'FAILED', error = :error, attempts = attempts + 1 WHERE id = :id")
    suspend fun markFailed(id: Long, error: String)

    @Query("SELECT * FROM upload_items ORDER BY id DESC LIMIT 50")
    fun observeRecent(): Flow<List<UploadItem>>
}
```

- [ ] **Step 6: `queue/AppDatabase.kt`**

```kotlin
package com.familyarchive.uploader.queue

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(entities = [UploadItem::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun uploadQueue(): UploadQueue
}
```

- [ ] **Step 7: `media/MediaSource.kt`** (interface + skeleton stub)

```kotlin
package com.familyarchive.uploader.media

import android.content.Context
import android.net.Uri
import java.io.File

data class MediaCandidate(val mediaId: Long?, val uri: String, val name: String, val size: Long, val mime: String)

interface MediaSource {
    suspend fun newMedia(): List<MediaCandidate>
}

/** Walking-skeleton stub: produces one small text file. Replaced by MediaStore scanning in Plan 2. */
class SkeletonMediaSource(private val context: Context) : MediaSource {
    override suspend fun newMedia(): List<MediaCandidate> {
        val file = File(context.cacheDir, "skeleton-${System.currentTimeMillis()}.txt")
        file.writeText("hello from android")
        return listOf(MediaCandidate(null, Uri.fromFile(file).toString(), file.name, file.length(), "text/plain"))
    }
}
```

- [ ] **Step 8: Verify compile**

Run: `cd android && ./gradlew :app:compileDebugKotlin`
Expected: `BUILD SUCCESSFUL` (Room KSP generates DAO impl without errors).

- [ ] **Step 9: Commit**

```bash
git add android/app/src/main/java
git commit -m "feat(android): API, queue, token store and media source contracts"
```

---

### Task 7: Failing boundary test for UploadWorker (Android acceptance test)

**Files:**
- Create: `android/app/src/test/java/com/familyarchive/uploader/upload/UploadWorkerTest.kt`
- Create: `android/app/src/test/resources/robolectric.properties`

- [ ] **Step 1: `robolectric.properties`**

```properties
sdk=34
```

- [ ] **Step 2: Write the test**

```kotlin
package com.familyarchive.uploader.upload

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import com.familyarchive.uploader.api.ApiFactory
import com.familyarchive.uploader.queue.AppDatabase
import com.familyarchive.uploader.queue.UploadItem
import com.familyarchive.uploader.queue.UploadSource
import com.familyarchive.uploader.queue.UploadStatus
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.net.URI

private const val UPLOAD_ID = "6f1c2c1e-0000-4000-8000-000000000001"

private val INIT_UPLOADING = """
    {"action":"uploading","upload":{"id":"$UPLOAD_ID","folder_id":1,"filename":"skel.txt","size_bytes":5,
     "content_type":"text/plain","chunk_size":8388608,"total_parts":1,"status":"init","parts":[]}}
""".trimIndent()

private val INIT_SKIPPED = """
    {"action":"skipped","file":{"id":7,"uuid":"x","folder_id":1,"name":"skel.txt","size_bytes":5}}
""".trimIndent()

private val COMPLETE = """
    {"file":{"id":42,"uuid":"x","folder_id":1,"name":"skel.txt","size_bytes":5,"content_type":"text/plain",
     "has_thumbnail":false,"has_poster":false,"created_at":"2026-12-01T00:00:00Z","updated_at":"2026-12-01T00:00:00Z","tags":[]}}
""".trimIndent()

@RunWith(RobolectricTestRunner::class)
class UploadWorkerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var server: MockWebServer
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        server.shutdown()
        db.close()
    }

    private suspend fun enqueueFile(content: String): Long {
        val file = File.createTempFile("skel", ".txt").apply { writeText(content) }
        return db.uploadQueue().enqueue(
            UploadItem(uri = file.toURI().toString(), name = "skel.txt", size = file.length(),
                mime = "text/plain", source = UploadSource.SHARE, folderId = 1),
        )
    }

    private fun worker(): UploadWorker {
        val api = ApiFactory.create(server.url("/api/v1/").toString()) { "tok123" }
        val uploader = Uploader(api) { uri -> File(URI(uri)).inputStream() }
        return TestListenableWorkerBuilder<UploadWorker>(context)
            .setWorkerFactory(UploadWorkerFactory(db.uploadQueue()) { uploader })
            .build()
    }

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    @Test
    fun uploadsPendingItemThroughInitPartComplete() = runTest {
        val id = enqueueFile("hello")
        server.enqueue(json(INIT_UPLOADING))
        server.enqueue(json("""{"part_number":1,"size":5,"etag":"e"}"""))
        server.enqueue(json(COMPLETE))

        assertEquals(ListenableWorker.Result.success(), worker().doWork())

        val init = server.takeRequest()
        assertEquals("POST", init.method)
        assertEquals("/api/v1/uploads", init.path)
        assertEquals("Bearer tok123", init.getHeader("Authorization"))
        val part = server.takeRequest()
        assertEquals("PUT", part.method)
        assertEquals("/api/v1/uploads/$UPLOAD_ID/parts/1", part.path)
        assertEquals("hello", part.body.readUtf8())
        assertEquals("/api/v1/uploads/$UPLOAD_ID/complete", server.takeRequest().path)
        assertEquals(UploadStatus.DONE, db.uploadQueue().get(id)!!.status)
    }

    @Test
    fun skippedByServerMarksItemSkipped() = runTest {
        val id = enqueueFile("hello")
        server.enqueue(json(INIT_SKIPPED))

        assertEquals(ListenableWorker.Result.success(), worker().doWork())
        assertEquals(1, server.requestCount)
        assertEquals(UploadStatus.SKIPPED, db.uploadQueue().get(id)!!.status)
    }

    @Test
    fun clientErrorMarksItemFailed() = runTest {
        val id = enqueueFile("hello")
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"detail":"Folder not found"}"""))

        assertEquals(ListenableWorker.Result.success(), worker().doWork())
        val item = db.uploadQueue().get(id)!!
        assertEquals(UploadStatus.FAILED, item.status)
        assertEquals("HTTP 404", item.error)
    }

    @Test
    fun serverErrorRequestsRetry() = runTest {
        val id = enqueueFile("hello")
        server.enqueue(MockResponse().setResponseCode(503))

        assertEquals(ListenableWorker.Result.retry(), worker().doWork())
        assertEquals(UploadStatus.PENDING, db.uploadQueue().get(id)!!.status)
    }
}
```

- [ ] **Step 3: Run to verify failure**

Run: `cd android && ./gradlew testDebugUnitTest --tests '*UploadWorkerTest*'`
Expected: compilation FAILS — `Unresolved reference: ApiFactory`, `Uploader`, `UploadWorker`, `UploadWorkerFactory`.

- [ ] **Step 4: Commit**

```bash
git add android/app/src/test
git commit -m "test(android): failing UploadWorker acceptance test"
```

---

### Task 8: ApiFactory, Uploader, UploadWorker — make the acceptance test pass

**Files:** create under `android/app/src/main/java/com/familyarchive/uploader/`:
`api/ApiFactory.kt`, `upload/Uploader.kt`, `upload/UploadWorker.kt`

- [ ] **Step 1: `api/ApiFactory.kt`**

```kotlin
package com.familyarchive.uploader.api

import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit

object ApiFactory {
    private val json = Json { ignoreUnknownKeys = true }

    /** [baseUrl] must end with `/api/v1/`. [tokenProvider] is read on every request. */
    fun create(baseUrl: String, tokenProvider: () -> String?): ArchiveApi {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val token = tokenProvider()
                val request = if (token == null) chain.request()
                else chain.request().newBuilder().header("Authorization", "Bearer $token").build()
                chain.proceed(request)
            }
            .writeTimeout(2, TimeUnit.MINUTES)
            .readTimeout(2, TimeUnit.MINUTES)
            .build()
        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(ArchiveApi::class.java)
    }
}
```

- [ ] **Step 2: `upload/Uploader.kt`**

```kotlin
package com.familyarchive.uploader.upload

import com.familyarchive.uploader.api.ArchiveApi
import com.familyarchive.uploader.api.UploadCreateDto
import com.familyarchive.uploader.queue.UploadItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.InputStream

fun interface StreamOpener {
    fun open(uri: String): InputStream
}

sealed interface UploadOutcome {
    data class Done(val fileId: Long) : UploadOutcome
    data class Skipped(val fileId: Long) : UploadOutcome
}

private val OCTET = "application/octet-stream".toMediaType()

class Uploader(private val api: ArchiveApi, private val streams: StreamOpener) {

    suspend fun upload(item: UploadItem, onStarted: suspend (uploadId: String) -> Unit = {}): UploadOutcome {
        val init = api.initUpload(UploadCreateDto(item.folderId, item.name, item.size, item.mime))
        if (init.action == "skipped") return UploadOutcome.Skipped(requireNotNull(init.file).id)
        val up = requireNotNull(init.upload) { "init returned no upload" }
        onStarted(up.id)

        withContext(Dispatchers.IO) {
            streams.open(item.uri).use { input ->
                for (part in 1..up.totalParts) {
                    val bytes = readChunk(input, up.chunkSize)
                    api.putPart(up.id, part, bytes.toRequestBody(OCTET)).close()
                }
            }
        }
        return UploadOutcome.Done(api.completeUpload(up.id).file.id)
    }
}

internal fun readChunk(input: InputStream, size: Int): ByteArray {
    val buf = ByteArray(size)
    var off = 0
    while (off < size) {
        val n = input.read(buf, off, size - off)
        if (n < 0) break
        off += n
    }
    return if (off == size) buf else buf.copyOf(off)
}
```

- [ ] **Step 3: `upload/UploadWorker.kt`**

```kotlin
package com.familyarchive.uploader.upload

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import com.familyarchive.uploader.queue.UploadQueue
import com.familyarchive.uploader.queue.UploadStatus
import retrofit2.HttpException
import java.io.FileNotFoundException
import java.io.IOException

class UploadWorker(
    context: Context,
    params: WorkerParameters,
    private val queue: UploadQueue,
    private val uploaderProvider: () -> Uploader?,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val uploader = uploaderProvider() ?: return Result.failure()
        while (true) {
            val item = queue.next() ?: return Result.success()
            try {
                when (val outcome = uploader.upload(item) { queue.markUploading(item.id, it) }) {
                    is UploadOutcome.Done -> queue.markFinished(item.id, UploadStatus.DONE)
                    is UploadOutcome.Skipped -> queue.markFinished(item.id, UploadStatus.SKIPPED)
                }
            } catch (e: HttpException) {
                if (e.code() >= 500) return Result.retry()
                queue.markFailed(item.id, "HTTP ${e.code()}")
            } catch (e: FileNotFoundException) {
                queue.markFailed(item.id, "source missing")
            } catch (e: IOException) {
                return Result.retry()
            }
        }
    }
}

class UploadWorkerFactory(
    private val queue: UploadQueue,
    private val uploaderProvider: () -> Uploader?,
) : WorkerFactory() {
    override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker? =
        if (workerClassName == UploadWorker::class.java.name) UploadWorker(appContext, workerParameters, queue, uploaderProvider)
        else null
}

object UploadScheduler {
    fun kick(context: Context) {
        val request = OneTimeWorkRequestBuilder<UploadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("uploads", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }
}
```

- [ ] **Step 4: Run tests**

Run: `cd android && ./gradlew testDebugUnitTest --tests '*UploadWorkerTest*'`
Expected: 4 tests PASS.

- [ ] **Step 5: Commit**

```bash
git add android/app/src/main/java
git commit -m "feat(android): Uploader and UploadWorker (init/part/complete)"
```

---

### Task 9: TokenStore impl + AuthRepository (login → device token)

**Files:**
- Modify: `android/app/src/main/java/com/familyarchive/uploader/auth/TokenStore.kt` (add impl)
- Create: `android/app/src/main/java/com/familyarchive/uploader/auth/AuthRepository.kt`
- Create: `android/app/src/test/java/com/familyarchive/uploader/auth/InMemoryTokenStore.kt`
- Test: `android/app/src/test/java/com/familyarchive/uploader/auth/AuthRepositoryTest.kt`

- [ ] **Step 1: Test fake** — `InMemoryTokenStore.kt`:

```kotlin
package com.familyarchive.uploader.auth

class InMemoryTokenStore : TokenStore {
    override var serverUrl: String? = null
        private set
    override var token: String? = null
        private set

    override fun save(serverUrl: String, token: String) {
        this.serverUrl = serverUrl
        this.token = token
    }

    override fun clear() {
        serverUrl = null
        token = null
    }
}
```

- [ ] **Step 2: Failing test** — `AuthRepositoryTest.kt` (plain JVM, no Robolectric):

```kotlin
package com.familyarchive.uploader.auth

import com.familyarchive.uploader.api.ApiFactory
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.HttpException

class AuthRepositoryTest {
    private lateinit var server: MockWebServer
    private val store = InMemoryTokenStore()

    @Before fun setUp() { server = MockWebServer().apply { start() } }
    @After fun tearDown() { server.shutdown() }

    private fun repo() = AuthRepository(store) { base -> ApiFactory.create(base) { null } }

    @Test
    fun loginStoresTokenAndNormalizedServerUrl() = runTest {
        server.enqueue(MockResponse().setResponseCode(201).setHeader("Content-Type", "application/json")
            .setBody("""{"id":1,"name":"Pixel","token":"secret-token"}"""))
        val serverRoot = server.url("/").toString().trimEnd('/')

        repo().login(serverRoot, "tester", "testpass", "Pixel")

        val req = server.takeRequest()
        assertEquals("/api/v1/auth/device-tokens", req.path)
        assertTrue(req.body.readUtf8().contains("\"device_name\":\"Pixel\""))
        assertEquals("secret-token", store.token)
        assertEquals("$serverRoot/api/v1/", store.serverUrl)
    }

    @Test
    fun badCredentialsStoreNothing() = runTest {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"detail":"Invalid credentials"}"""))
        val result = runCatching { repo().login(server.url("/").toString(), "tester", "wrong", "Pixel") }
        assertTrue(result.exceptionOrNull() is HttpException)
        assertNull(store.token)
    }

    @Test
    fun normalizeServerUrlVariants() {
        assertEquals("https://a.example/api/v1/", normalizeServerUrl(" https://a.example "))
        assertEquals("https://a.example/api/v1/", normalizeServerUrl("https://a.example/"))
        assertEquals("https://a.example/api/v1/", normalizeServerUrl("https://a.example/api/v1"))
        assertEquals("https://a.example/api/v1/", normalizeServerUrl("https://a.example/api/v1/"))
    }
}
```

- [ ] **Step 3: Run to verify failure**

Run: `cd android && ./gradlew testDebugUnitTest --tests '*AuthRepositoryTest*'`
Expected: compilation FAILS — `Unresolved reference: AuthRepository`, `normalizeServerUrl`.

- [ ] **Step 4: Implement** — `AuthRepository.kt`:

```kotlin
package com.familyarchive.uploader.auth

import com.familyarchive.uploader.api.ArchiveApi
import com.familyarchive.uploader.api.DeviceTokenCreateDto

class AuthRepository(
    private val tokens: TokenStore,
    private val apiFor: (baseUrl: String) -> ArchiveApi,
) {
    val isLoggedIn: Boolean get() = tokens.token != null

    suspend fun login(serverUrl: String, username: String, password: String, deviceName: String) {
        val base = normalizeServerUrl(serverUrl)
        val created = apiFor(base).createDeviceToken(DeviceTokenCreateDto(username, password, deviceName))
        tokens.save(base, created.token)
    }
}

fun normalizeServerUrl(input: String): String {
    val trimmed = input.trim().trimEnd('/')
    val withApi = if (trimmed.endsWith("/api/v1")) trimmed else "$trimmed/api/v1"
    return "$withApi/"
}
```

Append the production impl to `TokenStore.kt`:

```kotlin
class EncryptedTokenStore(context: android.content.Context) : TokenStore {
    private val prefs = androidx.security.crypto.EncryptedSharedPreferences.create(
        context,
        "auth",
        androidx.security.crypto.MasterKey.Builder(context)
            .setKeyScheme(androidx.security.crypto.MasterKey.KeyScheme.AES256_GCM)
            .build(),
        androidx.security.crypto.EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        androidx.security.crypto.EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    override val serverUrl: String? get() = prefs.getString("server_url", null)
    override val token: String? get() = prefs.getString("token", null)

    override fun save(serverUrl: String, token: String) {
        prefs.edit().putString("server_url", serverUrl).putString("token", token).apply()
    }

    override fun clear() {
        prefs.edit().clear().apply()
    }
}
```

(Move the fully-qualified names into `import` statements at the top of the file.)

- [ ] **Step 5: Run tests**

Run: `cd android && ./gradlew testDebugUnitTest`
Expected: all 7 tests PASS (4 worker + 3 auth).

- [ ] **Step 6: Commit**

```bash
git add android/app/src
git commit -m "feat(android): device-token login and encrypted token store"
```

---

### Task 10: Wiring + minimal UI (login → "Test upload" → status list)

**Files:**
- Create: `android/app/src/main/java/com/familyarchive/uploader/AppGraph.kt`, `UploaderApp.kt`, `ui/MainActivity.kt`
- Modify: `android/app/src/main/AndroidManifest.xml`
- Create: `android/app/src/debug/AndroidManifest.xml`, `android/app/src/debug/res/xml/network_security_config.xml`

- [ ] **Step 1: `AppGraph.kt`**

```kotlin
package com.familyarchive.uploader

import android.content.Context
import android.net.Uri
import androidx.room.Room
import com.familyarchive.uploader.api.ApiFactory
import com.familyarchive.uploader.auth.AuthRepository
import com.familyarchive.uploader.auth.EncryptedTokenStore
import com.familyarchive.uploader.auth.TokenStore
import com.familyarchive.uploader.media.MediaSource
import com.familyarchive.uploader.media.SkeletonMediaSource
import com.familyarchive.uploader.queue.AppDatabase
import com.familyarchive.uploader.queue.UploadItem
import com.familyarchive.uploader.queue.UploadQueue
import com.familyarchive.uploader.queue.UploadSource
import com.familyarchive.uploader.upload.UploadScheduler
import com.familyarchive.uploader.upload.UploadWorkerFactory
import com.familyarchive.uploader.upload.Uploader
import java.io.FileNotFoundException

class AppGraph(private val context: Context) {
    private val db = Room.databaseBuilder(context, AppDatabase::class.java, "uploader.db").build()
    val queue: UploadQueue = db.uploadQueue()
    val tokenStore: TokenStore = EncryptedTokenStore(context)
    val auth = AuthRepository(tokenStore) { base -> ApiFactory.create(base) { null } }
    private val mediaSource: MediaSource = SkeletonMediaSource(context)

    fun uploader(): Uploader? {
        val base = tokenStore.serverUrl ?: return null
        val api = ApiFactory.create(base) { tokenStore.token }
        return Uploader(api) { uri ->
            context.contentResolver.openInputStream(Uri.parse(uri)) ?: throw FileNotFoundException(uri)
        }
    }

    val workerFactory = UploadWorkerFactory(queue, ::uploader)

    suspend fun enqueueSkeletonTest() {
        mediaSource.newMedia().forEach {
            queue.enqueue(
                UploadItem(mediaId = it.mediaId, uri = it.uri, name = it.name, size = it.size, mime = it.mime,
                    source = UploadSource.SHARE, folderId = ROOT_FOLDER_ID),
            )
        }
        UploadScheduler.kick(context)
    }

    companion object {
        const val ROOT_FOLDER_ID = 1L
    }
}
```

- [ ] **Step 2: `UploaderApp.kt`**

```kotlin
package com.familyarchive.uploader

import android.app.Application
import androidx.work.Configuration

class UploaderApp : Application(), Configuration.Provider {
    val graph: AppGraph by lazy { AppGraph(this) }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(graph.workerFactory).build()
}
```

- [ ] **Step 3: `ui/MainActivity.kt`**

```kotlin
package com.familyarchive.uploader.ui

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.familyarchive.uploader.AppGraph
import com.familyarchive.uploader.UploaderApp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val graph = (application as UploaderApp).graph
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    var loggedIn by remember { mutableStateOf(graph.auth.isLoggedIn) }
                    if (loggedIn) HomeScreen(graph) else LoginScreen(graph) { loggedIn = true }
                }
            }
        }
    }
}

@Composable
private fun LoginScreen(graph: AppGraph, onLoggedIn: () -> Unit) {
    var server by remember { mutableStateOf("https://") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Family Archive", style = MaterialTheme.typography.headlineSmall)
        OutlinedTextField(server, { server = it }, label = { Text("Server URL") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        OutlinedTextField(username, { username = it }, label = { Text("Username") })
        OutlinedTextField(password, { password = it }, label = { Text("Password") },
            visualTransformation = PasswordVisualTransformation())
        Button(onClick = {
            scope.launch {
                error = runCatching { graph.auth.login(server, username, password, Build.MODEL) }
                    .exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }
                if (error == null) onLoggedIn()
            }
        }) { Text("Sign in") }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun HomeScreen(graph: AppGraph) {
    val items by graph.queue.observeRecent().collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()

    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(onClick = { scope.launch { graph.enqueueSkeletonTest() } }) { Text("Test upload") }
        LazyColumn {
            items(items, key = { it.id }) { Text("${it.name} — ${it.status}${it.error?.let { e -> " ($e)" } ?: ""}") }
        }
    }
}
```

Note: `graph.queue.observeRecent()` is called on each recomposition; acceptable for the skeleton (Room returns an equivalent cold Flow). Plan 2 moves this into a ViewModel.

- [ ] **Step 4: Manifest** — replace `android/app/src/main/AndroidManifest.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:tools="http://schemas.android.com/tools">

    <uses-permission android:name="android.permission.INTERNET" />
    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />

    <application
        android:name=".UploaderApp"
        android:label="Family Archive"
        android:allowBackup="false"
        android:theme="@android:style/Theme.Material.Light.NoActionBar">

        <activity android:name=".ui.MainActivity" android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>

        <!-- WorkManager is initialised by UploaderApp (custom WorkerFactory). -->
        <provider
            android:name="androidx.startup.InitializationProvider"
            android:authorities="${applicationId}.androidx-startup"
            android:exported="false"
            tools:node="merge">
            <meta-data
                android:name="androidx.work.WorkManagerInitializer"
                android:value="androidx.startup"
                tools:node="remove" />
        </provider>
    </application>
</manifest>
```

- [ ] **Step 5: Debug-only cleartext to local dev backend**

`android/app/src/debug/res/xml/network_security_config.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<network-security-config>
    <domain-config cleartextTrafficPermitted="true">
        <domain includeSubdomains="false">localhost</domain>
        <domain includeSubdomains="false">10.0.2.2</domain>
    </domain-config>
</network-security-config>
```

`android/app/src/debug/AndroidManifest.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <application android:networkSecurityConfig="@xml/network_security_config" />
</manifest>
```

- [ ] **Step 6: Build + tests**

Run: `cd android && ./gradlew testDebugUnitTest :app:assembleDebug`
Expected: `BUILD SUCCESSFUL`, 7 tests pass.

- [ ] **Step 7: Commit**

```bash
git add android/app/src
git commit -m "feat(android): app wiring and skeleton UI (login, test upload, status)"
```

---

### Task 11: Manual end-to-end check against the dev backend

No code. Verifies the full skeleton on a real device or emulator.

- [ ] **Step 1: Start dev backend**

```bash
docker compose -f docker-compose.dev.yml up --build -d
curl -s http://localhost:8000/api/v1/health
```

Expected: JSON with `"status"`.

- [ ] **Step 2: Install on phone** (USB debugging on) — `adb reverse` lets the phone reach the Mac's `localhost:8000`:

```bash
cd android
adb reverse tcp:8000 tcp:8000
./gradlew :app:installDebug
```

(Emulator alternative: use server URL `http://10.0.2.2:8000` and skip `adb reverse`.)

- [ ] **Step 3: In the app**: server `http://localhost:8000`, dev user credentials from `.env` (`ARCHIVE_USER1_USERNAME` / `ARCHIVE_USER1_PASSWORD`) → "Sign in" → "Test upload".

Expected: list shows `skeleton-<ts>.txt — DONE` within a few seconds.

- [ ] **Step 4: Verify in web UI** — open http://localhost:5173, root folder contains `skeleton-<ts>.txt` with text `hello from android`.

- [ ] **Step 5: Revocation check**

```bash
docker compose -f docker-compose.dev.yml exec archive-db psql -U archive_user -d archive \
  -c "update device_tokens set revoked_at = now();"
```

Tap "Test upload" again → item shows `FAILED (HTTP 401)`.

---

### Task 12: CI job + docs

**Files:**
- Modify: `.github/workflows/tests.yml` (add job after `frontend-tests`)
- Modify: `README.md` (add "Android app" section before "Documentation")

- [ ] **Step 1: CI job** — append under `jobs:` in `.github/workflows/tests.yml`:

```yaml
  android-tests:
    name: Android Tests
    runs-on: ubuntu-latest
    defaults:
      run:
        working-directory: android
    steps:
      - uses: actions/checkout@v4

      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: "17"

      - uses: gradle/actions/setup-gradle@v4

      - name: Run unit tests
        run: ./gradlew testDebugUnitTest --no-daemon
```

(GitHub's `ubuntu-latest` image ships the Android SDK and sets `ANDROID_HOME`.)

- [ ] **Step 2: README section**

````markdown
## Android app (`android/`)
Uploads photos/videos and shared files from family phones. See
[design spec](./docs/superpowers/specs/2026-12-01-android-uploader-design.md).

Requires JDK 17 and Android SDK 35 (or Android Studio).
```bash
cd android
./gradlew testDebugUnitTest      # unit tests
./gradlew :app:installDebug      # install on a connected phone
```
The app signs in with username/password and receives a revocable device token
(`POST /api/v1/auth/device-tokens`); all further requests use `Authorization: Bearer`.
````

- [ ] **Step 3: Verify workflow YAML parses**

Run: `python -c "import yaml,sys; yaml.safe_load(open('.github/workflows/tests.yml'))" && echo ok`
Expected: `ok`.

- [ ] **Step 4: Commit**

```bash
git add .github/workflows/tests.yml README.md
git commit -m "ci: run Android unit tests; docs: Android app section"
```

---

## Done criteria for Plan 1

- `cd backend && pytest -q` — all green, incl. `test_acceptance_upload_via_bearer_without_csrf`.
- `cd android && ./gradlew testDebugUnitTest` — 7 tests green.
- Task 11 manual check: test file reaches the archive root from a phone; revoked token yields `HTTP 401`.
