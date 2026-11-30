# Family Archive

Web-based file archive for a family, backed by S3-compatible storage, with an Android app that uploads from phones.

## Language

**Device token**:
A long-lived, revocable credential issued to one phone after login, used as a Bearer token by the Android app.
_Avoid_: API key, app password

**Auto-upload**:
Background upload of new photos/videos from selected phone albums into one configured archive folder.
_Avoid_: sync, backup

**Share upload**:
Upload of arbitrary files sent to the app via Android's "Share…" menu into a folder chosen at share time.
_Avoid_: send-to, import

**Watermark**:
The moment an album was enabled for auto-upload; only media added after it is uploaded.
_Avoid_: cursor, since-date
