# Android TV Viewer — Plan 3: TV Features

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Turn the TV walking skeleton into the finished viewer. It gets video playback with resume, slideshows, a Recent grid, an in-app photo frame plus a screensaver, a top navigation bar and the final banner. CI publishes the TV APK and the website links to it.

**Architecture:** Logic stays in plain Kotlin classes that are unit-tested on the JVM, with Robolectric only where Android types are needed (Room, `Uri`). The classes are:
- `PlaybackPositions`, built on a Room `playback_positions` table;
- `StreamUrls`, which now honours expiry and can be invalidated;
- `classifyPlayerError`;
- `SlideshowState`, `PhotoFrame` and `RecentFeed`;
- `NavStack`, the signed-in back stack of `Screen`s.

Compose-for-TV screens sit on top of these:
- `PlayerScreen`, a Media3 `PlayerView` driven by a `VideoSession`;
- `SlideshowScreen`, `RecentScreen` and `PhotoFrameScreen`;
- `TopNav`;
- the rewritten `PhotoViewerScreen` and `BrowseScreen`.

`TvRoot` renders the top of the `NavStack`. A `DreamService` hosts `PhotoFrameScreen` as the system screensaver.

**Tech Stack:** Kotlin 2.1, AGP 8.7.3, Compose BOM 2024.12.01 + `androidx.tv:tv-material` 1.0.0, **Media3 1.5.1** (`media3-exoplayer`, `media3-ui`, `media3-datasource-okhttp`), **Room 2.6.1 + KSP** (already used by `:app`), Coil 2.7.0, Retrofit + kotlinx.serialization, JUnit 4, MockWebServer, kotlinx-coroutines-test, **Robolectric 4.14.1** (new in `:tv`). Web: React + TypeScript + vitest, lucide icons, i18next.

**Spec:** `docs/superpowers/specs/2026-12-01-android-tv-viewer-design.md` (section "Stage 3 — TV features", plus the "Error handling" and "Testing" sections).

**Roadmap:** Plan 1 covered the backend and web (done). Plan 2 covered the TV walking skeleton (done). Plan 3, this plan, covers the TV features and finishes the spec.

**Assumptions (verified against the code):**
- `GET /api/v1/media/recent?cursor=&limit=60` returns `MediaPage {files: FileOut[], next_cursor}`. It uses keyset paging (created_at desc, id desc), `limit` is 1–200 and a bad cursor gives 400. `GET /api/v1/media/random?count=50` returns `MediaPage` with **images only** and `next_cursor = null` (`backend/app/api/v1/media.py:17-45`).
- `GET /api/v1/files/{id}/stream-url` returns `{url, expires_at}`, a presigned S3 GET valid for 6 h (`backend/app/api/v1/files.py:39`). `ArchiveApi.streamUrl` already exists (`android/core/src/main/java/com/familyarchive/core/api/ArchiveApi.kt:45`, `StreamUrlDto` at `ApiModels.kt:103`).
- `ArchiveApi` has no `recentMedia`/`randomMedia` yet (Plan 2, decision 5).
- The TV's single OkHttp client (`android/tv/src/main/java/com/familyarchive/tv/net/TvHttp.kt:15-40`) adds Bearer **only** for the archive origin and reacts to 401 only there. A presigned S3 URL therefore goes through it without a token, so Media3's `OkHttpDataSource.Factory(graph.http)` is safe to use.
- `:tv` has no Room, KSP, Media3 or Robolectric yet (`android/tv/build.gradle.kts`). `:app` already uses `alias(libs.plugins.ksp)`, `room-runtime`/`room-ktx`/`ksp(room-compiler)`, `robolectric` and `androidx-test-core` (`android/app/build.gradle.kts:6,50-52,61`). Its tests use `app/src/test/resources/robolectric.properties` (`sdk=34`, `application=android.app.Application`).
- Media3 1.5.1 requires compileSdk ≥ 35 (`:tv` compiles against 35). `media3-datasource-okhttp` 1.5.1 depends on OkHttp 4.12.0, which is what we already use. These APIs were checked with `javap` on the 1.5.1 jars:
  - `PlaybackException.errorCode` and the `ERROR_CODE_*` constants: `IO_NETWORK_CONNECTION_FAILED` 2001, `_TIMEOUT` 2002, `IO_BAD_HTTP_STATUS` 2004, `PARSING_CONTAINER_UNSUPPORTED` 3003, `DECODER_INIT_FAILED` 4001, `DECODER_QUERY_FAILED` 4002, `DECODING_FAILED` 4003, `DECODING_FORMAT_EXCEEDS_CAPABILITIES` 4004, `DECODING_FORMAT_UNSUPPORTED` 4005;
  - `HttpDataSource.InvalidResponseCodeException(int, String, IOException, Map, DataSpec, byte[])` with `responseCode`;
  - `OkHttpDataSource.Factory(Call.Factory)`;
  - `DefaultMediaSourceFactory(DataSource.Factory)`;
  - `ExoPlayer.Builder.setMediaSourceFactory`, `setSeekBackIncrementMs` and `setSeekForwardIncrementMs`;
  - `PlayerView.showController()` and `setControllerShowTimeoutMs(int)`.
  `@UnstableApi` is enforced by lint only. We opt in with `@androidx.annotation.OptIn(UnstableApi::class)`.
- `tv-material` 1.0.0 has `FilterChip(selected, onClick, …, content)`.
- Lifecycle 2.8.7 provides `View.setViewTreeLifecycleOwner` and `LifecycleEventEffect`. SavedState provides `View.setViewTreeSavedStateRegistryOwner` and `SavedStateRegistryController`, which a `DreamService` needs to host a `ComposeView`.
- Current Stage 2 code that this plan builds on:
  - `StreamUrls(api)` caches forever (`viewer/StreamUrls.kt`).
  - `PhotoViewerScreen(api, baseUrl, items, startIndex, onClose)` shows "Video playback comes in the next update" on videos (`viewer/PhotoViewerScreen.kt:121`).
  - `BrowseScreen` contains the private `BrowseGrid`/`Tile`/`FolderTile`/`MediaTile` (`browse/BrowseScreen.kt`).
  - `TvRoot.SignedIn` toggles grid ↔ viewer with a `ViewerArgs` state (`ui/TvRoot.kt`).
  - `BrowserState`, `PREFETCH_DISTANCE`, `mediaKey`, `isImage()`/`isVideo()`/`isMedia()` and `errorMessage()` are reused as they are.
- Baseline: `./gradlew -q testDebugUnitTest :app:assembleDebug :tv:assembleDebug` → `exit=0` with **core 5, app 39, tv 27** tests. Frontend: `npx tsc --noEmit -p . && npm test -- --run` → **13 tests** in 5 files.
- CI:
  - `build-deploy.yml` job `build-apk` runs `./gradlew :app:assembleDebug --no-daemon` with `VERSION_CODE=${{ github.run_number }}` and uploads the artifact `android-apk`.
  - `build-frontend` downloads it into `frontend/public/android`, renames it to `family-archive-uploader.apk` and writes `version.json` `{"version_code": N}` (nothing reads it).
  - `frontend/nginx.conf` serves everything under `location ^~ /android/` with the APK MIME type.
  - `:tv` already reads `VERSION_CODE` and signs with `../app/debug.keystore`.
- Web:
  - The Topbar has the phone APK link `<a href="/android/family-archive-uploader.apk" download title={t('navigation.androidApp')}><Smartphone/>` (`frontend/src/components/layout/Topbar.tsx:66-73`).
  - `DevicesPage.tsx` has the "Connect a TV" section and does not yet link the TV APK.
  - `frontend/tests/devicesPage.test.tsx` renders the page with a fetch stub.
- `CONTEXT.md` already defines "Photo frame" and "Resume position", so it needs no glossary change.

**Decisions / spec ambiguities resolved in this plan:**
1. **Navigation model.** The signed-in UI is a back stack, `NavStack` of `Screen` (`Grid(section)`, `Viewer`, `Player`, `Slideshow`, `PhotoFrame`). `TvRoot` shows only the top entry. The grids' ViewModels live outside the stack, so returning to a grid keeps its listing and focuses the last tile.
2. **Top navigation.** A row of tv-material `FilterChip`s ("Folders", "Recent", "Photo frame") sits above the grid. ▲ from the first row of tiles reaches it.
   - Choosing a section starts a fresh stack. Choosing the current section does nothing, so the folder location is kept.
   - "Recent" reloads from the newest item each time it is chosen.
   - Back on Recent returns to Folders. Back on the Folders root leaves the app (unchanged).
   - The spec places this "next to the root breadcrumbs"; a chip row above the breadcrumb is the TV-friendly reading of that.
3. **Videos.**
   - In a grid, OK on a video opens the **player directly**. OK on a photo opens the viewer.
   - In the viewer, ◀ ▶ move across photos **and** videos, and OK on a video poster ("▶ OK to play") opens the player.
   - Back from the player returns to the screen underneath. Before covering the viewer, `TvRoot` re-pushes it at the current index, so Back lands on the same item.
   - The viewer still moves only within the already-loaded items (no paging from the viewer).
4. **Player.**
   - It is a Media3 `ExoPlayer` with an OkHttp data source on `graph.http`, shown through `PlayerView`. The controller only displays the progress bar: it is not focusable and Compose handles the keys.
   - Keys: ◀ ▶ / ⏪ ⏩ seek ±10 s, OK / ⏯ toggle play/pause, ▲ ▼ just show the controller, Back exits. Volume keys are never consumed.
   - The screen stays on only while playing.
   - Videos play at native resolution through the hardware decoder. The spec's Full-HD limit (A3) is about photos.
5. **Expired URL.** S3 answers 403 when the presigned URL has expired. `httpStatusOf(e) == 403` leads to `streamUrls.invalidate(id)`, a fresh URL, and `setMediaItem(uri, currentPosition)`, at most once until playback is READY again; a second 403 is fatal.
   - Other errors:
     - decoder or container errors show "This video format isn't supported on this TV";
     - connection failures and timeouts show "No connection to the server";
     - everything else shows "Cannot play this video".
   - Back always works.
   - `StreamUrls` also refetches a cached URL within 10 min of `expires_at`, so a video never starts on an almost-expired URL. Unparsable `expires_at` values are not cached.
6. **Resume.** The entity is `playback_positions(file_id PK, position_ms, duration_ms, updated_at)` with epoch-ms times, in Room db `tv.db`, version 1, `exportSchema = false`.
   - `save` deletes the row instead of writing it when the position is ≥ 95% of a known duration, or when it is < 10 s (not worth resuming).
   - Saves happen every 10 s while playing, on `ON_STOP` (Home/input switch; this also pauses) and when the screen is disposed (Back). The writes run on `graph.appScope`, so they finish after the screen is gone.
   - Saving starts only after the first `STATE_READY`, so a failed start never overwrites a good position. `STATE_ENDED` clears the row.
   - When the player opens at a saved position, it shows "Starting from m:ss" for 3 s.
   - `prune()` (older than 180 days) runs once per process start from `TvGraph`.
7. **Slideshow.**
   - It shows the images of the current list only (videos are skipped). It starts at the current item, or at the next image after it when that item is a video, and wraps at both ends. Each image shows for 5 s, and the next one is preloaded into Coil's cache.
   - Any remote key (D-pad, OK, media keys) pauses. While paused, ◀ ▶ step and OK / ▶ resume. Back exits to the image last shown: the viewer moves to it, or the grid focuses its tile.
   - Entry points: "▶ Slideshow" in the folder header (shown when the loaded items include images), and ▼ or the remote's ▶/⏯ in the viewer on a photo. This is the spec's "Play".
   - The screen stays on.
8. **Recent** reuses `BrowserState` (no folders, breadcrumb "Recent") and the extracted `TileGrid`. It pages with `next_cursor` (60 per page) when a tile within 10 of the end gets focus. Its ViewModel loads only when the tab is opened.
9. **Photo frame.**
   - `PhotoFrame` keeps a queue filled from `/media/random?count=50` and refills when 5 or fewer photos remain. Photos already queued are dropped. A failed refill is ignored while photos remain and thrown when the queue is empty.
   - The screen loads each next photo fully before switching (`imageLoader.execute`), then cross-fades over 1 s. Each photo stays 10 s; a photo that fails to load is skipped after 1 s.
   - An empty archive shows "No photos in the archive yet". Errors show only while nothing is on screen yet; afterwards the last photo stays up.
   - The screen stays on. Back is added by `TvRoot`, not by the screen, because the screensaver has no back stack.
10. **Screensaver.** `PhotoFrameDream` is a `DreamService` (non-interactive, fullscreen). It provides its own `LifecycleOwner`/`SavedStateRegistryOwner` for Compose and shows `PhotoFrameScreen` when signed in, or "Open Family Archive to connect this TV" otherwise.
    - The manifest service is exported, guarded by `android.permission.BIND_DREAM_SERVICE` (only the system can bind it) and has the `android.service.dreams.DreamService` intent filter. No permission is requested by the app.
    - The user picks it in Settings → Device Preferences → Screen saver. Where the launcher hides that menu (Xiaomi PatchWall), use adb: `settings put secure screensaver_components com.familyarchive.tv/.frame.PhotoFrameDream` and `settings put secure screensaver_enabled 1`.
    - It can't be unit-tested. It is checked with `aapt2 dump xmltree` and on the TV, and the in-app Photo frame remains the guaranteed path.
11. **Full HD.** Every full-screen photo (viewer, slideshow, photo frame, preloads) goes through one `fullHdRequest(context, url)` (Coil `size(1920, 1080)`, `Precision.INEXACT`), so preloads and display share a cache key.
12. **Banner.** `tv_banner.xml` becomes a vector drawable, 160×90 dp, which is 320×180 px at xhdpi; the viewport is 320×180. It has:
    - the launcher's indigo gradient (#6366F1 → #4338CA);
    - the launcher mark (box, photos, heart), drawn from the same paths as `ic_launcher_foreground` at 2.2×, on the left;
    - "Family" / "Archive" on the right, as white monoline stroke lettering (no font dependency).
    The launcher icon stays the phone's adaptive icon, already copied in Stage 2.
13. **CI and website.**
    - `build-apk` assembles `:app` and `:tv` in one Gradle run and uploads a second artifact, `android-tv-apk`.
    - `build-frontend` saves it as `public/android/family-archive-tv.apk`. `version.json` gains `"tv_version_code"` (same run number) for parity.
    - The URLs live in `frontend/src/lib/apk.ts`. The Topbar gets a TV icon link next to the phone one, and the Devices page's "Connect a TV" section gets "Download the TV app (APK)" with a USB-stick hint (en + ru).
14. **Testing.** New JVM tests cover:
    - the two core endpoints;
    - `PlaybackPositions` (Robolectric + in-memory Room): save/resume, clear at 95%, ignore < 10 s, prune;
    - `StreamUrls` expiry and invalidate;
    - player error classification and `httpStatusOf` (Robolectric for `Uri`);
    - `formatDuration`;
    - `SlideshowState` (skips videos, wraps, pause);
    - `PhotoFrame` (refill, no duplicates, errors);
    - `RecentFeed` (paging, errors);
    - `NavStack`.

    Compose screens, `VideoSession` and the Dream are verified by building and by the manual TV checklist (Task 21). The web change gets one vitest test.

---

## Commands

All Android commands run from `android/` after:
```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
```
- Full check: `./gradlew -q testDebugUnitTest :app:assembleDebug :tv:assembleDebug; echo "exit=$?"`. Success prints `exit=0`; the line before it may be the harmless "SDK processing… SDK XML version" warning.
- One module's tests: `./gradlew :tv:testDebugUnitTest --tests 'com.familyarchive.tv.player.PlaybackPositionsTest'`. Success ends with `BUILD SUCCESSFUL`, and a failure prints the failing test plus `BUILD FAILED`.
- Count tests after a run: `for m in core app tv; do printf "%s " $m; grep -ho ' tests="[0-9]*"' $m/build/test-results/testDebugUnitTest/*.xml | grep -o '[0-9]*' | paste -sd+ - | bc; done`
- Inspect the APK: `$ANDROID_HOME/build-tools/35.0.0/aapt2 dump badging tv/build/outputs/apk/debug/tv-debug.apk` and `… dump xmltree --file AndroidManifest.xml tv/build/outputs/apk/debug/tv-debug.apk`.
- Frontend (from `frontend/`): `npx tsc --noEmit -p . && npm test -- --run`.
- Commits run from the repo root on branch `feat/tv-app` and end with the trailer
  `Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>`.

## File Structure

Paths below are relative to `android/tv/src/main/java/com/familyarchive/tv/` unless they start with a top-level directory.

| File | Status | Responsibility |
|---|---|---|
| `android/gradle/libs.versions.toml` | modify | `media3 = "1.5.1"` + 3 library aliases |
| `android/tv/build.gradle.kts` | modify | ksp plugin, Room, Media3, Robolectric, `isIncludeAndroidResources` |
| `android/tv/src/test/resources/robolectric.properties` | create | `sdk=34`, plain `Application` (TvApp would build EncryptedTokenStore) |
| `android/core/.../api/ApiModels.kt`, `ArchiveApi.kt` | modify | `MediaPageDto`, `recentMedia`, `randomMedia` |
| `ui/Screen.kt` | create | `Section`, `Screen` (contract) |
| `player/PlaybackPosition.kt` | create | Room entity + DAO (contract) |
| `data/TvDatabase.kt` | create | Room database `tv.db` |
| `player/PlayerFailure.kt` | create | `PlayerFailure`, player messages (contract) |
| `player/PlaybackPositions.kt` | create | resume rules: 95%, 10 s, 180-day prune |
| `viewer/StreamUrls.kt` | modify | expiry-aware cache + `invalidate` |
| `player/PlayerErrors.kt` | create | `classifyPlayerError`, `httpStatusOf` |
| `viewer/InfoFormat.kt` | modify | `formatDuration` |
| `slideshow/SlideshowState.kt` | create | images-only, wrapping, pause |
| `frame/PhotoFrame.kt` | create | random-photo queue with refill |
| `recent/RecentFeed.kt` | create | `/media/recent` paging as `BrowserState` |
| `ui/NavStack.kt` | create | signed-in back stack |
| `TvGraph.kt` | modify | `appScope`, Room db, `positions`, prune on start |
| `ui/KeepScreenOn.kt` | create | `View.keepScreenOn` while composed |
| `viewer/FullHdImage.kt` | create | `fullHdRequest`, `FullHdImage`, `CenteredMessage` |
| `browse/TileGrid.kt` | create | grid extracted from `BrowseScreen` (Folders + Recent) |
| `player/VideoSession.kt` | create | ExoPlayer + resume + 403 refresh |
| `player/PlayerScreen.kt` | create | full-screen player UI and keys |
| `slideshow/SlideshowScreen.kt` | create | 5 s slideshow UI |
| `recent/RecentViewModel.kt`, `recent/RecentScreen.kt` | create | Recent tab |
| `frame/PhotoFrameScreen.kt` | create | 10 s cross-fading frame (app + screensaver) |
| `ui/TopNav.kt` | create | Folders / Recent / Photo frame chips |
| `viewer/PhotoViewerScreen.kt` | rewrite | videos → player, ▼ slideshow, shared `FullHdImage` |
| `browse/BrowseScreen.kt` | rewrite | header with "▶ Slideshow", uses `TileGrid` |
| `ui/TvRoot.kt` | rewrite | renders `NavStack` |
| `frame/PhotoFrameDream.kt` | create | screensaver |
| `android/tv/src/main/AndroidManifest.xml` | modify | `<service>` for the Dream |
| `android/tv/src/main/res/drawable/tv_banner.xml` | rewrite | final 320×180 banner |
| `.github/workflows/build-deploy.yml`, `frontend/nginx.conf` | modify | build + publish the TV APK |
| `frontend/src/lib/apk.ts` | create | APK URLs |
| `frontend/src/components/layout/Topbar.tsx`, `frontend/src/routes/DevicesPage.tsx`, `frontend/src/locales/{en,ru}.json`, `frontend/tests/devicesPage.test.tsx` | modify | TV APK links |
| `README.md` | modify | TV usage, screensaver, APK install |

Tests (under `android/tv/src/test/java/com/familyarchive/tv/` unless noted): `TestData.kt` (modify), `player/PlaybackPositionsTest.kt`, `viewer/StreamUrlsTest.kt` (rewrite), `player/PlayerErrorsTest.kt`, `viewer/InfoFormatTest.kt` (modify), `slideshow/SlideshowStateTest.kt`, `frame/PhotoFrameTest.kt`, `recent/RecentFeedTest.kt`, `ui/NavStackTest.kt`; `android/core/src/test/.../api/TvEndpointsTest.kt` (modify).

---

### Task 1: Build setup — Media3, Room/KSP and Robolectric in `:tv`

**Files:**
- Modify: `android/gradle/libs.versions.toml`
- Modify: `android/tv/build.gradle.kts`
- Create: `android/tv/src/test/resources/robolectric.properties`

- [ ] **Step 1: Add Media3 to the version catalog**

In `android/gradle/libs.versions.toml`, under `[versions]`, after `coil = "2.7.0"` add:
```toml
media3 = "1.5.1"
```
Under `[libraries]`, after the `androidx-test-core = …` line add:
```toml
media3-exoplayer = { group = "androidx.media3", name = "media3-exoplayer", version.ref = "media3" }
media3-ui = { group = "androidx.media3", name = "media3-ui", version.ref = "media3" }
media3-datasource-okhttp = { group = "androidx.media3", name = "media3-datasource-okhttp", version.ref = "media3" }
```

- [ ] **Step 2: Wire the dependencies into `:tv`**

In `android/tv/build.gradle.kts`:

The `plugins` block becomes:
```kotlin
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}
```
Inside `android { … }`, directly after `kotlinOptions { jvmTarget = "17" }`, add:
```kotlin
    testOptions { unitTests.isIncludeAndroidResources = true }
```
In `dependencies { … }`, after `implementation(libs.coil.compose)` add:
```kotlin
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui)
    implementation(libs.media3.datasource.okhttp)
```
and after `testImplementation(libs.coroutines.test)` add:
```kotlin
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
```

- [ ] **Step 3: Robolectric config**

Create `android/tv/src/test/resources/robolectric.properties`:
```properties
sdk=34
application=android.app.Application
```
(`TvApp.onCreate` builds an `EncryptedTokenStore`, which needs the Android keystore that Robolectric doesn't have. A plain `Application` avoids it, the same way `:app` does.)

- [ ] **Step 4: Build and run all tests**

Run (from `android/`): `./gradlew -q testDebugUnitTest :app:assembleDebug :tv:assembleDebug; echo "exit=$?"`
Expected: `exit=0`. The first run downloads Media3 and Robolectric's android-all-34 jar, so it may take a few minutes.
Then run the count command. Expected: `core 5`, `app 39`, `tv 27`.

- [ ] **Step 5: Commit**
```bash
cd .. && git add android/gradle/libs.versions.toml android/tv/build.gradle.kts android/tv/src/test/resources/robolectric.properties && git commit -m "build(tv): add Media3, Room/KSP and Robolectric to the TV app

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 2: Core — `/media/recent` and `/media/random` endpoints

**Files:**
- Modify: `android/core/src/main/java/com/familyarchive/core/api/ApiModels.kt`
- Modify: `android/core/src/main/java/com/familyarchive/core/api/ArchiveApi.kt`
- Test: `android/core/src/test/java/com/familyarchive/core/api/TvEndpointsTest.kt`

- [ ] **Step 1: Write the failing tests**

In `TvEndpointsTest.kt`, insert this before the final closing `}` of the class. The existing imports already include `assertEquals`, `assertNull` and `assertTrue`.
```kotlin

    private val beachJson = """{"id":11,"uuid":"00000000-0000-0000-0000-000000000011","folder_id":3,"name":"beach.jpg",""" +
        """"size_bytes":2048,"content_type":"image/jpeg","has_thumbnail":true,"has_poster":false,""" +
        """"created_at":"2026-01-02T03:04:05Z","updated_at":"2026-01-02T03:04:05Z","tags":[]}"""

    @Test
    fun recentMediaPagesWithTheCursor() = runTest {
        server.enqueue(json("""{"files":[$beachJson],"next_cursor":"c2"}"""))
        server.enqueue(json("""{"files":[],"next_cursor":null}"""))

        val first = api.recentMedia()
        val second = api.recentMedia(cursor = "c2")

        assertEquals("/api/v1/media/recent?limit=60", server.takeRequest().path)
        assertEquals("/api/v1/media/recent?cursor=c2&limit=60", server.takeRequest().path)
        assertEquals(listOf("beach.jpg"), first.files.map { it.name })
        assertEquals(3L, first.files.single().folderId)
        assertEquals("c2", first.nextCursor)
        assertTrue(second.files.isEmpty())
        assertNull(second.nextCursor)
    }

    @Test
    fun randomMediaAsksForFiftyImages() = runTest {
        server.enqueue(json("""{"files":[$beachJson],"next_cursor":null}"""))

        val page = api.randomMedia()

        assertEquals("/api/v1/media/random?count=50", server.takeRequest().path)
        assertEquals(listOf(11L), page.files.map { it.id })
        assertNull(page.nextCursor)
    }
```

- [ ] **Step 2: Run them to see them fail**

Run: `./gradlew :core:testDebugUnitTest --tests 'com.familyarchive.core.api.TvEndpointsTest'`
Expected: `BUILD FAILED` with `Unresolved reference 'recentMedia'` and `Unresolved reference 'randomMedia'`.

- [ ] **Step 3: Add the DTO and endpoints**

Append to `ApiModels.kt`:
```kotlin

/** A page of `/media/recent` (cursor-paged) or `/media/random` (always `next_cursor = null`). */
@Serializable
data class MediaPageDto(
    val files: List<FileDto>,
    @SerialName("next_cursor") val nextCursor: String? = null,
)
```
In `ArchiveApi.kt`, replace
```kotlin
    @GET("files/{id}/stream-url")
    suspend fun streamUrl(@Path("id") fileId: Long): StreamUrlDto
}
```
with
```kotlin
    @GET("files/{id}/stream-url")
    suspend fun streamUrl(@Path("id") fileId: Long): StreamUrlDto

    /** Newest images/videos across all folders; [cursor] = the previous page's `next_cursor`. */
    @GET("media/recent")
    suspend fun recentMedia(@Query("cursor") cursor: String? = null, @Query("limit") limit: Int = 60): MediaPageDto

    /** Random images (never videos) for the photo frame. */
    @GET("media/random")
    suspend fun randomMedia(@Query("count") count: Int = 50): MediaPageDto
}
```
(`Query` is already imported because `listChildren` uses it.)

- [ ] **Step 4: Run the tests to see them pass**

Run: `./gradlew :core:testDebugUnitTest`
Expected: `BUILD SUCCESSFUL`. The count command shows `core 7`.

- [ ] **Step 5: Commit**
```bash
cd .. && git add android/core && git commit -m "feat(core): recentMedia and randomMedia endpoints

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 3: Contracts — screens, playback-position table, player failures, test fixtures

These types are shared by later tasks. Create them first so that each later task compiles on its own.

**Files:**
- Create: `android/tv/src/main/java/com/familyarchive/tv/ui/Screen.kt`
- Create: `android/tv/src/main/java/com/familyarchive/tv/player/PlaybackPosition.kt`
- Create: `android/tv/src/main/java/com/familyarchive/tv/data/TvDatabase.kt`
- Create: `android/tv/src/main/java/com/familyarchive/tv/player/PlayerFailure.kt`
- Modify: `android/tv/src/test/java/com/familyarchive/tv/TestData.kt`

- [ ] **Step 1: Navigation types**

Create `ui/Screen.kt`:
```kotlin
package com.familyarchive.tv.ui

import com.familyarchive.core.api.FileDto

/** The grids reachable from the top navigation. */
enum class Section { Folders, Recent }

/** One entry of the signed-in back stack ([NavStack]); only the top one is on screen. */
sealed interface Screen {
    data class Grid(val section: Section) : Screen

    /** Photo viewer over a grid's loaded images and videos, opened at [index]. */
    data class Viewer(val items: List<FileDto>, val index: Int) : Screen

    data class Player(val file: FileDto) : Screen

    /** Slideshow over the images of [items], starting at [start] (or the first image after it). */
    data class Slideshow(val items: List<FileDto>, val start: Int) : Screen

    data object PhotoFrame : Screen
}
```

- [ ] **Step 2: Room entity, DAO and database**

Create `player/PlaybackPosition.kt`:
```kotlin
package com.familyarchive.tv.player

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert

/** Resume position of one video on this TV. Times are epoch milliseconds. */
@Entity(tableName = "playback_positions")
data class PlaybackPosition(
    @PrimaryKey @ColumnInfo(name = "file_id") val fileId: Long,
    @ColumnInfo(name = "position_ms") val positionMs: Long,
    @ColumnInfo(name = "duration_ms") val durationMs: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

@Dao
interface PlaybackPositionDao {
    @Upsert
    suspend fun upsert(position: PlaybackPosition)

    @Query("SELECT * FROM playback_positions WHERE file_id = :fileId")
    suspend fun get(fileId: Long): PlaybackPosition?

    @Query("DELETE FROM playback_positions WHERE file_id = :fileId")
    suspend fun delete(fileId: Long)

    /** Returns the number of deleted rows. */
    @Query("DELETE FROM playback_positions WHERE updated_at < :before")
    suspend fun deleteUpdatedBefore(before: Long): Int
}
```

Create `data/TvDatabase.kt`:
```kotlin
package com.familyarchive.tv.data

import androidx.room.Database
import androidx.room.RoomDatabase
import com.familyarchive.tv.player.PlaybackPosition
import com.familyarchive.tv.player.PlaybackPositionDao

/** The TV's local database (file `tv.db`). */
@Database(entities = [PlaybackPosition::class], version = 1, exportSchema = false)
abstract class TvDatabase : RoomDatabase() {
    abstract fun playbackPositions(): PlaybackPositionDao
}
```

- [ ] **Step 3: Player failure type**

Create `player/PlayerFailure.kt`:
```kotlin
package com.familyarchive.tv.player

const val MSG_VIDEO_UNSUPPORTED = "This video format isn't supported on this TV"
const val MSG_VIDEO_FAILED = "Cannot play this video"

/** What the player does about a playback error (see `classifyPlayerError`). */
sealed interface PlayerFailure {
    /** S3 rejected the presigned URL (expired): fetch a new one and continue from the same position. */
    data object RefreshUrl : PlayerFailure

    /** Stop and show [message]; Back still closes the player. */
    data class Fatal(val message: String) : PlayerFailure
}
```

- [ ] **Step 4: Test fixtures**

Append to `android/tv/src/test/java/com/familyarchive/tv/TestData.kt`:
```kotlin

fun mediaPageJson(files: List<String>, nextCursor: String? = null) =
    """{"files":[${files.joinToString(",")}],"next_cursor":${nextCursor?.let { "\"$it\"" } ?: "null"}}"""

fun streamUrlJson(url: String, expiresAt: String = "2026-12-01T16:00:00Z") =
    """{"url":"$url","expires_at":"$expiresAt"}"""
```

- [ ] **Step 5: Build (KSP generates the DAO) and run the tests**

Run: `./gradlew -q :tv:testDebugUnitTest :tv:assembleDebug; echo "exit=$?"`
Expected: `exit=0`, and the count shows `tv 27`.

- [ ] **Step 6: Commit**
```bash
cd .. && git add android/tv && git commit -m "feat(tv): contracts for navigation, playback positions and player failures

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 4: `PlaybackPositions` — resume rules (95%, 10 s, 180 days)

**Files:**
- Create: `android/tv/src/main/java/com/familyarchive/tv/player/PlaybackPositions.kt`
- Test: `android/tv/src/test/java/com/familyarchive/tv/player/PlaybackPositionsTest.kt`

- [ ] **Step 1: Write the failing test**

Create `PlaybackPositionsTest.kt`. It uses Robolectric and an in-memory Room database, the same pattern as `:app`.
```kotlin
package com.familyarchive.tv.player

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.familyarchive.tv.data.TvDatabase
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class PlaybackPositionsTest {
    private lateinit var db: TvDatabase
    private var now = 1_800_000_000_000L
    private lateinit var positions: PlaybackPositions

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), TvDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        positions = PlaybackPositions(db.playbackPositions()) { now }
    }

    @After fun tearDown() { db.close() }

    @Test
    fun savedPositionIsResumedAndOverwritten() = runTest {
        assertNull(positions.resumeAt(7))

        positions.save(7, positionMs = 754_000, durationMs = 3_600_000)
        val first = positions.resumeAt(7)
        positions.save(7, positionMs = 900_000, durationMs = 3_600_000)

        assertEquals(754_000L, first)
        assertEquals(900_000L, positions.resumeAt(7))
        assertNull(positions.resumeAt(8))
    }

    @Test
    fun ninetyFivePercentCountsAsWatched() = runTest {
        positions.save(7, positionMs = 949_999, durationMs = 1_000_000)
        val justBefore = positions.resumeAt(7)
        positions.save(7, positionMs = 950_000, durationMs = 1_000_000)

        assertEquals(949_999L, justBefore)
        assertNull(positions.resumeAt(7))
    }

    @Test
    fun theFirstTenSecondsAreNotKeptAndUnknownDurationIsNotFinished() = runTest {
        positions.save(7, positionMs = 754_000, durationMs = 1_000_000)
        positions.save(7, positionMs = 9_999, durationMs = 1_000_000)
        positions.save(8, positionMs = 60_000, durationMs = -1)

        assertNull(positions.resumeAt(7))
        assertEquals(60_000L, positions.resumeAt(8))
    }

    @Test
    fun pruneDropsPositionsOlderThan180DaysAndClearRemovesOne() = runTest {
        positions.save(1, positionMs = 60_000, durationMs = 1_000_000)
        now += TimeUnit.DAYS.toMillis(100)
        positions.save(2, positionMs = 60_000, durationMs = 1_000_000)
        positions.save(3, positionMs = 60_000, durationMs = 1_000_000)
        now += TimeUnit.DAYS.toMillis(81)

        val pruned = positions.prune()
        positions.clear(3)

        assertEquals(1, pruned)
        assertNull(positions.resumeAt(1))
        assertEquals(60_000L, positions.resumeAt(2))
        assertNull(positions.resumeAt(3))
    }
}
```

- [ ] **Step 2: Run it to see it fail**

Run: `./gradlew :tv:testDebugUnitTest --tests 'com.familyarchive.tv.player.PlaybackPositionsTest'`
Expected: `BUILD FAILED` with `Unresolved reference 'PlaybackPositions'`.

- [ ] **Step 3: Implement**

Create `PlaybackPositions.kt`:
```kotlin
package com.familyarchive.tv.player

import java.util.concurrent.TimeUnit

/** Watched this far (fraction of the duration) counts as finished: the position is dropped. */
const val WATCHED_FRACTION = 0.95

/** Closer to the start than this is not worth resuming. */
const val MIN_RESUME_MS = 10_000L

/** Positions not updated for this long are pruned. */
val MAX_POSITION_AGE_MS: Long = TimeUnit.DAYS.toMillis(180)

/** Resume positions stored on this TV. [now] = epoch milliseconds. */
class PlaybackPositions(
    private val dao: PlaybackPositionDao,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Where to start [fileId], or null for the beginning. */
    suspend fun resumeAt(fileId: Long): Long? = dao.get(fileId)?.positionMs

    /**
     * Records where playback is. At ≥95% of a known duration, or in the first 10 s, the row is removed instead.
     * [durationMs] ≤ 0 means unknown (ExoPlayer's `C.TIME_UNSET` is negative).
     */
    suspend fun save(fileId: Long, positionMs: Long, durationMs: Long) {
        val finished = durationMs > 0 && positionMs >= durationMs * WATCHED_FRACTION
        if (finished || positionMs < MIN_RESUME_MS) dao.delete(fileId)
        else dao.upsert(PlaybackPosition(fileId, positionMs, durationMs.coerceAtLeast(0), now()))
    }

    /** Playback reached the end. */
    suspend fun clear(fileId: Long) = dao.delete(fileId)

    /** Drops positions older than 180 days; returns how many were removed. */
    suspend fun prune(): Int = dao.deleteUpdatedBefore(now() - MAX_POSITION_AGE_MS)
}
```

- [ ] **Step 4: Run the test to see it pass**

Run: `./gradlew :tv:testDebugUnitTest --tests 'com.familyarchive.tv.player.PlaybackPositionsTest'`
Expected: `BUILD SUCCESSFUL` with 4 tests. A full `:tv:testDebugUnitTest` then gives `tv 31`.

- [ ] **Step 5: Commit**
```bash
cd .. && git add android/tv && git commit -m "feat(tv): playback positions — resume, clear at 95%, prune after 180 days

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 5: `StreamUrls` — honour `expires_at`, allow `invalidate`

**Files:**
- Modify: `android/tv/src/main/java/com/familyarchive/tv/viewer/StreamUrls.kt`
- Test: `android/tv/src/test/java/com/familyarchive/tv/viewer/StreamUrlsTest.kt`

- [ ] **Step 1: Write the failing test**

Replace `StreamUrlsTest.kt` with the version below. The existing test now uses a fixed clock (10:00Z, 6 h before the fixture's expiry), and a new expiry/invalidate test is added.
```kotlin
package com.familyarchive.tv.viewer

import com.familyarchive.core.api.ApiFactory
import com.familyarchive.tv.jsonResponse
import com.familyarchive.tv.streamUrlJson
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class StreamUrlsTest {
    private val server = MockWebServer().apply { start() }
    private val api = ApiFactory.create(server.url("/api/v1/").toString(), OkHttpClient())
    private var now = Instant.parse("2026-12-01T10:00:00Z")

    @After fun tearDown() { server.shutdown() }

    @Test
    fun urlIsFetchedOncePerFile() = runTest {
        server.enqueue(jsonResponse(streamUrlJson("https://s3.example/a?sig=1")))
        server.enqueue(jsonResponse(streamUrlJson("https://s3.example/b?sig=2")))
        val urls = StreamUrls(api) { now }

        val first = urls.forFile(11)
        val again = urls.forFile(11)
        val other = urls.forFile(12)

        assertEquals("https://s3.example/a?sig=1", first)
        assertEquals(first, again)
        assertEquals("https://s3.example/b?sig=2", other)
        assertEquals(2, server.requestCount)
        assertEquals("/api/v1/files/11/stream-url", server.takeRequest().path)
        assertEquals("/api/v1/files/12/stream-url", server.takeRequest().path)
    }

    @Test
    fun urlIsRefetchedTenMinutesBeforeExpiryOrAfterInvalidate() = runTest {
        server.enqueue(jsonResponse(streamUrlJson("https://s3.example/a?sig=1")))
        server.enqueue(jsonResponse(streamUrlJson("https://s3.example/a?sig=2", expiresAt = "2026-12-01T22:00:00Z")))
        server.enqueue(jsonResponse(streamUrlJson("https://s3.example/a?sig=3", expiresAt = "2026-12-01T22:00:00Z")))
        val urls = StreamUrls(api) { now }

        urls.forFile(11)
        now = Instant.parse("2026-12-01T15:49:59Z")
        val stillCached = urls.forFile(11)
        now = Instant.parse("2026-12-01T15:50:00Z")
        val refreshed = urls.forFile(11)
        urls.invalidate(11)
        val afterInvalidate = urls.forFile(11)

        assertEquals("https://s3.example/a?sig=1", stillCached)
        assertEquals("https://s3.example/a?sig=2", refreshed)
        assertEquals("https://s3.example/a?sig=3", afterInvalidate)
        assertEquals(3, server.requestCount)
    }
}
```

- [ ] **Step 2: Run it to see it fail**

Run: `./gradlew :tv:testDebugUnitTest --tests 'com.familyarchive.tv.viewer.StreamUrlsTest'`
Expected: `BUILD FAILED`. The compiler reports too many arguments for `StreamUrls(api) { now }` and `Unresolved reference 'invalidate'`.

- [ ] **Step 3: Implement**

Replace `StreamUrls.kt`:
```kotlin
package com.familyarchive.tv.viewer

import com.familyarchive.core.api.ArchiveApi
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.util.concurrent.ConcurrentHashMap

/** A cached URL this close to `expires_at` is fetched again, so a video never starts on an almost-dead URL. */
val STREAM_URL_MARGIN: Duration = Duration.ofMinutes(10)

/** Presigned URLs (valid 6 h) cached per signed-in session, so ◀ ▶ back and forth re-uses them. */
class StreamUrls(private val api: ArchiveApi, private val now: () -> Instant = Instant::now) {
    private class Entry(val url: String, val expiresAt: Instant)

    private val cache = ConcurrentHashMap<Long, Entry>()

    suspend fun forFile(fileId: Long): String {
        cache[fileId]?.takeIf { now() < it.expiresAt - STREAM_URL_MARGIN }?.let { return it.url }
        val dto = api.streamUrl(fileId)
        val expiresAt = runCatching { OffsetDateTime.parse(dto.expiresAt).toInstant() }.getOrNull()
        if (expiresAt != null) cache[fileId] = Entry(dto.url, expiresAt) else cache.remove(fileId)
        return dto.url
    }

    /** S3 rejected the URL (HTTP 403): the next [forFile] fetches a fresh one. */
    fun invalidate(fileId: Long) {
        cache.remove(fileId)
    }
}
```

`PhotoViewerScreen`'s `StreamUrls(api)` still compiles because of the default clock.

- [ ] **Step 4: Run the test to see it pass**

Run: `./gradlew :tv:testDebugUnitTest --tests 'com.familyarchive.tv.viewer.StreamUrlsTest'`
Expected: `BUILD SUCCESSFUL`, 2 tests. Full `:tv` count: `tv 32`.

- [ ] **Step 5: Commit**
```bash
cd .. && git add android/tv && git commit -m "feat(tv): stream URLs expire 10 min early and can be invalidated

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 6: Player error classification and `formatDuration`

**Files:**
- Create: `android/tv/src/main/java/com/familyarchive/tv/player/PlayerErrors.kt`
- Modify: `android/tv/src/main/java/com/familyarchive/tv/viewer/InfoFormat.kt`
- Test: `android/tv/src/test/java/com/familyarchive/tv/player/PlayerErrorsTest.kt`
- Test: `android/tv/src/test/java/com/familyarchive/tv/viewer/InfoFormatTest.kt`

- [ ] **Step 1: Write the failing tests**

Create `PlayerErrorsTest.kt`. It needs Robolectric because `DataSpec` parses an `android.net.Uri`.
```kotlin
package com.familyarchive.tv.player

import android.net.Uri
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
class PlayerErrorsTest {
    @Test
    fun expiredUrlIsRefreshedOnceThenFatal() {
        val code = PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS

        assertEquals(PlayerFailure.RefreshUrl, classifyPlayerError(code, 403, urlRefreshed = false))
        assertEquals(PlayerFailure.Fatal(MSG_VIDEO_FAILED), classifyPlayerError(code, 403, urlRefreshed = true))
        assertEquals(PlayerFailure.Fatal(MSG_VIDEO_FAILED), classifyPlayerError(code, 404, urlRefreshed = false))
    }

    @Test
    fun decoderAndNetworkErrorsGetTheirOwnMessages() {
        assertEquals(
            PlayerFailure.Fatal(MSG_VIDEO_UNSUPPORTED),
            classifyPlayerError(PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES, null, false),
        )
        assertEquals(
            PlayerFailure.Fatal(MSG_VIDEO_UNSUPPORTED),
            classifyPlayerError(PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED, null, false),
        )
        assertEquals(
            PlayerFailure.Fatal("No connection to the server"),
            classifyPlayerError(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, null, false),
        )
    }

    @Test
    fun httpStatusIsFoundInTheCauseChain() {
        val http = HttpDataSource.InvalidResponseCodeException(
            403, "Forbidden", null, emptyMap(), DataSpec(Uri.parse("https://s3.example/v.mp4")), ByteArray(0),
        )
        val wrapped = PlaybackException("source error", IOException(http), PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)

        assertEquals(403, httpStatusOf(wrapped))
        assertNull(httpStatusOf(PlaybackException("x", null, PlaybackException.ERROR_CODE_DECODING_FAILED)))
    }
}
```

In `InfoFormatTest.kt`, add this test before the final closing `}` of the class:
```kotlin

    @Test
    fun durationsAreMinutesSecondsOrHours() {
        assertEquals("0:07", formatDuration(7_900))
        assertEquals("12:34", formatDuration(754_000))
        assertEquals("1:02:03", formatDuration(3_723_000))
        assertEquals("0:00", formatDuration(-1))
    }
```

- [ ] **Step 2: Run them to see them fail**

Run: `./gradlew :tv:testDebugUnitTest --tests 'com.familyarchive.tv.player.PlayerErrorsTest' --tests 'com.familyarchive.tv.viewer.InfoFormatTest'`
Expected: `BUILD FAILED` with `Unresolved reference 'classifyPlayerError'`, `'httpStatusOf'` and `'formatDuration'`.

- [ ] **Step 3: Implement**

Create `PlayerErrors.kt`:
```kotlin
package com.familyarchive.tv.player

import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource

private val UNSUPPORTED_CODES = setOf(
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
    PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
)

private val NETWORK_CODES = setOf(
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
)

/**
 * [errorCode] = `PlaybackException.errorCode`, [httpStatus] = the S3 response code if any ([httpStatusOf]),
 * [urlRefreshed] = a fresh URL was already tried since playback last became ready (refresh at most once).
 */
fun classifyPlayerError(errorCode: Int, httpStatus: Int?, urlRefreshed: Boolean): PlayerFailure = when {
    httpStatus == 403 && !urlRefreshed -> PlayerFailure.RefreshUrl
    errorCode in UNSUPPORTED_CODES -> PlayerFailure.Fatal(MSG_VIDEO_UNSUPPORTED)
    errorCode in NETWORK_CODES -> PlayerFailure.Fatal("No connection to the server")
    else -> PlayerFailure.Fatal(MSG_VIDEO_FAILED)
}

/** The HTTP status of the first `InvalidResponseCodeException` in [error]'s cause chain. */
fun httpStatusOf(error: Throwable): Int? =
    generateSequence(error) { it.cause }
        .take(10)
        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
        .firstOrNull()
        ?.responseCode
```

Append to `InfoFormat.kt` (`Locale` is already imported):
```kotlin

/** Playback position → "0:07", "12:34" or "1:02:03"; negative (unknown) → "0:00". */
fun formatDuration(ms: Long): String {
    val total = ms.coerceAtLeast(0) / 1000
    val h = total / 3600
    val m = total % 3600 / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(Locale.US, h, m, s) else "%d:%02d".format(Locale.US, m, s)
}
```

- [ ] **Step 4: Run the tests to see them pass**

Run the Step 2 command again. Expected: `BUILD SUCCESSFUL`. Full `:tv` count: `tv 36`.

- [ ] **Step 5: Commit**
```bash
cd .. && git add android/tv && git commit -m "feat(tv): classify player errors (403 refresh, unsupported codec) and format durations

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 7: `SlideshowState` — images only, wrap-around, pause

**Files:**
- Create: `android/tv/src/main/java/com/familyarchive/tv/slideshow/SlideshowState.kt`
- Test: `android/tv/src/test/java/com/familyarchive/tv/slideshow/SlideshowStateTest.kt`

- [ ] **Step 1: Write the failing test**

Create `SlideshowStateTest.kt`:
```kotlin
package com.familyarchive.tv.slideshow

import com.familyarchive.tv.file
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SlideshowStateTest {
    private val items = listOf(
        file(1, "a.jpg"),
        file(2, "clip.mp4", "video/mp4"),
        file(3, "b.jpg"),
        file(4, "end.mp4", "video/mp4"),
    )

    @Test
    fun videosAreSkippedAndTheShowStartsAtTheNextImage() {
        val fromVideo = SlideshowState.from(items, start = 1)!!
        val fromLastVideo = SlideshowState.from(items, start = 3)!!

        assertEquals(listOf(1L, 3L), fromVideo.images.map { it.id })
        assertEquals(3L, fromVideo.current.id)
        assertEquals(1L, fromLastVideo.current.id)
        assertEquals(1L, SlideshowState.from(items, start = 0)!!.current.id)
    }

    @Test
    fun nextAndPreviousWrapAround() {
        val show = SlideshowState.from(items, start = 2)!!

        assertEquals(1L, show.next().current.id)
        assertEquals(3L, show.next().next().current.id)
        assertEquals(1L, show.previous().current.id)
        assertEquals(3L, show.previous().previous().current.id)
    }

    @Test
    fun pauseKeepsTheSlideAndNoImagesMeansNoShow() {
        val paused = SlideshowState.from(items, start = 0)!!.pause()

        assertTrue(paused.paused)
        assertEquals(1L, paused.current.id)
        assertFalse(paused.resume().paused)
        assertNull(SlideshowState.from(listOf(file(2, "clip.mp4", "video/mp4")), start = 0))
        assertNull(SlideshowState.from(emptyList(), start = 0))
    }
}
```

- [ ] **Step 2: Run it to see it fail**

Run: `./gradlew :tv:testDebugUnitTest --tests 'com.familyarchive.tv.slideshow.SlideshowStateTest'`
Expected: `BUILD FAILED` with `Unresolved reference 'SlideshowState'`.

- [ ] **Step 3: Implement**

Create `SlideshowState.kt`:
```kotlin
package com.familyarchive.tv.slideshow

import com.familyarchive.core.api.FileDto
import com.familyarchive.tv.browse.isImage

/** Each slide stays this long. */
const val SLIDE_MS = 5_000L

/** Images only (videos are skipped); wraps around at both ends. */
data class SlideshowState(val images: List<FileDto>, val index: Int, val paused: Boolean = false) {
    val current: FileDto get() = images[index]

    fun next(): SlideshowState = copy(index = (index + 1) % images.size)

    fun previous(): SlideshowState = copy(index = (index - 1 + images.size) % images.size)

    fun pause(): SlideshowState = copy(paused = true)

    fun resume(): SlideshowState = copy(paused = false)

    companion object {
        /** Starts at items[start] if it is an image, else at the next image after it (wrapping); null without images. */
        fun from(items: List<FileDto>, start: Int): SlideshowState? {
            if (items.none { it.isImage() }) return null
            val first = items.indices
                .map { (start.coerceIn(0, items.lastIndex) + it) % items.size }
                .first { items[it].isImage() }
            val images = items.filter { it.isImage() }
            return SlideshowState(images, images.indexOf(items[first]))
        }
    }
}
```

- [ ] **Step 4: Run the test to see it pass**

Run the Step 2 command again. Expected: `BUILD SUCCESSFUL`, 3 tests. Full `:tv` count: `tv 39`.

- [ ] **Step 5: Commit**
```bash
cd .. && git add android/tv && git commit -m "feat(tv): slideshow state — images only, wraps, pauses

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 8: `PhotoFrame` — random-photo queue with refill

**Files:**
- Create: `android/tv/src/main/java/com/familyarchive/tv/frame/PhotoFrame.kt`
- Test: `android/tv/src/test/java/com/familyarchive/tv/frame/PhotoFrameTest.kt`

- [ ] **Step 1: Write the failing test**

Create `PhotoFrameTest.kt`. Here is the trace of the first test (batch 7, refill at ≤ 5 left):
- **Call 1:** the queue is empty, so it refills with 1..7.
- **Call 3:** 5 photos are left, so it refills. The response is 6, 7, 8; 6 and 7 are already queued, so only 8 is added.
- **Calls 4–8:** each tries a refill, gets a 500 and ignores it because photos are still queued.

That gives 7 requests and the photos 1..8 in order.
```kotlin
package com.familyarchive.tv.frame

import com.familyarchive.core.api.ApiFactory
import com.familyarchive.tv.fileJson
import com.familyarchive.tv.jsonResponse
import com.familyarchive.tv.mediaPageJson
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException

class PhotoFrameTest {
    private val server = MockWebServer().apply { start() }
    private val api = ApiFactory.create(server.url("/api/v1/").toString(), OkHttpClient())

    @After fun tearDown() { server.shutdown() }

    private fun page(vararg ids: Long) = jsonResponse(mediaPageJson(ids.map { fileJson(it, "p$it.jpg") }))

    @Test
    fun refillsBeforeRunningOutWithoutRepeatingQueuedPhotosAndSurvivesFailedRefills() = runTest {
        server.enqueue(page(1, 2, 3, 4, 5, 6, 7))
        server.enqueue(page(6, 7, 8))
        repeat(5) { server.enqueue(jsonResponse("""{"detail":"boom"}""", 500)) }
        val frame = PhotoFrame(api, batch = 7, refillAt = 5)

        val shown = List(8) { frame.next()!!.id }

        assertEquals(listOf(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L), shown)
        assertEquals("/api/v1/media/random?count=7", server.takeRequest().path)
        assertEquals(7, server.requestCount)
    }

    @Test
    fun emptyArchiveGivesNull() = runTest {
        server.enqueue(page())

        assertNull(PhotoFrame(api).next())
    }

    @Test
    fun failureWithNothingQueuedIsThrown() = runTest {
        server.enqueue(jsonResponse("""{"detail":"boom"}""", 500))

        val error = runCatching { PhotoFrame(api).next() }.exceptionOrNull()

        assertTrue(error is HttpException)
    }
}
```

- [ ] **Step 2: Run it to see it fail**

Run: `./gradlew :tv:testDebugUnitTest --tests 'com.familyarchive.tv.frame.PhotoFrameTest'`
Expected: `BUILD FAILED` with `Unresolved reference 'PhotoFrame'`.

- [ ] **Step 3: Implement**

Create `PhotoFrame.kt`:
```kotlin
package com.familyarchive.tv.frame

import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.core.api.FileDto

/** Each photo stays this long. */
const val FRAME_MS = 10_000L

/**
 * Endless queue of random images from `/media/random`. Refills when [refillAt] or fewer are left;
 * photos already queued are not queued twice. Not thread-safe: call from one coroutine.
 */
class PhotoFrame(private val api: ArchiveApi, private val batch: Int = 50, private val refillAt: Int = 5) {
    private val queue = ArrayDeque<FileDto>()

    /**
     * The next photo, or null when the archive has no images. A failed refill is ignored while photos
     * are still queued (retried on the next call) and thrown when the queue is empty.
     */
    suspend fun next(): FileDto? {
        if (queue.size <= refillAt) {
            try {
                refill()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException || queue.isEmpty()) throw e
            }
        }
        return queue.removeFirstOrNull()
    }

    private suspend fun refill() {
        val queued = queue.mapTo(HashSet()) { it.id }
        api.randomMedia(count = batch).files.filter { queued.add(it.id) }.forEach(queue::addLast)
    }
}
```

- [ ] **Step 4: Run the test to see it pass**

Run the Step 2 command again. Expected: `BUILD SUCCESSFUL`, 3 tests. Full `:tv` count: `tv 42`.

- [ ] **Step 5: Commit**
```bash
cd .. && git add android/tv && git commit -m "feat(tv): photo frame queue refilled from /media/random

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 9: `RecentFeed` — `/media/recent` paging as a `BrowserState`

**Files:**
- Create: `android/tv/src/main/java/com/familyarchive/tv/recent/RecentFeed.kt`
- Test: `android/tv/src/test/java/com/familyarchive/tv/recent/RecentFeedTest.kt`

- [ ] **Step 1: Write the failing test**

Create `RecentFeedTest.kt`. There are 12 tiles and `PREFETCH_DISTANCE` is 10, so focusing index 1 doesn't load more but index 2 does.
```kotlin
package com.familyarchive.tv.recent

import com.familyarchive.core.api.ApiFactory
import com.familyarchive.tv.browse.mediaKey
import com.familyarchive.tv.fileJson
import com.familyarchive.tv.jsonResponse
import com.familyarchive.tv.mediaPageJson
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class RecentFeedTest {
    private val server = MockWebServer().apply { start() }
    private val feed = RecentFeed(ApiFactory.create(server.url("/api/v1/").toString(), OkHttpClient()))

    @After fun tearDown() { server.shutdown() }

    @Test
    fun pagesWithTheCursorNearTheEnd() = runTest {
        val first = (1L..12L).map { fileJson(it, "p$it.jpg", folderId = it % 3 + 1) }
        server.enqueue(jsonResponse(mediaPageJson(first, nextCursor = "c2")))
        server.enqueue(jsonResponse(mediaPageJson(listOf(fileJson(13, "clip.mp4", "video/mp4")))))

        feed.reload()
        feed.onTileFocused(1)
        val beforePrefetch = server.requestCount
        feed.onTileFocused(2)

        val state = feed.state.value
        assertEquals("/api/v1/media/recent?limit=60", server.takeRequest().path)
        assertEquals(1, beforePrefetch)
        assertEquals("/api/v1/media/recent?cursor=c2&limit=60", server.takeRequest().path)
        assertEquals((1L..13L).toList(), state.media.map { it.id })
        assertEquals(listOf(RECENT), state.path)
        assertNull(state.nextCursor)
        assertFalse(state.loading)
    }

    @Test
    fun errorIsShownAndReloadKeepsTheFocusedTile() = runTest {
        server.enqueue(jsonResponse("""{"detail":"boom"}""", 500))
        server.enqueue(jsonResponse(mediaPageJson(listOf(fileJson(5, "a.jpg")))))

        feed.reload()
        val failed = feed.state.value
        feed.focus(mediaKey(5))
        feed.reload()

        assertEquals("Server error (HTTP 500)", failed.error)
        assertNull(feed.state.value.error)
        assertEquals(mediaKey(5), feed.state.value.focusKey)
        assertEquals(listOf(5L), feed.state.value.media.map { it.id })
    }
}
```

- [ ] **Step 2: Run it to see it fail**

Run: `./gradlew :tv:testDebugUnitTest --tests 'com.familyarchive.tv.recent.RecentFeedTest'`
Expected: `BUILD FAILED` with `Unresolved reference 'RecentFeed'`.

- [ ] **Step 3: Implement**

Create `RecentFeed.kt`:
```kotlin
package com.familyarchive.tv.recent

import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.tv.browse.BrowserState
import com.familyarchive.tv.browse.Crumb
import com.familyarchive.tv.browse.PREFETCH_DISTANCE
import com.familyarchive.tv.browse.isMedia
import com.familyarchive.tv.net.errorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** The single breadcrumb of the Recent grid. */
val RECENT = Crumb(0, "Recent")

/**
 * Newest images and videos across all folders (`/media/recent`), as a [BrowserState] without folders
 * so the folder grid can show it. Call from one coroutine context (the ViewModel's main scope).
 */
class RecentFeed(private val api: ArchiveApi) {
    private val _state = MutableStateFlow(BrowserState(path = listOf(RECENT)))
    val state: StateFlow<BrowserState> = _state.asStateFlow()

    /** Loads the first page; [focusKey] = the tile to focus afterwards (null = first). */
    suspend fun reload(focusKey: String? = _state.value.focusKey) {
        _state.value = BrowserState(path = listOf(RECENT), loading = true, focusKey = focusKey)
        try {
            val page = api.recentMedia()
            _state.update {
                it.copy(media = page.files.filter { f -> f.isMedia() }, nextCursor = page.nextCursor, loading = false)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(loading = false, error = errorMessage(e)) }
        }
    }

    /** Appends the next page once focus is within [PREFETCH_DISTANCE] tiles of the end. */
    suspend fun onTileFocused(index: Int) {
        val s = _state.value
        val cursor = s.nextCursor ?: return
        if (s.loading || index < s.tileCount - PREFETCH_DISTANCE) return
        _state.value = s.copy(loading = true)
        try {
            val page = api.recentMedia(cursor = cursor)
            _state.update {
                if (it.nextCursor != cursor) it
                else it.copy(media = it.media + page.files.filter { f -> f.isMedia() }, nextCursor = page.nextCursor, loading = false)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { if (it.nextCursor == cursor) it.copy(loading = false) else it }
        }
    }

    fun focus(key: String) {
        _state.update { it.copy(focusKey = key) }
    }
}
```

- [ ] **Step 4: Run the test to see it pass**

Run the Step 2 command again. Expected: `BUILD SUCCESSFUL`, 2 tests. Full `:tv` count: `tv 44`.

- [ ] **Step 5: Commit**
```bash
cd .. && git add android/tv && git commit -m "feat(tv): Recent feed paged from /media/recent

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 10: `NavStack` — the signed-in back stack

**Files:**
- Create: `android/tv/src/main/java/com/familyarchive/tv/ui/NavStack.kt`
- Test: `android/tv/src/test/java/com/familyarchive/tv/ui/NavStackTest.kt`

- [ ] **Step 1: Write the failing test**

Create `NavStackTest.kt`:
```kotlin
package com.familyarchive.tv.ui

import com.familyarchive.tv.file
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class NavStackTest {
    private val items = listOf(file(1, "a.jpg"), file(2, "clip.mp4", "video/mp4"), file(3, "b.jpg"))

    @Test
    fun startsOnFoldersAndNeverPopsTheGrid() {
        val stack = NavStack()

        assertEquals(Screen.Grid(Section.Folders), stack.top)
        assertSame(stack, stack.close())
    }

    @Test
    fun openAndCloseWalkTheStack() {
        val viewer = Screen.Viewer(items, 0)
        val stack = NavStack().open(viewer).open(Screen.Player(items[1]))

        assertEquals(Screen.Player(items[1]), stack.top)
        assertEquals(viewer, stack.close().top)
        assertEquals(Screen.Grid(Section.Folders), stack.close().close().top)
    }

    @Test
    fun closingTheSlideshowMovesTheViewerToTheLastSlide() {
        val stack = NavStack().open(Screen.Viewer(items, 0)).open(Screen.Slideshow(items, 0))

        assertEquals(Screen.Viewer(items, 2), stack.close(last = items[2]).top)
        assertEquals(Screen.Viewer(items, 0), stack.close(last = file(99, "gone.jpg")).top)
    }

    @Test
    fun showStartsAFreshStackOnTheSection() {
        val stack = NavStack().open(Screen.Viewer(items, 1)).show(Section.Recent)

        assertEquals(listOf<Screen>(Screen.Grid(Section.Recent)), stack.screens)
        assertEquals(Section.Recent, stack.section)
        assertEquals(Section.Folders, NavStack().open(Screen.PhotoFrame).section)
    }
}
```

- [ ] **Step 2: Run it to see it fail**

Run: `./gradlew :tv:testDebugUnitTest --tests 'com.familyarchive.tv.ui.NavStackTest'`
Expected: `BUILD FAILED` with `Unresolved reference 'NavStack'`.

- [ ] **Step 3: Implement**

Create `NavStack.kt`:
```kotlin
package com.familyarchive.tv.ui

import com.familyarchive.core.api.FileDto

/** The signed-in back stack; the bottom entry is always a [Screen.Grid]. Immutable: each move returns a new stack. */
data class NavStack(val screens: List<Screen> = listOf(Screen.Grid(Section.Folders))) {
    val top: Screen get() = screens.last()

    /** The grid at the bottom of the stack (what the top navigation highlights). */
    val section: Section get() = (screens.first() as Screen.Grid).section

    fun open(screen: Screen): NavStack = NavStack(screens + screen)

    /** Top navigation: starts a fresh stack on [section]'s grid. */
    fun show(section: Section): NavStack = NavStack(listOf(Screen.Grid(section)))

    /**
     * Back: drops the top screen. [last] = the file it ended on (viewer, slideshow); a viewer underneath
     * moves to it, so Back returns to the photo the user last saw. Never pops the grid.
     */
    fun close(last: FileDto? = null): NavStack {
        if (screens.size <= 1) return this
        val rest = screens.dropLast(1)
        val below = rest.last()
        if (last == null || below !is Screen.Viewer) return NavStack(rest)
        val index = below.items.indexOfFirst { it.id == last.id }
        return if (index < 0) NavStack(rest) else NavStack(rest.dropLast(1) + below.copy(index = index))
    }
}
```

- [ ] **Step 4: Run all tests to see them pass**

Run: `./gradlew -q testDebugUnitTest; echo "exit=$?"`
Expected: `exit=0`. The count shows `core 7`, `app 39`, `tv 48`.

- [ ] **Step 5: Commit**
```bash
cd .. && git add android/tv && git commit -m "feat(tv): NavStack for the signed-in screens

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 11: Wiring — database in `TvGraph`, shared composables extracted

This task is a refactor plus DI. Behaviour doesn't change, so the existing tests are the safety net and there is no new test. `PhotoViewerScreen` and `TvRoot` stay untouched until Task 15.

**Files:**
- Modify: `android/tv/src/main/java/com/familyarchive/tv/TvGraph.kt`
- Create: `android/tv/src/main/java/com/familyarchive/tv/ui/KeepScreenOn.kt`
- Create: `android/tv/src/main/java/com/familyarchive/tv/viewer/FullHdImage.kt`
- Create: `android/tv/src/main/java/com/familyarchive/tv/browse/TileGrid.kt`
- Modify: `android/tv/src/main/java/com/familyarchive/tv/browse/BrowseScreen.kt`

- [ ] **Step 1: Database, positions and app scope in the graph**

Replace `TvGraph.kt`:
```kotlin
package com.familyarchive.tv

import android.content.Context
import android.os.Build
import androidx.room.Room
import coil.ImageLoader
import com.familyarchive.core.api.ApiFactory
import com.familyarchive.core.auth.EncryptedTokenStore
import com.familyarchive.core.auth.TokenStore
import com.familyarchive.tv.auth.SessionManager
import com.familyarchive.tv.data.TvDatabase
import com.familyarchive.tv.net.tvHttpClient
import com.familyarchive.tv.pairing.PairingFlow
import com.familyarchive.tv.player.PlaybackPositions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/** App-wide singletons (manual DI, like the phone's AppGraph). */
class TvGraph(context: Context) {
    val tokens: TokenStore = EncryptedTokenStore(context)

    // `sessions` is lazy because the client's 401 callback and the session's API factory refer to each other.
    val http: OkHttpClient = tvHttpClient(tokens) { sessions.signOut() }
    val sessions: SessionManager by lazy { SessionManager(tokens) { ApiFactory.create(it, http) } }

    /** Thumbnails and photos share [http], so they carry the token (archive only) and notice revocation. */
    val imageLoader: ImageLoader = ImageLoader.Builder(context)
        .okHttpClient(http)
        .crossfade(true)
        .build()

    /** Work that must finish even when its screen is gone (saving a resume position on Back). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val db = Room.databaseBuilder(context.applicationContext, TvDatabase::class.java, "tv.db").build()
    val positions = PlaybackPositions(db.playbackPositions())

    init {
        appScope.launch { positions.prune() }
    }

    fun pairingFlow() = PairingFlow(tokens, { ApiFactory.create(it, http) }, deviceName())

    private fun deviceName(): String = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android TV"
}
```

- [ ] **Step 2: Keep-screen-on helper**

Create `ui/KeepScreenOn.kt`:
```kotlin
package com.familyarchive.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView

/** Keeps the TV from dimming or starting the screensaver while this is on screen. */
@Composable
fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}
```

- [ ] **Step 3: Full HD image, shared by the viewer, slideshow and photo frame**

Create `viewer/FullHdImage.kt`. Its size is capped at 1920×1080, which is the spec's decode limit.
```kotlin
@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.viewer

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.familyarchive.core.api.FileDto
import kotlinx.coroutines.CancellationException

/**
 * Decode at most 1920×1080: a 4000 px photo would not fit in the TV's memory budget. Every full-screen photo
 * (viewer, slideshow, photo frame and their preloads) uses this request, so preloads hit the same cache entry.
 */
fun fullHdRequest(context: Context, url: String): ImageRequest =
    ImageRequest.Builder(context).data(url).size(1920, 1080).precision(Precision.INEXACT).build()

/** A full-screen photo from its presigned URL, with loading / error text. */
@Composable
fun FullHdImage(file: FileDto, streamUrls: StreamUrls) {
    // null = loading; "" = the URL could not be fetched.
    val url by produceState<String?>(null, file.id) {
        value = try {
            streamUrls.forFile(file.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ""
        }
    }
    var failed by remember(file.id) { mutableStateOf(false) }
    val context = LocalContext.current
    val shown = url
    when {
        failed || shown == "" -> CenteredMessage("Cannot show this file")
        shown == null -> CenteredMessage("Loading…")
        else -> AsyncImage(
            model = fullHdRequest(context, shown),
            contentDescription = file.name,
            contentScale = ContentScale.Fit,
            onError = { failed = true },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
fun CenteredMessage(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.titleLarge)
    }
}
```

- [ ] **Step 4: Tile grid, shared by Folders and Recent**

Create `browse/TileGrid.kt`. This is the old `BrowseGrid`/`Tile`/`FolderTile`/`MediaTile` from `BrowseScreen.kt`, now taking callbacks instead of the view model.
```kotlin
@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.browse

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Card
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.familyarchive.core.api.FileDto
import com.familyarchive.core.api.FolderDto

private const val COLUMNS = 5

/**
 * The 5-column grid of folders then media used by Folders and Recent. Focuses [BrowserState.focusKey]'s tile
 * (or the first) once per shown listing; [onTileFocused] gets the grid index for prefetching.
 */
@Composable
fun TileGrid(
    state: BrowserState,
    baseUrl: String,
    onTileFocused: (Int) -> Unit,
    onOpenFolder: (FolderDto) -> Unit,
    onOpenMedia: (FileDto) -> Unit,
) {
    val gridState = rememberLazyGridState()
    val target = state.focusKey?.let(state::indexOfKey)?.takeIf { it >= 0 } ?: 0
    // One focus request per shown folder / restored tile; page appends keep the user's focus.
    var pendingFocus by remember(state.path, state.focusKey) { mutableStateOf(true) }
    LaunchedEffect(state.path, state.focusKey) { gridState.scrollToItem(target) }

    LazyVerticalGrid(
        columns = GridCells.Fixed(COLUMNS),
        state = gridState,
        contentPadding = PaddingValues(vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        itemsIndexed(state.folders, key = { _, f -> folderKey(f.id) }) { i, folder ->
            Tile(
                requestFocus = pendingFocus && i == target,
                onFocusRequested = { pendingFocus = false },
                onFocused = { onTileFocused(i) },
                onClick = { onOpenFolder(folder) },
            ) { FolderTile(folder) }
        }
        itemsIndexed(state.media, key = { _, f -> mediaKey(f.id) }) { j, file ->
            val i = state.folders.size + j
            Tile(
                requestFocus = pendingFocus && i == target,
                onFocusRequested = { pendingFocus = false },
                onFocused = { onTileFocused(i) },
                onClick = { onOpenMedia(file) },
            ) { MediaTile(file, baseUrl) }
        }
    }
}

@Composable
private fun Tile(
    requestFocus: Boolean,
    onFocusRequested: () -> Unit,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val requester = remember { FocusRequester() }
    Card(
        onClick = onClick,
        modifier = Modifier
            .aspectRatio(16f / 9f)
            .focusRequester(requester)
            .onFocusChanged { if (it.isFocused) onFocused() },
    ) {
        Box(Modifier.fillMaxSize()) { content() }
    }
    if (requestFocus) {
        LaunchedEffect(Unit) {
            requester.requestFocus()
            onFocusRequested()
        }
    }
}

@Composable
private fun FolderTile(folder: FolderDto) {
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant).padding(12.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("📁", fontSize = 40.sp)
        Text(folder.name, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

@Composable
private fun MediaTile(file: FileDto, baseUrl: String) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant)) {
        if (file.hasThumbnail) {
            AsyncImage(
                model = thumbnailUrl(baseUrl, file.id),
                contentDescription = file.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                file.name,
                modifier = Modifier.align(Alignment.Center).padding(12.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
        if (file.isVideo()) {
            Image(
                Icons.Filled.PlayArrow,
                contentDescription = "Video",
                colorFilter = ColorFilter.tint(Color.White),
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(48.dp)
                    .background(Color.Black.copy(alpha = 0.5f), CircleShape)
                    .padding(8.dp),
            )
        }
    }
}
```

- [ ] **Step 5: BrowseScreen uses the grid**

Replace `BrowseScreen.kt` with the version below. The public signature is unchanged; the private grid helpers are removed so they don't clash with `TileGrid.kt`.
```kotlin
@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.familyarchive.core.api.FileDto
import com.familyarchive.tv.ui.ErrorPanel

@Composable
fun BrowseScreen(vm: BrowseViewModel, baseUrl: String, onOpenMedia: (FileDto) -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    // At the root Back is not handled, so the activity finishes (leaves the app).
    BackHandler(enabled = state.path.size > 1) { vm.up() }
    Column(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 27.dp)) {
        Text(
            state.path.joinToString(" › ") { it.name },
            style = MaterialTheme.typography.headlineSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(16.dp))
        val error = state.error
        when {
            error != null -> ErrorPanel(error, onRetry = vm::retry, modifier = Modifier.fillMaxSize())
            state.tileCount == 0 -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(if (state.loading) "Loading…" else "No photos or videos here", style = MaterialTheme.typography.titleLarge)
            }
            else -> TileGrid(
                state,
                baseUrl,
                onTileFocused = vm::onTileFocused,
                onOpenFolder = vm::open,
                onOpenMedia = { file ->
                    vm.focus(mediaKey(file.id))
                    onOpenMedia(file)
                },
            )
        }
    }
}
```

- [ ] **Step 6: Build and test**

Run: `./gradlew -q testDebugUnitTest :tv:assembleDebug; echo "exit=$?"`
Expected: `exit=0`, and the count still shows `tv 48` (no test changes in this task).

- [ ] **Step 7: Commit**
```bash
cd .. && git add android/tv && git commit -m "refactor(tv): TileGrid and FullHdImage extracted; Room database in TvGraph

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 12: Video player — ExoPlayer, seek, resume, 403 refresh

The tested logic is in Tasks 4–6: `PlaybackPositions`, `classifyPlayerError` and `StreamUrls.invalidate`. This task is the Media3 glue, verified by building and by the manual checks in Task 21.

**Files:**
- Create: `android/tv/src/main/java/com/familyarchive/tv/player/VideoSession.kt`
- Create: `android/tv/src/main/java/com/familyarchive/tv/player/PlayerScreen.kt`

- [ ] **Step 1: Player session (ExoPlayer, URL refresh, resume)**

Create `player/VideoSession.kt`:
```kotlin
package com.familyarchive.tv.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.familyarchive.core.api.FileDto
import com.familyarchive.tv.net.errorMessage
import com.familyarchive.tv.viewer.StreamUrls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/** ◀ ▶ jump this far. */
const val SEEK_MS = 10_000L

/** While playing, the position is saved this often (and always on exit). */
const val SAVE_EVERY_MS = 10_000L

/**
 * One video on screen: the ExoPlayer, its resume position and the expired-URL retry.
 * [uiScope] = the screen's coroutine scope; [appScope] outlives the screen so the last save on exit completes.
 */
@OptIn(UnstableApi::class)
class VideoSession(
    context: Context,
    http: OkHttpClient,
    private val file: FileDto,
    private val streamUrls: StreamUrls,
    private val positions: PlaybackPositions,
    private val uiScope: CoroutineScope,
    private val appScope: CoroutineScope,
) {
    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setMediaSourceFactory(DefaultMediaSourceFactory(OkHttpDataSource.Factory(http)))
        .setSeekBackIncrementMs(SEEK_MS)
        .setSeekForwardIncrementMs(SEEK_MS)
        .build()

    /** A fatal error to show instead of the video; null while all is well. */
    var error by mutableStateOf<String?>(null)
        private set

    var isPlaying by mutableStateOf(false)
        private set

    // Only save once the video really played: an error before READY must not overwrite the old position.
    private var started = false

    // At most one fresh URL per failure; reset when playback works again.
    private var urlRefreshed = false

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(playing: Boolean) {
            isPlaying = playing
        }

        override fun onPlaybackStateChanged(state: Int) {
            when (state) {
                Player.STATE_READY -> {
                    started = true
                    urlRefreshed = false
                }
                Player.STATE_ENDED -> {
                    started = false
                    appScope.launch { positions.clear(file.id) }
                }
            }
        }

        override fun onPlayerError(e: PlaybackException) {
            when (val failure = classifyPlayerError(e.errorCode, httpStatusOf(e), urlRefreshed)) {
                PlayerFailure.RefreshUrl -> refreshUrl()
                is PlayerFailure.Fatal -> error = failure.message
            }
        }
    }

    init {
        player.addListener(listener)
    }

    /** Fetches the URL and starts playing at the saved position; returns that position (null = from the start). */
    suspend fun start(): Long? {
        val resumeAt = positions.resumeAt(file.id)
        try {
            play(streamUrls.forFile(file.id), resumeAt ?: 0L)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = errorMessage(e)
        }
        return resumeAt
    }

    fun togglePlayPause() {
        player.playWhenReady = !player.playWhenReady
    }

    /** Remembers the current position (only after the video actually started). */
    fun save() {
        if (!started) return
        val position = player.currentPosition
        val duration = player.duration
        appScope.launch { positions.save(file.id, position, duration) }
    }

    /** Saves the position and frees the decoder; the session is unusable afterwards. */
    fun release() {
        save()
        player.removeListener(listener)
        player.release()
    }

    private fun play(url: String, positionMs: Long) {
        player.setMediaItem(MediaItem.fromUri(url), positionMs)
        player.prepare()
        player.playWhenReady = true
    }

    /** The presigned URL expired mid-playback (S3 answered 403): get a new one and continue where it stopped. */
    private fun refreshUrl() {
        urlRefreshed = true
        val position = player.currentPosition
        streamUrls.invalidate(file.id)
        uiScope.launch {
            try {
                play(streamUrls.forFile(file.id), position)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = errorMessage(e)
            }
        }
    }
}
```

- [ ] **Step 2: Player screen (D-pad, position save, overlay)**

Create `player/PlayerScreen.kt`. ◀ and ▶ seek ±10 s and OK toggles play/pause. Back and the volume keys are never consumed, so Back exits and the TV volume keeps working.
```kotlin
@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.player

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.familyarchive.core.api.FileDto
import com.familyarchive.tv.TvGraph
import com.familyarchive.tv.viewer.CenteredMessage
import com.familyarchive.tv.viewer.StreamUrls
import com.familyarchive.tv.viewer.formatDuration
import kotlinx.coroutines.delay

private const val RESUME_TOAST_MS = 3_000L

/**
 * Full-screen video. ◀ ▶ (and ⏪ ⏩) seek 10 s, OK / ⏯ play-pause, Back calls [onClose].
 * The position is saved every 10 s while playing, when the app goes to the background and on exit.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(graph: TvGraph, file: FileDto, streamUrls: StreamUrls, onClose: () -> Unit) {
    val context = LocalContext.current
    val uiScope = rememberCoroutineScope()
    val session = remember(file.id) {
        VideoSession(context, graph.http, file, streamUrls, graph.positions, uiScope, graph.appScope)
    }
    DisposableEffect(session) { onDispose { session.release() } }
    BackHandler { onClose() }

    var toast by remember(file.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(session) {
        val resumeAt = session.start() ?: return@LaunchedEffect
        toast = "Starting from ${formatDuration(resumeAt)}"
        delay(RESUME_TOAST_MS)
        toast = null
    }
    LaunchedEffect(session) {
        while (true) {
            delay(SAVE_EVERY_MS)
            if (session.isPlaying) session.save()
        }
    }
    // Home / input switch: keep the position and stop the sound.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        session.save()
        session.player.pause()
    }

    var playerView by remember { mutableStateOf<PlayerView?>(null) }
    val focus = remember { FocusRequester() }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val handled = when (event.key) {
                    Key.DirectionLeft, Key.MediaRewind -> { session.player.seekBack(); true }
                    Key.DirectionRight, Key.MediaFastForward -> { session.player.seekForward(); true }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.MediaPlayPause -> { session.togglePlayPause(); true }
                    Key.MediaPlay -> { session.player.play(); true }
                    Key.MediaPause -> { session.player.pause(); true }
                    Key.DirectionUp, Key.DirectionDown -> true
                    else -> false
                }
                if (handled) playerView?.showController()
                handled
            },
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = session.player
                    // Compose handles the keys; the built-in controller only shows the progress bar.
                    isFocusable = false
                    descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                    setControllerShowTimeoutMs(RESUME_TOAST_MS.toInt())
                    playerView = this
                }
            },
            update = { it.keepScreenOn = session.isPlaying },
            modifier = Modifier.fillMaxSize(),
        )
        val error = session.error
        if (error != null) {
            Box(Modifier.fillMaxSize().background(Color.Black)) { CenteredMessage(error) }
        }
        val message = toast
        if (message != null && error == null) {
            Text(
                message,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(32.dp)
                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                    .padding(16.dp),
            )
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}
```

- [ ] **Step 3: Build and test**

Run: `./gradlew -q testDebugUnitTest :tv:assembleDebug; echo "exit=$?"`
Expected: `exit=0`, and the count still shows `tv 48` (no test changes in this task).

- [ ] **Step 4: Commit**
```bash
cd .. && git add android/tv && git commit -m "feat(tv): Media3 video player with resume and expired-URL refresh

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 13: Slideshow screen

**Files:**
- Create: `android/tv/src/main/java/com/familyarchive/tv/slideshow/SlideshowScreen.kt`

- [ ] **Step 1: Slideshow screen**

Create `slideshow/SlideshowScreen.kt`. It shows a photo every 5 s and skips videos (via `SlideshowState`). Any key pauses the show; while paused ◀ ▶ step and OK resumes. Back returns the current photo, so the viewer reopens on it.
```kotlin
@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.slideshow

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.imageLoader
import com.familyarchive.core.api.FileDto
import com.familyarchive.tv.ui.KeepScreenOn
import com.familyarchive.tv.viewer.CenteredMessage
import com.familyarchive.tv.viewer.FullHdImage
import com.familyarchive.tv.viewer.StreamUrls
import com.familyarchive.tv.viewer.fullHdRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private val SLIDESHOW_KEYS = setOf(
    Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown,
    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.MediaPlay, Key.MediaPause, Key.MediaPlayPause,
)

/**
 * Images of [items] every 5 s, starting at [start] (videos skipped). Any remote key pauses; while paused
 * ◀ ▶ step and OK resumes. Back calls [onClose] with the photo on screen (null if there were no images).
 */
@Composable
fun SlideshowScreen(items: List<FileDto>, start: Int, streamUrls: StreamUrls, onClose: (FileDto?) -> Unit) {
    var show by remember(items, start) { mutableStateOf(SlideshowState.from(items, start)) }
    BackHandler { onClose(show?.current) }
    val current = show
    if (current == null) {
        CenteredMessage("No photos here")
        return
    }
    KeepScreenOn()
    val context = LocalContext.current
    LaunchedEffect(current.index, current.paused) {
        if (current.paused) return@LaunchedEffect
        // Load the next slide in the background so the switch is instant.
        try {
            context.imageLoader.enqueue(fullHdRequest(context, streamUrls.forFile(current.next().current.id)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The slide itself shows the error when its turn comes.
        }
        delay(SLIDE_MS)
        show = current.next()
    }

    val focus = remember { FocusRequester() }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focus)
            .focusable()
            .onKeyEvent { event ->
                // Back (and volume etc.) are left alone: BackHandler and the system handle them.
                if (event.type != KeyEventType.KeyDown || event.key !in SLIDESHOW_KEYS) return@onKeyEvent false
                val s = show ?: return@onKeyEvent false
                show = when {
                    !s.paused -> s.pause()
                    event.key == Key.DirectionRight -> s.next()
                    event.key == Key.DirectionLeft -> s.previous()
                    event.key in setOf(Key.DirectionUp, Key.DirectionDown, Key.MediaPause) -> s
                    else -> s.resume()
                }
                true
            },
    ) {
        FullHdImage(current.current, streamUrls)
        if (current.paused) {
            Text(
                "Paused  ·  ◀ ▶ browse  ·  OK resume",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(32.dp)
                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                    .padding(16.dp),
            )
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}
```

- [ ] **Step 2: Build and test**

Run: `./gradlew -q testDebugUnitTest :tv:assembleDebug; echo "exit=$?"`
Expected: `exit=0`, and the count still shows `tv 48` (no test changes in this task).

- [ ] **Step 3: Commit**
```bash
cd .. && git add android/tv && git commit -m "feat(tv): slideshow screen (5 s, images only, pause and step)

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 14: Recent and photo frame screens

**Files:**
- Create: `android/tv/src/main/java/com/familyarchive/tv/recent/RecentViewModel.kt`
- Create: `android/tv/src/main/java/com/familyarchive/tv/recent/RecentScreen.kt`
- Create: `android/tv/src/main/java/com/familyarchive/tv/frame/PhotoFrameScreen.kt`

- [ ] **Step 1: Recent view model and screen**

Create `recent/RecentViewModel.kt`:
```kotlin
package com.familyarchive.tv.recent

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.tv.browse.BrowserState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Loads only when the Recent tab is opened, so the Folders start screen costs one request. */
class RecentViewModel(api: ArchiveApi) : ViewModel() {
    private val feed = RecentFeed(api)
    val state: StateFlow<BrowserState> = feed.state
    private var loading: Job? = null

    /** The Recent tab was selected: newest first, focus on the first tile. */
    fun open() = load { feed.reload(focusKey = null) }

    fun retry() = load { feed.reload() }

    fun onTileFocused(index: Int) {
        viewModelScope.launch { feed.onTileFocused(index) }
    }

    fun focus(key: String) = feed.focus(key)

    private fun load(block: suspend () -> Unit) {
        loading?.cancel()
        loading = viewModelScope.launch { block() }
    }
}
```

Create `recent/RecentScreen.kt`:
```kotlin
package com.familyarchive.tv.recent

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.familyarchive.core.api.FileDto
import com.familyarchive.tv.browse.TileGrid
import com.familyarchive.tv.browse.mediaKey
import com.familyarchive.tv.ui.ErrorPanel
import com.familyarchive.tv.viewer.CenteredMessage

/** The newest images and videos of the whole archive. */
@Composable
fun RecentScreen(vm: RecentViewModel, baseUrl: String, onOpenMedia: (FileDto) -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val error = state.error
    when {
        error != null -> ErrorPanel(error, onRetry = vm::retry, modifier = Modifier.fillMaxSize())
        state.tileCount == 0 -> CenteredMessage(if (state.loading) "Loading…" else "No photos or videos yet")
        else -> TileGrid(
            state,
            baseUrl,
            onTileFocused = vm::onTileFocused,
            onOpenFolder = {},
            onOpenMedia = { file ->
                vm.focus(mediaKey(file.id))
                onOpenMedia(file)
            },
        )
    }
}
```

- [ ] **Step 2: Photo frame screen**

Create `frame/PhotoFrameScreen.kt`. It shows a random photo every 10 s with a 1 s cross-fade and keeps the screen on. The same composable is used by the screensaver in Task 16.
```kotlin
package com.familyarchive.tv.frame

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.SuccessResult
import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.tv.net.errorMessage
import com.familyarchive.tv.ui.KeepScreenOn
import com.familyarchive.tv.viewer.CenteredMessage
import com.familyarchive.tv.viewer.StreamUrls
import com.familyarchive.tv.viewer.fullHdRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private const val CROSSFADE_MS = 1_000

/** A photo that failed to load is skipped after this pause instead of a full [FRAME_MS]. */
private const val SKIP_MS = 1_000L

private data class FrameSlide(val fileId: Long, val url: String)

/**
 * Random photos every 10 s with a cross-fade, forever. Used by the Photo frame tab (the caller adds Back)
 * and by the screensaver. A photo is switched in only after it is fully loaded; errors keep the last photo.
 */
@Composable
fun PhotoFrameScreen(api: ArchiveApi, streamUrls: StreamUrls) {
    KeepScreenOn()
    val context = LocalContext.current
    val frame = remember(api) { PhotoFrame(api) }
    var slide by remember { mutableStateOf<FrameSlide?>(null) }
    var message by remember { mutableStateOf("Loading…") }

    LaunchedEffect(frame) {
        while (true) {
            val wait = try {
                val file = frame.next()
                if (file == null) {
                    message = "No photos in the archive yet"
                    FRAME_MS
                } else {
                    val url = streamUrls.forFile(file.id)
                    if (context.imageLoader.execute(fullHdRequest(context, url)) is SuccessResult) {
                        slide = FrameSlide(file.id, url)
                        FRAME_MS
                    } else {
                        SKIP_MS
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = errorMessage(e)
                FRAME_MS
            }
            delay(wait)
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (slide == null) CenteredMessage(message)
        Crossfade(targetState = slide, animationSpec = tween(CROSSFADE_MS), label = "photo-frame") { shown ->
            if (shown != null) {
                AsyncImage(
                    model = fullHdRequest(context, shown.url),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}
```

- [ ] **Step 3: Build and test**

Run: `./gradlew -q testDebugUnitTest :tv:assembleDebug; echo "exit=$?"`
Expected: `exit=0`, and the count still shows `tv 48` (no test changes in this task).

- [ ] **Step 4: Commit**
```bash
cd .. && git add android/tv && git commit -m "feat(tv): Recent grid and photo frame screens

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 15: Integration — top nav, viewer with videos, NavStack in `TvRoot`

**Files:**
- Create: `android/tv/src/main/java/com/familyarchive/tv/ui/TopNav.kt`
- Modify: `android/tv/src/main/java/com/familyarchive/tv/viewer/PhotoViewerScreen.kt`
- Modify: `android/tv/src/main/java/com/familyarchive/tv/browse/BrowseScreen.kt`
- Modify: `android/tv/src/main/java/com/familyarchive/tv/ui/TvRoot.kt`

- [ ] **Step 1: Top nav**

Create `ui/TopNav.kt`:
```kotlin
@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.FilterChip
import androidx.tv.material3.Text

/** Folders / Recent / Photo frame above the grids; reached with ▲ from the first row of tiles. */
@Composable
fun TopNav(current: Section, onSection: (Section) -> Unit, onPhotoFrame: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        FilterChip(selected = current == Section.Folders, onClick = { onSection(Section.Folders) }) { Text("Folders") }
        FilterChip(selected = current == Section.Recent, onClick = { onSection(Section.Recent) }) { Text("Recent") }
        FilterChip(selected = false, onClick = onPhotoFrame) { Text("Photo frame") }
    }
}
```

- [ ] **Step 2: Viewer — navigate across photos and videos; OK plays, ▼ starts the slideshow**

Replace `PhotoViewerScreen.kt`:
```kotlin
@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.viewer

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.familyarchive.core.api.FileDto
import com.familyarchive.tv.browse.isImage
import com.familyarchive.tv.browse.posterUrl

/**
 * Full-screen photos and video posters of [items]. ◀ ▶ move, OK plays a video ([onPlay]) or toggles the info bar,
 * ▼ / ⏯ start the slideshow ([onSlideshow]) when there are photos. Indexes are into [items].
 * Back calls [onClose] with the shown file.
 */
@Composable
fun PhotoViewerScreen(
    streamUrls: StreamUrls,
    baseUrl: String,
    items: List<FileDto>,
    startIndex: Int,
    onPlay: (Int) -> Unit,
    onSlideshow: (Int) -> Unit,
    onClose: (FileDto) -> Unit,
) {
    var state by remember(items, startIndex) { mutableStateOf(ViewerState(items, startIndex)) }
    val hasImages = remember(items) { items.any { it.isImage() } }
    val focus = remember { FocusRequester() }
    BackHandler { onClose(state.current) }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focus)
            .focusable()
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                val isImage = state.current.isImage()
                when (event.key) {
                    Key.DirectionRight -> { state = state.next(); true }
                    Key.DirectionLeft -> { state = state.previous(); true }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        if (isImage) state = state.toggleInfo() else onPlay(state.index)
                        true
                    }
                    Key.MediaPlay, Key.MediaPlayPause -> {
                        if (!isImage) onPlay(state.index) else if (hasImages) onSlideshow(state.index)
                        true
                    }
                    Key.DirectionDown -> {
                        if (hasImages) onSlideshow(state.index)
                        true
                    }
                    else -> false
                }
            },
    ) {
        val file = state.current
        if (file.isImage()) FullHdImage(file, streamUrls) else VideoPoster(file, baseUrl)
        if (state.showInfo) InfoBar(state, Modifier.align(Alignment.BottomStart))
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

@Composable
private fun VideoPoster(file: FileDto, baseUrl: String) {
    Box(Modifier.fillMaxSize()) {
        AsyncImage(
            model = posterUrl(baseUrl, file),
            contentDescription = file.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
        Text(
            "▶  OK to play",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier
                .align(Alignment.Center)
                .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                .padding(16.dp),
        )
    }
}

@Composable
private fun InfoBar(state: ViewerState, modifier: Modifier) {
    val file = state.current
    Column(
        modifier
            .padding(32.dp)
            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(file.name, style = MaterialTheme.typography.titleLarge)
        Text(
            listOf(formatDate(file.createdAt), formatSize(file.sizeBytes), state.positionLabel)
                .filter { it.isNotEmpty() }
                .joinToString("  ·  "),
            style = MaterialTheme.typography.bodyLarge,
        )
        Text("◀ ▶ browse  ·  OK info  ·  ▼ slideshow", style = MaterialTheme.typography.bodyMedium)
    }
}
```

- [ ] **Step 3: Browse — "▶ Slideshow" in the folder header**

Replace `BrowseScreen.kt`:
```kotlin
@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.familyarchive.core.api.FileDto
import com.familyarchive.tv.ui.ErrorPanel
import com.familyarchive.tv.viewer.CenteredMessage

/** The Folders grid. [onSlideshow] gets the folder's loaded media (shown only when it has images). */
@Composable
fun BrowseScreen(
    vm: BrowseViewModel,
    baseUrl: String,
    onOpenMedia: (FileDto) -> Unit,
    onSlideshow: (List<FileDto>) -> Unit,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    // At the root Back is not handled here, so the activity finishes (leaves the app).
    BackHandler(enabled = state.path.size > 1) { vm.up() }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                state.path.joinToString(" › ") { it.name },
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (state.media.any { it.isImage() }) {
                Button(onClick = { onSlideshow(state.media) }) { Text("▶ Slideshow") }
            }
        }
        Spacer(Modifier.height(16.dp))
        val error = state.error
        when {
            error != null -> ErrorPanel(error, onRetry = vm::retry, modifier = Modifier.fillMaxSize())
            state.tileCount == 0 -> CenteredMessage(if (state.loading) "Loading…" else "No photos or videos here")
            else -> TileGrid(
                state,
                baseUrl,
                onTileFocused = vm::onTileFocused,
                onOpenFolder = vm::open,
                onOpenMedia = { file ->
                    vm.focus(mediaKey(file.id))
                    onOpenMedia(file)
                },
            )
        }
    }
}
```

- [ ] **Step 4: TvRoot renders the NavStack**

Replace `TvRoot.kt`:
```kotlin
package com.familyarchive.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.familyarchive.core.api.FileDto
import com.familyarchive.tv.TvGraph
import com.familyarchive.tv.auth.AuthState
import com.familyarchive.tv.auth.Session
import com.familyarchive.tv.browse.BrowseScreen
import com.familyarchive.tv.browse.BrowseViewModel
import com.familyarchive.tv.browse.isVideo
import com.familyarchive.tv.browse.mediaKey
import com.familyarchive.tv.frame.PhotoFrameScreen
import com.familyarchive.tv.pairing.PairingScreen
import com.familyarchive.tv.pairing.PairingViewModel
import com.familyarchive.tv.player.PlayerScreen
import com.familyarchive.tv.recent.RecentScreen
import com.familyarchive.tv.recent.RecentViewModel
import com.familyarchive.tv.slideshow.SlideshowScreen
import com.familyarchive.tv.viewer.PhotoViewerScreen
import com.familyarchive.tv.viewer.StreamUrls

/** Pairing while signed out, the archive while signed in; a 401 anywhere flips back to pairing. */
@Composable
fun TvRoot(graph: TvGraph) {
    val auth by graph.sessions.state.collectAsStateWithLifecycle()
    when (val a = auth) {
        is AuthState.SignedOut -> {
            val vm = viewModel(key = "pairing-${a.id}") { PairingViewModel(graph.pairingFlow()::run, graph.sessions::onPaired) }
            PairingScreen(vm)
        }
        is AuthState.SignedIn -> SignedIn(graph, a.session)
    }
}

@Composable
private fun SignedIn(graph: TvGraph, session: Session) {
    // The grids' ViewModels outlive the full-screen screens, so Back returns to the same listing.
    val browse = viewModel(key = "browse-${session.id}") { BrowseViewModel(session.api) }
    val recent = viewModel(key = "recent-${session.id}") { RecentViewModel(session.api) }
    val streamUrls = remember(session.id) { StreamUrls(session.api) }
    var nav by remember(session.id) { mutableStateOf(NavStack()) }

    /** Back from a full-screen screen; returning to the grid focuses the tile of [last]. */
    fun close(last: FileDto?) {
        if (nav.screens.size == 2 && last != null) {
            if (nav.section == Section.Folders) browse.focus(mediaKey(last.id)) else recent.focus(mediaKey(last.id))
        }
        nav = nav.close(last)
    }

    fun openMedia(items: List<FileDto>, file: FileDto) {
        nav = if (file.isVideo()) nav.open(Screen.Player(file))
        else nav.open(Screen.Viewer(items, items.indexOf(file).coerceAtLeast(0)))
    }

    when (val top = nav.top) {
        is Screen.Grid -> Column(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 27.dp)) {
            TopNav(
                current = top.section,
                onSection = { section ->
                    if (section != nav.section) {
                        nav = nav.show(section)
                        if (section == Section.Recent) recent.open()
                    }
                },
                onPhotoFrame = { nav = nav.open(Screen.PhotoFrame) },
            )
            Spacer(Modifier.height(16.dp))
            when (top.section) {
                Section.Folders -> BrowseScreen(
                    browse,
                    session.baseUrl,
                    onOpenMedia = { openMedia(browse.state.value.media, it) },
                    onSlideshow = { media -> nav = nav.open(Screen.Slideshow(media, 0)) },
                )
                Section.Recent -> {
                    BackHandler { nav = nav.show(Section.Folders) }
                    RecentScreen(recent, session.baseUrl, onOpenMedia = { openMedia(recent.state.value.media, it) })
                }
            }
        }
        // Before covering the viewer, remember where it is, so Back from the player / slideshow lands there.
        is Screen.Viewer -> PhotoViewerScreen(
            streamUrls,
            session.baseUrl,
            top.items,
            top.index,
            onPlay = { i -> nav = nav.close().open(top.copy(index = i)).open(Screen.Player(top.items[i])) },
            onSlideshow = { i -> nav = nav.close().open(top.copy(index = i)).open(Screen.Slideshow(top.items, i)) },
            onClose = { close(it) },
        )
        is Screen.Player -> PlayerScreen(graph, top.file, streamUrls, onClose = { close(top.file) })
        is Screen.Slideshow -> SlideshowScreen(top.items, top.start, streamUrls, onClose = { close(it) })
        Screen.PhotoFrame -> {
            BackHandler { close(null) }
            PhotoFrameScreen(session.api, streamUrls)
        }
    }
}
```

- [ ] **Step 5: Build and test**

Run: `./gradlew -q testDebugUnitTest :app:assembleDebug :tv:assembleDebug; echo "exit=$?"`
Expected: `exit=0`. The counts are `core 7`, `app 39`, `tv 48`.

- [ ] **Step 6: Smoke test on the emulator/TV (if one is connected)**

Run: `./gradlew :tv:installDebug`, then check by hand:
- ▲ from the first row reaches Folders / Recent / Photo frame.
- OK on a video poster plays it, and Back returns to the viewer on that video.
- ▼ in the viewer starts the slideshow.

- [ ] **Step 7: Commit**
```bash
cd .. && git add android/tv && git commit -m "feat(tv): top nav, video-aware viewer and NavStack-based navigation

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 16: Screensaver — `PhotoFrameDream`

Feasibility on Android TV and Mi TV:
- A `DreamService` declared with `android:permission="android.permission.BIND_DREAM_SERVICE"` can only be bound by the system. The app does not request that permission and needs no other one.
- The user picks the screensaver in Settings → Device Preferences → Screen saver.
- Some Xiaomi/PatchWall builds hide that menu. For them, `adb shell settings put secure screensaver_components com.familyarchive.tv/.frame.PhotoFrameDream` works; this goes in the README in Task 20.
- The in-app Photo frame (Task 14) stays the guaranteed path.

**Files:**
- Create: `android/tv/src/main/java/com/familyarchive/tv/frame/PhotoFrameDream.kt`
- Modify: `android/tv/src/main/AndroidManifest.xml`

- [ ] **Step 1: Dream service**

Create `frame/PhotoFrameDream.kt`:
```kotlin
package com.familyarchive.tv.frame

import android.service.dreams.DreamService
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.familyarchive.tv.TvApp
import com.familyarchive.tv.TvGraph
import com.familyarchive.tv.auth.AuthState
import com.familyarchive.tv.ui.TvTheme
import com.familyarchive.tv.viewer.CenteredMessage
import com.familyarchive.tv.viewer.StreamUrls

/**
 * The photo frame as the system screensaver (Settings → Device Preferences → Screen saver → Family Archive).
 * Not interactive: any key wakes the TV. A DreamService is not a ComponentActivity, so it provides the
 * lifecycle / saved-state owners Compose needs itself.
 */
class PhotoFrameDream : DreamService(), SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    override fun onCreate() {
        super.onCreate()
        savedState.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        window.decorView.setViewTreeLifecycleOwner(this)
        window.decorView.setViewTreeSavedStateRegistryOwner(this)
        val graph = (application as TvApp).graph
        setContentView(ComposeView(this).apply { setContent { TvTheme { DreamContent(graph) } } })
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    override fun onDreamingStopped() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        super.onDreamingStopped()
    }

    override fun onDestroy() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        super.onDestroy()
    }
}

@Composable
private fun DreamContent(graph: TvGraph) {
    val auth by graph.sessions.state.collectAsStateWithLifecycle()
    when (val a = auth) {
        is AuthState.SignedIn -> {
            val streamUrls = remember(a.session.id) { StreamUrls(a.session.api) }
            PhotoFrameScreen(a.session.api, streamUrls)
        }
        is AuthState.SignedOut -> CenteredMessage("Open Family Archive to connect this TV")
    }
}
```

- [ ] **Step 2: Declare it**

In `android/tv/src/main/AndroidManifest.xml`, replace
```xml
        </activity>
    </application>
```
with
```xml
        </activity>

        <!-- The photo frame as the system screensaver; the system binds it (only it holds BIND_DREAM_SERVICE). -->
        <service
            android:name=".frame.PhotoFrameDream"
            android:exported="true"
            android:label="Family Archive photo frame"
            android:permission="android.permission.BIND_DREAM_SERVICE">
            <intent-filter>
                <action android:name="android.service.dreams.DreamService" />
                <category android:name="android.intent.category.DEFAULT" />
            </intent-filter>
        </service>
    </application>
```

- [ ] **Step 3: Build and inspect the manifest**

Run: `./gradlew -q testDebugUnitTest :tv:assembleDebug; echo "exit=$?"`
Expected: `exit=0`.

Run: `$ANDROID_HOME/build-tools/35.0.0/aapt2 dump xmltree --file AndroidManifest.xml tv/build/outputs/apk/debug/tv-debug.apk | grep -A4 'PhotoFrameDream'`
Expected output includes:
```
A: http://schemas.android.com/apk/res/android:name(0x01010003)="com.familyarchive.tv.frame.PhotoFrameDream" (Raw: "com.familyarchive.tv.frame.PhotoFrameDream")
A: http://schemas.android.com/apk/res/android:permission(0x01010006)="android.permission.BIND_DREAM_SERVICE" (Raw: "android.permission.BIND_DREAM_SERVICE")
```
followed by the `intent-filter` with `android.service.dreams.DreamService`.

- [ ] **Step 4: Commit**
```bash
cd .. && git add android/tv && git commit -m "feat(tv): photo frame as the system screensaver (DreamService)

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 17: Final 320×180 launcher banner

The banner reuses the phone icon's palette and archive-box motif and adds the app name. It is a vector, so a single `drawable/` file serves every density, including xhdpi at 320×180 px.

**Files:**
- Modify: `android/tv/src/main/res/drawable/tv_banner.xml`

- [ ] **Step 1: Replace the banner**

Replace `tv_banner.xml`:
```xml
<?xml version="1.0" encoding="utf-8"?>
<!-- Leanback banner, 320×180 px at xhdpi: the launcher mark (open box, family photos, heart) + "Family Archive". -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:aapt="http://schemas.android.com/aapt"
    android:width="160dp" android:height="90dp"
    android:viewportWidth="320" android:viewportHeight="180">
    <path android:pathData="M0,0 H320 V180 H0 Z">
        <aapt:attr name="android:fillColor">
            <gradient android:type="linear"
                android:startX="0" android:startY="0" android:endX="320" android:endY="180"
                android:startColor="#6366F1" android:endColor="#4338CA" />
        </aapt:attr>
    </path>

    <!-- The mark: ic_launcher_foreground scaled 2.2× and centred in the left 180 px. -->
    <group android:scaleX="2.2" android:scaleY="2.2" android:translateX="-38.8" android:translateY="-24.4">
        <group android:rotation="-12" android:pivotX="45" android:pivotY="41">
            <path android:fillColor="#FFFFFF" android:pathData="M36,28 H54 A2,2 0 0 1 56,30 V51 A2,2 0 0 1 54,53 H36 A2,2 0 0 1 34,51 V30 A2,2 0 0 1 36,28 Z" />
            <path android:fillColor="#A5B4FC" android:pathData="M36,30 H54 V45 H36 Z" />
            <path android:fillColor="#FDE68A" android:pathData="M47.5,34 A2,2 0 1 0 51.5,34 A2,2 0 1 0 47.5,34 Z" />
            <path android:fillColor="#4F46E5" android:pathData="M36,45 L41.5,37.5 L45,41.5 L47.5,39 L54,45 Z" />
        </group>
        <group android:rotation="10" android:pivotX="63" android:pivotY="41">
            <path android:fillColor="#FFFFFF" android:pathData="M54,27 H72 A2,2 0 0 1 74,29 V50 A2,2 0 0 1 72,52 H54 A2,2 0 0 1 52,50 V29 A2,2 0 0 1 54,27 Z" />
            <path android:fillColor="#C7D2FE" android:pathData="M54,29 H72 V44 H54 Z" />
            <path android:fillColor="#4F46E5" android:pathData="M57.4,34.5 A2.6,2.6 0 1 0 62.6,34.5 A2.6,2.6 0 1 0 57.4,34.5 Z M64.4,35.5 A2.1,2.1 0 1 0 68.6,35.5 A2.1,2.1 0 1 0 64.4,35.5 Z M55.5,44 C55.5,39.5 64.5,39.5 64.5,44 Z M62.5,44 C62.5,40.5 70.5,40.5 70.5,44 Z" />
        </group>
        <path android:fillColor="#FFFFFF" android:pathData="M36,50 H72 A4,4 0 0 1 76,54 V74 A4,4 0 0 1 72,78 H36 A4,4 0 0 1 32,74 V54 A4,4 0 0 1 36,50 Z" />
        <path android:fillColor="#E0E7FF" android:pathData="M31,46 H77 A2,2 0 0 1 79,48 V52 A2,2 0 0 1 77,54 H31 A2,2 0 0 1 29,52 V48 A2,2 0 0 1 31,46 Z" />
        <path android:fillColor="#EF4444" android:pathData="M54,73.5 C54,73.5 46,68.6 46,63.6 C46,61.1 48,59.2 50.3,59.2 C51.9,59.2 53.3,60.1 54,61.4 C54.7,60.1 56.1,59.2 57.7,59.2 C60,59.2 62,61.1 62,63.6 C62,68.6 54,73.5 54,73.5 Z" />
    </group>

    <!-- "Family": monoline strokes; baseline y=0, x-height -26, cap height -38 (letter-local units). -->
    <group android:translateX="152" android:translateY="82" android:scaleX="0.85" android:scaleY="0.85">
        <path android:strokeColor="#FFFFFF" android:strokeWidth="5" android:strokeLineCap="round" android:strokeLineJoin="round"
            android:pathData="M20,-38 H0 V0 M0,-20 H16" />
        <group android:translateX="26">
            <path android:strokeColor="#FFFFFF" android:strokeWidth="5" android:strokeLineCap="round" android:strokeLineJoin="round"
                android:pathData="M22,-13 A11,13 0 1 1 0,-13 A11,13 0 1 1 22,-13 M22,-26 V0" />
        </group>
        <group android:translateX="54">
            <path android:strokeColor="#FFFFFF" android:strokeWidth="5" android:strokeLineCap="round" android:strokeLineJoin="round"
                android:pathData="M0,0 V-26 M0,-15 A8,9 0 0 1 16,-15 V0 M16,-15 A8,9 0 0 1 32,-15 V0" />
        </group>
        <group android:translateX="92">
            <path android:strokeColor="#FFFFFF" android:strokeWidth="5" android:strokeLineCap="round" android:strokeLineJoin="round"
                android:pathData="M0,0 V-26" />
        </group>
        <group android:translateX="100">
            <path android:strokeColor="#FFFFFF" android:strokeWidth="5" android:strokeLineCap="round" android:strokeLineJoin="round"
                android:pathData="M0,0 V-38" />
        </group>
        <group android:translateX="108">
            <path android:strokeColor="#FFFFFF" android:strokeWidth="5" android:strokeLineCap="round" android:strokeLineJoin="round"
                android:pathData="M0,-26 L11.7,0 M22,-26 L7,12" />
        </group>
    </group>

    <!-- "Archive" -->
    <group android:translateX="152" android:translateY="134" android:scaleX="0.85" android:scaleY="0.85">
        <path android:strokeColor="#FFFFFF" android:strokeWidth="5" android:strokeLineCap="round" android:strokeLineJoin="round"
            android:pathData="M0,0 L15,-38 L30,0 M5.5,-14 H24.5" />
        <group android:translateX="36">
            <path android:strokeColor="#FFFFFF" android:strokeWidth="5" android:strokeLineCap="round" android:strokeLineJoin="round"
                android:pathData="M0,0 V-26 M0,-13 C0,-22 6,-26 14,-26" />
        </group>
        <group android:translateX="56">
            <path android:strokeColor="#FFFFFF" android:strokeWidth="5" android:strokeLineCap="round" android:strokeLineJoin="round"
                android:pathData="M20.5,-22.2 A12,13 0 1 0 20.5,-3.8" />
        </group>
        <group android:translateX="83">
            <path android:strokeColor="#FFFFFF" android:strokeWidth="5" android:strokeLineCap="round" android:strokeLineJoin="round"
                android:pathData="M0,-38 V0 M0,-15 A10,11 0 0 1 20,-15 V0" />
        </group>
        <group android:translateX="109">
            <path android:strokeColor="#FFFFFF" android:strokeWidth="5" android:strokeLineCap="round" android:strokeLineJoin="round"
                android:pathData="M0,0 V-26" />
        </group>
        <group android:translateX="117">
            <path android:strokeColor="#FFFFFF" android:strokeWidth="5" android:strokeLineCap="round" android:strokeLineJoin="round"
                android:pathData="M0,-26 L11,0 L22,-26" />
        </group>
        <group android:translateX="145">
            <path android:strokeColor="#FFFFFF" android:strokeWidth="5" android:strokeLineCap="round" android:strokeLineJoin="round"
                android:pathData="M0,-13 H24 A12,13 0 1 0 20.5,-3.8" />
        </group>
    </group>

    <!-- Dots of the two i's (absolute coordinates). -->
    <path android:fillColor="#FFFFFF"
        android:pathData="M227,51.6 A3.2,3.2 0 1 0 233.4,51.6 A3.2,3.2 0 1 0 227,51.6 Z M241.45,104.4 A3.2,3.2 0 1 0 247.85,104.4 A3.2,3.2 0 1 0 241.45,104.4 Z" />
</vector>
```

- [ ] **Step 2: Build and check the badging**

Run: `./gradlew -q :tv:assembleDebug; echo "exit=$?"`, then
`$ANDROID_HOME/build-tools/35.0.0/aapt2 dump badging tv/build/outputs/apk/debug/tv-debug.apk | grep '^application:'`
Expected:
```
application: label='Family Archive' icon='res/mipmap-anydpi-v26/ic_launcher.xml' banner='res/drawable/tv_banner.xml'
```
On a TV or emulator (`./gradlew :tv:installDebug`), the launcher row shows the banner with the text "Family Archive" fully inside the frame.

- [ ] **Step 3: Commit**
```bash
cd .. && git add android/tv/src/main/res/drawable/tv_banner.xml && git commit -m "feat(tv): final 320x180 launcher banner

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 18: CI — build the TV APK and bake it into the frontend image

**Files:**
- Modify: `.github/workflows/build-deploy.yml`
- Modify: `frontend/nginx.conf`

- [ ] **Step 1: Workflow**

Replace `.github/workflows/build-deploy.yml`. Compared with the current file:
- `build-apk` also assembles `:tv` and uploads the artifact `android-tv-apk`.
- `build-frontend` downloads it, renames it to `family-archive-tv.apk` and adds `tv_version_code` to `version.json`.
```yaml
name: Build & Deploy

on:
  push:
    branches: [main]
  workflow_dispatch:

permissions:
  contents: read
  packages: write

concurrency:
  group: build-deploy-main
  cancel-in-progress: true

jobs:
  build-backend:
    name: Build backend
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4

      - uses: docker/login-action@v3
        with:
          registry: ghcr.io
          username: ${{ github.actor }}
          password: ${{ secrets.GITHUB_TOKEN }}

      - uses: docker/build-push-action@v5
        with:
          context: ./backend
          push: true
          tags: ghcr.io/mordanov/archive-backend:latest

  build-apk:
    name: Build Android APKs
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4

      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: "17"

      - uses: gradle/actions/setup-gradle@v4

      - name: Assemble APKs
        working-directory: android
        env:
          VERSION_CODE: ${{ github.run_number }}
        run: ./gradlew :app:assembleDebug :tv:assembleDebug --no-daemon

      - uses: actions/upload-artifact@v4
        with:
          name: android-apk
          path: android/app/build/outputs/apk/debug/app-debug.apk
          retention-days: 7

      - uses: actions/upload-artifact@v4
        with:
          name: android-tv-apk
          path: android/tv/build/outputs/apk/debug/tv-debug.apk
          retention-days: 7

  build-frontend:
    name: Build frontend
    runs-on: ubuntu-latest
    needs: [build-apk]
    steps:
      - uses: actions/checkout@v4

      # Served by the frontend nginx at /android/family-archive-uploader.apk and /android/family-archive-tv.apk
      - uses: actions/download-artifact@v4
        with:
          name: android-apk
          path: frontend/public/android

      - uses: actions/download-artifact@v4
        with:
          name: android-tv-apk
          path: frontend/public/android

      - name: Name APKs
        run: |
          mv frontend/public/android/app-debug.apk frontend/public/android/family-archive-uploader.apk
          mv frontend/public/android/tv-debug.apk frontend/public/android/family-archive-tv.apk
          echo '{"version_code": ${{ github.run_number }}, "tv_version_code": ${{ github.run_number }}}' > frontend/public/android/version.json

      - uses: docker/login-action@v3
        with:
          registry: ghcr.io
          username: ${{ github.actor }}
          password: ${{ secrets.GITHUB_TOKEN }}

      - uses: docker/build-push-action@v5
        with:
          context: ./frontend
          push: true
          tags: ghcr.io/mordanov/archive-frontend:latest
          build-args: |
            VITE_AUTH_URL=${{ vars.VITE_AUTH_URL }}

  deploy:
    name: Deploy to VPS
    runs-on: ubuntu-latest
    needs: [build-backend, build-frontend]
    steps:
      - name: Setup SSH
        run: |
          mkdir -p ~/.ssh
          echo "${{ secrets.VPS_SSH_KEY }}" > ~/.ssh/id_rsa
          chmod 600 ~/.ssh/id_rsa
          ssh-keyscan -H ${{ secrets.VPS_HOST }} >> ~/.ssh/known_hosts

      - name: Pull and restart services
        run: |
          ssh ${{ secrets.VPS_USER }}@${{ secrets.VPS_HOST }} \
            "cd /home/deploy/web-folders && \
             docker compose pull archive-backend archive-frontend && \
             docker compose up -d --no-deps \
               --scale archive-backend=${ARCHIVE_REPLICAS:-2} \
               archive-backend archive-frontend"
```

- [ ] **Step 2: nginx comment**

In `frontend/nginx.conf`, replace
```
    # Android uploader APK (added by CI); same URL across releases, so always revalidate.
```
with
```
    # Android phone + TV APKs (added by CI); same URLs across releases, so always revalidate.
```
The existing `location ^~ /android/` block already serves any `.apk` with the right MIME type.

- [ ] **Step 3: Verify**

From the repo root, run:
`backend/.venv/bin/python -c "import yaml; w = yaml.safe_load(open('.github/workflows/build-deploy.yml')); print([s.get('name') or s.get('uses') for s in w['jobs']['build-apk']['steps']]); print([s.get('name') or s.get('uses') for s in w['jobs']['build-frontend']['steps']])"`
Expected:
```
['actions/checkout@v4', 'actions/setup-java@v4', 'gradle/actions/setup-gradle@v4', 'Assemble APKs', 'actions/upload-artifact@v4', 'actions/upload-artifact@v4']
['actions/checkout@v4', 'actions/download-artifact@v4', 'actions/download-artifact@v4', 'Name APKs', 'docker/login-action@v3', 'docker/build-push-action@v5']
```

From `android/`, run: `VERSION_CODE=123 ./gradlew -q :tv:assembleDebug && $ANDROID_HOME/build-tools/35.0.0/aapt2 dump badging tv/build/outputs/apk/debug/tv-debug.apk | grep '^package'`
Expected: `package: name='com.familyarchive.tv' versionCode='123' versionName='0.1.123' …`

- [ ] **Step 4: Commit**
```bash
git add .github/workflows/build-deploy.yml frontend/nginx.conf && git commit -m "ci: build the TV APK and serve it at /android/family-archive-tv.apk

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 19: Web — TV APK link in the top bar and on the Devices page

**Files:**
- Create: `frontend/src/lib/apk.ts`
- Modify: `frontend/src/components/layout/Topbar.tsx`
- Modify: `frontend/src/routes/DevicesPage.tsx`
- Modify: `frontend/src/locales/en.json`, `frontend/src/locales/ru.json`
- Test: `frontend/tests/devicesPage.test.tsx`

- [ ] **Step 1: Write the failing test**

In `frontend/tests/devicesPage.test.tsx`, insert this before `it('revokes a device only after confirmation', …)`:
```tsx
  it('links the TV app APK next to the pairing form', async () => {
    renderPage()
    await screen.findByText('Pixel 8')
    const link = screen.getByRole('link', { name: 'Download the TV app (APK)' })
    expect(link).toHaveAttribute('href', '/android/family-archive-tv.apk')
    expect(link).toHaveAttribute('download')
  })

```

- [ ] **Step 2: Run it to see it fail**

Run (from `frontend/`): `npm test -- --run tests/devicesPage.test.tsx`
Expected: FAIL with `Unable to find an accessible element with the role "link" and name "Download the TV app (APK)"`.

- [ ] **Step 3: APK URLs**

Create `frontend/src/lib/apk.ts`:
```ts
// APKs baked into the frontend image by CI (.github/workflows/build-deploy.yml), served by nginx at /android/.
export const PHONE_APK_URL = '/android/family-archive-uploader.apk'
export const TV_APK_URL = '/android/family-archive-tv.apk'
```

- [ ] **Step 4: Locale keys**

In `frontend/src/locales/en.json`:
- after `"androidApp": "Download Android app",` add
  ```json
      "tvApp": "Download Android TV app",
  ```
- after `"connect": "Connect",` add
  ```json
      "tvApk": "Download the TV app (APK)",
      "tvApkHint": "Copy it to a USB stick and open it on the TV with a file manager to install.",
  ```

In `frontend/src/locales/ru.json`:
- after `"androidApp": "Скачать Android-приложение",` add
  ```json
      "tvApp": "Скачать приложение для Android TV",
  ```
- after `"connect": "Подключить",` add
  ```json
      "tvApk": "Скачать приложение для телевизора (APK)",
      "tvApkHint": "Скопируйте его на флешку и откройте на телевизоре в файловом менеджере, чтобы установить.",
  ```

- [ ] **Step 5: Devices page link**

In `frontend/src/routes/DevicesPage.tsx`, add the import after `import { mapErrorToI18n } from '@/i18n/errors'`:
```tsx
import { TV_APK_URL } from '@/lib/apk'
```
and directly after the pairing form's closing `</form>` (inside the same `<section>`) add:
```tsx
        <p className="text-xs text-ink-muted">
          <a href={TV_APK_URL} download className="text-accent underline">
            {t('devices.tvApk')}
          </a>{' '}
          — {t('devices.tvApkHint')}
        </p>
```

- [ ] **Step 6: Top bar icon**

In `frontend/src/components/layout/Topbar.tsx`:
- add `Tv` to the `lucide-react` import, so it ends with `Smartphone, MonitorSmartphone, Tv } from 'lucide-react'`;
- add `import { PHONE_APK_URL, TV_APK_URL } from '@/lib/apk'` after `import { downloadsApi } from '@/api/downloads'`;
- change the phone link's `href="/android/family-archive-uploader.apk"` to `href={PHONE_APK_URL}`;
- directly after that phone link's closing `</a>` add:
```tsx
        <a
          href={TV_APK_URL}
          download
          className="rounded p-2 text-ink-muted hover:bg-surface-muted"
          title={t('navigation.tvApp')}
        >
          <Tv size={18} />
        </a>
```

- [ ] **Step 7: Type-check and run all frontend tests**

Run (from `frontend/`): `npx tsc --noEmit -p . && npm test -- --run`
Expected: no tsc output, and vitest reports `Tests  14 passed (14)`.

- [ ] **Step 8: Commit**
```bash
cd .. && git add frontend && git commit -m "feat(web): TV app APK link in the top bar and on the Devices page

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 20: README

**Files:**
- Modify: `README.md`

- [ ] **Step 1: Phone APK paragraph mentions the TV APK**

In `README.md`, replace
```
`/android/family-archive-uploader.apk`. CI (`build-deploy.yml`) builds it on every push to `main`
(`versionCode` = run number) and bakes it into the frontend image. All builds are signed with the
```
with
```
`/android/family-archive-uploader.apk`. CI (`build-deploy.yml`) builds it and the TV APK on every push to
`main` (`versionCode` = run number) and bakes both into the frontend image. All builds are signed with the
```

- [ ] **Step 2: TV app section**

Replace everything from the line `### TV app (`android/tv`)` up to (not including) `## Devices and TV pairing` with:
````markdown
### TV app (`android/tv`)
A read-only viewer for Android TV ("Family Archive" in the TV launcher): browse folders and the newest
media with the remote, view photos, play videos, run slideshows and a photo frame.
See [design spec](./docs/superpowers/specs/2026-12-01-android-tv-viewer-design.md).
```bash
cd android
./gradlew :tv:testDebugUnitTest   # TV unit tests (all modules: ./gradlew testDebugUnitTest)
./gradlew :tv:installDebug        # install on a TV/emulator connected via adb
```
**Install without a cable:** the TV icon in the website's top bar (or the link under "Connect a TV" on the
**Devices** page) downloads `/android/family-archive-tv.apk`; copy it to a USB stick and open it on the TV
with a file manager (allow "Install unknown apps" for the file manager once). CI builds it together with
the phone APK, signed with the same key, so a newer APK installs over the old one. For development enable
Developer options → USB/network debugging and `adb connect <tv-ip>` before `installDebug`.

On first start the TV shows the server address (`https://archive.miveralta.ru`); press OK, then enter the
6-digit code under "Connect a TV" on the website's **Devices** page. Revoking the TV there sends it back
to the code screen.

Remote:
- **Grids** (Folders / Recent, chosen in the top bar, ▲ from the first row): D-pad moves, OK opens, Back goes
  up a folder (from Recent: back to Folders). "▶ Slideshow" in a folder's header starts a slideshow of its photos.
- **Viewer:** ◀ ▶ previous/next photo or video, OK toggles photo info or plays a video, ▼ starts the slideshow.
- **Video:** ◀ ▶ seek ±10 s, OK play/pause, Back exits. Videos resume where you stopped (positions are kept on
  the TV, removed once 95% was watched or after 180 days).
- **Slideshow:** a photo every 5 s, videos skipped; any key pauses, then ◀ ▶ step and OK resumes.
- **Photo frame** (top bar): random photos from the whole archive every 10 s with a cross-fade.

**Screensaver:** the photo frame is also a system screensaver. Choose it under Settings → Device Preferences →
Screen saver → "Family Archive photo frame". Some launchers (e.g. Xiaomi PatchWall) hide that menu; set it
with adb instead, then wait for the screensaver timeout:
```bash
adb shell settings put secure screensaver_components com.familyarchive.tv/.frame.PhotoFrameDream
adb shell settings put secure screensaver_enabled 1
```
````

- [ ] **Step 3: Commit**
```bash
git add README.md && git commit -m "docs: TV app usage, screensaver setup and APK install

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

---

### Task 21: Final verification and manual TV checklist

**Files:** none (verification only).

- [ ] **Step 1: Full Android check**

Run (from `android/`): `./gradlew -q testDebugUnitTest :app:assembleDebug :tv:assembleDebug; echo "exit=$?"`, then the count command.
Expected: `exit=0`, then `core 7`, `app 39`, `tv 48`. The tv count is 27 + 4 + 1 + 3 + 1 + 3 + 3 + 2 + 4 (Tasks 4–10). There are no Kotlin warnings for the new files.

- [ ] **Step 2: APK inspection**

Run: `$ANDROID_HOME/build-tools/35.0.0/aapt2 dump badging tv/build/outputs/apk/debug/tv-debug.apk | grep -E '^application:|leanback'`
Expected: `banner='res/drawable/tv_banner.xml'` and `leanback-launchable-activity: name='com.familyarchive.tv.ui.MainActivity'`.

- [ ] **Step 3: Frontend**

Run (from `frontend/`): `npx tsc --noEmit -p . && npm test -- --run`
Expected: `Tests  14 passed (14)`.

- [ ] **Step 4: Manual checklist on the Mi TV** (`adb connect <tv-ip>` and `./gradlew :tv:installDebug`, or install the CI APK)

- [ ] Folders → open a 4K HEVC video. It plays smoothly; ◀ ▶ seek ±10 s; OK pauses and resumes; the volume keys change the volume; Back returns to the viewer.
- [ ] Stop a video at about 1 min, leave, force-stop the app and reopen the video. A "Starting from …" toast appears and playback resumes there. Watch to ≥ 95%, reopen, and it starts at 0.
- [ ] Expired URL: pause a video for more than 6 h (or temporarily set `STREAM_URL_TTL` in `backend/app/api/v1/files.py` to 1 minute). Pressing OK continues after a short re-buffer, with no error.
- [ ] Unsupported codec (if a sample exists) shows "This video format isn't supported on this TV" and Back returns.
- [ ] In the viewer ◀ ▶ cross between photos and videos; OK on a video plays it; ▼ starts the slideshow.
- [ ] Slideshow: a photo every 5 s, videos skipped. Any key pauses; ◀ ▶ step while paused; OK resumes. Back reopens the viewer on the current photo.
- [ ] "▶ Slideshow" in a folder header starts with that folder's first photo.
- [ ] Recent: the newest items first. Scrolling down loads more (watch for the second `/media/recent?cursor=…` in the server log). Back returns to Folders.
- [ ] Photo frame: a random photo every 10 s with a cross-fade; it runs for 30+ min without going blank (the queue refills); the screen doesn't sleep.
- [ ] Screensaver: Settings → Device Preferences → Screen saver → "Family Archive photo frame" (or use the adb commands in the README). It starts after the timeout, and any key wakes the TV.
- [ ] The launcher shows the new banner.
- [ ] The website top bar has a TV icon and the Devices page has "Download the TV app (APK)". After deploy both download `family-archive-tv.apk`, and it installs over the previous build.

- [ ] **Step 5: Nothing to commit**

Run: `git status --short`
Expected: no output.

---

## Self-review

**Spec coverage (the Stage 3 section, the error table and the testing list):**
- **Video player** (Media3 ExoPlayer + `PlayerView`, ◀ ▶ ±10 s, OK play/pause, Back): Task 12, wired in Task 15. The 403 refresh-and-resume is covered by Tasks 5 and 6 (logic plus tests) and Task 12 (glue).
- **Resume** (`playback_positions(file_id, position_ms, duration_ms, updated_at)`, save every 10 s and on stop, "Starting from 12:34" toast, clear at ≥ 95% or at the end, prune after 180 days): the contract is in Task 3, the rules and tests in Task 4, the save, toast and end handling in Task 12, and the prune on start in Task 11.
- **Slideshow** (folder header button and the viewer's "Play", which is ▼ or ⏯; images only; 5 s; starts at the current item; any key pauses; Back exits; screen on): Tasks 7, 13 and 15.
- **Recent** (top-level entry, same grid, `/media/recent`, opens the same viewer/player): Tasks 2, 9, 11 (`TileGrid`), 14 and 15.
- **Photo frame** (random images from `/media/random`, 10 s, cross-fade, refill at 5 left, screen on): Tasks 2, 8, 14 and 15. The screensaver `DreamService`, including its feasibility and adb fallback, is Task 16, with the README in Task 20.
- **Launcher**: the reused adaptive icon is unchanged from Stage 2, and the final 320×180 banner is Task 17.
- **CI** (`:tv:assembleDebug`, same keystore, `versionCode` = run number, `/android/family-archive-tv.apk`): Task 18. The website links are Task 19 and the README is Task 20.
- **Full HD decode limit**: a single `fullHdRequest` in Task 11 is used by the viewer, slideshow, photo frame and preloads.
- **Error table rows touched by Stage 3:**
  - presigned URL expired gives one refresh, then resume (Tasks 5, 6, 12);
  - unsupported video codec shows `MSG_VIDEO_UNSUPPORTED` with Back working (Tasks 3, 6, 12);
  - image decode failure shows "Cannot show this file" (`FullHdImage`, Task 11), and the slideshow/frame keep going (Tasks 13, 14);
  - no network shows "No connection to the server" in the player and Retry in grids (unchanged `BrowserState` error UI, reused by Recent).
- **Testing list**: the resume repository (save, resume, 95%, prune) is Task 4, and "slideshow skips videos" is Task 7. The manual Mi TV items are in Task 21.

**Placeholder scan:** `grep -n "TBD\|TODO\|FIXME\|fill in\|similar to" docs/superpowers/plans/2026-12-01-tv-viewer-3-features.md` matches only this sentence. Every code step gives the complete file or an exact old → new replacement.

The only interim code is Task 11's `BrowseScreen`, which has the old signature and uses `TileGrid`. Task 15 replaces it with the final version.

**Build at every commit:** the code was implemented and verified before this plan was written. The intermediate states were compiled too: after Task 11 (original `TvRoot`/`PhotoViewerScreen` with the interim `BrowseScreen`), and after Tasks 12–14 on top of it. So each task's build step holds.

**Type consistency:** these names are the same in the contracts (Task 3), tests (Tasks 4–10) and UI (Tasks 11–16):
- `Section.{Folders,Recent}`;
- `Screen.{Grid(section), Viewer(items, index), Player(file), Slideshow(items, start), PhotoFrame}`;
- `PlaybackPositionDao.{upsert,get,delete,deleteUpdatedBefore}`;
- `PlaybackPositions.{save,resumeAt,clear,prune}`;
- `PlayerFailure.{RefreshUrl,Fatal(message)}`, `classifyPlayerError`, `httpStatusOf`;
- `StreamUrls(api, now).{forFile,invalidate}`;
- `SlideshowState.{from,next,previous,pause,resume,current}`;
- `PhotoFrame(api).next()`;
- `RecentFeed`/`RECENT`;
- `NavStack.{top,section,open,show,close(last)}`;
- `TileGrid(state, baseUrl, onTileFocused, onOpenFolder, onOpenMedia)`;
- `fullHdRequest`/`FullHdImage`/`CenteredMessage`;
- `PlayerScreen(graph, file, streamUrls, onClose)`;
- `SlideshowScreen(items, start, streamUrls, onClose)`;
- `RecentScreen(vm, baseUrl, onOpenMedia)`;
- `PhotoFrameScreen(api, streamUrls)`;
- `PhotoViewerScreen(streamUrls, baseUrl, items, startIndex, onPlay, onSlideshow, onClose)`;
- `BrowseScreen(vm, baseUrl, onOpenMedia, onSlideshow)`.

The API DTO `MediaPageDto(files, next_cursor)` matches the backend `MediaPage`.

**Expected test counts:**
- core 7 (5 + 2);
- app 39 (unchanged);
- tv 48 (27 + 4 positions + 1 stream URLs + 3 player errors + 1 duration + 3 slideshow + 3 photo frame + 2 recent + 4 nav);
- frontend 14 (13 + 1).
