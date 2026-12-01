"""files: photos/videos stored with a non-media content type get the type of their extension

Revision ID: 0007
Revises: 0006
Create Date: 2026-12-01
"""
from alembic import op
import sqlalchemy as sa

revision = "0007"
down_revision = "0006"
branch_labels = None
depends_on = None

# Frozen copy of app.media.content_types.MEDIA_TYPES_BY_EXT at the time of this migration.
_BY_EXT = {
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


def upgrade() -> None:
    stmt = sa.text(
        "UPDATE files SET content_type = :ct "
        "WHERE lower(name) LIKE :pattern AND lower(coalesce(content_type, '')) NOT LIKE :kind"
    )
    for ext, ct in _BY_EXT.items():
        op.execute(stmt.bindparams(ct=ct, pattern=f"%{ext}", kind=ct.split("/", 1)[0] + "/%"))


def downgrade() -> None:
    # The original (wrong) types are not kept; nothing to restore.
    pass
