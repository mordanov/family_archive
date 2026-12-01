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
Upload of arbitrary files sent to the app via Android's "Share…" menu into the share folder.
_Avoid_: send-to, import

**Share folder**:
The archive folder chosen in the phone app's settings that every share upload goes to; separate from the auto-upload folder.
_Avoid_: share target folder, destination

**Watermark**:
The moment an album was enabled for auto-upload; only media added after it is uploaded.
_Avoid_: cursor, since-date

**Pairing code**:
A short-lived 6-digit code shown on a TV; a signed-in user enters it on the website to issue that TV a device token.
_Avoid_: PIN, activation code

**Device**:
A phone or TV holding a device token; listed on the website's Devices page, where it can be revoked.
_Avoid_: client, session

**Device role**:
What a paired TV may see, chosen when its pairing code is confirmed: _Family_ (the whole archive) or _Guest_ (only the Guest folder and below). Changing it requires re-pairing.
_Avoid_: permission level, access mode

**Guest folder**:
The single folder whose subtree a Guest device can see.
_Avoid_: public folder, shared folder (shares are a separate feature)

**Photo frame**:
Full-screen display of random archive photos on the TV, meant to run unattended.
_Avoid_: screensaver (that is the Android system feature that may host it), ambient mode

**Resume position**:
Where playback of a video stopped on a given TV, stored only on that TV.
_Avoid_: bookmark, progress
