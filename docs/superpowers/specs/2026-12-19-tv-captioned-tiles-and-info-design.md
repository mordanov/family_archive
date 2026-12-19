# TV: captioned tiles and long-press info (short design)

## Intent
In the TV grid every image, video and PDF is a tile with a thumbnail and the file name under it. Long-pressing OK on such a tile opens an info panel about that file. Short press behaves as today.

## Design
- **Tile:** thumbnail (16:9, as now; video keeps its play badge) with the file name below it (max 2 lines, ellipsis). Folders are unchanged (they already show their name). Tile/row height grows by the caption; the grid stays 5 columns.
- **Long press:** `Card(onLongClick = ...)` in `TileGrid`; it opens an info panel (modal overlay, Back closes it, focus returns to the tile). Works in Folders and Recent.
- **Panel content** (always: file name):
  - image: size, date (from the listing; nothing to fetch);
  - video: duration, video codec + resolution, audio codec (from `GET files/{id}/meta`; shows "Loading…", then the facts, or "No details" on failure);
  - pdf: page count (`GET files/{id}/pdf/info`, already used by the PDF viewer), plus size and date.
- **Backend (needed):** `GET /api/v1/files/{file_id}/meta` is outside the guest allowlist, so a guest TV would get 403 ("Недоступно на этом телевизоре"). Add it to `GUEST_ROUTES` (the subtree check applies automatically) and update the guest test that currently lists `/meta` as forbidden. Side effect: a guest token can read a guest-folder image's EXIF through `/meta`; it can already download that image, so I treat this as acceptable. The TV never calls `/meta` for images.
- **Android API:** `ArchiveApi.fileMeta(id)` returning a small DTO with optional `duration` (seconds), `video_codec`, `audio_codec`, `width`, `height`.
- **Strings:** RU + EN for the labels (duration, video, audio, pages, size, date, loading, no details).

## Approaches
(A) caption under the thumbnail (**chosen**: always readable, doesn't cover the picture); (B) caption overlaid on the thumbnail's bottom (keeps tiles compact but hides part of the picture and is hard to read on bright photos).

## Non-goals
Info in the full-screen viewer, GPS/EXIF details for photos, editing anything, caching the meta responses.

## Left to the builder
Exact caption typography/spacing, panel layout, formatting of codec/resolution line, whether the panel reuses `Modal`-like composables already in the app.
