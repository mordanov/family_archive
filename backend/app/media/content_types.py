"""Content type of an uploaded file, corrected from its extension for photos and videos.

Clients often declare media as `application/octet-stream` or an odd type (bots, some Windows
browsers send `application/x-troff-msvideo` for .avi). Everything that treats a file as media —
previews, streaming, the TV app — goes by `image/*` / `video/*`, so those files would be hidden.
"""
from pathlib import PurePosixPath

MEDIA_TYPES_BY_EXT = {
    ".jpg": "image/jpeg",
    ".jpeg": "image/jpeg",
    ".png": "image/png",
    ".gif": "image/gif",
    ".webp": "image/webp",
    ".avif": "image/avif",
    ".heic": "image/heic",
    ".mp4": "video/mp4",
    ".m4v": "video/x-m4v",
    ".mov": "video/quicktime",
    ".webm": "video/webm",
    ".mkv": "video/x-matroska",
    ".avi": "video/x-msvideo",
    ".3gp": "video/3gpp",
}


def normalize_content_type(filename: str, declared: str | None) -> str:
    """The declared type, unless the extension names a photo/video the declared type doesn't agree with."""
    declared = (declared or "").strip() or "application/octet-stream"
    by_ext = MEDIA_TYPES_BY_EXT.get(PurePosixPath(filename).suffix.lower())
    if by_ext is None:
        return declared
    kind = by_ext.split("/", 1)[0] + "/"
    return declared if declared.lower().startswith(kind) else by_ext
