"""Pydantic v2 DTOs for API."""
from __future__ import annotations

import uuid as uuid_lib
from datetime import datetime
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field


class _ORM(BaseModel):
    model_config = ConfigDict(from_attributes=True)


# ---------- auth ----------
class LoginRequest(BaseModel):
    username: str = Field(min_length=1, max_length=255)
    password: str = Field(min_length=1, max_length=1024)
    remember_me: bool = False


class UserOut(_ORM):
    id: int
    username: str


# ---------- folders ----------
class FolderOut(_ORM):
    id: int
    parent_id: int | None
    name: str
    created_at: datetime
    updated_at: datetime


class FolderCreate(BaseModel):
    parent_id: int
    name: str = Field(min_length=1, max_length=255)


class FolderPatch(BaseModel):
    name: str | None = Field(default=None, min_length=1, max_length=255)
    parent_id: int | None = None


class Breadcrumb(BaseModel):
    id: int
    name: str


class FolderDetail(BaseModel):
    folder: FolderOut
    breadcrumb: list[Breadcrumb]


# ---------- files ----------
class TagOut(_ORM):
    id: int
    name: str
    color: str | None = None


class FileOut(_ORM):
    id: int
    uuid: uuid_lib.UUID
    folder_id: int
    name: str
    size_bytes: int
    content_type: str
    has_thumbnail: bool
    has_poster: bool
    created_at: datetime
    updated_at: datetime
    tags: list[TagOut] = []


class FilePatch(BaseModel):
    name: str | None = Field(default=None, min_length=1, max_length=255)
    folder_id: int | None = None


class FolderWithCounts(FolderOut):
    """A listed sub-folder with its direct (non-recursive) content counts."""

    folder_count: int = 0
    file_count: int = 0


class FolderStats(BaseModel):
    """Recursive totals under a folder."""

    file_count: int
    total_bytes: int


class BundleOut(BaseModel):
    folder_id: int
    bundle_id: uuid_lib.UUID
    files: list[FileOut]


class FolderListing(BaseModel):
    folders: list[FolderWithCounts]
    files: list[FileOut]
    next_cursor: str | None = None


class ThumbnailPrewarmIn(BaseModel):
    file_ids: list[int] = Field(default_factory=list, min_length=1, max_length=64)


# ---------- uploads ----------
class UploadCreate(BaseModel):
    folder_id: int
    filename: str = Field(min_length=1, max_length=255)
    size_bytes: int = Field(ge=0)
    content_type: str = Field(min_length=1, max_length=255)
    on_conflict: Literal["replace", "rename"] = "replace"


class UploadPartInfo(BaseModel):
    part_number: int
    size: int
    etag: str


class UploadOut(BaseModel):
    id: uuid_lib.UUID
    folder_id: int
    filename: str
    size_bytes: int
    content_type: str
    chunk_size: int
    total_parts: int
    status: str
    parts: list[UploadPartInfo]


class UploadCompleteOut(BaseModel):
    file: FileOut


class UploadInitOut(BaseModel):
    action: Literal["uploading", "skipped"]
    upload: UploadOut | None = None
    file: FileOut | None = None


# ---------- tags ----------
class TagCreate(BaseModel):
    name: str = Field(min_length=1, max_length=64)
    color: str | None = Field(default=None, max_length=16)


# ---------- shares ----------
class ShareCreate(BaseModel):
    target_type: Literal["file", "folder"]
    file_id: int | None = None
    folder_id: int | None = None
    password: str | None = Field(default=None, min_length=1, max_length=128)
    expires_at: datetime | None = None
    max_downloads: int | None = Field(default=None, ge=1)


class FolderLinksCreate(BaseModel):
    folder_id: int
    expires_at: datetime | None = None


class FolderLinkOut(BaseModel):
    file_id: int
    path: str
    token: str


class ShareOut(_ORM):
    id: int
    token: str
    target_type: str
    file_id: int | None
    folder_id: int | None
    has_password: bool
    expires_at: datetime | None
    max_downloads: int | None
    download_count: int
    created_at: datetime
    revoked_at: datetime | None


class SharePublicMeta(BaseModel):
    token: str
    target_type: str
    name: str
    requires_password: bool
    expires_at: datetime | None
    files: list[FileOut] | None = None
    folders: list[FolderOut] | None = None


class ShareUnlock(BaseModel):
    password: str


# ---------- audit ----------
class AuditEntry(_ORM):
    id: int
    user_id: int | None
    action: str
    entity_type: str | None
    entity_id: int | None
    extra_data: dict | None
    ip: str | None
    created_at: datetime


# ---------- zip ----------
class ZipEntry(BaseModel):
    path: str
    is_dir: bool
    size: int
    compressed_size: int
    modified: datetime | None


# ---------- downloads ----------
class DownloadItemOut(BaseModel):
    id: uuid_lib.UUID
    file_id: int | None
    filename: str
    source: Literal["direct", "share"]
    username: str | None = None
    share_id: int | None = None
    ip: str | None = None
    total_bytes: int
    bytes_sent: int
    progress_pct: float
    speed_bps: int
    status: Literal["active", "completed", "aborted", "error"]
    started_at: datetime
    updated_at: datetime
    finished_at: datetime | None = None


class DownloadsOverview(BaseModel):
    active: list[DownloadItemOut]
    history: list[DownloadItemOut]




# ---------- device tokens ----------
class DeviceTokenCreate(BaseModel):
    username: str
    password: str
    device_name: str = Field(min_length=1, max_length=100)


class DeviceTokenCreated(BaseModel):
    id: int
    name: str
    token: str


class DeviceTokenOut(_ORM):
    id: int
    name: str
    created_at: datetime
    last_used_at: datetime | None


# ---------- device pairing / devices ----------
DeviceKind = Literal["phone", "tv"]
DeviceRole = Literal["family", "guest"]


class PairingCreate(BaseModel):
    device_name: str = Field(min_length=1, max_length=100)
    device_kind: DeviceKind


class PairingCreated(BaseModel):
    pairing_id: uuid_lib.UUID
    code: str
    poll_secret: str
    expires_at: datetime
    poll_interval: int = 3


class PairingPoll(BaseModel):
    poll_secret: str = Field(min_length=1, max_length=128)


class PairingToken(BaseModel):
    token: str
    device_token_id: int


class PairingConfirm(BaseModel):
    code: str = Field(pattern=r"^\d{6}$")
    role: DeviceRole = "family"


class PairingConfirmed(BaseModel):
    device_name: str
    device_kind: DeviceKind
    role: DeviceRole


class DeviceOut(BaseModel):
    id: int
    name: str
    kind: DeviceKind
    role: DeviceRole
    owner_username: str
    requested_at: datetime
    request_ip: str | None
    confirmed_at: datetime
    last_used_at: datetime | None


# ---------- media ----------
class StreamUrlOut(BaseModel):
    url: str
    expires_at: datetime


class MediaPage(BaseModel):
    files: list[FileOut]
    next_cursor: str | None = None
