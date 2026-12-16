# TV: PDF viewing and thumbnail disk cache (short design)

Two independent small changes to the Android TV app (`android/tv`, `android/core`).

## 1. PDF viewing

**Why:** read scanned family documents (e.g. the kids' childhood drawings) on the TV.

**Approaches:** (A) show the server's per-page PNGs; (B) download the PDF and render with `PdfRenderer`.
**Chosen: A** (user's pick): no new libraries, matches the web viewer, pages reuse the Coil loader and (with part 2) the disk cache. B needs a full download before page 1 and its own download/auth/storage code.

**Design**
- `core/ArchiveApi`: add `GET files/{id}/pdf/info` -> `{page_count}`. Page images are plain URLs `files/{id}/pdf/page/{n}` (0-based), loaded through the existing authenticated Coil `ImageLoader`, like `thumbnailUrl()`.
- `browse`: PDFs (`contentType == application/pdf`) are listed in the grid next to images and videos, using the server thumbnail (already supported). Slideshow and photo-frame stay photos-only. `isMedia()` keeps its meaning; add `isPdf()` and let the listing keep media + PDFs.
- New `Screen.Pdf(file)` and `PdfViewerScreen` (own file, not part of the photo viewer's item list, so image/video ◀ ▶ is unchanged): one page full-screen (`ContentScale.Fit`, black background), ◀ ▶ previous/next page (stop at the ends), OK toggles a small "page N / M" bar, Back closes. Next page is prefetched.
- Errors: 422/404/network show the existing error presentation; `pdf/info` failure shows an error instead of a blank screen.
- i18n: new strings in RU and EN, as the app already does.
- Tests: pure page-state class (next/previous clamping, label) unit-tested like `ViewerState`; `pdf/info` call covered in `TvEndpointsTest`.

**Non-goals:** zoom/pan, text search, PDF in slideshow, offline PDFs, any backend change.

## 2. Thumbnail / poster disk cache

**Why:** thumbnails and video posters load faster when read from local TV storage instead of the network.

**Approaches:** (A) configure Coil's built-in disk cache; (B) write our own LRU. **Chosen: A**: Coil's cache is already LRU and journaled.

**Design**
- `TvGraph.imageLoader`: add `.diskCache { DiskCache.Builder().directory(context.cacheDir.resolve("image_cache")).maxSizeBytes(1L shl 30).build() }`.
- Cache folder is the normal app cache dir, **not protected**: the OS may clear it when storage is low (user decision).
- The server already sends `Cache-Control: public, max-age=604800, immutable` on thumbnails, posters and PDF pages; Coil honors it. Covers grid thumbnails, video posters, full-HD photos and PDF pages through the shared loader (all count toward the 1 GB).
- Test: a Robolectric test builds the loader and asserts the disk cache's max size is 1 GiB and its directory is under `cacheDir`; check one real hit manually (second load without network).

**Non-goals:** caching the video stream itself, a cache-size setting or "clear cache" button, protected storage.

## Left to the builder
Exact key mapping and focus handling in `PdfViewerScreen`, string wording, how the grid routes a PDF tile to `Screen.Pdf`.
