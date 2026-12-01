# Android Uploader — Design

Date: 2026-12-01
Status: Approved (brainstorming)

## Goal

A native Android app that uploads files from family phones into Family Archive:

1. **Auto-upload** — new photos/videos from selected phone albums are uploaded in the background to a configured archive folder.
2. **Share target** — any file(s) from any app can be sent to the archive via Android's "Share…" menu into the folder configured for sharing.

## Constraints and decisions

| Topic | Decision |
|---|---|
| Users / distribution | The 2 family users only; APK sideloaded (no Google Play). |
| Platform | Native Kotlin, Jetpack Compose, minSdk 29 (Android 10), code in `android/` in this repo. |
| Auth | Login + password → server issues a long-lived, revocable **device token** (Bearer). |
| Auto-upload destination | One archive folder chosen in app settings. |
| Auto-upload sources | Albums selected in settings (MediaStore `BUCKET_DISPLAY_NAME`: Camera, WhatsApp Images, Telegram, …). Only media added after the album was enabled. |
| Network | Wi-Fi only by default; settings toggle allows mobile data. No charging requirement. Share uploads ignore this restriction. |
| Share destination | One "Folder for Share" chosen in app settings (separate from the auto-upload folder). Sharing uploads there without asking; if not signed in or no folder is set, the app opens instead. |
| Name conflicts (app uploads) | Same name + same size → skipped. Same name, different size → keep both, new file renamed `name (2).ext`, `(3)`, … |

Out of scope (YAGNI): deleting from phone after upload, syncing deletions, backfilling old media, iOS, Google Play, the existing `/uploads/sortout` endpoint (unchanged).

## 1. Walking Skeleton

End-to-end thin slice proving every layer is wired before feature work.

Happy path:
1. App screen: server URL + username/password → `POST /api/v1/auth/device-tokens` → token returned (real `device_tokens` table, token stored hashed).
2. App stores token in `EncryptedSharedPreferences`.
3. "Test" button enqueues `UploadWorker` (WorkManager) with one hardcoded tiny file.
4. Worker calls `POST /uploads` → `PUT /uploads/{id}/parts/1` → `POST /uploads/{id}/complete` with `Authorization: Bearer <token>` into the root folder.
5. Result written to Room (`upload_items.status = DONE`); screen shows "uploaded ✓".

Seams:
- Backend: `CurrentUser` dependency accepts session cookie **or** Bearer device token.
- Android:
  - `ArchiveApi` (Retrofit): `createDeviceToken`, `initUpload`, `putPart`, `getUpload`, `completeUpload`, `listChildren`, `createFolder`.
  - `UploadQueue` (Room DAO): `enqueue`, `next`, `markDone`, `markFailed`.
  - `MediaSource`: stub in skeleton; MediaStore-backed later.
  - `UploadWorker`.

Acceptance tests:
- Backend (pytest): obtain device token → upload a file via Bearer in 3 steps → file present in folder.
- Android (MockWebServer): `UploadWorker` issues `init → part → complete` in order and the Room item ends `DONE`.

## 2. Auto-upload (Android)

- **Settings:** destination folder (tree picker), album multi-select, "allow mobile data" toggle (default off), master on/off.
- **Watermark:** when an album is enabled, store `watermark = now`; scan only `DATE_ADDED > watermark`.
- **Detection:** WorkManager job with MediaStore content-URI trigger (fires on new media) plus a 6-hour periodic job as a safety net.
- **Scanner:** query MediaStore for enabled albums newer than their watermark; insert into Room
  `upload_items(id, media_id UNIQUE NULL, uri, name, size, mime, source AUTO|SHARE, folder_id, status PENDING|UPLOADING|DONE|SKIPPED|FAILED, upload_id, attempts, error, created_at)`.
  The UNIQUE `media_id` makes scanning idempotent.
- **Uploader:** `UploadWorker` runs as a foreground worker with a progress notification ("Uploading 3 of 12"). One file at a time; 8 MB chunks streamed from `ContentResolver` (never whole file in memory). On interruption: `GET /uploads/{id}` → send only missing parts. Exponential backoff; after 5 failures item becomes `FAILED`, visible in UI with a "Retry" button.
- **Constraints:** `NetworkType.UNMETERED` or `CONNECTED` depending on the toggle.
- **Permissions:** `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO` (13+), `READ_EXTERNAL_STORAGE` (10–12), `ACCESS_MEDIA_LOCATION` (preserve EXIF GPS), `POST_NOTIFICATIONS`, foreground-service `dataSync`.
- **UI:** status screen listing recent items with state; failed items retryable.

## 3. Share target (Android)

Revised 2026-12-01: no per-share picker; the destination is a setting.

- **Setting:** "Folder for Share" (`SettingsStore.shareFolder`), picked with the same `FolderPicker` as the auto-upload folder.
- `ShareActivity` (dialog-styled, not in recents) with intent filters for `ACTION_SEND` and `ACTION_SEND_MULTIPLE`, `mimeType="*/*"`; reads `EXTRA_STREAM` (single or list) and `ClipData` URIs. Text-only shares are ignored ("Nothing to upload").
- **Not ready** (signed out, or no share folder) → opens `MainActivity` with a hint "Choose a folder for Share, then share again"; the shared files are not kept.
- **Ready** → shows "Preparing N files…", copies each file to `filesDir/shared/<random>/<display name>` (URI grants end with the activity), enqueues it in Room with `source=SHARE` and the share folder, starts `UploadWorker` (`NetworkType.CONNECTED`), toasts "N files → <folder>" and closes. Name from `OpenableColumns.DISPLAY_NAME`, MIME from the resolver (fallback `application/octet-stream`). A file that fails to copy is skipped and reported in the toast; its partial copy is removed.
- Copies are deleted when the item ends `DONE` or `SKIPPED`; `FAILED` items keep theirs for "Retry".
- 404 on the share folder → `shareFolder` is cleared and the queue waits; choosing a new share folder moves waiting/failed SHARE items there (as for auto-upload).

## 4. Backend changes

1. `device_tokens(id, user_id FK, name, token_hash, created_at, last_used_at, revoked_at)` + Alembic migration. Token: 32 random bytes, URL-safe; only SHA-256 hash stored.
2. Endpoints:
   - `POST /auth/device-tokens` — body `{username, password, device_name}`; rate-limited like `/auth/login`; returns the plaintext token once.
   - `GET /auth/device-tokens` — list for current user (cookie auth).
   - `DELETE /auth/device-tokens/{id}` — revoke.
3. `CurrentUser` resolves cookie session **or** `Authorization: Bearer <token>` (not revoked; updates `last_used_at`). `require_csrf` passes requests authenticated by Bearer.
4. `UploadCreate.on_conflict: "replace" | "rename"`, default `"replace"` (web behaviour unchanged). `"rename"`: same name + same size → `skipped`; otherwise pick first free `name (N).ext` in the folder.
5. Web frontend: "Devices" section listing tokens with "Revoke".

## Error handling

- 401 from server → app marks the device signed out, pauses queue, shows notification "Sign in again".
- 404 folder (deleted) → items `FAILED` with message; auto-upload disabled until a folder is chosen again.
- 413 / too large → `FAILED`, no retry.
- 5xx / network errors → WorkManager retry with backoff.
- Media deleted from phone before upload → item `FAILED` "source missing", no retry.

## Testing

- Backend pytest: device token create/list/revoke, Bearer auth on uploads and folders, CSRF bypass only for Bearer, revoked token rejected, `on_conflict=rename` (skip on same size, `(2)` suffix, `(3)` when `(2)` exists), default stays `replace`.
- Android unit: scanner (watermark, album filter, idempotency), queue transitions.
- Android MockWebServer: `UploadWorker` happy path, resume after interruption via `GET /uploads/{id}`, 401 handling.

## Success criteria

- A photo taken in an enabled album appears in the configured archive folder after the phone is on Wi-Fi, without opening the app.
- A 2 GB video uploads without app OOM and resumes after Wi-Fi drop.
- Sharing 5 files of any type from another app lands them in the "Folder for Share" without further questions; with no folder set the app opens instead.
- Two phones uploading `IMG-20261130-WA0001.jpg` with different content both end up in the archive.
- Revoking a device in the web UI stops that phone's uploads (401).
