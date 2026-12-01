# Android TV Viewer — Design

Status: approved 2026-12-01 (A1–A4 confirmed).

## Goal

A read-only Android TV app (target: Xiaomi Mi TV P1) to browse the archive's folder tree and view photos
and videos with the remote. Sign-in is by a 6-digit **pairing code** confirmed on the website; every confirmed
device is listed on a web **Devices** page and can be revoked.

## Interview decisions

| # | Topic | Decision |
|---|-------|----------|
| 1 | Scope | Everything in one release: browse, photo viewer, slideshow, video, **Recent**, **Photo frame** |
| 2 | Sign-in | TV shows a 6-digit code; user confirms it on the website. Confirmations are kept and revocable |
| 3 | Accounts | One shared login on the TV (the token belongs to the user who confirmed the code) |
| 4 | Rights | Read-only: no upload, rename, delete, tags |
| 5 | Layout | Grid like the web: folders first, then photo/video tiles; breadcrumbs on top; D-pad only |
| 6 | Photo viewer | ◀ ▶ previous/next, OK toggles info overlay, Back returns to the grid; slideshow every 5 s, videos skipped |
| 7 | Video | Media3 ExoPlayer, seek with the remote, **resume position stored on the TV** |
| 8 | Install | User copies the APK to a USB stick and installs it; CI also publishes it on the website |
| – | Streaming | Videos and photo originals load **directly from S3** via presigned URLs (not through the VPS) |
| – | Launcher | App icon + 320×180 TV banner |

## Constraints

- Mi TV P1: Android TV 10 (API 29), ~2 GB RAM, 4K panel, hardware H.264/HEVC/VP9, D-pad remote only.
  The TV module uses `minSdk 28` for headroom.
- S3 is Hetzner Object Storage (`https://hel1.your-objectstorage.com`), reachable from the TV, so presigned
  URLs work without a proxy.
- Shown file types: `image/*` and `video/*` only; folders that contain nothing else still appear (they may have subfolders).

## Confirmed assumptions

- A1 The Devices page shows the devices of **all family members**, with who requested/confirmed each one and when.
  Any signed-in family member may revoke any device.
- A2 App name on the TV is "Family Archive" (same as the phone app).
- A3 Photos are decoded at **Full HD (1920×1080)** max; originals are never kept in memory at full resolution.
- A4 Presigned URL lifetime is 6 h; the player refreshes the URL and resumes from the current position if S3 returns 403.

## Delivery: three stages

Each stage gets its own plan, tests and deploy.

### Stage 1 — Backend + web

**Pairing (new table `device_pairings`, migration `0005`).**
Columns: `id` (uuid), `code` (6 digits), `poll_secret_hash`, `device_name`, `device_kind` (`phone` or `tv`),
`status` (`pending`, `confirmed`, `consumed`, `expired`), `confirmed_by` (user id, nullable), `created_at`, `expires_at` (+10 min).

Endpoints:
- `POST /api/v1/auth/pairings` (no auth, rate-limited per IP), body `{device_name, device_kind}`.
  Returns `{pairing_id, code, poll_secret, expires_at, poll_interval: 3}`.
  The code is unique among pending pairings.
- `POST /api/v1/auth/pairings/{id}/poll` (no auth), body `{poll_secret}`. Responses:
  - `202` while pending;
  - `200 {token, device_token_id}` exactly once after confirmation — the device token is created at that
    moment and the row becomes `consumed`, so no plaintext token is ever stored;
  - `410` when expired or already consumed;
  - `404` for a wrong id or secret.
- `POST /api/v1/auth/pairings/confirm` (web session + CSRF), body `{code}`.
  Marks the matching pending pairing as `confirmed` by the current user. Returns `{device_name, device_kind}`.
  Returns `404` for an unknown or expired code. Attempts are rate-limited per user.
- Audit actions: `device_pairing_confirm`, then `device_token_create` at consumption (existing action).
- `device_tokens` gets columns for the Devices page (same migration): `kind` (`phone` default, `tv`),
  `requested_at` (pairing creation time; for phone logins = token creation time) and `request_ip`
  (IP that requested the pairing or did the phone login). The phone login flow stays as it is apart from filling these.
- `GET /api/v1/devices` (session or Bearer): all non-revoked device tokens of all users, newest first:
  `{id, name, kind, owner_username, requested_at, request_ip, confirmed_at (= created_at), last_used_at}`.
- `DELETE /api/v1/devices/{id}` (session + CSRF): revoke any device (family-wide). Audit `device_token_revoke`.
  The existing per-user `/auth/device-tokens` list/revoke endpoints stay for compatibility.

**Media endpoints.**
- `GET /api/v1/files/{id}/stream-url` (Bearer or session).
  Returns `{url, expires_at}`: a presigned S3 GET URL valid for 6 h, with
  `ResponseContentType=<file.content_type>`. Image and video files only; `415` otherwise.
- `GET /api/v1/media/recent?cursor=&limit=60`: non-deleted image/video files across all folders, newest
  `created_at` first, cursor paging. Same `FileOut` shape as the folder listing.
- `GET /api/v1/media/random?count=50`: random non-deleted **images**. Used by the Photo frame.

**Web: Devices page (`/devices`, link in the Topbar).**
- A "Connect a TV" form: enter a 6-digit code, then a success toast shows the device name.
- A table of all family devices (`GET /devices`): kind icon, name, "requested <date> from <IP>",
  "confirmed by <user> <date>", last used, and a "Revoke" button (with confirmation). Revoked tokens are hidden.
- A link to download the TV APK (`/android/family-archive-tv.apk`) next to the phone APK.

### Stage 2 — TV app walking skeleton

**Gradle modules in `android/`.**
- `:core` — extracted from `:app` with no behaviour change: `ArchiveApi` and models, `ApiFactory`, `TokenStore`,
  `normalizeServerUrl`. `:app` depends on it, and existing phone tests must stay green.
- `:tv` — new app `com.familyarchive.tv`, `minSdk 28`, `LEANBACK_LAUNCHER`, `uses-feature
  android.software.leanback required=true`, `touchscreen required=false`.

**Happy path (end to end).**
1. First launch: the user enters the server URL, prefilled `https://archive.miveralta.ru`. The TV calls
   `POST /auth/pairings` and shows the large code with "Open Devices on the website and enter this code"
   and a countdown.
2. The TV polls every 3 s. On `200` it stores the token (`TokenStore`, encrypted) and opens the root folder.
   On `410` it shows "Code expired" and requests a new code automatically, up to 3 codes in total;
   after that it shows "Code expired — press OK for a new code". Polling stops while the app is in the
   background; on return a fresh code is requested.
3. Browser screen: breadcrumbs row, then a `LazyVerticalGrid` (5 columns on 1080p): folder tiles, then
   image/video tiles (256 px thumbnail, video badge with play icon). Pages load as focus nears the end.
   OK on a folder opens it, Back goes up a level (at the root, Back exits).
4. OK on a photo opens the **Photo viewer**. It loads via `stream-url` with Coil, decoded at max 1920×1080.
   ◀ ▶ step through images **and videos** of the current folder (videos show their poster with "OK to play").
   OK toggles the info overlay (name, date, size, position `12 / 240`). Back returns to the grid with the
   viewed tile focused.
5. A `401` anywhere clears the token and returns to the pairing screen.

The skeleton's acceptance test: an instrumented-free JVM test using MockWebServer covers pairing → poll →
list root → open first image (stream-url requested). A manual test on the TV covers the same path.

### Stage 3 — TV features

- **Video player**: Media3 ExoPlayer with `PlayerView` controls. D-pad ◀ ▶ seeks ±10 s, OK pauses/plays.
  Source: the presigned URL; on HTTP 403 (URL expired) it fetches a new URL and seeks back.
  **Resume**: a local Room table `playback_positions(file_id, position_ms, duration_ms, updated_at)`.
  Position is saved every 10 s and on stop. On open it resumes, with a "Starting from 12:34" toast.
  The row is cleared at ≥95% or at the end. Positions older than 180 days are pruned.
- **Slideshow**: a "Slideshow" button in the folder header (and "Play" in the viewer). Images only, every 5 s,
  starting from the current one. Any key pauses; Back exits. Keeps the screen on.
- **Recent**: a top-level entry "Recent" next to the root breadcrumbs. Same grid, backed by `/media/recent`;
  it opens the same viewer/player.
- **Photo frame**: a top-level entry "Photo frame". Full-screen random images from `/media/random`, every 10 s,
  with a cross-fade, refilled when 5 remain. Keeps the screen on.
  Also a `DreamService` registered as a system screensaver; Xiaomi PatchWall may not let you pick it, so the
  in-app Photo frame is the guaranteed path.
- **Launcher**: icon reused from the phone (adaptive) + `android:banner` 320×180 (box-and-heart mark +
  "Family Archive" on the indigo gradient).
- **CI**: `build-deploy.yml` also builds `:tv:assembleDebug` (same committed keystore, `versionCode` = run
  number) and bakes it into the frontend as `/android/family-archive-tv.apk`.

## Error handling

| Situation | Behaviour |
|-----------|-----------|
| No network / server down | Full-screen "No connection", Retry button focused; keeps the current location |
| 401 / token revoked | Clear token → pairing screen |
| Pairing code expired | New code requested automatically (max 3 codes, then on OK press) |
| Presigned URL expired (403 from S3) | Refresh the URL once, resume playback/loading |
| Image decode fails (unsupported/corrupt) | Placeholder tile/viewer with "Cannot show this file"; navigation continues |
| Video codec unsupported | Player error message "This video format isn't supported on this TV"; Back works |
| Empty folder | "No photos or videos here" (subfolders still listed) |

## Testing

- Backend (pytest, testcontainers + moto):
  - pairing lifecycle: create, then poll returns pending, confirm, poll returns the token once, then polling again returns 410;
  - expiry; wrong secret; confirm requires a session plus CSRF;
  - code uniqueness;
  - `stream-url` is presigned and only issued for media files;
  - `recent` ordering and paging, and soft-deleted files excluded;
  - `random` returns images only;
  - `/devices` lists all users' devices with owner/requested info; any user can revoke.
- Web (vitest): the Devices page confirms a code, lists all family devices, and revokes one.
- Android `:core` and `:app`: the existing suites stay green after extraction.
- Android `:tv` (JVM, Robolectric where needed):
  - the pairing state machine;
  - browser paging;
  - viewer navigation order;
  - resume-position repository: save, resume, clear at 95%, prune;
  - slideshow skips videos.
- Manual on the Mi TV P1: pairing, browse a large folder, 4K photo, HEVC 4K video with resume, slideshow,
  photo frame, revoke from the web (the TV returns to the pairing screen).

## Success criteria

- A TV paired via code appears on the Devices page; revoking it signs the TV out within one request.
- Folders with 1,000+ files scroll smoothly; the app never shows non-media files.
- 4K HEVC phone video starts within ~3 s on home Wi-Fi without passing through the VPS.
- Video resumes from the last position after the app is restarted.
- The slideshow advances every 5 s and skips videos.
