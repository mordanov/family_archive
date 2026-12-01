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
**Install without a cable:** in the web app tap the phone icon in the top bar — it downloads
`/android/family-archive-uploader.apk`. CI (`build-deploy.yml`) builds it on every push to `main`
(`versionCode` = run number) and bakes it into the frontend image. All builds are signed with the
committed `android/app/debug.keystore`, so a newer APK installs over the old one.

The app signs in with username/password and receives a revocable device token
(`POST /api/v1/auth/device-tokens`); all further requests use `Authorization: Bearer`.

**Auto-upload.** Turn on "Auto-upload", choose an archive folder and one or more phone albums
(e.g. Camera, WhatsApp Images). Only photos/videos added *after* an album was switched on are uploaded.
Uploads run in the background over Wi-Fi (or mobile data if allowed), resume after interruptions, and
never overwrite: a different file with the same name is stored as `name (2).jpg`, the same name and size
is skipped. If the folder is deleted in the archive, auto-upload pauses until another folder is chosen;
if the device token is revoked, the app asks to sign in again.

## Documentation 
See [`docs/`](./docs/README.md):
- [Business overview](./docs/01-business-overview.md) — what & why for non-engineers.
- [Technical architecture](./docs/02-technical-architecture.md) — diagrams, data flows, schema, decisions.
- [Infra improvements](./docs/03-infra-improvements.md) — prioritised scalability / fault-tolerance / HA roadmap.
