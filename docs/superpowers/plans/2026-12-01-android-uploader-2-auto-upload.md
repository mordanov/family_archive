# Android Uploader — Plan 2: Auto-upload

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** New photos/videos in selected phone albums upload in the background to one configured archive folder, resume after interruptions, and never overwrite another phone's file with the same name.

**Architecture:** Backend gains `on_conflict: "rename"` for uploads (stored on the upload row so the name is re-checked at `complete`). Android gains a `SettingsStore` (folder, albums with watermarks, toggles), a `MediaQuery` seam over MediaStore, an `AutoScanner` that fills the Room queue idempotently, a resumable `Uploader`, an `UploadWorker` per source (`AUTO`/`SHARE`) with attempts, 401/404/413 handling and a foreground notification, and a `MediaScanWorker` triggered by MediaStore content changes plus a 6-hour periodic safety net.

**Tech Stack:** as Plan 1 (FastAPI/SQLAlchemy/Alembic/pytest; Kotlin 2.1, Compose, Room 2.6, WorkManager 2.10, Retrofit + kotlinx.serialization, MockWebServer, Robolectric) + `androidx.core:core-ktx` for notifications.

**Spec:** `docs/superpowers/specs/2026-12-01-android-uploader-design.md` (§2, §4.4, Error handling).
**Previous plan:** `docs/superpowers/plans/2026-12-01-android-uploader-1-walking-skeleton.md` (done, branch `feat/android-uploader`).

**Assumptions (verified):**
- `files` has a unique index on `(folder_id, lower(name)) WHERE deleted_at IS NULL` (`backend/alembic/versions/0001_initial.py:88-91`), and `files_repo.get_by_name` compares case-insensitively (`backend/app/repositories/files.py:35-43`). Two phones can reserve the same name at init, so `rename` must re-check at `complete`.
- `complete_upload` creates the file with `up.filename` (`backend/app/services/upload_service.py:95-103`).
- `GET /uploads/{id}` returns `status` (`uploading`/`completed`/`aborted`) and `parts` (`backend/app/api/v1/uploads.py:59`), and backfills parts from S3.
- `POST /uploads` returns 404 when the folder does not exist (`folders_repo.get` raises `NotFound`).
- Backend test DB is session-scoped (`backend/tests/conftest.py:38-44`): each new test creates its own folder.
- kotlinx.serialization does **not** encode default values (Plan 1 `ApiFactory` uses default `Json`), so `onConflict` is a required DTO field.
- Room schema is unchanged in this plan (only new queries), so no Room migration.

**Commands:**
- Backend (from `backend/`): `pytest -q` (needs Docker for testcontainers).
- Android (from `android/`, JDK 17 + Android SDK 35): `./gradlew testDebugUnitTest` and `./gradlew :app:assembleDebug`.

---

## File Structure

Backend:
- Modify `backend/app/utils/filenames.py` — `numbered_name()`.
- Modify `backend/app/models/__init__.py` — `Upload.on_conflict`.
- Create `backend/alembic/versions/0004_upload_on_conflict.py`.
- Modify `backend/app/schemas/__init__.py` — `UploadCreate.on_conflict`.
- Modify `backend/app/services/upload_service.py` — rename logic in `init_upload` and `complete_upload`.
- Modify `backend/app/api/v1/uploads.py` — pass `on_conflict`.
- Create `backend/tests/test_uploads_rename.py`.

Android (`android/app/src/main/java/com/familyarchive/uploader/…`):
- Create `settings/Settings.kt` — `SettingsStore`, `FolderRef`, `AlbumWatermark` (contract) + `PrefsSettingsStore`.
- Create `media/MediaQuery.kt` — `MediaQuery`, `MediaRow` (contract).
- Create `media/MediaStoreQuery.kt` — MediaStore implementation.
- Create `media/AutoScanner.kt`.
- Create `media/MediaScanWorker.kt` — `MediaScanWorker`, `AutoUploadScheduler`.
- Delete `media/MediaSource.kt` (skeleton stub).
- Create `upload/UploadEvents.kt` — `UploadEvents`, `UploadDeps`, `FolderMissingException` (contract).
- Modify `upload/Uploader.kt` — rename policy, resume, short-read detection.
- Modify `upload/UploadWorker.kt` — per-source worker, attempts, events, foreground; `AppWorkerFactory`; `UploadScheduler`.
- Modify `queue/UploadQueue.kt` — `next(source)`, `countRemaining`, `recordAttempt`, `retry`.
- Modify `api/ApiModels.kt` — `UploadCreateDto.onConflict`.
- Create `ui/Notifications.kt`; create `ui/HomeScreen.kt`, `ui/Pickers.kt`; modify `ui/MainActivity.kt`.
- Modify `AppGraph.kt`, `UploaderApp.kt`, `AndroidManifest.xml`, `gradle/libs.versions.toml`, `app/build.gradle.kts`.
- Tests: create `settings/SettingsStoreTest.kt`, `media/AutoScannerTest.kt`, `upload/UploaderTest.kt`; modify `upload/UploadWorkerTest.kt`.

Docs: `README.md` (Android section), `CONTEXT.md` (unchanged terms; verify).

---

### Task 1: Backend `on_conflict: "rename"`

**Files:**
- Modify: `backend/app/utils/filenames.py`
- Modify: `backend/app/models/__init__.py` (class `Upload`, ~line 146)
- Create: `backend/alembic/versions/0004_upload_on_conflict.py`
- Modify: `backend/app/schemas/__init__.py` (class `UploadCreate`, ~line 93)
- Modify: `backend/app/services/upload_service.py`
- Modify: `backend/app/api/v1/uploads.py` (`init`, ~line 43)
- Test: `backend/tests/test_uploads_rename.py`

- [ ] **Step 1: Write the failing tests**

Create `backend/tests/test_uploads_rename.py`:

```python
"""on_conflict=rename: app uploads never overwrite; same name + same size is skipped."""
import uuid

HDR = {"X-Requested-With": "fetch"}


async def _folder(client) -> int:
    r = await client.post("/api/v1/folders", json={"parent_id": 1, "name": f"rename-{uuid.uuid4().hex[:8]}"}, headers=HDR)
    assert r.status_code == 201, r.text
    return r.json()["id"]


async def _init(client, folder_id, name, body, on_conflict=None):
    payload = {"folder_id": folder_id, "filename": name, "size_bytes": len(body),
               "content_type": "application/octet-stream"}
    if on_conflict:
        payload["on_conflict"] = on_conflict
    r = await client.post("/api/v1/uploads", json=payload, headers=HDR)
    assert r.status_code == 200, r.text
    return r.json()


async def _finish(client, upload, body):
    r = await client.put(f"/api/v1/uploads/{upload['id']}/parts/1", content=body,
                         headers={**HDR, "Content-Type": "application/octet-stream"})
    assert r.status_code == 200, r.text
    r = await client.post(f"/api/v1/uploads/{upload['id']}/complete", headers=HDR)
    assert r.status_code == 200, r.text
    return r.json()["file"]


async def _upload(client, folder_id, name, body, on_conflict=None):
    init = await _init(client, folder_id, name, body, on_conflict)
    if init["action"] == "skipped":
        return "skipped", init["file"]
    return "uploaded", await _finish(client, init["upload"], body)


async def _names(client, folder_id):
    r = await client.get(f"/api/v1/folders/{folder_id}/children")
    assert r.status_code == 200, r.text
    return sorted((f["name"], f["size_bytes"]) for f in r.json()["files"])


async def test_default_still_replaces(auth_client):
    folder = await _folder(auth_client)
    await _upload(auth_client, folder, "a.txt", b"one")
    await _upload(auth_client, folder, "a.txt", b"three")
    assert await _names(auth_client, folder) == [("a.txt", 5)]


async def test_rename_skips_same_name_and_size(auth_client):
    folder = await _folder(auth_client)
    await _upload(auth_client, folder, "a.txt", b"abc", "rename")
    action, file = await _upload(auth_client, folder, "a.txt", b"xyz", "rename")
    assert action == "skipped"
    assert file["name"] == "a.txt"
    assert await _names(auth_client, folder) == [("a.txt", 3)]


async def test_rename_numbers_different_sizes_and_skips_numbered_duplicates(auth_client):
    folder = await _folder(auth_client)
    await _upload(auth_client, folder, "IMG.jpg", b"1", "rename")
    _, second = await _upload(auth_client, folder, "IMG.jpg", b"22", "rename")
    _, third = await _upload(auth_client, folder, "IMG.jpg", b"333", "rename")
    assert second["name"] == "IMG (2).jpg"
    assert third["name"] == "IMG (3).jpg"
    action, dup = await _upload(auth_client, folder, "IMG.jpg", b"xx", "rename")
    assert (action, dup["name"]) == ("skipped", "IMG (2).jpg")
    assert await _names(auth_client, folder) == [("IMG (2).jpg", 2), ("IMG (3).jpg", 3), ("IMG.jpg", 1)]


async def test_rename_without_extension(auth_client):
    folder = await _folder(auth_client)
    await _upload(auth_client, folder, "README", b"1", "rename")
    _, f = await _upload(auth_client, folder, "README", b"22", "rename")
    assert f["name"] == "README (2)"


async def test_rename_rechecks_name_at_complete(auth_client):
    """Two phones start uploading the same name before either completes."""
    folder = await _folder(auth_client)
    a = await _init(auth_client, folder, "WA0001.jpg", b"a", "rename")
    b = await _init(auth_client, folder, "WA0001.jpg", b"bb", "rename")
    assert a["upload"]["filename"] == b["upload"]["filename"] == "WA0001.jpg"
    assert (await _finish(auth_client, a["upload"], b"a"))["name"] == "WA0001.jpg"
    assert (await _finish(auth_client, b["upload"], b"bb"))["name"] == "WA0001 (2).jpg"
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `cd backend && pytest tests/test_uploads_rename.py -q`
Expected: `test_default_still_replaces` passes; the other 4 FAIL (extra field `on_conflict` is ignored → replace behaviour / name collisions; the last one fails at the second `complete` with 500 or IntegrityError).

- [ ] **Step 3: Add `numbered_name`**

Append to `backend/app/utils/filenames.py`:

```python
def numbered_name(name: str, n: int) -> str:
    """`photo.jpg`, 2 -> `photo (2).jpg`. n == 1 returns the name unchanged; names without an
    extension (or dotfiles like `.env`) get the suffix at the end."""
    if n == 1:
        return name
    stem, dot, ext = name.rpartition(".")
    if not dot or not stem:
        return f"{name} ({n})"
    return f"{stem} ({n}).{ext}"
```

- [ ] **Step 4: Model column + migration**

In `backend/app/models/__init__.py`, class `Upload`, after the `status` column add:

```python
    on_conflict: Mapped[str] = mapped_column(String(16), nullable=False, server_default=text("'replace'"))
```

Create `backend/alembic/versions/0004_upload_on_conflict.py`:

```python
"""uploads.on_conflict

Revision ID: 0004
Revises: 0003
Create Date: 2026-12-01
"""
from alembic import op
import sqlalchemy as sa

revision = "0004"
down_revision = "0003"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("uploads", sa.Column("on_conflict", sa.String(16), nullable=False, server_default="replace"))


def downgrade() -> None:
    op.drop_column("uploads", "on_conflict")
```

- [ ] **Step 5: Schema**

In `backend/app/schemas/__init__.py`, class `UploadCreate`, add the field (add `from typing import Literal` to the imports if it is not there yet):

```python
    on_conflict: Literal["replace", "rename"] = "replace"
```

- [ ] **Step 6: Service**

In `backend/app/services/upload_service.py`:

1. Change the import `from app.utils.filenames import sanitize_name` to `from app.utils.filenames import numbered_name, sanitize_name`.
2. Add these helpers above `init_upload`:

```python
async def _rename_target(db: AsyncSession, folder_id: int, name: str, size_bytes: int):
    """First of `name`, `name (2)`, … that is free → (candidate, None); or the first existing
    candidate with the same size → (candidate, duplicate_file)."""
    n = 1
    while True:
        candidate = numbered_name(name, n)
        existing = await files_repo.get_by_name(db, folder_id, candidate)
        if existing is None:
            return candidate, None
        if existing.size_bytes == size_bytes:
            return candidate, existing
        n += 1


async def _first_free_name(db: AsyncSession, folder_id: int, name: str) -> str:
    n = 1
    while await files_repo.get_by_name(db, folder_id, numbered_name(name, n)) is not None:
        n += 1
    return numbered_name(name, n)
```

3. `init_upload`: add keyword parameter `on_conflict: str = "replace"` after `content_type: str,`, and replace the block that starts with `existing = await files_repo.get_by_name(db, folder.id, name)` and ends with the `audit_repo.log(... action="file_overwrite" ...)` call by:

```python
    if on_conflict == "rename":
        name, duplicate = await _rename_target(db, folder.id, name, size_bytes)
        if duplicate is not None:
            return {"action": "skipped", "file": duplicate}
    else:
        existing = await files_repo.get_by_name(db, folder.id, name)
        if existing is not None:
            if existing.size_bytes == size_bytes:
                # Same name, same size — treat as already uploaded; skip.
                return {"action": "skipped", "file": existing}
            # Same name, different size — soft-delete the old file so the new one can take its place.
            await files_repo.soft_delete(db, existing)
            await audit_repo.log(db, user_id=user_id, action="file_overwrite", entity_type="file",
                                 entity_id=existing.id,
                                 extra={"filename": name, "old_size": existing.size_bytes, "new_size": size_bytes}, ip=ip)
```

4. In the `uploads_repo.create(...)` call inside `init_upload`, add `on_conflict=on_conflict,`.
5. In `complete_upload`, replace `file = await files_repo.create(db, folder_id=up.folder_id, name=up.filename, ...` with:

```python
    name = up.filename
    if up.on_conflict == "rename":
        # Another upload may have taken the name since init (two phones, same file name).
        name = await _first_free_name(db, up.folder_id, name)
    file = await files_repo.create(
        db,
        folder_id=up.folder_id,
        name=name,
        size_bytes=up.size_bytes,
        content_type=up.content_type,
        s3_key=up.s3_key,
        user_id=user_id,
    )
```

- [ ] **Step 7: Route**

In `backend/app/api/v1/uploads.py`, function `init`, add `on_conflict=payload.on_conflict,` to the `upload_service.init_upload(...)` call. Leave `/uploads/sortout` unchanged.

- [ ] **Step 8: Run tests**

Run: `cd backend && pytest -q`
Expected: all pass (30 existing + 5 new = 35).

- [ ] **Step 9: Commit**

```bash
git add backend
git commit -m "feat(backend): on_conflict=rename for uploads (re-checked at complete)"
```

---

### Task 2: Android contracts

Interfaces only (plus the DTO field and DAO queries). No behaviour beyond the one-line `onConflict` pass-through.

**Files:**
- Create: `android/app/src/main/java/com/familyarchive/uploader/settings/Settings.kt`
- Create: `android/app/src/main/java/com/familyarchive/uploader/media/MediaQuery.kt`
- Create: `android/app/src/main/java/com/familyarchive/uploader/upload/UploadEvents.kt`
- Modify: `android/app/src/main/java/com/familyarchive/uploader/queue/UploadQueue.kt`
- Modify: `android/app/src/main/java/com/familyarchive/uploader/api/ApiModels.kt`
- Modify: `android/app/src/main/java/com/familyarchive/uploader/upload/Uploader.kt` (one line)

- [ ] **Step 1: Settings contract**

Create `settings/Settings.kt`:

```kotlin
package com.familyarchive.uploader.settings

import kotlinx.serialization.Serializable

/** Archive folder chosen in settings; [label] is a human-readable path like `Photos/Phone`. */
@Serializable
data class FolderRef(val id: Long, val label: String)

/**
 * An album enabled for auto-upload. [enabledAtSec] is the watermark (MediaStore DATE_ADDED seconds):
 * only media added after it is uploaded. [scannedUpToSec] is the newest DATE_ADDED seen by a scan.
 */
@Serializable
data class AlbumWatermark(val name: String, val enabledAtSec: Long, val scannedUpToSec: Long)

interface SettingsStore {
    var autoUploadEnabled: Boolean
    var allowMobileData: Boolean
    var destinationFolder: FolderRef?

    fun albums(): List<AlbumWatermark>

    /** Sets the watermark to now. No-op if the album is already enabled. */
    fun enableAlbum(name: String)

    fun disableAlbum(name: String)

    /** Moves [AlbumWatermark.scannedUpToSec] forward; never backwards. */
    fun advanceScannedUpTo(name: String, sec: Long)
}
```

- [ ] **Step 2: MediaQuery contract**

Create `media/MediaQuery.kt`:

```kotlin
package com.familyarchive.uploader.media

/** One photo/video row from MediaStore. [id] is the MediaStore `_ID` (unique across images and videos). */
data class MediaRow(
    val id: Long,
    val uri: String,
    val name: String,
    val size: Long,
    val mime: String,
    val dateAddedSec: Long,
)

interface MediaQuery {
    /** Distinct album (bucket) names that contain photos or videos, sorted. */
    fun albumNames(): List<String>

    /** Non-pending photos/videos in [album] with DATE_ADDED > [afterSec], oldest first. */
    fun addedAfter(album: String, afterSec: Long): List<MediaRow>
}
```

- [ ] **Step 3: Upload events contract**

Create `upload/UploadEvents.kt`:

```kotlin
package com.familyarchive.uploader.upload

import androidx.work.ForegroundInfo
import com.familyarchive.uploader.queue.UploadQueue

/** Side effects the upload worker reports to the app. */
interface UploadEvents {
    /** Server rejected the device token (401/403): sign the device out and tell the user. */
    fun onUnauthorized()

    /** Destination folder no longer exists (404 on init) for an item of [source]. */
    fun onFolderMissing(source: String)

    companion object {
        val NONE: UploadEvents = object : UploadEvents {
            override fun onUnauthorized() {}
            override fun onFolderMissing(source: String) {}
        }
    }
}

/** Everything [UploadWorker] needs; built once in AppGraph, replaced by fakes in tests. */
class UploadDeps(
    val queue: UploadQueue,
    val uploader: () -> Uploader?,
    val events: UploadEvents = UploadEvents.NONE,
    /** Notification for "Uploading done+1 of total"; returning null skips foreground mode (tests). */
    val foreground: (done: Int, total: Int) -> ForegroundInfo? = { _, _ -> null },
)

/** `POST /uploads` returned 404: the destination folder was deleted. */
class FolderMissingException : Exception("folder not found")
```

- [ ] **Step 4: DAO queries**

In `queue/UploadQueue.kt`, add (keep the existing `next()` for now; Task 7 removes it):

```kotlin
    @Query("SELECT * FROM upload_items WHERE status IN ('PENDING','UPLOADING') AND source = :source ORDER BY id LIMIT 1")
    suspend fun next(source: String): UploadItem?

    @Query("SELECT COUNT(*) FROM upload_items WHERE status IN ('PENDING','UPLOADING') AND source = :source")
    suspend fun countRemaining(source: String): Int

    /** A transient failure: keep the item pending, remember the error. */
    @Query("UPDATE upload_items SET attempts = attempts + 1, error = :error WHERE id = :id")
    suspend fun recordAttempt(id: Long, error: String)

    @Query("UPDATE upload_items SET status = 'PENDING', attempts = 0, error = NULL WHERE id = :id AND status = 'FAILED'")
    suspend fun retry(id: Long)
```

- [ ] **Step 5: DTO field**

In `api/ApiModels.kt`, replace `UploadCreateDto` with:

```kotlin
const val ON_CONFLICT_RENAME = "rename"

@Serializable
data class UploadCreateDto(
    @SerialName("folder_id") val folderId: Long,
    val filename: String,
    @SerialName("size_bytes") val sizeBytes: Long,
    @SerialName("content_type") val contentType: String,
    // No default value on purpose: kotlinx.serialization does not encode defaults.
    @SerialName("on_conflict") val onConflict: String,
)
```

In `upload/Uploader.kt`, change the init call to
`api.initUpload(UploadCreateDto(item.folderId, item.name, item.size, item.mime, ON_CONFLICT_RENAME))`
and add `import com.familyarchive.uploader.api.ON_CONFLICT_RENAME`.

- [ ] **Step 6: Verify it compiles and existing tests pass**

Run: `cd android && ./gradlew testDebugUnitTest`
Expected: BUILD SUCCESSFUL, 11 tests pass.

- [ ] **Step 7: Commit**

```bash
git add android
git commit -m "feat(android): contracts for settings, media query, upload events; rename policy"
```

---

### Task 3: `PrefsSettingsStore`

**Files:**
- Modify: `android/app/src/main/java/com/familyarchive/uploader/settings/Settings.kt`
- Test: `android/app/src/test/java/com/familyarchive/uploader/settings/SettingsStoreTest.kt`

- [ ] **Step 1: Write the failing test**

```kotlin
package com.familyarchive.uploader.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SettingsStoreTest {
    private val prefs = ApplicationProvider.getApplicationContext<Context>()
        .getSharedPreferences("settings-test", Context.MODE_PRIVATE)
    private var now = 1_000L
    private val store = PrefsSettingsStore(prefs) { now }

    @Before
    fun clear() {
        prefs.edit().clear().commit()
    }

    @Test
    fun defaultsAreOff() {
        assertFalse(store.autoUploadEnabled)
        assertFalse(store.allowMobileData)
        assertNull(store.destinationFolder)
        assertTrue(store.albums().isEmpty())
    }

    @Test
    fun enablingAlbumSetsWatermarkToNow() {
        store.enableAlbum("Camera")
        assertEquals(listOf(AlbumWatermark("Camera", 1_000, 1_000)), store.albums())
    }

    @Test
    fun reEnablingKeepsOriginalWatermark() {
        store.enableAlbum("Camera")
        now = 2_000
        store.enableAlbum("Camera")
        assertEquals(1_000L, store.albums().single().enabledAtSec)
    }

    @Test
    fun disablingRemovesAlbum() {
        store.enableAlbum("Camera")
        store.enableAlbum("Telegram")
        store.disableAlbum("Camera")
        assertEquals(listOf("Telegram"), store.albums().map { it.name })
    }

    @Test
    fun scannedUpToOnlyMovesForward() {
        store.enableAlbum("Camera")
        store.advanceScannedUpTo("Camera", 1_500)
        store.advanceScannedUpTo("Camera", 1_200)
        assertEquals(1_500L, store.albums().single().scannedUpToSec)
    }

    @Test
    fun valuesRoundTrip() {
        store.autoUploadEnabled = true
        store.allowMobileData = true
        store.destinationFolder = FolderRef(5, "Photos/Phone")
        val reread = PrefsSettingsStore(prefs) { now }
        assertTrue(reread.autoUploadEnabled)
        assertTrue(reread.allowMobileData)
        assertEquals(FolderRef(5, "Photos/Phone"), reread.destinationFolder)
        reread.destinationFolder = null
        assertNull(store.destinationFolder)
    }
}
```

- [ ] **Step 2: Run to verify it fails**

Run: `cd android && ./gradlew testDebugUnitTest --tests '*SettingsStoreTest*'`
Expected: compilation FAILS — `Unresolved reference: PrefsSettingsStore`.

- [ ] **Step 3: Implement**

Append to `settings/Settings.kt` (and add imports `android.content.SharedPreferences`, `kotlinx.serialization.encodeToString`, `kotlinx.serialization.decodeFromString`, `kotlinx.serialization.json.Json`):

```kotlin
class PrefsSettingsStore(
    private val prefs: SharedPreferences,
    private val nowSec: () -> Long = { System.currentTimeMillis() / 1000 },
) : SettingsStore {
    private val json = Json { ignoreUnknownKeys = true }

    override var autoUploadEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTO, value).apply()

    override var allowMobileData: Boolean
        get() = prefs.getBoolean(KEY_MOBILE, false)
        set(value) = prefs.edit().putBoolean(KEY_MOBILE, value).apply()

    override var destinationFolder: FolderRef?
        get() = prefs.getString(KEY_FOLDER, null)?.let { json.decodeFromString<FolderRef>(it) }
        set(value) {
            val edit = prefs.edit()
            if (value == null) edit.remove(KEY_FOLDER) else edit.putString(KEY_FOLDER, json.encodeToString(value))
            edit.apply()
        }

    override fun albums(): List<AlbumWatermark> =
        prefs.getString(KEY_ALBUMS, null)?.let { json.decodeFromString<List<AlbumWatermark>>(it) } ?: emptyList()

    override fun enableAlbum(name: String) {
        val current = albums()
        if (current.any { it.name == name }) return
        val now = nowSec()
        saveAlbums(current + AlbumWatermark(name, now, now))
    }

    override fun disableAlbum(name: String) = saveAlbums(albums().filterNot { it.name == name })

    override fun advanceScannedUpTo(name: String, sec: Long) = saveAlbums(
        albums().map { if (it.name == name && sec > it.scannedUpToSec) it.copy(scannedUpToSec = sec) else it },
    )

    private fun saveAlbums(list: List<AlbumWatermark>) =
        prefs.edit().putString(KEY_ALBUMS, json.encodeToString(list)).apply()

    private companion object {
        const val KEY_AUTO = "auto_upload_enabled"
        const val KEY_MOBILE = "allow_mobile_data"
        const val KEY_FOLDER = "destination_folder"
        const val KEY_ALBUMS = "albums"
    }
}
```

- [ ] **Step 4: Run tests**

Run: `cd android && ./gradlew testDebugUnitTest --tests '*SettingsStoreTest*'`
Expected: 6 tests PASS.

- [ ] **Step 5: Commit**

```bash
git add android
git commit -m "feat(android): SharedPreferences-backed settings with album watermarks"
```

---

### Task 4: `AutoScanner`

Fills the queue from enabled albums. Idempotent: `upload_items.media_id` is unique and `enqueue` ignores duplicates (returns -1). Re-queries a 24 h overlap below `scannedUpToSec` so media that became visible late (e.g. `IS_PENDING` while a video was being written) is still picked up, but never goes below the album's `enabledAtSec` watermark.

**Files:**
- Create: `android/app/src/main/java/com/familyarchive/uploader/media/AutoScanner.kt`
- Test: `android/app/src/test/java/com/familyarchive/uploader/media/AutoScannerTest.kt`

- [ ] **Step 1: Write the failing test**

```kotlin
package com.familyarchive.uploader.media

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.familyarchive.uploader.queue.AppDatabase
import com.familyarchive.uploader.queue.UploadSource
import com.familyarchive.uploader.settings.FolderRef
import com.familyarchive.uploader.settings.PrefsSettingsStore
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private class FakeMedia : MediaQuery {
    val rows = mutableMapOf<String, MutableList<MediaRow>>()

    fun add(album: String, id: Long, dateAddedSec: Long) {
        rows.getOrPut(album) { mutableListOf() } +=
            MediaRow(id, "content://media/$id", "IMG_$id.jpg", 10 + id, "image/jpeg", dateAddedSec)
    }

    override fun albumNames() = rows.keys.sorted()
    override fun addedAfter(album: String, afterSec: Long) =
        rows[album].orEmpty().filter { it.dateAddedSec > afterSec }.sortedBy { it.dateAddedSec }
}

@RunWith(RobolectricTestRunner::class)
class AutoScannerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    private val queue = db.uploadQueue()
    private val settings = PrefsSettingsStore(
        context.getSharedPreferences("scanner-test", Context.MODE_PRIVATE).also { it.edit().clear().commit() },
    ) { 1_000 }
    private val media = FakeMedia()
    private val scanner = AutoScanner(settings, media, queue)

    private fun configure() {
        settings.autoUploadEnabled = true
        settings.destinationFolder = FolderRef(5, "Photos")
        settings.enableAlbum("Camera")
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun enqueuesOnlyNewMediaFromEnabledAlbums() = runTest {
        configure()
        media.add("Camera", id = 1, dateAddedSec = 900)
        media.add("Camera", id = 2, dateAddedSec = 1_100)
        media.add("Telegram", id = 3, dateAddedSec = 1_200)

        assertEquals(1, scanner.scan())

        val item = queue.next(UploadSource.AUTO)!!
        assertEquals(2L, item.mediaId)
        assertEquals("content://media/2", item.uri)
        assertEquals("IMG_2.jpg", item.name)
        assertEquals(12L, item.size)
        assertEquals(5L, item.folderId)
        assertEquals(1_100L, settings.albums().single().scannedUpToSec)
    }

    @Test
    fun rescanDoesNotDuplicate() = runTest {
        configure()
        media.add("Camera", id = 2, dateAddedSec = 1_100)

        assertEquals(1, scanner.scan())
        assertEquals(0, scanner.scan())
        assertEquals(1, queue.countRemaining(UploadSource.AUTO))
    }

    @Test
    fun lateMediaWithinOverlapIsCaught() = runTest {
        configure()
        media.add("Camera", id = 2, dateAddedSec = 1_100)
        scanner.scan()
        media.add("Camera", id = 4, dateAddedSec = 1_050) // became visible after the first scan

        assertEquals(1, scanner.scan())
        assertEquals(2, queue.countRemaining(UploadSource.AUTO))
        assertEquals(1_100L, settings.albums().single().scannedUpToSec)
    }

    @Test
    fun doesNothingWhenDisabledOrNoFolder() = runTest {
        configure()
        media.add("Camera", id = 2, dateAddedSec = 1_100)
        settings.autoUploadEnabled = false
        assertEquals(0, scanner.scan())
        settings.autoUploadEnabled = true
        settings.destinationFolder = null
        assertEquals(0, scanner.scan())
        assertEquals(0, queue.countRemaining(UploadSource.AUTO))
    }
}
```

- [ ] **Step 2: Run to verify it fails**

Run: `cd android && ./gradlew testDebugUnitTest --tests '*AutoScannerTest*'`
Expected: compilation FAILS — `Unresolved reference: AutoScanner`.

- [ ] **Step 3: Implement**

Create `media/AutoScanner.kt`:

```kotlin
package com.familyarchive.uploader.media

import com.familyarchive.uploader.queue.UploadItem
import com.familyarchive.uploader.queue.UploadQueue
import com.familyarchive.uploader.queue.UploadSource
import com.familyarchive.uploader.settings.SettingsStore

class AutoScanner(
    private val settings: SettingsStore,
    private val media: MediaQuery,
    private val queue: UploadQueue,
) {
    /** Enqueues new photos/videos from enabled albums; returns how many were added. */
    suspend fun scan(): Int {
        if (!settings.autoUploadEnabled) return 0
        val folder = settings.destinationFolder ?: return 0
        var added = 0
        for (album in settings.albums()) {
            val after = maxOf(album.enabledAtSec, album.scannedUpToSec - OVERLAP_SEC)
            val rows = media.addedAfter(album.name, after)
            for (row in rows) {
                val id = queue.enqueue(
                    UploadItem(
                        mediaId = row.id, uri = row.uri, name = row.name, size = row.size, mime = row.mime,
                        source = UploadSource.AUTO, folderId = folder.id,
                    ),
                )
                if (id != -1L) added++
            }
            rows.maxOfOrNull { it.dateAddedSec }?.let { settings.advanceScannedUpTo(album.name, it) }
        }
        return added
    }

    companion object {
        const val OVERLAP_SEC = 24 * 60 * 60L
    }
}
```

- [ ] **Step 4: Run tests**

Run: `cd android && ./gradlew testDebugUnitTest --tests '*AutoScannerTest*'`
Expected: 4 tests PASS.

- [ ] **Step 5: Commit**

```bash
git add android
git commit -m "feat(android): AutoScanner fills the queue from enabled albums"
```

---

### Task 5: `MediaStoreQuery`

Real `MediaQuery` over MediaStore. Not unit-tested (Robolectric's MediaStore is a stub); verified on a device in Task 11.

**Files:**
- Create: `android/app/src/main/java/com/familyarchive/uploader/media/MediaStoreQuery.kt`

- [ ] **Step 1: Implement**

```kotlin
package com.familyarchive.uploader.media

import android.content.ContentResolver
import android.content.ContentUris
import android.provider.MediaStore
import android.provider.MediaStore.Files.FileColumns

class MediaStoreQuery(
    private val resolver: ContentResolver,
    /** True when ACCESS_MEDIA_LOCATION is granted: request originals so GPS EXIF is not redacted. */
    private val canReadLocation: () -> Boolean,
) : MediaQuery {
    private val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
    private val photosAndVideos =
        "${FileColumns.MEDIA_TYPE} IN (${FileColumns.MEDIA_TYPE_IMAGE}, ${FileColumns.MEDIA_TYPE_VIDEO})"

    override fun albumNames(): List<String> {
        val names = sortedSetOf<String>()
        resolver.query(files, arrayOf(FileColumns.BUCKET_DISPLAY_NAME), photosAndVideos, null, null)?.use { c ->
            while (c.moveToNext()) c.getString(0)?.let(names::add)
        }
        return names.toList()
    }

    override fun addedAfter(album: String, afterSec: Long): List<MediaRow> {
        val projection = arrayOf(
            FileColumns._ID, FileColumns.DISPLAY_NAME, FileColumns.SIZE, FileColumns.MIME_TYPE,
            FileColumns.DATE_ADDED, FileColumns.MEDIA_TYPE,
        )
        val selection = "$photosAndVideos AND ${FileColumns.BUCKET_DISPLAY_NAME} = ? AND " +
            "${FileColumns.DATE_ADDED} > ? AND ${FileColumns.IS_PENDING} = 0"
        val rows = mutableListOf<MediaRow>()
        resolver.query(files, projection, selection, arrayOf(album, afterSec.toString()), "${FileColumns.DATE_ADDED} ASC")
            ?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val size = c.getLong(2)
                    if (size <= 0) continue
                    val isImage = c.getInt(5) == FileColumns.MEDIA_TYPE_IMAGE
                    val collection = if (isImage) MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    var uri = ContentUris.withAppendedId(collection, id)
                    if (canReadLocation()) uri = MediaStore.setRequireOriginal(uri)
                    rows += MediaRow(
                        id = id,
                        uri = uri.toString(),
                        name = c.getString(1) ?: "media_$id",
                        size = size,
                        mime = c.getString(3) ?: if (isImage) "image/jpeg" else "video/mp4",
                        dateAddedSec = c.getLong(4),
                    )
                }
            }
        return rows
    }
}
```

- [ ] **Step 2: Verify it compiles**

Run: `cd android && ./gradlew :app:compileDebugKotlin`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 3: Commit**

```bash
git add android
git commit -m "feat(android): MediaStore query for album photos and videos"
```

---

### Task 6: Resumable `Uploader`

If the item already has an `uploadId` (the worker was killed mid-upload), ask the server which parts it has and send only the missing ones. If the server no longer knows the upload (404), or it is `completed`/`aborted`, start over with a new init — with `rename` a completed file of the same name and size comes back as `skipped`. Init 404 means the destination folder was deleted. A source that is shorter or longer than the queued size fails with `SourceChangedException`.

**Files:**
- Modify: `android/app/src/main/java/com/familyarchive/uploader/upload/Uploader.kt`
- Test: `android/app/src/test/java/com/familyarchive/uploader/upload/UploaderTest.kt`

- [ ] **Step 1: Write the failing test**

Plain JUnit (no Robolectric). JSON fixtures are built with regular strings to keep `$` interpolation obvious.

```kotlin
package com.familyarchive.uploader.upload

import com.familyarchive.uploader.api.ApiFactory
import com.familyarchive.uploader.queue.UploadItem
import com.familyarchive.uploader.queue.UploadSource
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.net.URI

private const val UID = "6f1c2c1e-0000-4000-8000-000000000002"

/** Upload of 10 bytes in 4-byte chunks: parts 1..3. */
private fun uploadJson(status: String, partNumbers: List<Int>): String {
    val parts = partNumbers.joinToString(",") { "{\"part_number\":$it,\"size\":4,\"etag\":\"e$it\"}" }
    return "{\"id\":\"$UID\",\"folder_id\":1,\"filename\":\"a.bin\",\"size_bytes\":10,\"chunk_size\":4," +
        "\"total_parts\":3,\"status\":\"$status\",\"parts\":[$parts]}"
}

private val INIT_NEW = "{\"action\":\"uploading\",\"upload\":" + uploadJson("uploading", emptyList()) + "}"
private const val INIT_SKIPPED = "{\"action\":\"skipped\",\"file\":{\"id\":7,\"folder_id\":1,\"name\":\"a.bin\",\"size_bytes\":10}}"
private const val PART_OK = "{\"part_number\":1,\"size\":4,\"etag\":\"e\"}"
private const val COMPLETE = "{\"file\":{\"id\":42,\"folder_id\":1,\"name\":\"a.bin\",\"size_bytes\":10}}"

class UploaderTest {
    private val server = MockWebServer().apply { start() }
    private val uploader = Uploader(ApiFactory.create(server.url("/api/v1/").toString()) { "t" }) { uri ->
        File(URI(uri)).inputStream()
    }

    @After
    fun tearDown() = server.shutdown()

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private fun item(content: String = "0123456789", uploadId: String? = null, size: Long = 10): UploadItem {
        val file = File.createTempFile("up", ".bin").apply { writeText(content) }
        return UploadItem(uri = file.toURI().toString(), name = "a.bin", size = size, mime = "application/octet-stream",
            source = UploadSource.AUTO, folderId = 1, uploadId = uploadId)
    }

    @Test
    fun newUploadAsksServerToRenameOnConflict() = runTest {
        server.enqueue(json(INIT_SKIPPED))

        assertEquals(UploadOutcome.Skipped(7), uploader.upload(item()))
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body, body.contains("\"on_conflict\":\"rename\""))
    }

    @Test
    fun resumeSendsOnlyMissingParts() = runTest {
        server.enqueue(json(uploadJson("uploading", listOf(1, 3))))
        server.enqueue(json(PART_OK))
        server.enqueue(json(COMPLETE))
        var started: String? = null

        assertEquals(UploadOutcome.Done(42), uploader.upload(item(uploadId = UID)) { started = it })

        assertEquals("/api/v1/uploads/$UID", server.takeRequest().path)
        val part = server.takeRequest()
        assertEquals("/api/v1/uploads/$UID/parts/2", part.path)
        assertEquals("4567", part.body.readUtf8())
        assertEquals("/api/v1/uploads/$UID/complete", server.takeRequest().path)
        assertEquals(null, started)
    }

    @Test
    fun unknownUploadStartsOver() = runTest {
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(json(INIT_NEW))
        repeat(3) { server.enqueue(json(PART_OK)) }
        server.enqueue(json(COMPLETE))
        var started: String? = null

        assertEquals(UploadOutcome.Done(42), uploader.upload(item(uploadId = "gone")) { started = it })

        assertEquals("/api/v1/uploads/gone", server.takeRequest().path)
        assertEquals("/api/v1/uploads", server.takeRequest().path)
        assertEquals(listOf("0123", "4567", "89"), List(3) { server.takeRequest().body.readUtf8() })
        assertEquals(UID, started)
    }

    @Test
    fun completedUploadReInitsAndIsSkipped() = runTest {
        server.enqueue(json(uploadJson("completed", listOf(1, 2, 3))))
        server.enqueue(json(INIT_SKIPPED))

        assertEquals(UploadOutcome.Skipped(7), uploader.upload(item(uploadId = UID)))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun missingFolderIsReported() = runTest {
        server.enqueue(MockResponse().setResponseCode(404).setBody("{\"detail\":\"Folder not found\"}"))
        try {
            uploader.upload(item())
            fail("expected FolderMissingException")
        } catch (e: FolderMissingException) {
            // expected
        }
    }

    @Test
    fun shrunkSourceFailsBeforeSendingShortPart() = runTest {
        server.enqueue(json(INIT_NEW))
        server.enqueue(json(PART_OK))
        server.enqueue(json(PART_OK))
        try {
            uploader.upload(item(content = "01234567"))
            fail("expected SourceChangedException")
        } catch (e: SourceChangedException) {
            // expected
        }
        assertEquals(3, server.requestCount) // init + parts 1, 2; part 3 never sent
    }
}
```

- [ ] **Step 2: Run to verify it fails**

Run: `cd android && ./gradlew testDebugUnitTest --tests '*UploaderTest*'`
Expected: `newUploadAsksServerToRenameOnConflict` passes (Task 2); the other 5 FAIL (no resume: init is called instead of `GET`; 404 surfaces as `HttpException`; short part is sent).

- [ ] **Step 3: Implement**

Replace the body of `upload/Uploader.kt` from `class Uploader` down to (not including) `internal fun readChunk` with:

```kotlin
class Uploader(private val api: ArchiveApi, private val streams: StreamOpener) {

    /**
     * Uploads [item]; resumes `item.uploadId` when the server still has it. [onStarted] is called with the id
     * of a newly created upload (not on resume) so the caller can persist it before any bytes are sent.
     */
    suspend fun upload(item: UploadItem, onStarted: suspend (uploadId: String) -> Unit = {}): UploadOutcome {
        val up = item.uploadId?.let { resumable(it) } ?: run {
            val init = try {
                api.initUpload(UploadCreateDto(item.folderId, item.name, item.size, item.mime, ON_CONFLICT_RENAME))
            } catch (e: HttpException) {
                if (e.code() == 404) throw FolderMissingException() else throw e
            }
            if (init.action == "skipped") return UploadOutcome.Skipped(requireNotNull(init.file).id)
            requireNotNull(init.upload) { "init returned no upload" }.also { onStarted(it.id) }
        }
        val uploaded = up.parts.mapTo(HashSet()) { it.partNumber }

        withContext(Dispatchers.IO) {
            streams.open(item.uri).use { input ->
                for (part in 1..up.totalParts) {
                    val offset = (part - 1).toLong() * up.chunkSize
                    val size = minOf(up.chunkSize.toLong(), item.size - offset).toInt()
                    if (part in uploaded) {
                        skipFully(input, size.toLong())
                        continue
                    }
                    val bytes = readChunk(input, size)
                    if (bytes.size < size) throw SourceChangedException()
                    api.putPart(up.id, part, bytes.toRequestBody(OCTET)).close()
                }
                if (input.read() != -1) throw SourceChangedException()
            }
        }
        return UploadOutcome.Done(api.completeUpload(up.id).file.id)
    }

    /** The server-side upload if it can still be continued, else null (start over). */
    private suspend fun resumable(uploadId: String): UploadDto? = try {
        api.getUpload(uploadId).takeIf { it.status == "uploading" }
    } catch (e: HttpException) {
        if (e.code() == 404) null else throw e
    }
}

internal fun skipFully(input: InputStream, count: Long) {
    var left = count
    while (left > 0) {
        val skipped = input.skip(left)
        if (skipped > 0) {
            left -= skipped
        } else {
            if (input.read() == -1) throw SourceChangedException()
            left--
        }
    }
}
```

Update the imports at the top of `Uploader.kt` to:

```kotlin
import com.familyarchive.uploader.api.ArchiveApi
import com.familyarchive.uploader.api.ON_CONFLICT_RENAME
import com.familyarchive.uploader.api.UploadCreateDto
import com.familyarchive.uploader.api.UploadDto
import com.familyarchive.uploader.queue.UploadItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.HttpException
import java.io.InputStream
```

Change the KDoc of `SourceChangedException` to `/** The source no longer has the size recorded when it was queued. */`.

In `UploadWorkerTest.clientErrorMarksItemFailed`, a 404 on init now means "folder missing" (handled in Task 7), so make that test use another client error: change `setResponseCode(404)` to `setResponseCode(400)`, the body to `{"detail":"bad request"}` and the expected error to `"HTTP 400"`.

- [ ] **Step 4: Run tests**

Run: `cd android && ./gradlew testDebugUnitTest`
Expected: all PASS (6 new UploaderTest + earlier tests).

- [ ] **Step 5: Commit**

```bash
git add android
git commit -m "feat(android): resume interrupted uploads; detect folder deletion and shrunk sources"
```

---

### Task 7: Workers and scheduling

One `UploadWorker` per source (unique work `uploads-AUTO` / `uploads-SHARE`) so the AUTO queue can wait for Wi-Fi while shared files go over any network. Transient errors (408, 429, 5xx, network) count against the item: under `MAX_ATTEMPTS` the item stays pending and the worker returns `retry()` (exponential backoff from 1 min); on the 5th the item is FAILED and the worker moves on. 401/403 stop the worker and tell the app to sign out. A `MediaScanWorker` runs the `AutoScanner` when MediaStore changes (content-URI trigger, re-armed after each run) and every 6 hours as a safety net.

**Files:**
- Modify: `android/app/src/main/java/com/familyarchive/uploader/upload/UploadWorker.kt` (full rewrite)
- Create: `android/app/src/main/java/com/familyarchive/uploader/media/MediaScanWorker.kt`
- Create: `android/app/src/main/java/com/familyarchive/uploader/AppWorkerFactory.kt`
- Modify: `android/app/src/main/java/com/familyarchive/uploader/queue/UploadQueue.kt` (remove `next()` without arguments)
- Modify: `android/app/src/main/java/com/familyarchive/uploader/AppGraph.kt` (two lines, full rewrite in Task 8)
- Test: `android/app/src/test/java/com/familyarchive/uploader/upload/UploadWorkerTest.kt`
- Test: `android/app/src/test/java/com/familyarchive/uploader/media/MediaScanWorkerTest.kt`

- [ ] **Step 1: Update `UploadWorkerTest` (failing)**

Make these changes to `UploadWorkerTest.kt`:

1. Add imports:

```kotlin
import androidx.work.workDataOf
import com.familyarchive.uploader.AppWorkerFactory
```

2. Add above the class:

```kotlin
private class RecordingEvents : UploadEvents {
    var unauthorized = 0
    val folderMissing = mutableListOf<String>()
    override fun onUnauthorized() { unauthorized++ }
    override fun onFolderMissing(source: String) { folderMissing += source }
}
```

3. Replace `enqueueFile` and `worker` with:

```kotlin
    private suspend fun enqueueFile(
        content: String,
        declaredSize: Long? = null,
        source: String = UploadSource.SHARE,
        attempts: Int = 0,
    ): Long {
        val file = File.createTempFile("skel", ".txt").apply { writeText(content) }
        return db.uploadQueue().enqueue(
            UploadItem(uri = file.toURI().toString(), name = "skel.txt", size = declaredSize ?: file.length(),
                mime = "text/plain", source = source, folderId = 1, attempts = attempts),
        )
    }

    private fun worker(source: String = UploadSource.SHARE, events: UploadEvents = UploadEvents.NONE): UploadWorker {
        val api = ApiFactory.create(server.url("/api/v1/").toString()) { "tok123" }
        val uploader = Uploader(api) { uri -> File(URI(uri)).inputStream() }
        return TestListenableWorkerBuilder<UploadWorker>(context)
            .setWorkerFactory(AppWorkerFactory(UploadDeps(db.uploadQueue(), { uploader }, events)) { false })
            .setInputData(workDataOf(UploadWorker.KEY_SOURCE to source))
            .build()
    }
```

4. In `serverErrorRequestsRetry`, after the existing status assertion add:

```kotlin
        assertEquals(1, db.uploadQueue().get(id)!!.attempts)
        assertEquals("HTTP 503", db.uploadQueue().get(id)!!.error)
```

5. Replace `unauthorizedStopsWithoutFailingQueuedItems` with:

```kotlin
    @Test
    fun unauthorizedStopsWithoutFailingQueuedItemsAndNotifies() = runTest {
        val first = enqueueFile("hello")
        val second = enqueueFile("world")
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"detail":"Invalid device token"}"""))
        val events = RecordingEvents()

        assertEquals(ListenableWorker.Result.failure(), worker(events = events).doWork())
        assertEquals(1, server.requestCount)
        assertEquals(1, events.unauthorized)
        assertEquals(UploadStatus.PENDING, db.uploadQueue().get(first)!!.status)
        assertEquals(UploadStatus.PENDING, db.uploadQueue().get(second)!!.status)
    }
```

6. Add these tests:

```kotlin
    @Test
    fun fifthTransientFailureMarksItemFailedAndContinues() = runTest {
        val tired = enqueueFile("hello", attempts = 4)
        val next = enqueueFile("hello")
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(json(INIT_SKIPPED))

        assertEquals(ListenableWorker.Result.success(), worker().doWork())
        val item = db.uploadQueue().get(tired)!!
        assertEquals(UploadStatus.FAILED, item.status)
        assertEquals("HTTP 503", item.error)
        assertEquals(UploadStatus.SKIPPED, db.uploadQueue().get(next)!!.status)
    }

    @Test
    fun missingFolderFailsItemAndNotifies() = runTest {
        val id = enqueueFile("hello", source = UploadSource.AUTO)
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"detail":"Folder not found"}"""))
        val events = RecordingEvents()

        assertEquals(ListenableWorker.Result.success(), worker(UploadSource.AUTO, events).doWork())
        assertEquals("folder not found", db.uploadQueue().get(id)!!.error)
        assertEquals(UploadStatus.FAILED, db.uploadQueue().get(id)!!.status)
        assertEquals(listOf(UploadSource.AUTO), events.folderMissing)
    }

    @Test
    fun tooLargeFailsItem() = runTest {
        val id = enqueueFile("hello")
        server.enqueue(MockResponse().setResponseCode(413))

        assertEquals(ListenableWorker.Result.success(), worker().doWork())
        assertEquals("too large", db.uploadQueue().get(id)!!.error)
    }

    @Test
    fun processesOnlyItsOwnSource() = runTest {
        val auto = enqueueFile("hello", source = UploadSource.AUTO)
        val shared = enqueueFile("hello", source = UploadSource.SHARE)
        server.enqueue(json(INIT_SKIPPED))

        assertEquals(ListenableWorker.Result.success(), worker(UploadSource.SHARE).doWork())
        assertEquals(1, server.requestCount)
        assertEquals(UploadStatus.SKIPPED, db.uploadQueue().get(shared)!!.status)
        assertEquals(UploadStatus.PENDING, db.uploadQueue().get(auto)!!.status)
    }
```

- [ ] **Step 2: Write `MediaScanWorkerTest` (failing)**

```kotlin
package com.familyarchive.uploader.media

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import com.familyarchive.uploader.AppWorkerFactory
import com.familyarchive.uploader.queue.AppDatabase
import com.familyarchive.uploader.upload.UploadDeps
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MediaScanWorkerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()

    @After
    fun tearDown() = db.close()

    private fun worker(scan: suspend () -> Boolean) = TestListenableWorkerBuilder<MediaScanWorker>(context)
        .setWorkerFactory(AppWorkerFactory(UploadDeps(db.uploadQueue(), { null }), scan))
        .build()

    @Test
    fun runsScan() = runTest {
        var scans = 0
        assertEquals(ListenableWorker.Result.success(), worker { scans++; true }.doWork())
        assertEquals(1, scans)
    }

    @Test
    fun scanErrorDoesNotFailTheWorker() = runTest {
        // e.g. SecurityException after the user revoked photo access
        assertEquals(ListenableWorker.Result.success(), worker { throw SecurityException("revoked") }.doWork())
    }
}
```

- [ ] **Step 3: Run to verify they fail**

Run: `cd android && ./gradlew testDebugUnitTest`
Expected: compilation FAILS — `Unresolved reference: AppWorkerFactory`, `KEY_SOURCE`, `MediaScanWorker`.

- [ ] **Step 4: Rewrite `upload/UploadWorker.kt`**

```kotlin
package com.familyarchive.uploader.upload

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.familyarchive.uploader.queue.UploadItem
import com.familyarchive.uploader.queue.UploadStatus
import retrofit2.HttpException
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

/** Uploads every pending item of one source (input [KEY_SOURCE]) until that queue is empty. */
class UploadWorker(
    context: Context,
    params: WorkerParameters,
    private val deps: UploadDeps,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val source = inputData.getString(KEY_SOURCE) ?: return Result.failure()
        val uploader = deps.uploader() ?: return Result.failure()
        val queue = deps.queue
        var done = 0
        while (true) {
            val item = queue.next(source) ?: return Result.success()
            showProgress(done, done + queue.countRemaining(source))
            try {
                when (uploader.upload(item) { queue.markUploading(item.id, it) }) {
                    is UploadOutcome.Done -> queue.markFinished(item.id, UploadStatus.DONE)
                    is UploadOutcome.Skipped -> queue.markFinished(item.id, UploadStatus.SKIPPED)
                }
            } catch (e: HttpException) {
                when (e.code()) {
                    // Auth problem is not the item's fault: keep the queue intact until re-login.
                    401, 403 -> {
                        deps.events.onUnauthorized()
                        return Result.failure()
                    }
                    408, 429, in 500..599 -> if (!giveUp(item, "HTTP ${e.code()}")) return Result.retry()
                    413 -> queue.markFailed(item.id, "too large")
                    else -> queue.markFailed(item.id, "HTTP ${e.code()}")
                }
            } catch (e: FolderMissingException) {
                queue.markFailed(item.id, "folder not found")
                deps.events.onFolderMissing(source)
            } catch (e: SourceChangedException) {
                queue.markFailed(item.id, "source changed")
            } catch (e: FileNotFoundException) {
                queue.markFailed(item.id, "source missing")
            } catch (e: IOException) {
                if (!giveUp(item, "network error")) return Result.retry()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                queue.markFailed(item.id, e.toString().take(500))
            }
            done++
        }
    }

    /** A transient failure. True when the item used up its attempts and was marked FAILED. */
    private suspend fun giveUp(item: UploadItem, error: String): Boolean {
        if (item.attempts + 1 >= MAX_ATTEMPTS) {
            deps.queue.markFailed(item.id, error)
            return true
        }
        deps.queue.recordAttempt(item.id, error)
        return false
    }

    private suspend fun showProgress(done: Int, total: Int) {
        val info = deps.foreground(done, total) ?: return
        try {
            setForeground(info)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Foreground start can be refused while the app is in the background; upload anyway.
        }
    }

    companion object {
        const val KEY_SOURCE = "source"
        const val MAX_ATTEMPTS = 5
    }
}

object UploadScheduler {
    private fun name(source: String) = "uploads-$source"

    /**
     * Starts (or appends to) the upload chain for [source]. Use [ExistingWorkPolicy.REPLACE] to apply a new
     * [network] constraint immediately (an interrupted upload resumes from its last part).
     */
    fun kick(
        context: Context,
        source: String,
        network: NetworkType,
        policy: ExistingWorkPolicy = ExistingWorkPolicy.APPEND_OR_REPLACE,
    ) {
        val request = OneTimeWorkRequestBuilder<UploadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .setInputData(workDataOf(UploadWorker.KEY_SOURCE to source))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(name(source), policy, request)
    }

    fun cancel(context: Context, source: String) {
        WorkManager.getInstance(context).cancelUniqueWork(name(source))
    }
}
```

- [ ] **Step 5: Create `media/MediaScanWorker.kt`**

```kotlin
package com.familyarchive.uploader.media

import android.content.Context
import android.provider.MediaStore
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException

/**
 * Runs [scan] (scan albums + start uploads). [scan] returns false when auto-upload is off; then the
 * content trigger is not re-armed.
 */
class MediaScanWorker(
    context: Context,
    params: WorkerParameters,
    private val scan: suspend () -> Boolean,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val keepWatching = try {
            scan()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "media scan failed", e)
            true
        }
        if (keepWatching && inputData.getBoolean(KEY_FROM_TRIGGER, false)) {
            // A content-URI trigger fires once; queue the next one behind this run.
            AutoUploadScheduler.armTrigger(applicationContext, ExistingWorkPolicy.APPEND_OR_REPLACE)
        }
        return Result.success()
    }

    companion object {
        const val KEY_FROM_TRIGGER = "from_trigger"
        private const val TAG = "MediaScanWorker"
    }
}

object AutoUploadScheduler {
    private const val TRIGGER = "media-trigger"
    private const val PERIODIC = "media-periodic"

    fun start(context: Context) {
        armTrigger(context, ExistingWorkPolicy.KEEP)
        val periodic = PeriodicWorkRequestBuilder<MediaScanWorker>(6, TimeUnit.HOURS).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, periodic)
    }

    fun stop(context: Context) {
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork(TRIGGER)
        wm.cancelUniqueWork(PERIODIC)
    }

    internal fun armTrigger(context: Context, policy: ExistingWorkPolicy) {
        val constraints = Constraints.Builder()
            .addContentUriTrigger(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true)
            .addContentUriTrigger(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
            .setTriggerContentUpdateDelay(Duration.ofSeconds(10))
            .setTriggerContentMaxDelay(Duration.ofMinutes(2))
            .build()
        val request = OneTimeWorkRequestBuilder<MediaScanWorker>()
            .setConstraints(constraints)
            .setInputData(workDataOf(MediaScanWorker.KEY_FROM_TRIGGER to true))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(TRIGGER, policy, request)
    }
}
```

- [ ] **Step 6: Create `AppWorkerFactory.kt`**

```kotlin
package com.familyarchive.uploader

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import com.familyarchive.uploader.media.MediaScanWorker
import com.familyarchive.uploader.upload.UploadDeps
import com.familyarchive.uploader.upload.UploadWorker

class AppWorkerFactory(
    private val uploads: UploadDeps,
    private val scan: suspend () -> Boolean,
) : WorkerFactory() {
    override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker? =
        when (workerClassName) {
            UploadWorker::class.java.name -> UploadWorker(appContext, workerParameters, uploads)
            MediaScanWorker::class.java.name -> MediaScanWorker(appContext, workerParameters, scan)
            else -> null
        }
}
```

- [ ] **Step 7: Remove the old DAO query; keep AppGraph compiling**

In `queue/UploadQueue.kt` delete:

```kotlin
    @Query("SELECT * FROM upload_items WHERE status IN ('PENDING','UPLOADING') ORDER BY id LIMIT 1")
    suspend fun next(): UploadItem?
```

In `AppGraph.kt` (temporary until Task 8):
- replace `val workerFactory = UploadWorkerFactory(queue, ::uploader)` with `val workerFactory = AppWorkerFactory(UploadDeps(queue, ::uploader)) { false }`;
- replace `UploadScheduler.kick(context)` with `UploadScheduler.kick(context, UploadSource.SHARE, NetworkType.CONNECTED)`;
- fix imports: remove `UploadWorkerFactory`, add `androidx.work.NetworkType` and `com.familyarchive.uploader.upload.UploadDeps`.

- [ ] **Step 8: Run tests and build**

Run: `cd android && ./gradlew testDebugUnitTest :app:assembleDebug`
Expected: BUILD SUCCESSFUL; all tests pass (UploadWorkerTest 12, MediaScanWorkerTest 2, plus the rest).

- [ ] **Step 9: Commit**

```bash
git add android
git commit -m "feat(android): per-source upload worker with attempts and events; media scan worker"
```

---

### Task 8: Wiring — permissions, notifications, `AppGraph`

**Files:**
- Modify: `android/gradle/libs.versions.toml`, `android/app/build.gradle.kts`
- Modify: `android/app/src/main/AndroidManifest.xml`
- Create: `android/app/src/main/java/com/familyarchive/uploader/ui/Notifications.kt`
- Modify: `android/app/src/main/java/com/familyarchive/uploader/AppGraph.kt` (full rewrite)
- Modify: `android/app/src/main/java/com/familyarchive/uploader/UploaderApp.kt`
- Delete: `android/app/src/main/java/com/familyarchive/uploader/media/MediaSource.kt`
- Modify: `android/app/src/main/java/com/familyarchive/uploader/ui/MainActivity.kt` (drop the skeleton button; Task 9 replaces the screen)
- Modify: `android/app/src/test/resources/robolectric.properties`

No new unit tests: this task is glue (Android framework calls). It is verified by the build, the existing tests, and on a device in Task 11.

- [ ] **Step 1: Dependency**

In `gradle/libs.versions.toml` add under `[versions]` `coreKtx = "1.15.0"` and under `[libraries]`:

```toml
core-ktx = { group = "androidx.core", name = "core-ktx", version.ref = "coreKtx" }
```

In `app/build.gradle.kts` add `implementation(libs.core.ktx)` next to `implementation(libs.activity.compose)`.

- [ ] **Step 2: Manifest**

In `AndroidManifest.xml`, after the two existing `<uses-permission>` lines add:

```xml
    <!-- Auto-upload: read new photos/videos (Android 13+ / older) and keep their GPS EXIF. -->
    <uses-permission android:name="android.permission.READ_MEDIA_IMAGES" />
    <uses-permission android:name="android.permission.READ_MEDIA_VIDEO" />
    <uses-permission android:name="android.permission.READ_EXTERNAL_STORAGE" android:maxSdkVersion="32" />
    <uses-permission android:name="android.permission.ACCESS_MEDIA_LOCATION" />
    <!-- Upload progress and "sign in again". -->
    <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_DATA_SYNC" />
```

Inside `<application>`, after the `<provider>` element add:

```xml
        <!-- WorkManager's foreground service must declare the type used by Notifications.foregroundInfo. -->
        <service
            android:name="androidx.work.impl.foreground.SystemForegroundService"
            android:foregroundServiceType="dataSync"
            tools:node="merge" />
```

- [ ] **Step 3: Notifications**

Create `ui/Notifications.kt`:

```kotlin
package com.familyarchive.uploader.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.ForegroundInfo

object Notifications {
    private const val CHANNEL_PROGRESS = "uploads"
    private const val CHANNEL_ALERTS = "alerts"
    private const val ID_PROGRESS = 1
    private const val ID_SIGN_IN = 2

    fun createChannels(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_PROGRESS, "Uploads", NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(CHANNEL_ALERTS, "Alerts", NotificationManager.IMPORTANCE_DEFAULT),
            ),
        )
    }

    fun foregroundInfo(context: Context, done: Int, total: Int): ForegroundInfo {
        val notification = NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("Uploading to Family Archive")
            .setContentText("${done + 1} of $total")
            .setProgress(total, done, false)
            .setOngoing(true)
            .setSilent(true)
            .build()
        return ForegroundInfo(ID_PROGRESS, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    @SuppressLint("MissingPermission") // checked below
    fun signInAgain(context: Context) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("Family Archive: sign in again")
            .setContentText("Uploads are paused until you sign in.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(ID_SIGN_IN, notification)
    }
}
```

- [ ] **Step 4: Rewrite `AppGraph.kt`**

```kotlin
package com.familyarchive.uploader

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.room.Room
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import com.familyarchive.uploader.api.ApiFactory
import com.familyarchive.uploader.api.ArchiveApi
import com.familyarchive.uploader.auth.AuthRepository
import com.familyarchive.uploader.auth.EncryptedTokenStore
import com.familyarchive.uploader.auth.TokenStore
import com.familyarchive.uploader.media.AutoScanner
import com.familyarchive.uploader.media.AutoUploadScheduler
import com.familyarchive.uploader.media.MediaQuery
import com.familyarchive.uploader.media.MediaStoreQuery
import com.familyarchive.uploader.queue.AppDatabase
import com.familyarchive.uploader.queue.UploadItem
import com.familyarchive.uploader.queue.UploadQueue
import com.familyarchive.uploader.queue.UploadSource
import com.familyarchive.uploader.settings.PrefsSettingsStore
import com.familyarchive.uploader.settings.SettingsStore
import com.familyarchive.uploader.ui.Notifications
import com.familyarchive.uploader.upload.UploadDeps
import com.familyarchive.uploader.upload.UploadEvents
import com.familyarchive.uploader.upload.UploadScheduler
import com.familyarchive.uploader.upload.Uploader
import java.io.FileNotFoundException

class AppGraph(private val context: Context) {
    private val db = Room.databaseBuilder(context, AppDatabase::class.java, "uploader.db").build()
    val queue: UploadQueue = db.uploadQueue()
    val tokenStore: TokenStore = EncryptedTokenStore(context)
    val auth = AuthRepository(tokenStore) { base -> ApiFactory.create(base) { null } }
    val settings: SettingsStore = PrefsSettingsStore(context.getSharedPreferences("settings", Context.MODE_PRIVATE))
    val media: MediaQuery = MediaStoreQuery(context.contentResolver) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_MEDIA_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    }
    private val scanner = AutoScanner(settings, media, queue)

    /** API authenticated with the device token, or null when signed out. */
    fun api(): ArchiveApi? {
        val base = tokenStore.serverUrl ?: return null
        if (tokenStore.token == null) return null
        return ApiFactory.create(base) { tokenStore.token }
    }

    fun uploader(): Uploader? {
        val api = api() ?: return null
        return Uploader(api) { uri ->
            context.contentResolver.openInputStream(Uri.parse(uri)) ?: throw FileNotFoundException(uri)
        }
    }

    private val events = object : UploadEvents {
        override fun onUnauthorized() {
            tokenStore.clear()
            Notifications.signInAgain(context)
        }

        override fun onFolderMissing(source: String) {
            // The home screen then shows "choose a folder"; auto-upload pauses until one is chosen.
            if (source == UploadSource.AUTO) settings.destinationFolder = null
        }
    }

    val workerFactory = AppWorkerFactory(
        UploadDeps(queue, ::uploader, events) { done, total -> Notifications.foregroundInfo(context, done, total) },
        ::scanAndUpload,
    )

    /** Run by MediaScanWorker. Returns false when auto-upload is off (stop watching MediaStore). */
    suspend fun scanAndUpload(): Boolean {
        if (!settings.autoUploadEnabled) return false
        scanner.scan()
        if (queue.countRemaining(UploadSource.AUTO) > 0) kickAuto()
        return true
    }

    /**
     * Starts or stops background work to match the settings. Call after any settings change and on app start.
     * [restartUploads] re-applies the network constraint to a running AUTO upload (mobile data toggled).
     */
    fun applySettings(restartUploads: Boolean = false) {
        if (settings.autoUploadEnabled && settings.destinationFolder != null && auth.isLoggedIn) {
            AutoUploadScheduler.start(context)
            kickAuto(if (restartUploads) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.APPEND_OR_REPLACE)
        } else {
            AutoUploadScheduler.stop(context)
            UploadScheduler.cancel(context, UploadSource.AUTO)
        }
    }

    suspend fun retry(item: UploadItem) {
        queue.retry(item.id)
        if (item.source == UploadSource.AUTO) kickAuto()
        else UploadScheduler.kick(context, UploadSource.SHARE, NetworkType.CONNECTED)
    }

    private fun kickAuto(policy: ExistingWorkPolicy = ExistingWorkPolicy.APPEND_OR_REPLACE) {
        val network = if (settings.allowMobileData) NetworkType.CONNECTED else NetworkType.UNMETERED
        UploadScheduler.kick(context, UploadSource.AUTO, network, policy)
    }

    companion object {
        const val ROOT_FOLDER_ID = 1L
    }
}
```

- [ ] **Step 5: `UploaderApp.kt`**

```kotlin
package com.familyarchive.uploader

import android.app.Application
import androidx.work.Configuration
import com.familyarchive.uploader.ui.Notifications

class UploaderApp : Application(), Configuration.Provider {
    val graph: AppGraph by lazy { AppGraph(this) }

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
        graph.applySettings()
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(graph.workerFactory).build()
}
```

`UploaderApp.onCreate` now builds `AppGraph` (Android Keystore via `EncryptedTokenStore`), which Robolectric does not provide. Unit tests don't need the app class, so set a plain application for them: replace `app/src/test/resources/robolectric.properties` with

```properties
sdk=34
application=android.app.Application
```

- [ ] **Step 6: Remove the skeleton**

- Delete `media/MediaSource.kt`.
- In `ui/MainActivity.kt`, in `HomeScreen`, delete the line
  `Button(onClick = { scope.launch { graph.enqueueSkeletonTest() } }) { Text("Test upload") }`
  and the now unused `val scope = rememberCoroutineScope()` in that function (Task 9 replaces this screen).

- [ ] **Step 7: Build and test**

Run: `cd android && ./gradlew testDebugUnitTest :app:assembleDebug`
Expected: BUILD SUCCESSFUL, all tests pass. Then check the merged manifest:
`grep -c 'foregroundServiceType="dataSync"' app/build/intermediates/merged_manifest/debug/processDebugMainManifest/AndroidManifest.xml`
Expected: `1` (if that path does not exist, `find app/build -name AndroidManifest.xml -path '*merged*'`).

- [ ] **Step 8: Commit**

```bash
git add -A android
git commit -m "feat(android): wire auto-upload (permissions, notifications, scheduling, sign-out on 401)"
```

---

### Task 9: UI — settings, folder picker, album picker

**Files:**
- Modify: `android/app/src/main/java/com/familyarchive/uploader/ui/MainActivity.kt`
- Create: `android/app/src/main/java/com/familyarchive/uploader/ui/HomeScreen.kt`
- Create: `android/app/src/main/java/com/familyarchive/uploader/ui/Pickers.kt`

Compose UI is verified on a device (Task 11); the logic it calls is unit-tested in Tasks 3–7.

- [ ] **Step 1: `MainActivity.kt`**

Replace the `MainActivity` class and delete the old private `HomeScreen` composable (keep `LoginScreen` unchanged):

```kotlin
private enum class Screen { HOME, FOLDER, ALBUMS }

class MainActivity : ComponentActivity() {
    private lateinit var graph: AppGraph

    /** Re-read in onResume: the upload worker signs the device out on 401. */
    private var loggedIn by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        graph = (application as UploaderApp).graph
        loggedIn = graph.auth.isLoggedIn
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    if (loggedIn) {
                        AppScreens(graph)
                    } else {
                        LoginScreen(graph) {
                            loggedIn = true
                            graph.applySettings()
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        loggedIn = graph.auth.isLoggedIn
    }
}

@Composable
private fun AppScreens(graph: AppGraph) {
    var screen by rememberSaveable { mutableStateOf(Screen.HOME) }
    when (screen) {
        Screen.HOME -> HomeScreen(graph, onPickFolder = { screen = Screen.FOLDER }, onPickAlbums = { screen = Screen.ALBUMS })
        Screen.FOLDER -> {
            val api = remember { graph.api() }
            if (api == null) {
                LaunchedEffect(Unit) { screen = Screen.HOME } // signed out meanwhile
            } else {
                FolderPicker(api, onCancel = { screen = Screen.HOME }) { picked ->
                    graph.settings.destinationFolder = picked
                    graph.applySettings()
                    screen = Screen.HOME
                }
            }
        }
        Screen.ALBUMS -> AlbumPicker(graph) { screen = Screen.HOME }
    }
}
```

Fix imports: add `androidx.compose.runtime.saveable.rememberSaveable` and `androidx.compose.runtime.LaunchedEffect`; remove imports that become unused (`LazyColumn`, `items`, `collectAsStateWithLifecycle`) — the compiler only warns, but keep the file clean.

- [ ] **Step 2: `HomeScreen.kt`**

```kotlin
package com.familyarchive.uploader.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.familyarchive.uploader.AppGraph
import com.familyarchive.uploader.queue.UploadItem
import com.familyarchive.uploader.queue.UploadStatus
import kotlinx.coroutines.launch

private fun readMediaPermission() =
    if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE

private fun autoUploadPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= 33) {
        arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.ACCESS_MEDIA_LOCATION, Manifest.permission.POST_NOTIFICATIONS,
        )
    } else {
        arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.ACCESS_MEDIA_LOCATION)
    }

@Composable
fun HomeScreen(graph: AppGraph, onPickFolder: () -> Unit, onPickAlbums: () -> Unit) {
    val settings = graph.settings
    val scope = rememberCoroutineScope()
    var auto by remember { mutableStateOf(settings.autoUploadEnabled) }
    var mobile by remember { mutableStateOf(settings.allowMobileData) }
    var message by remember { mutableStateOf<String?>(null) }
    // Re-read each time we come back from a picker (this composable leaves the composition meanwhile).
    val folder = remember { settings.destinationFolder }
    val albums = remember { settings.albums().map { it.name } }
    val recent by remember { graph.queue.observeRecent() }.collectAsStateWithLifecycle(initialValue = emptyList())

    val askPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted[readMediaPermission()] == true) {
            settings.autoUploadEnabled = true
            auto = true
            message = null
            graph.applySettings()
        } else {
            message = "Allow access to all photos and videos to upload them automatically."
        }
    }

    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Family Archive", style = MaterialTheme.typography.headlineSmall)
        SettingRow("Auto-upload new photos and videos", auto) { on ->
            if (on) {
                askPermissions.launch(autoUploadPermissions())
            } else {
                settings.autoUploadEnabled = false
                auto = false
                graph.applySettings()
            }
        }
        SettingRow("Use mobile data", mobile) { on ->
            settings.allowMobileData = on
            mobile = on
            graph.applySettings(restartUploads = true)
        }
        Text("Folder: ${folder?.label ?: "not chosen"}")
        OutlinedButton(onClick = onPickFolder) { Text("Choose folder") }
        Text("Albums: " + if (albums.isEmpty()) "none" else albums.joinToString(", "))
        OutlinedButton(onClick = onPickAlbums) { Text("Choose albums") }
        if (auto && folder == null) Text("Choose a folder to start uploading.", color = MaterialTheme.colorScheme.error)
        if (auto && albums.isEmpty()) Text("Choose at least one album.", color = MaterialTheme.colorScheme.error)
        message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        HorizontalDivider()
        LazyColumn {
            items(recent, key = { it.id }) { item -> RecentRow(item) { scope.launch { graph.retry(item) } } }
        }
    }
}

@Composable
private fun SettingRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun RecentRow(item: UploadItem, onRetry: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(item.status + (item.error?.let { " — $it" } ?: ""), style = MaterialTheme.typography.bodySmall)
        }
        if (item.status == UploadStatus.FAILED) TextButton(onClick = onRetry) { Text("Retry") }
    }
}
```

- [ ] **Step 3: `Pickers.kt`**

```kotlin
package com.familyarchive.uploader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.familyarchive.uploader.AppGraph
import com.familyarchive.uploader.api.ArchiveApi
import com.familyarchive.uploader.api.FolderDto
import com.familyarchive.uploader.settings.FolderRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

/** Browse archive folders from the root and pick one. Reused by the share screen (Plan 3). */
@Composable
fun FolderPicker(api: ArchiveApi, onCancel: () -> Unit, onPicked: (FolderRef) -> Unit) {
    var path by remember { mutableStateOf(listOf(FolderDto(AppGraph.ROOT_FOLDER_ID, null, "Archive"))) }
    var children by remember { mutableStateOf<List<FolderDto>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val current = path.last()

    LaunchedEffect(current.id) {
        children = null
        error = null
        try {
            children = api.listChildren(current.id).folders.sortedBy { it.name.lowercase() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        }
    }
    BackHandler { if (path.size > 1) path = path.dropLast(1) else onCancel() }

    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(path.joinToString(" / ") { it.name }, style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onPicked(FolderRef(current.id, path.joinToString("/") { it.name })) }) { Text("Upload here") }
            OutlinedButton(onClick = onCancel) { Text("Cancel") }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (children == null && error == null) CircularProgressIndicator()
        LazyColumn {
            items(children.orEmpty(), key = { it.id }) { folder ->
                Text(
                    folder.name,
                    Modifier.fillMaxWidth().clickable { path = path + folder }.padding(vertical = 12.dp),
                )
            }
        }
    }
}

/** Albums with photos/videos; checking one sets its watermark to now. */
@Composable
fun AlbumPicker(graph: AppGraph, onDone: () -> Unit) {
    val settings = graph.settings
    var enabled by remember { mutableStateOf(settings.albums().map { it.name }.toSet()) }
    var names by remember { mutableStateOf<List<String>?>(null) }

    LaunchedEffect(Unit) {
        names = withContext(Dispatchers.IO) {
            try {
                graph.media.albumNames()
            } catch (e: SecurityException) {
                emptyList()
            }
        }
    }
    BackHandler(onBack = onDone)

    fun toggle(name: String) {
        if (name in enabled) {
            settings.disableAlbum(name)
            enabled = enabled - name
        } else {
            settings.enableAlbum(name)
            enabled = enabled + name
        }
    }

    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Albums to upload", style = MaterialTheme.typography.titleMedium)
        Text(
            "Only photos and videos added after an album is switched on are uploaded.",
            style = MaterialTheme.typography.bodySmall,
        )
        Button(onClick = onDone) { Text("Done") }
        val all = (names.orEmpty() + enabled).distinct().sorted()
        when {
            names == null -> CircularProgressIndicator()
            all.isEmpty() -> Text("No albums found. Turn on auto-upload first to allow photo access.")
        }
        LazyColumn {
            items(all, key = { it }) { name ->
                Row(
                    Modifier.fillMaxWidth().clickable { toggle(name) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = name in enabled, onCheckedChange = { toggle(name) })
                    Text(name)
                }
            }
        }
    }
}
```

- [ ] **Step 4: Build and test**

Run: `cd android && ./gradlew testDebugUnitTest :app:assembleDebug`
Expected: BUILD SUCCESSFUL, all tests pass.

- [ ] **Step 5: Commit**

```bash
git add android
git commit -m "feat(android): auto-upload settings, folder and album pickers"
```

---

### Task 10: Docs

**Files:**
- Modify: `README.md` (section "Android app (`android/`)")
- Check: `CONTEXT.md` (Auto-upload and Watermark entries already match; change only if the code introduced a new domain term)

- [ ] **Step 1: README**

In `README.md`, after the paragraph ending with "all further requests use `Authorization: Bearer`." add:

```markdown
**Auto-upload.** Turn on "Auto-upload", choose an archive folder and one or more phone albums
(e.g. Camera, WhatsApp Images). Only photos/videos added *after* an album was switched on are uploaded.
Uploads run in the background over Wi-Fi (or mobile data if allowed), resume after interruptions, and
never overwrite: a different file with the same name is stored as `name (2).jpg`, the same name and size
is skipped. If the folder is deleted in the archive, auto-upload pauses until another folder is chosen;
if the device token is revoked, the app asks to sign in again.
```

- [ ] **Step 2: Commit**

```bash
git add README.md CONTEXT.md
git commit -m "docs: Android auto-upload"
```

---

### Task 11: Manual check on a phone

Needs an Android 10+ phone with USB debugging and a reachable backend running migrations up to `0004`.

- [ ] **Step 1:** `cd android && ./gradlew :app:installDebug`; sign in.
- [ ] **Step 2:** Turn on Auto-upload → grant photos/videos ("Allow all"), location-in-media and notifications. Choose a folder and the `Camera` album. Expected: no existing photos are uploaded.
- [ ] **Step 3:** Take a photo and a short video on Wi-Fi. Expected: within ~2 minutes both are `DONE` in the list and visible in the web UI with original GPS EXIF (check the photo's details/download).
- [ ] **Step 4:** Start recording a long video, turn Wi-Fi off before it uploads, finish the video, turn Wi-Fi on. Expected: it uploads after Wi-Fi returns; with "Use mobile data" on it uploads over mobile data.
- [ ] **Step 5:** During a large video upload kill the app (`adb shell am force-stop com.familyarchive.uploader`), reopen it. Expected: upload resumes (server log shows `GET /uploads/{id}` and only remaining parts).
- [ ] **Step 6:** Upload a file with the same name from a second phone/account (different content). Expected: the archive shows `IMG_xxx.jpg` and `IMG_xxx (2).jpg`.
- [ ] **Step 7:** Revoke the device token in the database (`UPDATE device_tokens SET revoked_at = now()`), take a photo. Expected: notification "sign in again"; after signing in the pending photo uploads.
- [ ] **Step 8:** Delete the destination folder in the web UI, take a photo. Expected: item FAILED "folder not found"; home screen shows "Choose a folder…".
