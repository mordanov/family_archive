# Android TV Viewer — Plan 2: TV Walking Skeleton

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A TV app that pairs with the archive by a 6-digit code, browses the folder tree with the remote and shows photos full-screen — plus a shared `:core` module extracted from the phone app.

**Architecture:** `ArchiveApi`, its DTOs, `ApiFactory`, `TokenStore` and `normalizeServerUrl` move unchanged (only the package) from `:app` to a new Android library `:core` (`com.familyarchive.core.{api,auth}`), which also gains the TV endpoints (pairing create/poll, `cursor` on folder children, stream-url). The new `:tv` app (`com.familyarchive.tv`) keeps its logic in plain Kotlin classes that are unit-tested on the JVM with MockWebServer — `SessionManager` (signed-in/out), `ArchiveAuthInterceptor` (Bearer only for the archive host, 401 → sign out), `PairingFlow`, `Browser`, `ViewerState`, `StreamUrls` — with thin ViewModels and Compose-for-TV screens on top.

**Tech Stack:** Kotlin 2.1, AGP 8.7.3, Jetpack Compose (BOM 2024.12.01) + `androidx.tv:tv-material` 1.0.0, Lifecycle ViewModel Compose 2.8.7, Coil 2.7.0 (OkHttp 4), Retrofit 2.11 + kotlinx.serialization, JUnit 4, OkHttp MockWebServer, kotlinx-coroutines-test.

**Spec:** `docs/superpowers/specs/2026-12-01-android-tv-viewer-design.md` (section "Stage 2 — TV app walking skeleton").

**Roadmap:** Plan 1 — backend + web (done). Plan 3 — TV features: video player with resume, slideshow, Recent, Photo frame, final banner, CI publishing of the TV APK.

**Assumptions (verified against the code):**
- `POST /api/v1/auth/pairings` (no auth) takes `{device_name, device_kind}` and returns **201** `{pairing_id (uuid), code, poll_secret, expires_at, poll_interval: 3}` (`backend/app/api/v1/auth.py:113-125`, `backend/app/schemas/__init__.py:255-266`).
- `POST /api/v1/auth/pairings/{id}/poll` takes `{poll_secret}`; returns **202** `{"status":"pending"}`, **200** `{token, device_token_id}` once, **410** expired/used, **404** wrong id/secret (`auth.py:128-149`).
- `GET /api/v1/folders/{id}/children` returns `FolderListing {folders: FolderOut[], files: FileOut[], next_cursor: str|null}` but **does not page**: it ignores `cursor` and always returns every child with `next_cursor = null` (`backend/app/api/v1/folders.py:39-47`, `schemas/__init__.py:82-85`). Folders and files are each ordered by `lower(name)`; deleted files are excluded (`repositories/folders.py:28`, `repositories/files.py:25-32`).
- `FileOut` = `{id, uuid, folder_id, name, size_bytes, content_type, has_thumbnail, has_poster, created_at, updated_at, tags}` (`schemas/__init__.py:63-74`). Datetimes are ISO-8601 with an offset (`Z`).
- `GET /api/v1/files/{id}/stream-url` returns `{url, expires_at}` (presigned S3 GET, 6 h), 415 for non-media (`backend/app/api/v1/files.py:39-49`).
- `GET /api/v1/files/{id}/thumbnail?size=256` (WebP; `size` must be 256) and `GET /api/v1/files/{id}/poster` (JPEG, only when `has_poster`) accept Bearer auth (`backend/app/api/v1/previews.py:29-62`).
- Every Bearer endpoint returns 401 for a revoked/unknown token (`backend/app/auth/dependencies.py:34`). Root folder id is `1` (`backend/app/repositories/folders.py:10`).
- `ApiFactory.create(baseUrl, tokenProvider)` adds `Authorization: Bearer` to **every** request and uses `Json { ignoreUnknownKeys = true }` (`android/app/src/main/java/com/familyarchive/uploader/api/ApiFactory.kt`). Presigned S3 URLs must not get that header (S3 rejects a second auth mechanism), so the TV uses its own host-scoped OkHttp client via a new `ApiFactory.create(baseUrl, client)` overload.
- Only these `:app` files reference the classes being moved: `AppGraph.kt`, `auth/AuthRepository.kt` (same package — uses `TokenStore` and defines `normalizeServerUrl`), `ui/Pickers.kt`, `upload/Uploader.kt`; tests `auth/AuthRepositoryTest.kt`, `auth/InMemoryTokenStore.kt`, `upload/UploadWorkerTest.kt`, `upload/UploaderTest.kt` (checked with `grep -rn` over `android/app/src`).
- `:app` currently has 40 JVM tests (3 + 4 + 3 + 2 + 6 + 14 + 8 `@Test`s); one (`normalizeServerUrlVariants`) moves to `:core`.
- The phone app signs with the committed `android/app/debug.keystore` (password `android`, alias `androiddebugkey`) and reads `versionCode` from the `VERSION_CODE` env var (`android/app/build.gradle.kts`).
- CI `.github/workflows/tests.yml` job `android-tests` runs `./gradlew testDebugUnitTest --no-daemon` from `android/` — a root-level task name, so it already runs the tests of **every** module (`:core`, `:app`, `:tv`). **No workflow change is needed in Stage 2.** `build-deploy.yml` assembles only `:app`; publishing the TV APK is Stage 3.
- `android/.gitignore` ignores `build/` at any depth, so `core/build` and `tv/build` are ignored.
- Build tools 35.0.0 are installed (`$ANDROID_HOME/build-tools/35.0.0/aapt2`) — used to check the TV manifest.
- `androidx.tv:tv-material:1.0.0` (depends on Compose 1.6.8, resolved up to the BOM's 1.7.x) and `io.coil-kt:coil-compose:2.7.0` exist on Google Maven / Maven Central (checked with `curl` against the metadata).

**Decisions / spec ambiguities resolved in this plan:**
1. **Paging.** The client implements the cursor contract (`listChildren(id, cursor)`, append the next page when a tile within 10 of the end gets focus), but today's server returns the whole folder in one response, so the next page is never requested. No backend change in Stage 2; when the server starts paging, the TV works unchanged.
2. **Package rename on extraction.** Moved classes go to `com.familyarchive.core.api` / `com.familyarchive.core.auth`; only `package`/`import` lines change. `normalizeServerUrl` moves from `AuthRepository.kt` to `core/.../auth/ServerUrl.kt`. `AuthRepository` (password login) is phone-only and stays in `:app`.
3. **DTO growth is additive.** `FileDto` gains defaulted `content_type`, `has_thumbnail`, `has_poster`, `created_at`; `FolderListingDto` gains `next_cursor`. The phone only decodes these, so behaviour is unchanged.
4. **Poll result.** `pollPairing` returns `retrofit2.Response<PairingPollResultDto>` because 202 and 410 are normal outcomes, not errors. `PairingPollResultDto` has nullable fields so the 202 body `{"status":"pending"}` decodes.
5. **`/media/recent` and `/media/random` are not added to `ArchiveApi` yet** (YAGNI) — Stage 3 adds them together with Recent and Photo frame.
6. **UI toolkit.** `androidx.tv:tv-material` 1.0.0 for `Card`/`Button`/`Text`/theme (focus scale + border for free) with the `androidx.compose.foundation` `LazyVerticalGrid` (the TV-specific lazy grids are deprecated). The server address field is a `BasicTextField` (tv-material has no text field).
7. **Images.** Coil 2.7.0 on the same OkHttp client as Retrofit (Coil 3 would need a separate network module). Thumbnails come from `files/{id}/thumbnail?size=256`; the viewer loads the presigned `stream-url` with `size(1920, 1080)` and `Precision.INEXACT`, so originals are never decoded at full resolution.
8. **Auth on the wire.** One OkHttp client: Bearer is added only when the request has the same scheme/host/port as the stored server URL. A 401 from the archive while the request's token is still the stored one → `SessionManager.signOut()` (clears `TokenStore`; the UI returns to pairing). A 401 for an older token (the TV re-paired meanwhile) is ignored. Thumbnails go through the same client, so any request notices a revoked token.
9. **Breadcrumbs** are the client-side navigation stack (root named "Home", like the backend's breadcrumb), display-only (not focusable). Back pops one level; at the root Back exits the app.
10. **Viewer scope.** ◀ ▶ move through the already-loaded images and videos of the folder without wrap-around; OK toggles the info overlay (name, date, size, `n / N`). Videos show their poster (or thumbnail) with "Video playback comes in the next update" — the player is Stage 3. Back returns to the grid and focuses the last viewed tile.
11. **Testing.** Logic lives in plain classes tested with MockWebServer + `runTest` (virtual time skips the 3 s poll delays). ViewModels only launch coroutines and are not unit-tested; Compose UI is verified by building plus the manual TV check (Task 13). No Robolectric in `:tv`.
12. **The acceptance test is written last** (Task 9) because a test that does not compile would block every other `:tv` test. It covers pair → poll → token → list root → open first image (stream-url requested), and revoke → back to pairing.
13. **Launcher.** Icons are copied from `:app`. `android:banner` (required for the leanback launcher) is a temporary `layer-list` built from the launcher drawables; Stage 3 replaces it with the 320×180 artwork.
14. **Versioning/signing.** `:tv` uses the same `VERSION_CODE` env var and the committed `../app/debug.keystore`; `versionName = "0.1.<versionCode>"`. The device name sent when pairing is `Build.MODEL` (fallback "Android TV").
15. **Errors.** `IOException` → "No connection to the server", `HttpException` → "Server error (HTTP n)", a malformed server address (`IllegalArgumentException` from Retrofit) → "Invalid server address". The browser shows the message full-screen with a focused Retry button; pairing errors show the same panel (Retry requests a new code; Back returns to the server address form).

---

## Commands

All Android commands run from `android/` after:
```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
```
- Full check: `./gradlew -q testDebugUnitTest :app:assembleDebug :tv:assembleDebug; echo "exit=$?"` — success prints only `exit=0`.
- One module's tests: `./gradlew :core:testDebugUnitTest` / `./gradlew :tv:testDebugUnitTest` (add `--tests 'com.familyarchive.tv.pairing.PairingFlowTest'` to narrow) — success ends with `BUILD SUCCESSFUL`.
- Count a module's tests after a run: `grep -ho ' tests="[0-9]*"' <module>/build/test-results/testDebugUnitTest/*.xml | grep -o '[0-9]*' | paste -sd+ - | bc`
- Commits run from the repo root on branch `feat/tv-app` and end with the trailer
  `Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>`.

## File Structure

Build (`android/`):
- `settings.gradle.kts` — include `:core`, `:tv`.
- `build.gradle.kts` — declare the `com.android.library` plugin.
- `gradle/libs.versions.toml` — `android-library` plugin; `tv-material`, `coil-compose`, `compose-foundation`, `compose-material-icons-core`, `lifecycle-viewmodel-compose`.
- `app/build.gradle.kts` — `implementation(project(":core"))`.

`:core` (new Android library, `android/core/`):
- `build.gradle.kts`.
- `src/main/java/com/familyarchive/core/api/ArchiveApi.kt` — moved; + `createPairing`, `pollPairing`, `streamUrl`, `cursor` on `listChildren`.
- `src/main/java/com/familyarchive/core/api/ApiModels.kt` — moved; + pairing/stream-url DTOs, media fields on `FileDto`, `next_cursor`.
- `src/main/java/com/familyarchive/core/api/ApiFactory.kt` — moved; + `create(baseUrl, client)`.
- `src/main/java/com/familyarchive/core/auth/TokenStore.kt` — moved unchanged.
- `src/main/java/com/familyarchive/core/auth/ServerUrl.kt` — `normalizeServerUrl` (moved out of `AuthRepository.kt`).
- `src/test/java/com/familyarchive/core/auth/NormalizeServerUrlTest.kt` — moved test.
- `src/test/java/com/familyarchive/core/api/TvEndpointsTest.kt` — boundary test for the TV endpoints.

`:app` (only `import`s change): `AppGraph.kt`, `auth/AuthRepository.kt`, `ui/Pickers.kt`, `upload/Uploader.kt`; tests `AuthRepositoryTest.kt`, `InMemoryTokenStore.kt`, `UploadWorkerTest.kt`, `UploaderTest.kt`.

`:tv` (new app, `android/tv/`):
- `build.gradle.kts`; `src/main/AndroidManifest.xml`; `src/debug/AndroidManifest.xml` + `src/debug/res/xml/network_security_config.xml` (cleartext to localhost/10.0.2.2 for emulator testing, as in `:app`).
- `src/main/res/` — launcher drawables + `mipmap-anydpi-v26` copied from `:app`; `drawable/tv_banner.xml`.
- `src/main/java/com/familyarchive/tv/`
  - `TvApp.kt` — `Application` + Coil `ImageLoaderFactory`. `TvGraph.kt` — wiring (token store, OkHttp, `SessionManager`, Coil loader, `PairingFlow` factory).
  - `auth/AuthState.kt` — `AuthState`, `Session` (contract). `auth/SessionManager.kt` — signed-in/out state.
  - `net/TvHttp.kt` — `tvHttpClient`, `ArchiveAuthInterceptor`. `net/Errors.kt` — `errorMessage`.
  - `pairing/PairingState.kt` (contract), `pairing/PairingFlow.kt`, `pairing/PairingViewModel.kt`, `pairing/PairingScreen.kt`.
  - `browse/BrowserState.kt` (contract + tile keys + media type helpers), `browse/Browser.kt`, `browse/MediaUrls.kt`, `browse/BrowseViewModel.kt`, `browse/BrowseScreen.kt`.
  - `viewer/ViewerState.kt`, `viewer/StreamUrls.kt`, `viewer/InfoFormat.kt`, `viewer/PhotoViewerScreen.kt`.
  - `ui/Theme.kt` — dark TV theme (`TvTheme`). `ui/MainActivity.kt` — sets `TvTheme { TvRoot }`. `ui/TvRoot.kt` — pairing ↔ browse ↔ viewer switching. `ui/ErrorPanel.kt`.
- `src/test/java/com/familyarchive/tv/`
  - `TestData.kt` — `FakeTokenStore`, JSON builders, `jsonResponse`, `file()`.
  - `net/ArchiveAuthInterceptorTest.kt`, `auth/SessionManagerTest.kt`, `pairing/PairingFlowTest.kt`, `browse/BrowserTest.kt`, `viewer/ViewerStateTest.kt`, `viewer/StreamUrlsTest.kt`, `viewer/InfoFormatTest.kt`, `SkeletonAcceptanceTest.kt`.

Docs: `README.md` (TV section).

---

### Task 1: Extract `:core` from `:app` (no behaviour change)

**Files:**
- Modify: `android/gradle/libs.versions.toml`, `android/build.gradle.kts`, `android/settings.gradle.kts`, `android/app/build.gradle.kts`
- Create: `android/core/build.gradle.kts`, `android/core/src/main/java/com/familyarchive/core/auth/ServerUrl.kt`
- Move (`git mv`): `app/.../uploader/api/{ApiFactory,ApiModels,ArchiveApi}.kt` → `core/.../core/api/`; `app/.../uploader/auth/TokenStore.kt` → `core/.../core/auth/`
- Modify imports: `app/.../AppGraph.kt`, `app/.../auth/AuthRepository.kt`, `app/.../ui/Pickers.kt`, `app/.../upload/Uploader.kt`, `app/src/test/.../auth/AuthRepositoryTest.kt`, `app/src/test/.../auth/InMemoryTokenStore.kt`, `app/src/test/.../upload/UploadWorkerTest.kt`, `app/src/test/.../upload/UploaderTest.kt`
- Test: `android/core/src/test/java/com/familyarchive/core/auth/NormalizeServerUrlTest.kt` (moved out of `AuthRepositoryTest`)

This is a pure refactor: the existing phone tests are the safety net. All commands in this task run from `android/` with the environment from **Commands**.

- [ ] **Step 1: Record the green baseline**

Run: `./gradlew -q testDebugUnitTest :app:assembleDebug; echo "exit=$?"`
Expected: `exit=0`. Then
`grep -ho ' tests="[0-9]*"' app/build/test-results/testDebugUnitTest/*.xml | grep -o '[0-9]*' | paste -sd+ - | bc`
Expected: `40`.

- [ ] **Step 2: Declare the Android library plugin**

In `android/gradle/libs.versions.toml`, in `[plugins]`, add after the `android-application` line:

```toml
android-library = { id = "com.android.library", version.ref = "agp" }
```

In `android/build.gradle.kts`, add after `alias(libs.plugins.android.application) apply false`:

```kotlin
    alias(libs.plugins.android.library) apply false
```

- [ ] **Step 3: Create the `:core` module build file**

Create `android/core/build.gradle.kts`:

```kotlin
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.familyarchive.core"
    compileSdk = 35

    defaultConfig { minSdk = 28 }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // Exposed: ArchiveApi's signatures use Retrofit/OkHttp types and the DTOs are @Serializable.
    api(libs.retrofit)
    api(libs.okhttp)
    api(libs.serialization.json)
    implementation(libs.retrofit.kotlinx)
    implementation(libs.security.crypto)

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.coroutines.test)
}
```

Replace the last line of `android/settings.gradle.kts` (`include(":app")`) with:

```kotlin
include(":app", ":core")
```

In `android/app/build.gradle.kts`, add as the first line inside `dependencies {`:

```kotlin
    implementation(project(":core"))
```

- [ ] **Step 4: Move the files with history**

```bash
mkdir -p core/src/main/java/com/familyarchive/core/api core/src/main/java/com/familyarchive/core/auth \
         core/src/test/java/com/familyarchive/core/auth
git mv app/src/main/java/com/familyarchive/uploader/api/ApiFactory.kt core/src/main/java/com/familyarchive/core/api/ApiFactory.kt
git mv app/src/main/java/com/familyarchive/uploader/api/ApiModels.kt  core/src/main/java/com/familyarchive/core/api/ApiModels.kt
git mv app/src/main/java/com/familyarchive/uploader/api/ArchiveApi.kt core/src/main/java/com/familyarchive/core/api/ArchiveApi.kt
git mv app/src/main/java/com/familyarchive/uploader/auth/TokenStore.kt core/src/main/java/com/familyarchive/core/auth/TokenStore.kt
sed -i '' 's/^package com\.familyarchive\.uploader\.api$/package com.familyarchive.core.api/' core/src/main/java/com/familyarchive/core/api/*.kt
sed -i '' 's/^package com\.familyarchive\.uploader\.auth$/package com.familyarchive.core.auth/' core/src/main/java/com/familyarchive/core/auth/TokenStore.kt
```

Check: `head -1 core/src/main/java/com/familyarchive/core/*/*.kt`
Expected: `package com.familyarchive.core.api` (×3) and `package com.familyarchive.core.auth` (×1).

- [ ] **Step 5: Move `normalizeServerUrl` into `:core`**

Create `android/core/src/main/java/com/familyarchive/core/auth/ServerUrl.kt`:

```kotlin
package com.familyarchive.core.auth

/** `https://host[/]` or `https://host/api/v1[/]` → `https://host/api/v1/` (the Retrofit base URL). */
fun normalizeServerUrl(input: String): String {
    val trimmed = input.trim().trimEnd('/')
    val withApi = if (trimmed.endsWith("/api/v1")) trimmed else "$trimmed/api/v1"
    return "$withApi/"
}
```

Replace the whole content of `android/app/src/main/java/com/familyarchive/uploader/auth/AuthRepository.kt` with:

```kotlin
package com.familyarchive.uploader.auth

import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.core.api.DeviceTokenCreateDto
import com.familyarchive.core.auth.TokenStore
import com.familyarchive.core.auth.normalizeServerUrl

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
```

- [ ] **Step 6: Point the remaining `:app` imports at `:core`**

```bash
grep -rl 'com\.familyarchive\.uploader\.api\.' app/src | xargs sed -i '' 's/com\.familyarchive\.uploader\.api\./com.familyarchive.core.api./g'
sed -i '' -e 's/^import com\.familyarchive\.uploader\.auth\.EncryptedTokenStore$/import com.familyarchive.core.auth.EncryptedTokenStore/' \
          -e 's/^import com\.familyarchive\.uploader\.auth\.TokenStore$/import com.familyarchive.core.auth.TokenStore/' \
          app/src/main/java/com/familyarchive/uploader/AppGraph.kt
```

Replace the whole content of `android/app/src/test/java/com/familyarchive/uploader/auth/InMemoryTokenStore.kt` with:

```kotlin
package com.familyarchive.uploader.auth

import com.familyarchive.core.auth.TokenStore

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

Check: `grep -rn 'uploader\.api\|uploader\.auth\.\(Encrypted\)\?TokenStore' app/src`
Expected: no output.

- [ ] **Step 7: Move the `normalizeServerUrl` test**

Create `android/core/src/test/java/com/familyarchive/core/auth/NormalizeServerUrlTest.kt`:

```kotlin
package com.familyarchive.core.auth

import org.junit.Assert.assertEquals
import org.junit.Test

class NormalizeServerUrlTest {
    @Test
    fun normalizeServerUrlVariants() {
        assertEquals("https://a.example/api/v1/", normalizeServerUrl(" https://a.example "))
        assertEquals("https://a.example/api/v1/", normalizeServerUrl("https://a.example/"))
        assertEquals("https://a.example/api/v1/", normalizeServerUrl("https://a.example/api/v1"))
        assertEquals("https://a.example/api/v1/", normalizeServerUrl("https://a.example/api/v1/"))
    }
}
```

Replace the whole content of `android/app/src/test/java/com/familyarchive/uploader/auth/AuthRepositoryTest.kt` with (the same two remaining tests; the normalize test is gone):

```kotlin
package com.familyarchive.uploader.auth

import com.familyarchive.core.api.ApiFactory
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
}
```

- [ ] **Step 8: Verify everything is still green**

Run: `./gradlew -q testDebugUnitTest :app:assembleDebug; echo "exit=$?"`
Expected: `exit=0`.
Then the counts:
`grep -ho ' tests="[0-9]*"' app/build/test-results/testDebugUnitTest/*.xml | grep -o '[0-9]*' | paste -sd+ - | bc` → `39`
`grep -ho ' tests="[0-9]*"' core/build/test-results/testDebugUnitTest/*.xml | grep -o '[0-9]*' | paste -sd+ - | bc` → `1`

If compilation fails with `Unresolved reference`, a reference to a moved class was missed: `grep -rn 'TokenStore\|ArchiveApi\|ApiFactory\|normalizeServerUrl\|Dto\b' app/src` and add the `com.familyarchive.core.*` import.

- [ ] **Step 9: Commit**

```bash
cd .. && git add android && git commit -m "refactor(android): extract :core module (API client, token store) from :app

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

### Task 2: `:core` contract — TV endpoints and DTOs

**Files:**
- Modify: `android/core/src/main/java/com/familyarchive/core/api/ApiModels.kt` (`FileDto`, `FolderListingDto`; append pairing/stream DTOs)
- Modify: `android/core/src/main/java/com/familyarchive/core/api/ArchiveApi.kt` (whole file shown)
- Modify: `android/core/src/main/java/com/familyarchive/core/api/ApiFactory.kt` (whole file shown)
- Test: `android/core/src/test/java/com/familyarchive/core/api/TvEndpointsTest.kt`

- [ ] **Step 1: Write the failing boundary test**

Create `android/core/src/test/java/com/familyarchive/core/api/TvEndpointsTest.kt`:

```kotlin
package com.familyarchive.core.api

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TvEndpointsTest {
    private val server = MockWebServer()
    private lateinit var api: ArchiveApi

    @Before fun setUp() {
        server.start()
        api = ApiFactory.create(server.url("/api/v1/").toString(), OkHttpClient())
    }

    @After fun tearDown() { server.shutdown() }

    private fun json(body: String, code: Int = 200) =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    @Test
    fun createPairingSendsNameAndTvKind() = runTest {
        server.enqueue(json(
            """{"pairing_id":"7d1c0a52-1111-4c4c-9a9a-000000000001","code":"482913","poll_secret":"s3cr3t",""" +
                """"expires_at":"2026-12-01T10:10:00.123456Z","poll_interval":3}""",
            201,
        ))

        val created = api.createPairing(PairingCreateDto("Mi TV", DEVICE_KIND_TV))

        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/v1/auth/pairings", req.path)
        assertEquals("""{"device_name":"Mi TV","device_kind":"tv"}""", req.body.readUtf8())
        assertNull(req.getHeader("Authorization"))
        assertEquals("7d1c0a52-1111-4c4c-9a9a-000000000001", created.pairingId)
        assertEquals("482913", created.code)
        assertEquals("s3cr3t", created.pollSecret)
        assertEquals("2026-12-01T10:10:00.123456Z", created.expiresAt)
        assertEquals(3, created.pollInterval)
    }

    @Test
    fun pollPairingExposesPendingTokenAndGone() = runTest {
        server.enqueue(json("""{"status":"pending"}""", 202))
        server.enqueue(json("""{"token":"tv-token","device_token_id":7}"""))
        server.enqueue(json("""{"detail":"Pairing expired or already used"}""", 410))

        val pending = api.pollPairing("p1", PairingPollDto("s3cr3t"))
        val confirmed = api.pollPairing("p1", PairingPollDto("s3cr3t"))
        val gone = api.pollPairing("p1", PairingPollDto("s3cr3t"))

        assertEquals(202, pending.code())
        assertNull(pending.body()?.token)
        assertEquals(200, confirmed.code())
        assertEquals("tv-token", confirmed.body()?.token)
        assertEquals(7L, confirmed.body()?.deviceTokenId)
        assertEquals(410, gone.code())
        val req = server.takeRequest()
        assertEquals("/api/v1/auth/pairings/p1/poll", req.path)
        assertEquals("""{"poll_secret":"s3cr3t"}""", req.body.readUtf8())
    }

    @Test
    fun listChildrenSendsCursorAndReadsMediaFields() = runTest {
        val file = """{"id":11,"uuid":"00000000-0000-0000-0000-000000000011","folder_id":1,"name":"beach.jpg",""" +
            """"size_bytes":2048,"content_type":"image/jpeg","has_thumbnail":true,"has_poster":false,""" +
            """"created_at":"2026-01-02T03:04:05Z","updated_at":"2026-01-02T03:04:05Z","tags":[]}"""
        server.enqueue(json("""{"folders":[],"files":[$file],"next_cursor":"c2"}"""))
        server.enqueue(json("""{"folders":[],"files":[]}"""))

        val first = api.listChildren(1)
        val second = api.listChildren(1, cursor = "c2")

        assertEquals("/api/v1/folders/1/children", server.takeRequest().path)
        assertEquals("/api/v1/folders/1/children?cursor=c2", server.takeRequest().path)
        assertEquals("c2", first.nextCursor)
        assertNull(second.nextCursor)
        val beach = first.files.single()
        assertEquals("image/jpeg", beach.contentType)
        assertTrue(beach.hasThumbnail)
        assertFalse(beach.hasPoster)
        assertEquals("2026-01-02T03:04:05Z", beach.createdAt)
    }

    @Test
    fun streamUrlReturnsPresignedUrl() = runTest {
        server.enqueue(json("""{"url":"https://s3.example/b/k?X-Amz-Signature=abc","expires_at":"2026-12-01T16:00:00Z"}"""))

        val stream = api.streamUrl(11)

        assertEquals("/api/v1/files/11/stream-url", server.takeRequest().path)
        assertEquals("https://s3.example/b/k?X-Amz-Signature=abc", stream.url)
        assertEquals("2026-12-01T16:00:00Z", stream.expiresAt)
    }
}
```

- [ ] **Step 2: Run it to verify it fails**

Run: `./gradlew :core:testDebugUnitTest --tests 'com.familyarchive.core.api.TvEndpointsTest'`
Expected: FAIL — compilation errors such as `Unresolved reference 'createPairing'`, `Unresolved reference 'PairingCreateDto'`, and `None of the following candidates is applicable` for `ApiFactory.create(String, OkHttpClient)`.

- [ ] **Step 3: Extend the DTOs**

In `android/core/src/main/java/com/familyarchive/core/api/ApiModels.kt`, replace the `FileDto` class with:

```kotlin
@Serializable
data class FileDto(
    val id: Long,
    @SerialName("folder_id") val folderId: Long,
    val name: String,
    @SerialName("size_bytes") val sizeBytes: Long,
    // Defaults keep older/partial payloads decodable; the server always sends them (FileOut).
    @SerialName("content_type") val contentType: String = "",
    @SerialName("has_thumbnail") val hasThumbnail: Boolean = false,
    @SerialName("has_poster") val hasPoster: Boolean = false,
    @SerialName("created_at") val createdAt: String? = null,
)
```

Replace the `FolderListingDto` class with:

```kotlin
@Serializable
data class FolderListingDto(
    val folders: List<FolderDto>,
    val files: List<FileDto>,
    @SerialName("next_cursor") val nextCursor: String? = null,
)
```

Append to the end of the file:

```kotlin
const val DEVICE_KIND_TV = "tv"

@Serializable
data class PairingCreateDto(
    @SerialName("device_name") val deviceName: String,
    @SerialName("device_kind") val deviceKind: String,
)

@Serializable
data class PairingCreatedDto(
    @SerialName("pairing_id") val pairingId: String,
    val code: String,
    @SerialName("poll_secret") val pollSecret: String,
    @SerialName("expires_at") val expiresAt: String,
    @SerialName("poll_interval") val pollInterval: Int = 3,
)

@Serializable
data class PairingPollDto(@SerialName("poll_secret") val pollSecret: String)

/** 200 carries the token; 202 (`{"status":"pending"}`) decodes with both fields null. */
@Serializable
data class PairingPollResultDto(
    val token: String? = null,
    @SerialName("device_token_id") val deviceTokenId: Long? = null,
)

@Serializable
data class StreamUrlDto(val url: String, @SerialName("expires_at") val expiresAt: String)
```

- [ ] **Step 4: Add the endpoints**

Replace the whole content of `android/core/src/main/java/com/familyarchive/core/api/ArchiveApi.kt` with:

```kotlin
package com.familyarchive.core.api

import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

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

    /** [cursor] = the previous page's `next_cursor`; null for the first page (Retrofit then omits it). */
    @GET("folders/{id}/children")
    suspend fun listChildren(@Path("id") folderId: Long, @Query("cursor") cursor: String? = null): FolderListingDto

    @POST("folders")
    suspend fun createFolder(@Body body: FolderCreateDto): FolderDto

    @POST("auth/pairings")
    suspend fun createPairing(@Body body: PairingCreateDto): PairingCreatedDto

    /** Not converted to an exception: 200 = token, 202 = pending, 410 = expired/used, 404 = unknown. */
    @POST("auth/pairings/{id}/poll")
    suspend fun pollPairing(@Path("id") pairingId: String, @Body body: PairingPollDto): Response<PairingPollResultDto>

    @GET("files/{id}/stream-url")
    suspend fun streamUrl(@Path("id") fileId: Long): StreamUrlDto
}
```

- [ ] **Step 5: Let callers bring their own OkHttp client**

Replace the whole content of `android/core/src/main/java/com/familyarchive/core/api/ApiFactory.kt` with:

```kotlin
package com.familyarchive.core.api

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
        return create(baseUrl, client)
    }

    /** For callers that manage auth themselves (the TV adds the token only for the archive host). */
    fun create(baseUrl: String, client: OkHttpClient): ArchiveApi =
        Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(ArchiveApi::class.java)
}
```

- [ ] **Step 6: Run the test to verify it passes**

Run: `./gradlew :core:testDebugUnitTest --tests 'com.familyarchive.core.api.TvEndpointsTest'`
Expected: `BUILD SUCCESSFUL` (4 tests).

- [ ] **Step 7: Verify the phone app is unaffected**

Run: `./gradlew -q testDebugUnitTest :app:assembleDebug; echo "exit=$?"`
Expected: `exit=0` (`:app` still 39 tests; `ui/Pickers.kt` keeps calling `api.listChildren(current.id)` thanks to the default `cursor`).

- [ ] **Step 8: Commit**

```bash
cd .. && git add android/core && git commit -m "feat(core): pairing, stream-url and paged folder listing in ArchiveApi

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

### Task 3: `:tv` app scaffold (module, manifest, launcher, theme)

**Files:**
- Modify: `android/gradle/libs.versions.toml`, `android/settings.gradle.kts`
- Create: `android/tv/build.gradle.kts`, `android/tv/src/main/AndroidManifest.xml`, `android/tv/src/debug/AndroidManifest.xml`, `android/tv/src/debug/res/xml/network_security_config.xml`
- Create (copied): `android/tv/src/main/res/drawable/ic_launcher_{background,foreground,monochrome}.xml`, `android/tv/src/main/res/mipmap-anydpi-v26/ic_launcher{,_round}.xml`
- Create: `android/tv/src/main/res/drawable/tv_banner.xml`
- Create: `android/tv/src/main/java/com/familyarchive/tv/TvApp.kt`, `.../tv/ui/Theme.kt`, `.../tv/ui/MainActivity.kt`

No unit test: the check is that the APK builds and its manifest is launchable from the TV launcher (verified with `aapt2`).

- [ ] **Step 1: Add the TV libraries to the version catalog**

In `android/gradle/libs.versions.toml`, add to `[versions]` (after `androidxTestCore`):

```toml
tvMaterial = "1.0.0"
coil = "2.7.0"
```

Add to `[libraries]` (after `compose-ui`):

```toml
compose-foundation = { group = "androidx.compose.foundation", name = "foundation" }
compose-material-icons-core = { group = "androidx.compose.material", name = "material-icons-core" }
tv-material = { group = "androidx.tv", name = "tv-material", version.ref = "tvMaterial" }
coil-compose = { group = "io.coil-kt", name = "coil-compose", version.ref = "coil" }
lifecycle-viewmodel-compose = { group = "androidx.lifecycle", name = "lifecycle-viewmodel-compose", version.ref = "lifecycle" }
```

In `android/settings.gradle.kts`, replace `include(":app", ":core")` with:

```kotlin
include(":app", ":core", ":tv")
```

- [ ] **Step 2: Create the module build file**

Create `android/tv/build.gradle.kts`:

```kotlin
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.familyarchive.tv"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.familyarchive.tv"
        minSdk = 28
        targetSdk = 35
        // Same scheme as :app — CI passes the run number so each published APK installs as an update.
        versionCode = System.getenv("VERSION_CODE")?.toIntOrNull() ?: 1
        versionName = "0.1.${versionCode}"
    }

    signingConfigs {
        // The phone app's committed key (not a secret): every TV build has the same signature,
        // so a newer APK installs over the old one.
        getByName("debug") {
            storeFile = file("../app/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(project(":core"))

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material.icons.core)
    implementation(libs.tv.material)
    implementation(libs.activity.compose)
    implementation(libs.core.ktx)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.coil.compose)

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.coroutines.test)
}
```

- [ ] **Step 3: Create the manifests**

Create `android/tv/src/main/AndroidManifest.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">

    <uses-permission android:name="android.permission.INTERNET" />

    <!-- TV only: the leanback launcher lists the app; no touchscreen on a TV. -->
    <uses-feature android:name="android.software.leanback" android:required="true" />
    <uses-feature android:name="android.hardware.touchscreen" android:required="false" />

    <application
        android:name=".TvApp"
        android:label="Family Archive"
        android:icon="@mipmap/ic_launcher"
        android:roundIcon="@mipmap/ic_launcher_round"
        android:banner="@drawable/tv_banner"
        android:allowBackup="false"
        android:theme="@android:style/Theme.Material.NoActionBar">

        <activity android:name=".ui.MainActivity" android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LEANBACK_LAUNCHER" />
            </intent-filter>
        </activity>
    </application>
</manifest>
```

Create `android/tv/src/debug/AndroidManifest.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <application android:networkSecurityConfig="@xml/network_security_config" />
</manifest>
```

Create `android/tv/src/debug/res/xml/network_security_config.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<network-security-config>
    <domain-config cleartextTrafficPermitted="true">
        <domain includeSubdomains="false">localhost</domain>
        <domain includeSubdomains="false">10.0.2.2</domain>
    </domain-config>
</network-security-config>
```

- [ ] **Step 4: Copy the launcher icon and add a temporary banner**

From `android/`:

```bash
mkdir -p tv/src/main/res/drawable tv/src/main/res/mipmap-anydpi-v26
cp app/src/main/res/drawable/ic_launcher_background.xml app/src/main/res/drawable/ic_launcher_foreground.xml \
   app/src/main/res/drawable/ic_launcher_monochrome.xml tv/src/main/res/drawable/
cp app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml \
   tv/src/main/res/mipmap-anydpi-v26/
```

Create `android/tv/src/main/res/drawable/tv_banner.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<!-- Temporary 320×180 banner (indigo gradient + the launcher mark); Plan 3 replaces it with the final artwork. -->
<layer-list xmlns:android="http://schemas.android.com/apk/res/android">
    <item android:width="320dp" android:height="180dp" android:drawable="@drawable/ic_launcher_background" />
    <item android:width="180dp" android:height="180dp" android:gravity="center"
        android:drawable="@drawable/ic_launcher_foreground" />
</layer-list>
```

- [ ] **Step 5: Create the application, theme and activity**

Create `android/tv/src/main/java/com/familyarchive/tv/TvApp.kt`:

```kotlin
package com.familyarchive.tv

import android.app.Application

class TvApp : Application()
```

Create `android/tv/src/main/java/com/familyarchive/tv/ui/Theme.kt`:

```kotlin
@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

/** Dark TV theme; sets the content colour so plain `Text` is readable on the background. */
@Composable
fun TvTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = darkColorScheme()) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { content() }
        }
    }
}
```

Create `android/tv/src/main/java/com/familyarchive/tv/ui/MainActivity.kt` (Task 10 replaces the content with the real root):

```kotlin
@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TvTheme { Text("Family Archive", style = MaterialTheme.typography.displaySmall) }
        }
    }
}
```

- [ ] **Step 6: Build and inspect the APK**

Run: `./gradlew -q :tv:assembleDebug; echo "exit=$?"`
Expected: `exit=0`.

Run:
```bash
$ANDROID_HOME/build-tools/35.0.0/aapt2 dump badging tv/build/outputs/apk/debug/tv-debug.apk \
  | grep -E "^package:|application-label:|leanback-launchable-activity|uses-feature|banner="
```
Expected (order may differ; extra attributes are fine):
```
package: name='com.familyarchive.tv' versionCode='1' versionName='0.1.1' ...
application-label:'Family Archive'
application: label='Family Archive' icon='...' banner='res/...'
leanback-launchable-activity: name='com.familyarchive.tv.ui.MainActivity' ...
uses-feature: name='android.software.leanback'
uses-feature-not-required: name='android.hardware.touchscreen'
```

Run: `./gradlew -q testDebugUnitTest :app:assembleDebug :tv:assembleDebug; echo "exit=$?"`
Expected: `exit=0`.

- [ ] **Step 7: Commit**

```bash
cd .. && git add android && git commit -m "feat(tv): scaffold :tv app (leanback launcher, icon, temporary banner)

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

### Task 4: TV contracts and test fixtures

The shared types every later task codes against. No behaviour yet, so the check is that the module compiles (the tests that exercise these come in Tasks 5–9).

**Files:**
- Create: `android/tv/src/main/java/com/familyarchive/tv/auth/AuthState.kt`
- Create: `android/tv/src/main/java/com/familyarchive/tv/pairing/PairingState.kt`
- Create: `android/tv/src/main/java/com/familyarchive/tv/browse/BrowserState.kt`
- Create: `android/tv/src/test/java/com/familyarchive/tv/TestData.kt`

- [ ] **Step 1: Auth contract**

Create `android/tv/src/main/java/com/familyarchive/tv/auth/AuthState.kt`:

```kotlin
package com.familyarchive.tv.auth

import com.familyarchive.core.api.ArchiveApi

/** A signed-in archive connection. [id] changes on every sign-in, so screens keyed by it start fresh. */
data class Session(val id: Long, val baseUrl: String, val api: ArchiveApi)

sealed interface AuthState {
    /** Changes on every transition; used as the key of screen-scoped ViewModels. */
    val id: Long

    data class SignedOut(override val id: Long) : AuthState

    data class SignedIn(val session: Session) : AuthState {
        override val id: Long get() = session.id
    }
}
```

- [ ] **Step 2: Pairing contract**

Create `android/tv/src/main/java/com/familyarchive/tv/pairing/PairingState.kt`:

```kotlin
package com.familyarchive.tv.pairing

import java.time.Instant

const val DEFAULT_SERVER_URL = "https://archive.miveralta.ru"

sealed interface PairingState {
    data class EnterServer(val serverUrl: String) : PairingState
    data object Requesting : PairingState

    /** [renewed] = the previous code expired and this one replaced it automatically. */
    data class ShowCode(val code: String, val expiresAt: Instant, val renewed: Boolean) : PairingState
    data class Failed(val message: String) : PairingState
    data object Paired : PairingState
}
```

- [ ] **Step 3: Browser contract**

Create `android/tv/src/main/java/com/familyarchive/tv/browse/BrowserState.kt`:

```kotlin
package com.familyarchive.tv.browse

import com.familyarchive.core.api.FileDto
import com.familyarchive.core.api.FolderDto

const val ROOT_FOLDER_ID = 1L

/** One breadcrumb = one level of the navigation stack. */
data class Crumb(val id: Long, val name: String)

val HOME = Crumb(ROOT_FOLDER_ID, "Home")

/**
 * The open folder: sub-folders first, then its images/videos (other files are hidden on the TV).
 * [focusKey] names the tile to focus once the listing is shown ([folderKey]/[mediaKey]); null = first tile.
 */
data class BrowserState(
    val path: List<Crumb> = listOf(HOME),
    val folders: List<FolderDto> = emptyList(),
    val media: List<FileDto> = emptyList(),
    val nextCursor: String? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val focusKey: String? = null,
) {
    val current: Crumb get() = path.last()
    val tileCount: Int get() = folders.size + media.size

    /** Grid index of the tile with [key], or -1. */
    fun indexOfKey(key: String): Int {
        val folderIndex = folders.indexOfFirst { folderKey(it.id) == key }
        if (folderIndex >= 0) return folderIndex
        val mediaIndex = media.indexOfFirst { mediaKey(it.id) == key }
        return if (mediaIndex >= 0) folders.size + mediaIndex else -1
    }
}

fun folderKey(id: Long) = "f$id"
fun mediaKey(id: Long) = "m$id"

fun FileDto.isImage() = contentType.startsWith("image/")
fun FileDto.isVideo() = contentType.startsWith("video/")
fun FileDto.isMedia() = isImage() || isVideo()
```

- [ ] **Step 4: Test fixtures**

Create `android/tv/src/test/java/com/familyarchive/tv/TestData.kt`:

```kotlin
package com.familyarchive.tv

import com.familyarchive.core.api.FileDto
import com.familyarchive.core.auth.TokenStore
import okhttp3.mockwebserver.MockResponse

/** Thread-safe enough for OkHttp's callback threads. */
class FakeTokenStore(serverUrl: String? = null, token: String? = null) : TokenStore {
    @Volatile override var serverUrl: String? = serverUrl
    @Volatile override var token: String? = token

    override fun save(serverUrl: String, token: String) {
        this.serverUrl = serverUrl
        this.token = token
    }

    override fun clear() {
        serverUrl = null
        token = null
    }
}

fun jsonResponse(body: String, code: Int = 200): MockResponse =
    MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

fun fileJson(id: Long, name: String, contentType: String = "image/jpeg", folderId: Long = 1, hasPoster: Boolean = false) =
    """{"id":$id,"uuid":"00000000-0000-0000-0000-${id.toString().padStart(12, '0')}","folder_id":$folderId,""" +
        """"name":"$name","size_bytes":2048,"content_type":"$contentType","has_thumbnail":true,""" +
        """"has_poster":$hasPoster,"created_at":"2026-01-02T03:04:05Z","updated_at":"2026-01-02T03:04:05Z","tags":[]}"""

fun folderJson(id: Long, name: String, parentId: Long = 1) =
    """{"id":$id,"parent_id":$parentId,"name":"$name","created_at":"2026-01-02T03:04:05Z","updated_at":"2026-01-02T03:04:05Z"}"""

fun listingJson(folders: List<String> = emptyList(), files: List<String> = emptyList(), nextCursor: String? = null) =
    """{"folders":[${folders.joinToString(",")}],"files":[${files.joinToString(",")}],""" +
        """"next_cursor":${nextCursor?.let { "\"$it\"" } ?: "null"}}"""

fun pairingCreatedJson(id: String = "p1", code: String = "482913", expiresAt: String = "2026-12-01T10:10:00Z") =
    """{"pairing_id":"$id","code":"$code","poll_secret":"secret-$id","expires_at":"$expiresAt","poll_interval":3}"""

fun file(id: Long, name: String, contentType: String = "image/jpeg") =
    FileDto(
        id = id, folderId = 1, name = name, sizeBytes = 2048, contentType = contentType,
        hasThumbnail = true, hasPoster = false, createdAt = "2026-01-02T03:04:05Z",
    )
```

- [ ] **Step 5: Verify it compiles**

Run: `./gradlew -q :tv:compileDebugKotlin :tv:compileDebugUnitTestKotlin; echo "exit=$?"`
Expected: `exit=0`.

- [ ] **Step 6: Commit**

```bash
cd .. && git add android/tv && git commit -m "feat(tv): auth, pairing and browser state contracts + test fixtures

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

### Task 5: Auth on the wire — interceptor, session manager, error messages

**Files:**
- Create: `android/tv/src/main/java/com/familyarchive/tv/net/TvHttp.kt`
- Create: `android/tv/src/main/java/com/familyarchive/tv/net/Errors.kt`
- Create: `android/tv/src/main/java/com/familyarchive/tv/auth/SessionManager.kt`
- Test: `android/tv/src/test/java/com/familyarchive/tv/net/ArchiveAuthInterceptorTest.kt`
- Test: `android/tv/src/test/java/com/familyarchive/tv/auth/SessionManagerTest.kt`

- [ ] **Step 1: Write the failing interceptor test**

Create `android/tv/src/test/java/com/familyarchive/tv/net/ArchiveAuthInterceptorTest.kt`:

```kotlin
package com.familyarchive.tv.net

import com.familyarchive.tv.FakeTokenStore
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class ArchiveAuthInterceptorTest {
    private val archive = MockWebServer()
    private val storage = MockWebServer()
    private val signOuts = AtomicInteger()
    private lateinit var tokens: FakeTokenStore
    private lateinit var client: OkHttpClient

    @Before fun setUp() {
        archive.start()
        storage.start()
        tokens = FakeTokenStore(archive.url("/api/v1/").toString(), "tv-token")
        client = tvHttpClient(tokens) { signOuts.incrementAndGet() }
    }

    @After fun tearDown() {
        archive.shutdown()
        storage.shutdown()
    }

    private fun get(server: MockWebServer, path: String): Int =
        client.newCall(Request.Builder().url(server.url(path)).build()).execute().use { it.code }

    @Test
    fun bearerGoesOnlyToTheArchive() {
        archive.enqueue(MockResponse())
        storage.enqueue(MockResponse())

        get(archive, "/api/v1/folders/1/children")
        get(storage, "/bucket/key?X-Amz-Signature=abc")

        assertEquals("Bearer tv-token", archive.takeRequest().getHeader("Authorization"))
        assertNull(storage.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun noBearerWhenSignedOut() {
        tokens.clear()
        archive.enqueue(MockResponse())

        get(archive, "/api/v1/auth/pairings")

        assertNull(archive.takeRequest().getHeader("Authorization"))
    }

    @Test
    fun unauthorizedWithTheStoredTokenSignsOut() {
        archive.enqueue(MockResponse().setResponseCode(401))
        storage.enqueue(MockResponse().setResponseCode(401))

        assertEquals(401, get(archive, "/api/v1/folders/1/children"))
        assertEquals(401, get(storage, "/bucket/key"))

        assertEquals(1, signOuts.get())
    }

    @Test
    fun unauthorizedForAReplacedTokenIsIgnored() {
        archive.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                // The TV re-paired while this request (sent with the old token) was in flight.
                tokens.save(tokens.serverUrl!!, "new-token")
                return MockResponse().setResponseCode(401)
            }
        }

        get(archive, "/api/v1/folders/1/children")

        assertEquals(0, signOuts.get())
    }
}
```

- [ ] **Step 2: Write the failing session test**

Create `android/tv/src/test/java/com/familyarchive/tv/auth/SessionManagerTest.kt`:

```kotlin
package com.familyarchive.tv.auth

import com.familyarchive.core.api.ApiFactory
import com.familyarchive.tv.FakeTokenStore
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionManagerTest {
    private val base = "https://archive.example/api/v1/"
    private val apiFor = { url: String -> ApiFactory.create(url, OkHttpClient()) }

    @Test
    fun startsSignedOutWithoutAToken() {
        val sessions = SessionManager(FakeTokenStore(), apiFor)

        assertTrue(sessions.state.value is AuthState.SignedOut)
    }

    @Test
    fun startsSignedInWithAStoredToken() {
        val sessions = SessionManager(FakeTokenStore(base, "tv-token"), apiFor)

        val state = sessions.state.value as AuthState.SignedIn
        assertEquals(base, state.session.baseUrl)
    }

    @Test
    fun pairingThenSignOutChangesStateAndClearsTheToken() {
        val tokens = FakeTokenStore()
        val sessions = SessionManager(tokens, apiFor)
        val signedOut = sessions.state.value

        tokens.save(base, "tv-token")
        sessions.onPaired()
        val signedIn = sessions.state.value
        sessions.signOut()
        val afterSignOut = sessions.state.value
        sessions.signOut()

        assertTrue(signedIn is AuthState.SignedIn)
        assertNotEquals(signedOut.id, signedIn.id)
        assertTrue(afterSignOut is AuthState.SignedOut)
        assertNotEquals(signedIn.id, afterSignOut.id)
        assertNull(tokens.token)
        assertNull(tokens.serverUrl)
        // A burst of 401s (many thumbnails) must not restart the pairing screen again and again.
        assertSame(afterSignOut, sessions.state.value)
    }
}
```

- [ ] **Step 3: Run both to verify they fail**

Run: `./gradlew :tv:testDebugUnitTest --tests 'com.familyarchive.tv.net.*' --tests 'com.familyarchive.tv.auth.*'`
Expected: FAIL — `Unresolved reference 'tvHttpClient'` and `Unresolved reference 'SessionManager'`.

- [ ] **Step 4: Implement the HTTP client**

Create `android/tv/src/main/java/com/familyarchive/tv/net/TvHttp.kt`:

```kotlin
package com.familyarchive.tv.net

import com.familyarchive.core.auth.TokenStore
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.util.concurrent.TimeUnit

/**
 * Adds the device token only to requests for the archive itself — presigned S3 URLs must not carry it.
 * A 401 from the archive while the token used is still the stored one means "revoked" → [onUnauthorized].
 */
class ArchiveAuthInterceptor(
    private val tokens: TokenStore,
    private val onUnauthorized: () -> Unit,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val server = tokens.serverUrl?.toHttpUrlOrNull()
        val token = tokens.token
        if (server == null || token == null || !sameOrigin(request.url, server)) return chain.proceed(request)

        val response = chain.proceed(request.newBuilder().header("Authorization", "Bearer $token").build())
        if (response.code == 401 && tokens.token == token) onUnauthorized()
        return response
    }

    private fun sameOrigin(a: HttpUrl, b: HttpUrl) = a.scheme == b.scheme && a.host == b.host && a.port == b.port
}

/** The one client of the TV app: Retrofit and Coil both use it. */
fun tvHttpClient(tokens: TokenStore, onUnauthorized: () -> Unit): OkHttpClient =
    OkHttpClient.Builder()
        .addInterceptor(ArchiveAuthInterceptor(tokens, onUnauthorized))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
```

Create `android/tv/src/main/java/com/familyarchive/tv/net/Errors.kt`:

```kotlin
package com.familyarchive.tv.net

import retrofit2.HttpException
import java.io.IOException

/** A short, user-facing description of a failed request. */
fun errorMessage(e: Throwable): String = when (e) {
    is HttpException -> "Server error (HTTP ${e.code()})"
    is IOException -> "No connection to the server"
    // Retrofit rejects a malformed base URL with IllegalArgumentException.
    is IllegalArgumentException -> "Invalid server address"
    else -> e.message ?: e.javaClass.simpleName
}
```

- [ ] **Step 5: Implement the session manager**

Create `android/tv/src/main/java/com/familyarchive/tv/auth/SessionManager.kt`:

```kotlin
package com.familyarchive.tv.auth

import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.core.auth.TokenStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

/** Signed-in/out state derived from [TokenStore]; [apiFor] builds the client for a stored base URL. */
class SessionManager(
    private val tokens: TokenStore,
    private val apiFor: (String) -> ArchiveApi,
) {
    private val generation = AtomicLong()
    private val _state = MutableStateFlow(readState())
    val state: StateFlow<AuthState> = _state.asStateFlow()

    /** Call after the pairing flow stored a token. */
    @Synchronized
    fun onPaired() {
        _state.value = readState()
    }

    /** Called from OkHttp threads on a 401; idempotent so parallel failures switch the UI once. */
    @Synchronized
    fun signOut() {
        tokens.clear()
        if (_state.value is AuthState.SignedIn) _state.value = readState()
    }

    private fun readState(): AuthState {
        val id = generation.incrementAndGet()
        val url = tokens.serverUrl
        val token = tokens.token
        return if (url != null && token != null) AuthState.SignedIn(Session(id, url, apiFor(url)))
        else AuthState.SignedOut(id)
    }
}
```

- [ ] **Step 6: Run the tests to verify they pass**

Run: `./gradlew :tv:testDebugUnitTest --tests 'com.familyarchive.tv.net.*' --tests 'com.familyarchive.tv.auth.*'`
Expected: `BUILD SUCCESSFUL` (7 tests).

- [ ] **Step 7: Commit**

```bash
cd .. && git add android/tv && git commit -m "feat(tv): archive-only bearer interceptor, session manager, error messages

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

### Task 6: Pairing flow (create → show code → poll → token)

**Files:**
- Create: `android/tv/src/main/java/com/familyarchive/tv/pairing/PairingFlow.kt`
- Test: `android/tv/src/test/java/com/familyarchive/tv/pairing/PairingFlowTest.kt`

- [ ] **Step 1: Write the failing test**

Create `android/tv/src/test/java/com/familyarchive/tv/pairing/PairingFlowTest.kt`:

```kotlin
package com.familyarchive.tv.pairing

import com.familyarchive.core.api.ApiFactory
import com.familyarchive.tv.FakeTokenStore
import com.familyarchive.tv.jsonResponse
import com.familyarchive.tv.pairingCreatedJson
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import retrofit2.HttpException
import java.time.Instant

class PairingFlowTest {
    private val server = MockWebServer()
    private val tokens = FakeTokenStore()
    private lateinit var flow: PairingFlow

    @Before fun setUp() {
        server.start()
        flow = PairingFlow(tokens, { ApiFactory.create(it, OkHttpClient()) }, deviceName = "Test TV")
    }

    @After fun tearDown() { server.shutdown() }

    private val serverInput get() = server.url("/").toString()

    @Test
    fun pendingThenConfirmedStoresTheToken() = runTest {
        server.enqueue(jsonResponse(pairingCreatedJson(code = "482913", expiresAt = "2026-12-01T10:10:00.5+00:00"), 201))
        server.enqueue(jsonResponse("""{"status":"pending"}""", 202))
        server.enqueue(jsonResponse("""{"token":"tv-token","device_token_id":7}"""))
        val states = mutableListOf<PairingState>()

        flow.run(serverInput) { states += it }

        assertEquals(
            listOf(
                PairingState.Requesting,
                PairingState.ShowCode("482913", Instant.parse("2026-12-01T10:10:00.500Z"), renewed = false),
                PairingState.Paired,
            ),
            states,
        )
        assertEquals(server.url("/api/v1/").toString(), tokens.serverUrl)
        assertEquals("tv-token", tokens.token)
        val create = server.takeRequest()
        assertEquals("/api/v1/auth/pairings", create.path)
        assertEquals("""{"device_name":"Test TV","device_kind":"tv"}""", create.body.readUtf8())
        val poll = server.takeRequest()
        assertEquals("/api/v1/auth/pairings/p1/poll", poll.path)
        assertEquals("""{"poll_secret":"secret-p1"}""", poll.body.readUtf8())
        assertEquals(3, server.requestCount)
    }

    @Test
    fun expiredCodeIsReplacedAutomatically() = runTest {
        server.enqueue(jsonResponse(pairingCreatedJson(id = "p1", code = "111111"), 201))
        server.enqueue(jsonResponse("""{"detail":"Pairing expired or already used"}""", 410))
        server.enqueue(jsonResponse(pairingCreatedJson(id = "p2", code = "222222"), 201))
        server.enqueue(jsonResponse("""{"token":"tv-token","device_token_id":8}"""))
        val states = mutableListOf<PairingState>()

        flow.run(serverInput) { states += it }

        val codes = states.filterIsInstance<PairingState.ShowCode>()
        assertEquals(listOf("111111" to false, "222222" to true), codes.map { it.code to it.renewed })
        assertEquals(PairingState.Paired, states.last())
        listOf("/api/v1/auth/pairings", "/api/v1/auth/pairings/p1/poll", "/api/v1/auth/pairings", "/api/v1/auth/pairings/p2/poll")
            .forEach { assertEquals(it, server.takeRequest().path) }
    }

    @Test
    fun unexpectedPollStatusIsAnError() = runTest {
        server.enqueue(jsonResponse(pairingCreatedJson(), 201))
        server.enqueue(jsonResponse("""{"detail":"Pairing not found"}""", 404))

        try {
            flow.run(serverInput) {}
            fail("expected HttpException")
        } catch (e: HttpException) {
            assertEquals(404, e.code())
        }
        assertNull(tokens.token)
    }
}
```

- [ ] **Step 2: Run it to verify it fails**

Run: `./gradlew :tv:testDebugUnitTest --tests 'com.familyarchive.tv.pairing.PairingFlowTest'`
Expected: FAIL — `Unresolved reference 'PairingFlow'`.

- [ ] **Step 3: Implement the flow**

Create `android/tv/src/main/java/com/familyarchive/tv/pairing/PairingFlow.kt`:

```kotlin
package com.familyarchive.tv.pairing

import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.core.api.DEVICE_KIND_TV
import com.familyarchive.core.api.PairingCreateDto
import com.familyarchive.core.api.PairingPollDto
import com.familyarchive.core.auth.TokenStore
import com.familyarchive.core.auth.normalizeServerUrl
import kotlinx.coroutines.delay
import retrofit2.HttpException
import java.time.OffsetDateTime

/** Device-code pairing against one server. Stateless: each [run] is one attempt. */
class PairingFlow(
    private val tokens: TokenStore,
    private val apiFor: (String) -> ArchiveApi,
    private val deviceName: String,
) {
    /**
     * Requests a code, polls until a family member confirms it, then stores the token and reports
     * [PairingState.Paired]. Expired codes (410) are replaced automatically. Network/server failures
     * are thrown; cancel the coroutine to stop polling.
     */
    suspend fun run(serverUrl: String, onState: (PairingState) -> Unit) {
        val baseUrl = normalizeServerUrl(serverUrl)
        val api = apiFor(baseUrl)
        onState(PairingState.Requesting)
        var renewed = false
        while (true) {
            val pairing = api.createPairing(PairingCreateDto(deviceName, DEVICE_KIND_TV))
            onState(PairingState.ShowCode(pairing.code, OffsetDateTime.parse(pairing.expiresAt).toInstant(), renewed))
            poll@ while (true) {
                delay(pairing.pollInterval.coerceAtLeast(1) * 1000L)
                val response = api.pollPairing(pairing.pairingId, PairingPollDto(pairing.pollSecret))
                when (response.code()) {
                    200 -> {
                        val token = response.body()?.token ?: throw HttpException(response)
                        tokens.save(baseUrl, token)
                        onState(PairingState.Paired)
                        return
                    }
                    202 -> continue@poll
                    410 -> break@poll
                    else -> throw HttpException(response)
                }
            }
            renewed = true
        }
    }
}
```

- [ ] **Step 4: Run the test to verify it passes**

Run: `./gradlew :tv:testDebugUnitTest --tests 'com.familyarchive.tv.pairing.PairingFlowTest'`
Expected: `BUILD SUCCESSFUL` (3 tests; `runTest` skips the 3 s delays in virtual time).

- [ ] **Step 5: Commit**

```bash
cd .. && git add android/tv && git commit -m "feat(tv): pairing flow with polling and automatic code renewal

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

### Task 7: Folder browser logic (listing, navigation stack, focus key, paging)

**Files:**
- Create: `android/tv/src/main/java/com/familyarchive/tv/browse/Browser.kt`
- Test: `android/tv/src/test/java/com/familyarchive/tv/browse/BrowserTest.kt`

- [ ] **Step 1: Write the failing test**

Create `android/tv/src/test/java/com/familyarchive/tv/browse/BrowserTest.kt`:

```kotlin
package com.familyarchive.tv.browse

import com.familyarchive.core.api.ApiFactory
import com.familyarchive.core.api.FolderDto
import com.familyarchive.tv.file
import com.familyarchive.tv.fileJson
import com.familyarchive.tv.folderJson
import com.familyarchive.tv.jsonResponse
import com.familyarchive.tv.listingJson
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BrowserTest {
    private val server = MockWebServer()
    private lateinit var browser: Browser

    @Before fun setUp() {
        server.start()
        browser = Browser(ApiFactory.create(server.url("/api/v1/").toString(), OkHttpClient()))
    }

    @After fun tearDown() { server.shutdown() }

    @Test
    fun rootShowsFoldersThenImagesAndVideosOnly() = runTest {
        server.enqueue(jsonResponse(listingJson(
            folders = listOf(folderJson(2, "Kids")),
            files = listOf(fileJson(11, "beach.jpg"), fileJson(12, "clip.mp4", "video/mp4"), fileJson(13, "notes.pdf", "application/pdf")),
        )))

        browser.reload()

        val state = browser.state.value
        assertEquals("/api/v1/folders/1/children", server.takeRequest().path)
        assertEquals(listOf(HOME), state.path)
        assertEquals(listOf("Kids"), state.folders.map { it.name })
        assertEquals(listOf("beach.jpg", "clip.mp4"), state.media.map { it.name })
        assertFalse(state.loading)
        assertNull(state.error)
    }

    @Test
    fun openAndUpWalkTheStackAndRefocusTheFolder() = runTest {
        server.enqueue(jsonResponse(listingJson(folders = listOf(folderJson(2, "Kids")))))
        server.enqueue(jsonResponse(listingJson(files = listOf(fileJson(21, "cake.jpg", folderId = 2)))))
        server.enqueue(jsonResponse(listingJson(folders = listOf(folderJson(2, "Kids")))))

        browser.reload()
        browser.open(FolderDto(id = 2, parentId = 1, name = "Kids"))
        val inKids = browser.state.value
        val wentUp = browser.up()
        val atRoot = browser.state.value
        val wentUpAgain = browser.up()

        assertEquals(listOf("Home", "Kids"), inKids.path.map { it.name })
        assertEquals(listOf("cake.jpg"), inKids.media.map { it.name })
        assertNull(inKids.focusKey)
        assertTrue(wentUp)
        assertEquals(listOf(HOME), atRoot.path)
        assertEquals("f2", atRoot.focusKey)
        assertEquals(0, atRoot.indexOfKey(atRoot.focusKey!!))
        assertFalse(wentUpAgain)
        listOf("/api/v1/folders/1/children", "/api/v1/folders/2/children", "/api/v1/folders/1/children")
            .forEach { assertEquals(it, server.takeRequest().path) }
        assertEquals(3, server.requestCount)
    }

    @Test
    fun nextPageLoadsWhenFocusNearsTheEnd() = runTest {
        val firstPage = (1L..12L).map { fileJson(100 + it, "p$it.jpg") }
        server.enqueue(jsonResponse(listingJson(files = firstPage, nextCursor = "c2")))
        server.enqueue(jsonResponse(listingJson(files = listOf(fileJson(200, "last.jpg")))))

        browser.reload()
        browser.onTileFocused(1)
        val beforeThreshold = server.requestCount
        browser.onTileFocused(2)

        assertEquals(1, beforeThreshold)
        server.takeRequest()
        assertEquals("/api/v1/folders/1/children?cursor=c2", server.takeRequest().path)
        val state = browser.state.value
        assertEquals(13, state.media.size)
        assertEquals("last.jpg", state.media.last().name)
        assertNull(state.nextCursor)
        browser.onTileFocused(12)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun failureIsShownAndRetryClearsIt() = runTest {
        server.enqueue(jsonResponse("""{"detail":"boom"}""", 500))
        server.enqueue(jsonResponse(listingJson(files = listOf(fileJson(11, "beach.jpg")))))

        browser.reload()
        val failed = browser.state.value
        browser.reload()

        assertEquals("Server error (HTTP 500)", failed.error)
        assertFalse(failed.loading)
        assertNull(browser.state.value.error)
        assertEquals(1, browser.state.value.media.size)
    }

    @Test
    fun indexOfKeyCountsFoldersBeforeMedia() {
        val state = BrowserState(
            folders = listOf(FolderDto(id = 2, parentId = 1, name = "Kids")),
            media = listOf(file(11, "beach.jpg")),
        )

        assertEquals(0, state.indexOfKey(folderKey(2)))
        assertEquals(1, state.indexOfKey(mediaKey(11)))
        assertEquals(-1, state.indexOfKey(mediaKey(99)))
    }
}
```

- [ ] **Step 2: Run it to verify it fails**

Run: `./gradlew :tv:testDebugUnitTest --tests 'com.familyarchive.tv.browse.BrowserTest'`
Expected: FAIL — `Unresolved reference 'Browser'`.

- [ ] **Step 3: Implement the browser**

Create `android/tv/src/main/java/com/familyarchive/tv/browse/Browser.kt`:

```kotlin
package com.familyarchive.tv.browse

import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.core.api.FolderDto
import com.familyarchive.core.api.FolderListingDto
import com.familyarchive.tv.net.errorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Load the next page when a tile this close to the end gets focus. */
const val PREFETCH_DISTANCE = 10

/** Folder navigation for the TV grid. Call from one coroutine context (the ViewModel's main scope). */
class Browser(private val api: ArchiveApi) {
    private val _state = MutableStateFlow(BrowserState())
    val state: StateFlow<BrowserState> = _state.asStateFlow()

    /** (Re)loads the current folder's first page, keeping the focus target. */
    suspend fun reload() {
        val s = _state.value
        load(s.path, s.focusKey)
    }

    suspend fun open(folder: FolderDto) = load(_state.value.path + Crumb(folder.id, folder.name), focusKey = null)

    /** Goes to the parent folder and focuses the folder we came from; false at the root. */
    suspend fun up(): Boolean {
        val path = _state.value.path
        if (path.size <= 1) return false
        load(path.dropLast(1), focusKey = folderKey(path.last().id))
        return true
    }

    /** Appends the next page once focus is within [PREFETCH_DISTANCE] tiles of the end. */
    suspend fun onTileFocused(index: Int) {
        val s = _state.value
        val cursor = s.nextCursor ?: return
        if (s.loading || index < s.tileCount - PREFETCH_DISTANCE) return
        _state.value = s.copy(loading = true)
        try {
            val page = api.listChildren(s.current.id, cursor)
            updateIfStill(s.path) {
                it.copy(
                    folders = it.folders + page.folders,
                    media = it.media + page.mediaOnly(),
                    nextCursor = page.nextCursor,
                    loading = false,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Keep what is shown; the cursor stays, so focusing near the end again retries.
            updateIfStill(s.path) { it.copy(loading = false) }
        }
    }

    /** Remembers which tile to focus when the grid is shown again (e.g. after the viewer). */
    fun focus(key: String) {
        _state.update { it.copy(focusKey = key) }
    }

    private suspend fun load(path: List<Crumb>, focusKey: String?) {
        _state.value = BrowserState(path = path, loading = true, focusKey = focusKey)
        try {
            val page = api.listChildren(path.last().id)
            updateIfStill(path) {
                it.copy(folders = page.folders, media = page.mediaOnly(), nextCursor = page.nextCursor, loading = false)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            updateIfStill(path) { it.copy(loading = false, error = errorMessage(e)) }
        }
    }

    /** Drops results that arrive after the user already navigated elsewhere. */
    private inline fun updateIfStill(path: List<Crumb>, crossinline change: (BrowserState) -> BrowserState) {
        _state.update { if (it.path == path) change(it) else it }
    }

    private fun FolderListingDto.mediaOnly() = files.filter { it.isMedia() }
}
```

- [ ] **Step 4: Run the test to verify it passes**

Run: `./gradlew :tv:testDebugUnitTest --tests 'com.familyarchive.tv.browse.BrowserTest'`
Expected: `BUILD SUCCESSFUL` (5 tests).

- [ ] **Step 5: Commit**

```bash
cd .. && git add android/tv && git commit -m "feat(tv): folder browser with navigation stack, focus restore and paging

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

### Task 8: Viewer logic (position, stream URLs, info formatting)

**Files:**
- Create: `android/tv/src/main/java/com/familyarchive/tv/viewer/ViewerState.kt`
- Create: `android/tv/src/main/java/com/familyarchive/tv/viewer/StreamUrls.kt`
- Create: `android/tv/src/main/java/com/familyarchive/tv/viewer/InfoFormat.kt`
- Test: `android/tv/src/test/java/com/familyarchive/tv/viewer/ViewerStateTest.kt`
- Test: `android/tv/src/test/java/com/familyarchive/tv/viewer/StreamUrlsTest.kt`
- Test: `android/tv/src/test/java/com/familyarchive/tv/viewer/InfoFormatTest.kt`

- [ ] **Step 1: Write the failing tests**

Create `android/tv/src/test/java/com/familyarchive/tv/viewer/ViewerStateTest.kt`:

```kotlin
package com.familyarchive.tv.viewer

import com.familyarchive.tv.file
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerStateTest {
    private val items = listOf(file(1, "a.jpg"), file(2, "b.mp4", "video/mp4"), file(3, "c.jpg"))

    @Test
    fun nextAndPreviousStopAtTheEnds() {
        val start = ViewerState(items, index = 0)

        assertEquals(0, start.previous().index)
        assertEquals(2, start.next().next().next().index)
        assertEquals("c.jpg", start.next().next().current.name)
    }

    @Test
    fun infoToggleSurvivesNavigationAndLabelCountsFromOne() {
        val state = ViewerState(items, index = 1).toggleInfo().next()

        assertTrue(state.showInfo)
        assertEquals("3 / 3", state.positionLabel)
        assertFalse(state.toggleInfo().showInfo)
    }
}
```

Create `android/tv/src/test/java/com/familyarchive/tv/viewer/StreamUrlsTest.kt`:

```kotlin
package com.familyarchive.tv.viewer

import com.familyarchive.core.api.ApiFactory
import com.familyarchive.tv.jsonResponse
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class StreamUrlsTest {
    private val server = MockWebServer().apply { start() }

    @After fun tearDown() { server.shutdown() }

    @Test
    fun urlIsFetchedOncePerFile() = runTest {
        server.enqueue(jsonResponse("""{"url":"https://s3.example/a?sig=1","expires_at":"2026-12-01T16:00:00Z"}"""))
        server.enqueue(jsonResponse("""{"url":"https://s3.example/b?sig=2","expires_at":"2026-12-01T16:00:00Z"}"""))
        val urls = StreamUrls(ApiFactory.create(server.url("/api/v1/").toString(), OkHttpClient()))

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
}
```

Create `android/tv/src/test/java/com/familyarchive/tv/viewer/InfoFormatTest.kt`:

```kotlin
package com.familyarchive.tv.viewer

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneOffset

class InfoFormatTest {
    @Test
    fun sizesUseBinaryUnitsWithOneDecimal() {
        assertEquals("512 B", formatSize(512))
        assertEquals("2.0 KB", formatSize(2048))
        assertEquals("5.1 MB", formatSize(5_400_000))
        assertEquals("3.0 GB", formatSize(3L * 1024 * 1024 * 1024))
    }

    @Test
    fun datesAreShownInTheGivenZoneAndBadInputIsBlank() {
        assertEquals("2 Jan 2026, 03:04", formatDate("2026-01-02T03:04:05Z", ZoneOffset.UTC))
        assertEquals("2 Jan 2026, 06:04", formatDate("2026-01-02T03:04:05.123456+00:00", ZoneOffset.ofHours(3)))
        assertEquals("", formatDate(null, ZoneOffset.UTC))
        assertEquals("", formatDate("yesterday", ZoneOffset.UTC))
    }
}
```

- [ ] **Step 2: Run them to verify they fail**

Run: `./gradlew :tv:testDebugUnitTest --tests 'com.familyarchive.tv.viewer.*'`
Expected: FAIL — `Unresolved reference 'ViewerState'`, `Unresolved reference 'StreamUrls'`, `Unresolved reference 'formatSize'`.

- [ ] **Step 3: Implement**

Create `android/tv/src/main/java/com/familyarchive/tv/viewer/ViewerState.kt`:

```kotlin
package com.familyarchive.tv.viewer

import com.familyarchive.core.api.FileDto

/** Position in the folder's images/videos; ◀ ▶ do not wrap around. */
data class ViewerState(val items: List<FileDto>, val index: Int, val showInfo: Boolean = false) {
    val current: FileDto get() = items[index]
    val positionLabel: String get() = "${index + 1} / ${items.size}"

    fun next() = if (index < items.lastIndex) copy(index = index + 1) else this
    fun previous() = if (index > 0) copy(index = index - 1) else this
    fun toggleInfo() = copy(showInfo = !showInfo)
}
```

Create `android/tv/src/main/java/com/familyarchive/tv/viewer/StreamUrls.kt`:

```kotlin
package com.familyarchive.tv.viewer

import com.familyarchive.core.api.ArchiveApi
import java.util.concurrent.ConcurrentHashMap

/** Presigned URLs (valid 6 h) cached for one viewer session, so ◀ ▶ back and forth re-uses them. */
class StreamUrls(private val api: ArchiveApi) {
    private val cache = ConcurrentHashMap<Long, String>()

    suspend fun forFile(fileId: Long): String =
        cache[fileId] ?: api.streamUrl(fileId).url.also { cache[fileId] = it }
}
```

Create `android/tv/src/main/java/com/familyarchive/tv/viewer/InfoFormat.kt`:

```kotlin
package com.familyarchive.tv.viewer

import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

fun formatSize(bytes: Long): String {
    val kb = 1024.0
    return when {
        bytes < kb -> "$bytes B"
        bytes < kb * kb -> "%.1f KB".format(Locale.US, bytes / kb)
        bytes < kb * kb * kb -> "%.1f MB".format(Locale.US, bytes / (kb * kb))
        else -> "%.1f GB".format(Locale.US, bytes / (kb * kb * kb))
    }
}

private val DATE = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ENGLISH)

/** ISO-8601 timestamp from the API → "2 Jan 2026, 03:04" in [zone]; "" when missing or unparsable. */
fun formatDate(iso: String?, zone: ZoneId = ZoneId.systemDefault()): String {
    if (iso == null) return ""
    return try {
        DATE.format(OffsetDateTime.parse(iso).atZoneSameInstant(zone))
    } catch (e: DateTimeParseException) {
        ""
    }
}
```

- [ ] **Step 4: Run them to verify they pass**

Run: `./gradlew :tv:testDebugUnitTest --tests 'com.familyarchive.tv.viewer.*'`
Expected: `BUILD SUCCESSFUL` (5 tests).

- [ ] **Step 5: Commit**

```bash
cd .. && git add android/tv && git commit -m "feat(tv): viewer position, cached stream URLs, info formatting

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

### Task 9: Acceptance test — pair → poll → token → root listing → open image; revoke → pairing

Wires the real pieces exactly as `TvGraph` (Task 10) will: one `tvHttpClient`, `SessionManager`, `PairingFlow`, `Browser`, `StreamUrls`, against one MockWebServer playing the archive. Everything it needs exists after Tasks 1–8, so it should pass on the first run; if it fails, fix the component, not the test.

**Files:**
- Test: `android/tv/src/test/java/com/familyarchive/tv/SkeletonAcceptanceTest.kt`

- [ ] **Step 1: Write the test**

Create `android/tv/src/test/java/com/familyarchive/tv/SkeletonAcceptanceTest.kt`:

```kotlin
package com.familyarchive.tv

import com.familyarchive.core.api.ApiFactory
import com.familyarchive.tv.auth.AuthState
import com.familyarchive.tv.auth.SessionManager
import com.familyarchive.tv.browse.Browser
import com.familyarchive.tv.net.tvHttpClient
import com.familyarchive.tv.pairing.PairingFlow
import com.familyarchive.tv.pairing.PairingState
import com.familyarchive.tv.viewer.StreamUrls
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SkeletonAcceptanceTest {
    private val server = MockWebServer()
    private val tokens = FakeTokenStore()
    private lateinit var sessions: SessionManager
    private lateinit var http: OkHttpClient

    @Before fun setUp() {
        server.start()
        http = tvHttpClient(tokens) { sessions.signOut() }
        sessions = SessionManager(tokens) { ApiFactory.create(it, http) }
    }

    @After fun tearDown() { server.shutdown() }

    @Test
    fun pairedTvListsTheRootAndOpensAnImage() = runTest {
        server.enqueue(jsonResponse(pairingCreatedJson(code = "482913"), 201))
        server.enqueue(jsonResponse("""{"status":"pending"}""", 202))
        server.enqueue(jsonResponse("""{"token":"tv-token","device_token_id":7}"""))
        server.enqueue(jsonResponse(listingJson(
            folders = listOf(folderJson(2, "Kids")),
            files = listOf(fileJson(11, "beach.jpg"), fileJson(13, "notes.pdf", "application/pdf")),
        )))
        server.enqueue(jsonResponse("""{"url":"https://s3.example/b/k?sig=abc","expires_at":"2026-12-01T16:00:00Z"}"""))
        assertTrue(sessions.state.value is AuthState.SignedOut)

        val states = mutableListOf<PairingState>()
        PairingFlow(tokens, { ApiFactory.create(it, http) }, "Mi TV").run(server.url("/").toString()) { states += it }
        sessions.onPaired()
        val session = (sessions.state.value as AuthState.SignedIn).session
        val browser = Browser(session.api)
        browser.reload()
        val url = StreamUrls(session.api).forFile(browser.state.value.media.first().id)

        assertEquals("482913", (states[1] as PairingState.ShowCode).code)
        assertEquals(PairingState.Paired, states.last())
        assertEquals(server.url("/api/v1/").toString(), session.baseUrl)
        assertEquals(listOf("Kids"), browser.state.value.folders.map { it.name })
        assertEquals(listOf("beach.jpg"), browser.state.value.media.map { it.name })
        assertEquals("https://s3.example/b/k?sig=abc", url)

        val expected = listOf(
            "POST /api/v1/auth/pairings" to null,
            "POST /api/v1/auth/pairings/p1/poll" to null,
            "POST /api/v1/auth/pairings/p1/poll" to null,
            "GET /api/v1/folders/1/children" to "Bearer tv-token",
            "GET /api/v1/files/11/stream-url" to "Bearer tv-token",
        )
        val actual = List(expected.size) {
            val req = server.takeRequest()
            "${req.method} ${req.path}" to req.getHeader("Authorization")
        }
        assertEquals(expected, actual)
    }

    @Test
    fun revokedTokenReturnsToPairing() = runTest {
        tokens.save(server.url("/api/v1/").toString(), "tv-token")
        sessions.onPaired()
        val session = (sessions.state.value as AuthState.SignedIn).session
        server.enqueue(jsonResponse("""{"detail":"Not authenticated"}""", 401))

        Browser(session.api).reload()

        assertTrue(sessions.state.value is AuthState.SignedOut)
        assertNull(tokens.token)
        assertNull(tokens.serverUrl)
    }
}
```

- [ ] **Step 2: Run it**

Run: `./gradlew :tv:testDebugUnitTest --tests 'com.familyarchive.tv.SkeletonAcceptanceTest'`
Expected: `BUILD SUCCESSFUL` (2 tests).

- [ ] **Step 3: Run every test**

Run: `./gradlew -q testDebugUnitTest; echo "exit=$?"`
Expected: `exit=0`. Then `grep -ho ' tests="[0-9]*"' tv/build/test-results/testDebugUnitTest/*.xml | grep -o '[0-9]*' | paste -sd+ - | bc` prints `22` (7 + 3 + 5 + 5 + 2).

- [ ] **Step 4: Commit**

```bash
cd .. && git add android/tv && git commit -m "test(tv): walking-skeleton acceptance test (pair, browse, open, revoke)

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

### Task 10: Wiring + pairing screen

**Files:**
- Create: `android/tv/src/main/java/com/familyarchive/tv/TvGraph.kt`
- Modify: `android/tv/src/main/java/com/familyarchive/tv/TvApp.kt` (whole file shown)
- Create: `android/tv/src/main/java/com/familyarchive/tv/pairing/PairingViewModel.kt`
- Create: `android/tv/src/main/java/com/familyarchive/tv/pairing/PairingScreen.kt`
- Create: `android/tv/src/main/java/com/familyarchive/tv/ui/ErrorPanel.kt`
- Create: `android/tv/src/main/java/com/familyarchive/tv/ui/TvRoot.kt`
- Modify: `android/tv/src/main/java/com/familyarchive/tv/ui/MainActivity.kt` (whole file shown)

UI glue only (logic is tested in Tasks 5–9); verified by building here and on a TV in Task 13.

- [ ] **Step 1: Object graph and application**

Create `android/tv/src/main/java/com/familyarchive/tv/TvGraph.kt`:

```kotlin
package com.familyarchive.tv

import android.content.Context
import android.os.Build
import coil.ImageLoader
import com.familyarchive.core.api.ApiFactory
import com.familyarchive.core.auth.EncryptedTokenStore
import com.familyarchive.core.auth.TokenStore
import com.familyarchive.tv.auth.SessionManager
import com.familyarchive.tv.net.tvHttpClient
import com.familyarchive.tv.pairing.PairingFlow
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

    fun pairingFlow() = PairingFlow(tokens, { ApiFactory.create(it, http) }, deviceName())

    private fun deviceName(): String = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android TV"
}
```

Replace the whole content of `android/tv/src/main/java/com/familyarchive/tv/TvApp.kt` with:

```kotlin
package com.familyarchive.tv

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory

class TvApp : Application(), ImageLoaderFactory {
    lateinit var graph: TvGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = TvGraph(this)
    }

    /** Coil's singleton loader = the graph's, so every `AsyncImage` uses the authenticated client. */
    override fun newImageLoader(): ImageLoader = graph.imageLoader
}
```

- [ ] **Step 2: Pairing ViewModel**

Create `android/tv/src/main/java/com/familyarchive/tv/pairing/PairingViewModel.kt`:

```kotlin
package com.familyarchive.tv.pairing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.familyarchive.tv.net.errorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class PairingViewModel(
    private val flow: PairingFlow,
    private val onPaired: () -> Unit,
) : ViewModel() {
    private var serverUrl = DEFAULT_SERVER_URL
    private var job: Job? = null
    private val _state = MutableStateFlow<PairingState>(PairingState.EnterServer(serverUrl))
    val state: StateFlow<PairingState> = _state.asStateFlow()

    fun start(serverUrl: String) {
        this.serverUrl = serverUrl.trim()
        job?.cancel()
        job = viewModelScope.launch {
            try {
                flow.run(this@PairingViewModel.serverUrl) { _state.value = it }
                onPaired()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = PairingState.Failed(errorMessage(e))
            }
        }
    }

    fun retry() = start(serverUrl)

    fun editServer() {
        job?.cancel()
        _state.value = PairingState.EnterServer(serverUrl)
    }
}
```

- [ ] **Step 3: Shared error panel**

Create `android/tv/src/main/java/com/familyarchive/tv/ui/ErrorPanel.kt`:

```kotlin
@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text

/** Message + a focused Retry button (OK on the remote retries at once). */
@Composable
fun ErrorPanel(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val retryFocus = remember { FocusRequester() }
    Column(
        modifier,
        verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(message, style = MaterialTheme.typography.headlineSmall)
        Button(onClick = onRetry, modifier = Modifier.focusRequester(retryFocus)) { Text("Retry") }
    }
    LaunchedEffect(message) { retryFocus.requestFocus() }
}
```

- [ ] **Step 4: Pairing screen**

Create `android/tv/src/main/java/com/familyarchive/tv/pairing/PairingScreen.kt`:

```kotlin
@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.pairing

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.familyarchive.tv.ui.ErrorPanel
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant

@Composable
fun PairingScreen(vm: PairingViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    // From the code/error views Back returns to the address form; on the form it leaves the app.
    BackHandler(enabled = state !is PairingState.EnterServer) { vm.editServer() }
    Box(Modifier.fillMaxSize().padding(48.dp), contentAlignment = Alignment.Center) {
        when (val s = state) {
            is PairingState.EnterServer -> ServerForm(s.serverUrl, onSubmit = vm::start)
            PairingState.Requesting -> Text("Requesting a code…", style = MaterialTheme.typography.headlineSmall)
            is PairingState.ShowCode -> CodePanel(s)
            is PairingState.Failed -> ErrorPanel(s.message, onRetry = vm::retry)
            PairingState.Paired -> Text("Connected", style = MaterialTheme.typography.headlineSmall)
        }
    }
}

@Composable
private fun ServerForm(initial: String, onSubmit: (String) -> Unit) {
    var url by remember(initial) { mutableStateOf(initial) }
    var fieldFocused by remember { mutableStateOf(false) }
    val buttonFocus = remember { FocusRequester() }
    val colors = MaterialTheme.colorScheme
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        Text("Family Archive", style = MaterialTheme.typography.displaySmall)
        Text("Server address", style = MaterialTheme.typography.titleMedium)
        BasicTextField(
            value = url,
            onValueChange = { url = it },
            singleLine = true,
            textStyle = MaterialTheme.typography.titleLarge.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { onSubmit(url) }),
            modifier = Modifier
                .width(640.dp)
                .onFocusChanged { fieldFocused = it.isFocused }
                .background(colors.surfaceVariant, RoundedCornerShape(8.dp))
                .border(2.dp, if (fieldFocused) colors.primary else Color.Transparent, RoundedCornerShape(8.dp))
                .padding(16.dp),
        )
        Button(onClick = { onSubmit(url) }, modifier = Modifier.focusRequester(buttonFocus)) { Text("Get a code") }
    }
    // Focus the button, not the field: one OK press pairs with the prefilled address.
    LaunchedEffect(Unit) { buttonFocus.requestFocus() }
}

@Composable
private fun CodePanel(s: PairingState.ShowCode) {
    val secondsLeft by produceState(secondsUntil(s.expiresAt), s.expiresAt) {
        while (true) {
            value = secondsUntil(s.expiresAt)
            delay(1_000)
        }
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        if (s.renewed) Text("Code expired — here is a new one", style = MaterialTheme.typography.titleMedium)
        Text("Open Devices on the website and enter this code", style = MaterialTheme.typography.headlineSmall)
        Text(s.code, fontSize = 120.sp, fontWeight = FontWeight.Bold, letterSpacing = 16.sp)
        Text("Expires in %d:%02d".format(secondsLeft / 60, secondsLeft % 60), style = MaterialTheme.typography.titleMedium)
    }
}

private fun secondsUntil(at: Instant): Long = Duration.between(Instant.now(), at).seconds.coerceAtLeast(0)
```

- [ ] **Step 5: Root and activity**

Create `android/tv/src/main/java/com/familyarchive/tv/ui/TvRoot.kt` (Task 11 replaces the signed-in placeholder with the browser):

```kotlin
@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import com.familyarchive.tv.TvGraph
import com.familyarchive.tv.auth.AuthState
import com.familyarchive.tv.pairing.PairingScreen
import com.familyarchive.tv.pairing.PairingViewModel

/** Pairing while signed out, the archive while signed in; a 401 anywhere flips back to pairing. */
@Composable
fun TvRoot(graph: TvGraph) {
    val auth by graph.sessions.state.collectAsStateWithLifecycle()
    when (val a = auth) {
        is AuthState.SignedOut -> {
            val vm = viewModel(key = "pairing-${a.id}") { PairingViewModel(graph.pairingFlow(), graph.sessions::onPaired) }
            PairingScreen(vm)
        }
        is AuthState.SignedIn -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Connected to ${a.session.baseUrl}")
        }
    }
}
```

Replace the whole content of `android/tv/src/main/java/com/familyarchive/tv/ui/MainActivity.kt` with:

```kotlin
package com.familyarchive.tv.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.familyarchive.tv.TvApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val graph = (application as TvApp).graph
        setContent { TvTheme { TvRoot(graph) } }
    }
}
```

- [ ] **Step 6: Build**

Run: `./gradlew -q testDebugUnitTest :tv:assembleDebug; echo "exit=$?"`
Expected: `exit=0`.

- [ ] **Step 7: Commit**

```bash
cd .. && git add android/tv && git commit -m "feat(tv): app wiring and pairing screen

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

### Task 11: Browse screen (breadcrumbs + 5-column grid)

**Files:**
- Create: `android/tv/src/main/java/com/familyarchive/tv/browse/MediaUrls.kt`
- Create: `android/tv/src/main/java/com/familyarchive/tv/browse/BrowseViewModel.kt`
- Create: `android/tv/src/main/java/com/familyarchive/tv/browse/BrowseScreen.kt`
- Modify: `android/tv/src/main/java/com/familyarchive/tv/ui/TvRoot.kt` (whole file shown)

- [ ] **Step 1: Preview URLs**

Create `android/tv/src/main/java/com/familyarchive/tv/browse/MediaUrls.kt`:

```kotlin
package com.familyarchive.tv.browse

import com.familyarchive.core.api.FileDto

/** [baseUrl] is the stored `.../api/v1/`; the server only renders the 256 px size. */
fun thumbnailUrl(baseUrl: String, fileId: Long) = "${baseUrl}files/$fileId/thumbnail?size=256"

/** Full-size video frame when the server made one, otherwise the thumbnail. */
fun posterUrl(baseUrl: String, file: FileDto) =
    if (file.hasPoster) "${baseUrl}files/${file.id}/poster" else thumbnailUrl(baseUrl, file.id)
```

- [ ] **Step 2: ViewModel**

Create `android/tv/src/main/java/com/familyarchive/tv/browse/BrowseViewModel.kt`:

```kotlin
package com.familyarchive.tv.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.core.api.FolderDto
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class BrowseViewModel(api: ArchiveApi) : ViewModel() {
    private val browser = Browser(api)
    val state: StateFlow<BrowserState> = browser.state
    private var navigation: Job? = null

    init {
        navigate { browser.reload() }
    }

    fun open(folder: FolderDto) = navigate { browser.open(folder) }

    /** False at the root, so the caller lets Back leave the app. */
    fun up(): Boolean {
        if (state.value.path.size <= 1) return false
        navigate { browser.up() }
        return true
    }

    fun retry() = navigate { browser.reload() }

    fun onTileFocused(index: Int) {
        viewModelScope.launch { browser.onTileFocused(index) }
    }

    fun focus(key: String) = browser.focus(key)

    /** A new navigation cancels the previous one (fast OK/Back presses). */
    private fun navigate(block: suspend () -> Unit) {
        navigation?.cancel()
        navigation = viewModelScope.launch { block() }
    }
}
```

- [ ] **Step 3: Screen**

Create `android/tv/src/main/java/com/familyarchive/tv/browse/BrowseScreen.kt`:

```kotlin
@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.familyarchive.tv.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Card
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.familyarchive.core.api.FileDto
import com.familyarchive.core.api.FolderDto
import com.familyarchive.tv.ui.ErrorPanel

private const val COLUMNS = 5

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
            else -> BrowseGrid(state, baseUrl, vm, onOpenMedia)
        }
    }
}

@Composable
private fun BrowseGrid(state: BrowserState, baseUrl: String, vm: BrowseViewModel, onOpenMedia: (FileDto) -> Unit) {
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
                onFocused = { vm.onTileFocused(i) },
                onClick = { vm.open(folder) },
            ) { FolderTile(folder) }
        }
        itemsIndexed(state.media, key = { _, f -> mediaKey(f.id) }) { j, file ->
            val i = state.folders.size + j
            Tile(
                requestFocus = pendingFocus && i == target,
                onFocusRequested = { pendingFocus = false },
                onFocused = { vm.onTileFocused(i) },
                onClick = {
                    vm.focus(mediaKey(file.id))
                    onOpenMedia(file)
                },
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

- [ ] **Step 4: Show the browser when signed in**

Replace the whole content of `android/tv/src/main/java/com/familyarchive/tv/ui/TvRoot.kt` with (Task 12 adds the viewer):

```kotlin
package com.familyarchive.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.familyarchive.tv.TvGraph
import com.familyarchive.tv.auth.AuthState
import com.familyarchive.tv.auth.Session
import com.familyarchive.tv.browse.BrowseScreen
import com.familyarchive.tv.browse.BrowseViewModel
import com.familyarchive.tv.pairing.PairingScreen
import com.familyarchive.tv.pairing.PairingViewModel

/** Pairing while signed out, the archive while signed in; a 401 anywhere flips back to pairing. */
@Composable
fun TvRoot(graph: TvGraph) {
    val auth by graph.sessions.state.collectAsStateWithLifecycle()
    when (val a = auth) {
        is AuthState.SignedOut -> {
            val vm = viewModel(key = "pairing-${a.id}") { PairingViewModel(graph.pairingFlow(), graph.sessions::onPaired) }
            PairingScreen(vm)
        }
        is AuthState.SignedIn -> SignedIn(a.session)
    }
}

@Composable
private fun SignedIn(session: Session) {
    val browse = viewModel(key = "browse-${session.id}") { BrowseViewModel(session.api) }
    BrowseScreen(browse, session.baseUrl, onOpenMedia = {})
}
```

- [ ] **Step 5: Build**

Run: `./gradlew -q testDebugUnitTest :tv:assembleDebug; echo "exit=$?"`
Expected: `exit=0`.

- [ ] **Step 6: Commit**

```bash
cd .. && git add android/tv && git commit -m "feat(tv): browse screen with breadcrumbs, 5-column grid and thumbnails

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

### Task 12: Photo viewer + README

**Files:**
- Create: `android/tv/src/main/java/com/familyarchive/tv/viewer/PhotoViewerScreen.kt`
- Modify: `android/tv/src/main/java/com/familyarchive/tv/ui/TvRoot.kt` (`SignedIn` + `ViewerArgs`)
- Modify: `README.md` (Android section)

- [ ] **Step 1: Viewer screen**

Create `android/tv/src/main/java/com/familyarchive/tv/viewer/PhotoViewerScreen.kt`:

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
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.familyarchive.core.api.ArchiveApi
import com.familyarchive.core.api.FileDto
import com.familyarchive.tv.browse.isImage
import com.familyarchive.tv.browse.posterUrl
import kotlinx.coroutines.CancellationException

/** Full-screen photo; ◀ ▶ move within [items], OK toggles the info bar, Back calls [onClose] with the shown file. */
@Composable
fun PhotoViewerScreen(
    api: ArchiveApi,
    baseUrl: String,
    items: List<FileDto>,
    startIndex: Int,
    onClose: (FileDto) -> Unit,
) {
    var state by remember(items) { mutableStateOf(ViewerState(items, startIndex)) }
    val streamUrls = remember(api) { StreamUrls(api) }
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
                when (event.key) {
                    Key.DirectionRight -> { state = state.next(); true }
                    Key.DirectionLeft -> { state = state.previous(); true }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> { state = state.toggleInfo(); true }
                    else -> false
                }
            },
    ) {
        val file = state.current
        if (file.isImage()) FullImage(file, streamUrls) else VideoPoster(file, baseUrl)
        if (state.showInfo) InfoBar(state, Modifier.align(Alignment.BottomStart))
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

@Composable
private fun FullImage(file: FileDto, streamUrls: StreamUrls) {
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
    when {
        failed || url == "" -> Message("Cannot show this file")
        url == null -> Message("Loading…")
        else -> AsyncImage(
            // Decode at most 1920×1080: a 4000 px photo would not fit in the TV's memory budget.
            model = ImageRequest.Builder(context).data(url).size(1920, 1080).precision(Precision.INEXACT).build(),
            contentDescription = file.name,
            contentScale = ContentScale.Fit,
            onError = { failed = true },
            modifier = Modifier.fillMaxSize(),
        )
    }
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
            "Video playback comes in the next update",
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
    }
}

@Composable
private fun Message(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.titleLarge)
    }
}
```

- [ ] **Step 2: Open the viewer from the grid**

In `android/tv/src/main/java/com/familyarchive/tv/ui/TvRoot.kt`, replace the imports and the `SignedIn` function. The final file:

```kotlin
package com.familyarchive.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.familyarchive.core.api.FileDto
import com.familyarchive.tv.TvGraph
import com.familyarchive.tv.auth.AuthState
import com.familyarchive.tv.auth.Session
import com.familyarchive.tv.browse.BrowseScreen
import com.familyarchive.tv.browse.BrowseViewModel
import com.familyarchive.tv.browse.mediaKey
import com.familyarchive.tv.pairing.PairingScreen
import com.familyarchive.tv.pairing.PairingViewModel
import com.familyarchive.tv.viewer.PhotoViewerScreen

/** Pairing while signed out, the archive while signed in; a 401 anywhere flips back to pairing. */
@Composable
fun TvRoot(graph: TvGraph) {
    val auth by graph.sessions.state.collectAsStateWithLifecycle()
    when (val a = auth) {
        is AuthState.SignedOut -> {
            val vm = viewModel(key = "pairing-${a.id}") { PairingViewModel(graph.pairingFlow(), graph.sessions::onPaired) }
            PairingScreen(vm)
        }
        is AuthState.SignedIn -> SignedIn(a.session)
    }
}

/** The viewer's snapshot of the folder's media at the moment a tile was opened. */
private data class ViewerArgs(val items: List<FileDto>, val index: Int)

@Composable
private fun SignedIn(session: Session) {
    // The grid's ViewModel outlives the viewer, so Back returns to the same listing.
    val browse = viewModel(key = "browse-${session.id}") { BrowseViewModel(session.api) }
    var viewer by remember(session.id) { mutableStateOf<ViewerArgs?>(null) }
    val open = viewer
    if (open == null) {
        BrowseScreen(browse, session.baseUrl, onOpenMedia = { file ->
            val media = browse.state.value.media
            viewer = ViewerArgs(media, media.indexOf(file).coerceAtLeast(0))
        })
    } else {
        PhotoViewerScreen(session.api, session.baseUrl, open.items, open.index, onClose = { last ->
            browse.focus(mediaKey(last.id))
            viewer = null
        })
    }
}
```

- [ ] **Step 3: Build**

Run: `./gradlew -q testDebugUnitTest :app:assembleDebug :tv:assembleDebug; echo "exit=$?"`
Expected: `exit=0`.

- [ ] **Step 4: Document the TV app**

In `README.md`, insert after the paragraph that ends `if the device token is revoked, the app asks to sign in again.` (end of the Android app section, before `## Devices and TV pairing`):

````markdown
### TV app (`android/tv`)
A read-only viewer for Android TV ("Family Archive" in the TV launcher): browse folders with the remote
and view photos full-screen. See [design spec](./docs/superpowers/specs/2026-12-01-android-tv-viewer-design.md).
```bash
cd android
./gradlew :tv:testDebugUnitTest   # TV unit tests (all modules: ./gradlew testDebugUnitTest)
./gradlew :tv:installDebug        # install on a TV/emulator connected via adb
```
For a real TV enable Developer options → USB/network debugging, then `adb connect <tv-ip>` before
`installDebug` (or copy `tv/build/outputs/apk/debug/tv-debug.apk` and install it with a file manager).
On first start the TV shows the server address (`https://archive.miveralta.ru`); press OK, then enter the
6-digit code under "Connect a TV" on the website's **Devices** page. Revoking the TV there sends it back
to the code screen. Remote: D-pad moves, OK opens / toggles photo info, ◀ ▶ switch photos, Back goes up.
Video playback, Recent and the photo frame follow in the next update.
````

- [ ] **Step 5: Commit**

```bash
cd .. && git add android/tv README.md && git commit -m "feat(tv): full-screen photo viewer with remote navigation; README

Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>"
```

### Task 13: Final verification (automated + on a TV)

**Files:** none (fix anything found in the file that caused it, then re-run).

- [ ] **Step 1: Full automated check**

Run (from `android/`): `./gradlew -q testDebugUnitTest :app:assembleDebug :tv:assembleDebug; echo "exit=$?"`
Expected: `exit=0`.

Then count tests per module:
```bash
for m in core app tv; do printf "%s " $m; grep -ho ' tests="[0-9]*"' $m/build/test-results/testDebugUnitTest/*.xml | grep -o '[0-9]*' | paste -sd+ - | bc; done
```
Expected:
```
core 5
app 39
tv 22
```

- [ ] **Step 2: Manifest check**

Run:
```bash
$ANDROID_HOME/build-tools/35.0.0/aapt2 dump badging tv/build/outputs/apk/debug/tv-debug.apk \
  | grep -E "^package:|leanback-launchable-activity|uses-feature"
```
Expected: `package: name='com.familyarchive.tv'`, `leanback-launchable-activity: name='com.familyarchive.tv.ui.MainActivity'`, `uses-feature: name='android.software.leanback'`, `uses-feature-not-required: name='android.hardware.touchscreen'`.

- [ ] **Step 3: Manual check on the Mi TV (or an Android TV emulator, API 28+)**

Install: `./gradlew :tv:installDebug` (TV: `adb connect <tv-ip>` first). Against production (`https://archive.miveralta.ru`, Stage 1 deployed) or a local backend (emulator: server `http://10.0.2.2:8000`). Tick each:

1. "Family Archive" appears in the TV launcher row with the banner.
2. First start: the server form is prefilled with `https://archive.miveralta.ru`, "Get a code" is focused; OK shows a 6-digit code and "Expires in 9:5x" counting down.
3. On the website → Devices → "Connect a TV", enter the code → within ~3 s the TV shows "Home" with folders first, then photo/video tiles with thumbnails (videos have a ▶ badge); PDFs and other files are absent.
4. D-pad moves the focus (focused tile scales up); OK on a folder opens it and the breadcrumb reads `Home › <folder>`; Back returns and the folder you came from is focused; Back at Home leaves the app.
5. OK on a photo opens it full-screen and sharp; ▶/◀ switch photos and stop at the ends; OK shows/hides name · date · size · `n / N`; on a video the poster and "Video playback comes in the next update" are shown.
6. Back from the viewer returns to the grid with the last viewed photo focused.
7. Kill and reopen the app: it opens straight to Home (token persisted).
8. On the website revoke the TV on the Devices page, then move/open something on the TV → it returns to the pairing form.
9. Airplane mode / stop the server, open a folder → "No connection to the server" with a focused Retry that works once the network is back.

- [ ] **Step 4: Record the result**

If everything passes there is nothing to commit. If a fix was needed, commit it with a message describing the bug (`fix(tv): …`) plus the trailer, and re-run Steps 1–2.

---

## Self-review

**Spec coverage (Stage 2 section + error table + testing):**
- `:core` extracted with no behaviour change, tests moved → Task 1 (app 40 → 39 tests, core +1; same commands green).
- Core gains pairing create/poll, folder children `cursor`/`next_cursor`, stream-url → Task 2 (recent/random deferred to Plan 3, Decision 5).
- `:tv` app `com.familyarchive.tv`, "Family Archive", minSdk 28, Compose + tv-material, `LEANBACK_LAUNCHER`, leanback required, touchscreen not required, copied icon, temporary banner, same `VERSION_CODE` + committed keystore → Task 3 (checked with `aapt2 dump badging`).
- Pairing: prefilled `https://archive.miveralta.ru`, big code, "Open Devices on the website and enter this code", countdown, polls every `poll_interval`, 410 → new code ("Code expired"), token stored encrypted → Tasks 6, 10.
- Browse: breadcrumbs, 5-column grid, folders first then media, thumbnails via Coil with Bearer, D-pad, Back goes up, cursor paging → Tasks 7, 11.
- Photo viewer: Coil limited to 1920×1080, ◀ ▶ among the folder's media, OK info, Back returns (focus restored) → Tasks 8, 12.
- 401 anywhere (API or thumbnails) → token cleared → pairing → Task 5 (interceptor + `SessionManager`), Task 9 (revoke test).
- Errors: network/server messages with Retry → Tasks 5, 10, 11.
- Acceptance test pair → poll → token → list root children (+ open image, + revoke) → Task 9.
- CI: `tests.yml` already runs `./gradlew testDebugUnitTest` for every module — no workflow change; TV APK publishing is Plan 3.
- README → Task 12. Manual TV checklist → Task 13.

**Placeholder scan:** every code step has the full file or the exact replacement; the only interim code is Task 10's signed-in screen ("Connected to …") and Task 11's `onOpenMedia = {}`, both replaced by complete code in the next task.

**Type consistency:** `PairingState.{EnterServer,Requesting,ShowCode(code, expiresAt: Instant, renewed),Failed,Paired}`, `AuthState.{SignedOut(id),SignedIn(session)}`, `Session(id, baseUrl, api)`, `BrowserState(path, folders, media, nextCursor, loading, error, focusKey)` + `indexOfKey`, `folderKey`/`mediaKey`, `FileDto.isImage/isVideo/isMedia`, `Browser.{reload,open,up,onTileFocused,focus}`, `ViewerState.{next,previous,toggleInfo,current,positionLabel}`, `StreamUrls.forFile`, `thumbnailUrl(baseUrl, id)`/`posterUrl(baseUrl, file)`, `tvHttpClient(tokens, onUnauthorized)`, `ApiFactory.create(baseUrl, client)`, `PairingFlow(tokens, apiFor, deviceName).run(serverUrl, onState)` — the same names and signatures are used in the contracts (Task 4), tests (Tasks 5–9) and UI (Tasks 10–12). DTO field names match `backend/app/schemas/__init__.py` (`pairing_id`, `poll_secret`, `poll_interval`, `device_token_id`, `content_type`, `has_thumbnail`, `has_poster`, `created_at`, `next_cursor`, `expires_at`).

**Expected test counts:** core 5 (1 + 4), app 39, tv 22 (interceptor 4, session 3, pairing 3, browser 5, viewer 2 + 1 + 2, acceptance 2).
