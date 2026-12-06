# Family Archive

Web-based family file archive on top of S3-compatible object storage.
For 2 users, full access, no RBAC.

## Phase 2 status
Backend (FastAPI + asyncpg + Alembic + aiobotocore) is complete:
folders, files, chunked resumable uploads, previews (image/video/audio),
ZIP browsing, share links (with optional password/expiry/limit), trash with
30-day soft-delete and purge worker, audit log.

## Phase 3 status
Frontend (React 18 + Vite + TS + Tailwind + TanStack Query + Zustand + IndexedDB):
Finder-like browser, drag-and-drop chunked uploads with pause/resume that survives page reloads,
previews for image/video/audio/zip, share dialog, trash, login.

## Phase 4 status
Infrastructure & deployment complete:
- Production `Dockerfile` (backend) with ffmpeg + non-root user + healthcheck.
- Full integration into the shared **web-folders** stack: 3 nginx templates with
  large-upload tuning, automatic HTTP→HTTPS switch on certificate availability,
  shared Postgres role, certbot, deploy script, env contract.
- CI: `.github/workflows/ci.yml` runs backend pytest + frontend vitest + Docker build.
- VPS deploy: shared workflow `web-folders/.github/workflows/deploy-vps.yml`.

## Run locally (dev)
```bash
docker compose -f docker-compose.dev.yml up --build
# Frontend: http://localhost:5173
# API:      http://localhost:8000/api/v1
# MinIO:    http://localhost:9001 (minioadmin / minioadmin)
```


## Run as part of the shared web-folders stack
1. In `web-folders/.env`, set the new `ARCHIVE_*` values (see `.env.example`).
2. `cd web-folders && bash deploy-one-db.sh`
3. `bash issue-certificates.sh` (first-time TLS) — nginx auto-switches to HTTPS within
   `NGINX_CERT_POLL_INTERVAL` seconds.

## Run tests
```bash
# backend
cd backend && pip install -r requirements-dev.txt && pytest
# frontend
cd frontend && npm install && npm test
```

## Android app (`android/`)
Uploads photos/videos and shared files from family phones. See
[design spec](./docs/superpowers/specs/2026-12-01-android-uploader-design.md).

Requires JDK 17 and Android SDK 35 (or Android Studio).
```bash
cd android
./gradlew testDebugUnitTest      # unit tests
./gradlew :app:installDebug      # install on a connected phone
```
**Install without a cable:** the sign-in page offers a download link and QR code for each published
APK, for Android phones and Android TV. No account is needed to download an installer.
The phone icon in the top bar also downloads `/android/family-archive-uploader.apk`.
CI (`build-deploy.yml`) builds it and the TV APK on every push to
`main` (`versionCode` = run number) and bakes both into the frontend image. All builds are signed with the
committed `android/app/debug.keystore`, so a newer APK installs over the old one.
The switch to `ru.miveralta.familyarchive.*` is a one-time exception for both phone and TV:
Android installs the new APK alongside the old `com.familyarchive.*` app. Sign in again on
the phone or pair the TV again before removing the old app.

**Self-update.** On every start both apps read `/android/version.json` from their server (the phone only
while signed in; an unpaired TV uses the default server). If the published `version_code`/`tv_version_code`
is newer, they offer "Update", download the APK and open the system installer. The first time, Android asks
to allow "Install unknown apps" for Family Archive. Builds without self-update (before it existed) must be
updated by hand once.

**Language.** Both apps are translated into English and Russian and follow the device language by default.
The language can be switched in the app (System / English / Русский): on the phone on the sign-in and home
screens, on the TV via the "Language" chip in the top bar and on the pairing screen. The choice is kept per app.

The app signs in with username/password and receives a revocable device token
(`POST /api/v1/auth/device-tokens`); all further requests use `Authorization: Bearer`.

**Auto-upload.** Turn on "Auto-upload", choose an archive folder and one or more phone albums
(e.g. Camera, WhatsApp Images). Only photos/videos added *after* an album was switched on are uploaded.
Uploads run in the background over Wi-Fi (or mobile data if allowed), resume after interruptions, and
never overwrite: a different file with the same name is stored as `name (2).jpg`, the same name and size
is skipped. If the folder is deleted in the archive, auto-upload pauses until another folder is chosen;
if the device token is revoked, the app asks to sign in again.
With "Keep album folders" on, each album goes into its own subfolder of the chosen folder (album
Screenshots + folder Backups → `Backups/Screenshots`), found by name or created on the first upload; this
also applies to files still waiting. Share uploads always go straight into the Share folder.

**Share.** Choose "Folder for Share" in the app once; then "Share → Family Archive" from any app (gallery,
files, messengers) uploads the selected files — any type, one or many — straight into that folder, also over
mobile data. Until the app is signed in and that folder is chosen, sharing opens the app instead.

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
adb shell settings put secure screensaver_components ru.miveralta.familyarchive.tv/com.familyarchive.tv.frame.PhotoFrameDream
adb shell settings put secure screensaver_enabled 1
```

## Devices and TV pairing
The **Devices** page (`/devices`, monitor icon in the top bar) lists every phone and TV signed in to the
archive for **all** family members: name, type, when and from which IP it was requested, who confirmed it,
and when it was last used. Any family member can revoke any device; it is signed out on its next request.

**Connect a TV:** the TV app shows a 6-digit code. Enter it under "Connect a TV" on the Devices page.
Codes expire after 10 minutes; the TV then shows a new one automatically.

**Roles:** when confirming a TV, choose its role:
- **Family** (default) — the TV sees the whole archive.
- **Guest** — the TV sees only the Guest folder (setting `GUEST_FOLDER_ID`, default `337`) and everything
  under it: folders, Recent and the Photo frame. Every other request made with its token is refused by the
  server (`403`; ids outside the Guest folder are `404`). A guest TV opens at the Guest folder and shows a
  "Гость" badge.

The role is fixed at pairing; to change it, revoke the TV and pair it again. Phones are always Family.

API (all under `/api/v1`):

| Method | Path | Auth | Purpose |
|---|---|---|---|
| `POST` | `/auth/pairings` | none, rate-limited per IP | TV asks for a code: `{device_name, device_kind}` → `201 {pairing_id, code, poll_secret, expires_at, poll_interval}` |
| `POST` | `/auth/pairings/{id}/poll` | `poll_secret` in body | `202` pending · `200 {token, device_token_id}` once after confirm · `410` expired/used · `404` |
| `POST` | `/auth/pairings/confirm` | session + CSRF, rate-limited per user | Confirm `{code, role?}` (`family` default, or `guest`) → `{device_name, device_kind, role}` · `422` guest for a phone · `409` Guest folder missing |
| `GET` | `/auth/me` | session or Bearer | `{id, username, role, root_folder_id}` (`root_folder_id` is `1` for family) |
| `GET` | `/devices` | session or Bearer (family) | All non-revoked devices of all users, each with `role` |
| `DELETE` | `/devices/{id}` | session + CSRF | Revoke any device |
| `GET` | `/files/{id}/stream-url` | session or Bearer | 6-hour presigned S3 URL for an image/video (`415` otherwise) |
| `GET` | `/media/recent?cursor=&limit=60` | session or Bearer | Newest images/videos across all folders, cursor-paged |
| `GET` | `/media/random?count=50` | session or Bearer | Random images (TV photo frame) |

The device token is created only when the TV's poll picks up a confirmed pairing, so the server never
stores a token in plaintext. See the [TV design spec](./docs/superpowers/specs/2026-12-01-android-tv-viewer-design.md).

## Documentation 
See [`docs/`](./docs/README.md):
- [Business overview](./docs/01-business-overview.md) — what & why for non-engineers.
- [Technical architecture](./docs/02-technical-architecture.md) — diagrams, data flows, schema, decisions.
- [Infra improvements](./docs/03-infra-improvements.md) — prioritised scalability / fault-tolerance / HA roadmap.
