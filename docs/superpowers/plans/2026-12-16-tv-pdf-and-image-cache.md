# TV PDF viewing and image disk cache Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The Android TV app can open PDFs page by page, and its image loader keeps a 1 GB LRU disk cache of thumbnails, posters and PDF pages.

**Architecture:** PDFs reuse the backend's existing `files/{id}/pdf/info` and `files/{id}/pdf/page/{n}` (PNG) endpoints and the shared authenticated Coil `ImageLoader`. A new `Screen.Pdf` is separate from the photo viewer. The cache is Coil's built-in LRU `DiskCache` configured in one factory function. No backend change.

**Tech Stack:** Kotlin, Jetpack Compose for TV, Coil 2.7, Retrofit + kotlinx.serialization, JUnit/Robolectric/MockWebServer. All paths below are under `android/`.

**Spec:** `docs/superpowers/specs/2026-12-16-tv-pdf-and-image-cache-design.md`

## Global Constraints

- Disk cache: max size exactly `1L shl 30` bytes (1 GB), in `context.cacheDir` (NOT protected; the OS may clear it).
- PDF pages are 0-based in URLs: `files/{id}/pdf/page/{n}`; page count from `files/{id}/pdf/info` as `{"page_count": N}`.
- ◀ ▶ do not wrap at the ends (same as `ViewerState`). Back closes the PDF screen and focuses the PDF's tile in the grid.
- Slideshow and photo frame stay photos-only; the photo viewer's item list never contains PDFs.
- Every new user-visible string exists in `tv/src/main/res/values/strings.xml` AND `values-ru/strings.xml`.
- No backend changes, no new dependencies, no zoom/search/offline PDFs.
- Do not `git commit` (the user has not asked); leave changes in the working tree.
- Test command base: `cd android && ./gradlew :core:testDebugUnitTest :tv:testDebugUnitTest`.

## Review Focus

- A PDF with 1 page: ◀ ▶ do nothing, label `1 / 1` (Task 4 test).
- `pdf/info` fails (offline, 422 "Could not read PDF", 404): error panel with Retry, not a blank screen (Task 4: `PdfLoader` test).
- Page 0 or last page request out of range (404 from server on a stale count): shown as "cannot show" text, no crash (Task 4 screen uses `onError`).
- Folder holds a PDF and photos: slideshow/viewer ◀ ▶ skip the PDF; non-PDF/non-media files (txt) stay hidden (Task 3 tests).
- Second load of the same thumbnail URL is served from disk with no network request (Task 1 test).

---

### Task 1: 1 GB LRU disk cache for the shared image loader

**Files:**
- Create: `tv/src/main/java/com/familyarchive/tv/net/ImageLoaders.kt`
- Modify: `tv/src/main/java/com/familyarchive/tv/TvGraph.kt` (the `imageLoader` property)
- Test: `tv/src/test/java/com/familyarchive/tv/net/ImageLoadersTest.kt`

**Interfaces:**
- Consumes: `tvHttpClient(...)`'s `OkHttpClient` (`TvGraph.http`).
- Produces: `const val IMAGE_CACHE_BYTES = 1L shl 30` and `fun archiveImageLoader(context: Context, http: OkHttpClient): ImageLoader` (crossfade on, disk cache dir `context.cacheDir/image_cache`, max size `IMAGE_CACHE_BYTES`).

- [ ] **Step 1: Write the failing tests** in `ImageLoadersTest` (Robolectric, `@RunWith(RobolectricTestRunner::class)`, `@Config(application = android.app.Application::class)` so `TvApp` is not created):
  - `diskCacheIsOneGigabyteUnderCacheDir`: loader = `archiveImageLoader(ApplicationProvider.getApplicationContext(), OkHttpClient())`; assert `loader.diskCache!!.maxSize == 1_073_741_824L` and `loader.diskCache!!.directory.toString().startsWith(context.cacheDir.path)`.
  - `secondLoadOfSameUrlDoesNotHitTheNetwork`: `MockWebServer` serves a small valid PNG (build the bytes with `Bitmap.createBitmap(4,4,ARGB_8888).compress(PNG, ...)`) with header `Cache-Control: public, max-age=604800, immutable`; `loader.execute(ImageRequest.Builder(ctx).data(server.url("/t.png").toString()).build())` twice with `memoryCachePolicy(CachePolicy.DISABLED)`; assert `server.requestCount == 1`. If Robolectric cannot decode in this environment, assert `loader.diskCache!!.openSnapshot(url) != null` after the first execute instead.
- [ ] **Step 2: Run to verify failure**: `./gradlew :tv:testDebugUnitTest --tests '*ImageLoadersTest'` → FAIL (unresolved `archiveImageLoader`).
- [ ] **Step 3: Implement `archiveImageLoader`** with `ImageLoader.Builder(context).okHttpClient(http).crossfade(true).diskCache { DiskCache.Builder().directory(context.cacheDir.resolve("image_cache")).maxSizeBytes(IMAGE_CACHE_BYTES).build() }.build()`. In `TvGraph`, replace the inline builder with `val imageLoader: ImageLoader = archiveImageLoader(context, http)` (keep the existing KDoc; drop now-unused imports).
- [ ] **Step 4: Run to verify pass**: same command → PASS.

### Task 2: PDF API call and URL helpers

**Files:**
- Modify: `core/src/main/java/com/familyarchive/core/api/ApiModels.kt` (add DTO), `core/src/main/java/com/familyarchive/core/api/ArchiveApi.kt` (add call)
- Modify: `tv/src/main/java/com/familyarchive/tv/browse/MediaUrls.kt` (add URL helper), `tv/src/main/java/com/familyarchive/tv/browse/BrowserState.kt` (add `isPdf`)
- Test: `core/src/test/java/com/familyarchive/core/api/TvEndpointsTest.kt`, `tv/src/test/java/com/familyarchive/tv/viewer/StreamUrlsTest.kt`-style new `tv/src/test/java/com/familyarchive/tv/browse/MediaUrlsTest.kt`

**Interfaces:**
- Produces: `@Serializable data class PdfInfoDto(@SerialName("page_count") val pageCount: Int)`; `ArchiveApi.pdfInfo(@Path("id") fileId: Long): PdfInfoDto` (`@GET("files/{id}/pdf/info")`); `fun pdfPageUrl(baseUrl: String, fileId: Long, page: Int) = "${baseUrl}files/$fileId/pdf/page/$page"`; `fun FileDto.isPdf() = contentType.equals("application/pdf", ignoreCase = true)`.

- [ ] **Step 1: Write failing tests:** in `TvEndpointsTest`, `pdfInfoReadsPageCount` (enqueue `{"page_count":3}`; assert request path `/api/v1/files/7/pdf/info` and `pageCount == 3`); in `MediaUrlsTest`, `pdfPageUrlIsZeroBased` (`pdfPageUrl("http://h/api/v1/", 7, 0) == "http://h/api/v1/files/7/pdf/page/0"`) and `isPdfIgnoresCase` (`file(1,"a.pdf","Application/PDF").isPdf()`, `!file(2,"a.jpg").isPdf()`; `file()` is in `TestData.kt`).
- [ ] **Step 2: Run to verify failure** (`:core:testDebugUnitTest --tests '*TvEndpointsTest'`, `:tv:testDebugUnitTest --tests '*MediaUrlsTest'`) → FAIL (unresolved references).
- [ ] **Step 3: Implement** the DTO, the API method, `pdfPageUrl`, `isPdf` exactly as in Interfaces.
- [ ] **Step 4: Run both commands** → PASS.

### Task 3: PDFs appear in the grid and route to a new screen

**Files:**
- Modify: `tv/src/main/java/com/familyarchive/tv/browse/Browser.kt` (`mediaOnly()`), `tv/src/main/java/com/familyarchive/tv/ui/Screen.kt`, `tv/src/main/java/com/familyarchive/tv/ui/TvRoot.kt` (`openMedia` and a `Screen.Pdf` branch, wired in Task 4)
- Test: `tv/src/test/java/com/familyarchive/tv/browse/BrowserTest.kt`

**Interfaces:**
- Consumes: `FileDto.isPdf()` (Task 2).
- Produces: `data class Screen.Pdf(val file: FileDto) : Screen`; `BrowserState.media` now contains images, videos AND PDFs (name kept).

- [ ] **Step 1: Update/add tests in `BrowserTest`:** change `rootShowsFoldersThenImagesAndVideosOnly` so `notes.pdf` is now kept (expected media ids `[11, 12, 13]`) and add a `readme.txt` (`text/plain`) file that stays hidden; rename the test `rootShowsFoldersThenImagesVideosAndPdfsOnly`.
- [ ] **Step 2: Run** `:tv:testDebugUnitTest --tests '*BrowserTest'` → FAIL on the pdf expectation.
- [ ] **Step 3: Implement:** `mediaOnly()` filters `it.isMedia() || it.isPdf()`; add `Screen.Pdf` with a one-line KDoc. In `TvRoot.openMedia`: PDF → `nav.open(Screen.Pdf(file))`; otherwise for the viewer pass `items.filter { it.isMedia() }` (index computed in that filtered list) so ◀ ▶ skip PDFs. Slideshow already filters images (`SlideshowState`), and the grid's slideshow button only checks `isImage()`; no change.
- [ ] **Step 4: Run** `:tv:testDebugUnitTest` → PASS (the `when` in `TvRoot` will not compile until Task 4's branch exists; add a temporary `is Screen.Pdf -> Unit` and replace it in Task 4).

### Task 4: Pdf page state, loader and viewer screen

**Files:**
- Create: `tv/src/main/java/com/familyarchive/tv/viewer/PdfPages.kt` (state), `tv/src/main/java/com/familyarchive/tv/viewer/PdfViewerScreen.kt`
- Modify: `tv/src/main/java/com/familyarchive/tv/ui/TvRoot.kt`, `tv/src/main/res/values/strings.xml`, `tv/src/main/res/values-ru/strings.xml`
- Test: `tv/src/test/java/com/familyarchive/tv/viewer/PdfPagesTest.kt`

**Interfaces:**
- Consumes: `ArchiveApi.pdfInfo`, `pdfPageUrl`, `fullHdRequest(context, url)` and `CenteredMessage` (in `FullHdImage.kt`), `ErrorPanel`, `RequestError.text()`, `requestError(e)`.
- Produces:
  - `data class PdfPages(val count: Int, val index: Int = 0, val showInfo: Boolean = true)` with `next()`, `previous()` (clamped, no wrap), `toggleInfo()`, `val label: String` = `"${index + 1} / $count"`.
  - `suspend fun loadPdfPageCount(api: ArchiveApi, fileId: Long): Result<Int>` (wraps `pdfInfo`; rethrows `CancellationException`; a count `< 1` is a failure).
  - `@Composable fun PdfViewerScreen(api: ArchiveApi, baseUrl: String, file: FileDto, onClose: () -> Unit)`.
  - Strings `pdf_hint` ("◀ ▶ pages  ·  OK info" / "◀ ▶ страницы  ·  OK сведения").

- [ ] **Step 1: Write failing tests** in `PdfPagesTest`: `nextAndPreviousStopAtTheEnds` (count 3), `singlePageDoesNotMove` (count 1: `next()`/`previous()` keep index 0, label `"1 / 1"`), `labelCountsFromOne` (`PdfPages(5, 4).label == "5 / 5"`), `infoToggles`; and with `MockWebServer` + `ApiFactory.create(...)` as in `BrowserTest`: `loadsPageCount` (`{"page_count":4}` → `Result.success(4)`), `serverErrorBecomesFailure` (422 → `isFailure`), `zeroPagesIsFailure` (`{"page_count":0}`).
- [ ] **Step 2: Run** `:tv:testDebugUnitTest --tests '*PdfPagesTest'` → FAIL (unresolved).
- [ ] **Step 3: Implement the state and loader** in `PdfPages.kt` per Interfaces.
- [ ] **Step 4: Run** the same command → PASS.
- [ ] **Step 5: Implement `PdfViewerScreen`:** black full-screen `Box` focused like `PhotoViewerScreen` (`focusRequester` + `focusable` + `onKeyEvent`): ◀/▶ = `previous()`/`next()`, OK/Enter = `toggleInfo()`, `BackHandler { onClose() }`. State: `produceState` keyed on a retry counter calls `loadPdfPageCount`; while loading show `CenteredMessage(stringResource(R.string.loading))`; on failure `ErrorPanel(requestError(cause).text(), onRetry = { retry++ })`. When loaded show the current page with `AsyncImage(fullHdRequest(context, pdfPageUrl(baseUrl, file.id, index)), contentScale = Fit, onError = show R.string.viewer_cannot_show)` over a `CenteredMessage(loading)` placeholder, and enqueue `fullHdRequest` for `index + 1` (if any) via `context.imageLoader.enqueue` so the next page is warm. Info bar (bottom start, same styling as `InfoBar` in `PhotoViewerScreen`): file name, `label`, `pdf_hint`. Add the strings in both locales.
- [ ] **Step 6: Wire `TvRoot`:** replace the temporary branch with `is Screen.Pdf -> PdfViewerScreen(session.api, session.baseUrl, top.file, onClose = { close(top.file) })`.
- [ ] **Step 7: Build and run everything:** `cd android && ./gradlew :core:testDebugUnitTest :tv:testDebugUnitTest :tv:assembleDebug` → BUILD SUCCESSFUL, all tests pass.

### Task 5: Manual check (needs a TV/emulator and the real server)

- [ ] Install `tv` debug build, open a folder with a PDF: tile shows; OK opens page 1; ◀ ▶ turn pages; Back lands on the PDF's tile.
- [ ] Scroll a folder, go offline (disable network), reopen the same folder: previously seen thumbnails still show.
