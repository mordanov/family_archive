from __future__ import annotations

from datetime import timedelta
from urllib.parse import quote

from fastapi import APIRouter, Depends, Header, HTTPException, Request, status
from fastapi.responses import StreamingResponse
from sqlalchemy.ext.asyncio import AsyncSession

from app.auth.dependencies import CurrentUser, require_csrf
from app.core.time import utcnow
from app.db.session import get_db
from app.media.image_rotate import rotate_image_90cw
from app.repositories import audit as audit_repo
from app.repositories import files as files_repo
from app.repositories import folders as folders_repo
from app.repositories import tags as tags_repo
from app.schemas import FileOut, FilePatch, StreamUrlOut
from app.services import download_service, preview_service
from app.storage.object_store import object_store
from app.storage.thumbnail_store import thumbnail_store
from app.utils.filenames import sanitize_name
from app.utils.range_header import parse_range

router = APIRouter()

STREAM_URL_TTL = timedelta(hours=6)


def _ip(r: Request) -> str | None:
    return r.client.host if r.client else None


@router.get("/{file_id}", response_model=FileOut)
async def get_file(file_id: int, user: CurrentUser, db: AsyncSession = Depends(get_db)):
    return await files_repo.get(db, file_id)


@router.get("/{file_id}/stream-url", response_model=StreamUrlOut)
async def stream_url(file_id: int, user: CurrentUser, db: AsyncSession = Depends(get_db)):
    f = await files_repo.get(db, file_id)
    ct = (f.content_type or "").lower()
    if not (ct.startswith("image/") or ct.startswith("video/")):
        raise HTTPException(status.HTTP_415_UNSUPPORTED_MEDIA_TYPE, "Only images and videos can be streamed")
    expires_at = utcnow() + STREAM_URL_TTL
    url = await object_store.presign_get_url(
        f.s3_key, expires_in=int(STREAM_URL_TTL.total_seconds()), response_content_type=f.content_type
    )
    return StreamUrlOut(url=url, expires_at=expires_at)


@router.patch("/{file_id}", response_model=FileOut, dependencies=[Depends(require_csrf)])
async def patch_file(file_id: int, payload: FilePatch, request: Request, user: CurrentUser, db: AsyncSession = Depends(get_db)):
    f = await files_repo.get(db, file_id)
    if payload.name is not None:
        await files_repo.rename(db, f, sanitize_name(payload.name))
        # TODO(data-migration): user.sub is a UUID string; audit log expects integer user_id
        await audit_repo.log(db, user_id=user.id, action="rename", entity_type="file", entity_id=f.id, ip=_ip(request))
    if payload.folder_id is not None and payload.folder_id != f.folder_id:
        await folders_repo.get(db, payload.folder_id)
        await files_repo.move(db, f, payload.folder_id)
        # TODO(data-migration): user.sub is a UUID string; audit log expects integer user_id
        await audit_repo.log(db, user_id=user.id, action="move", entity_type="file", entity_id=f.id, ip=_ip(request))
    return f


@router.delete("/{file_id}", status_code=status.HTTP_204_NO_CONTENT, dependencies=[Depends(require_csrf)])
async def delete_file(file_id: int, request: Request, user: CurrentUser, db: AsyncSession = Depends(get_db)):
    f = await files_repo.get(db, file_id)
    await files_repo.soft_delete(db, f)
    # TODO(data-migration): user.sub is a UUID string; audit log expects integer user_id
    await audit_repo.log(db, user_id=user.id, action="delete", entity_type="file", entity_id=f.id, ip=_ip(request))
    return None


async def _read_s3_file(key: str) -> bytes:
    iterator, _ = await object_store.get_object_stream(key)
    chunks: list[bytes] = []
    async for chunk in iterator:
        chunks.append(chunk)
    return b"".join(chunks)


@router.post("/{file_id}/rotate", response_model=FileOut, dependencies=[Depends(require_csrf)])
async def rotate_file(file_id: int, request: Request, user: CurrentUser, db: AsyncSession = Depends(get_db)):
    f = await files_repo.get(db, file_id)
    ct = (f.content_type or "").lower()
    if not ct.startswith("image/"):
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "Only images can be rotated")

    data = await _read_s3_file(f.s3_key)
    rotated = await rotate_image_90cw(data)

    await object_store.put_object(f.s3_key, rotated, f.content_type)
    await thumbnail_store.delete_for(f.uuid)

    f.size_bytes = len(rotated)
    f.has_thumbnail = False
    # TODO(data-migration): user.sub is a UUID string; audit log expects integer user_id
    await audit_repo.log(db, user_id=user.id, action="rotate", entity_type="file", entity_id=f.id, ip=_ip(request))
    await db.commit()
    await db.refresh(f)

    await preview_service.generate_for_new_file(f)
    return f


async def _stream_file_response(
    file_id: int,
    db: AsyncSession,
    range_header: str | None,
    attachment: bool,
    *,
    user_id: int | None = None,
    username: str | None = None,
    ip: str | None = None,
):
    f = await files_repo.get(db, file_id)
    rng = parse_range(range_header, f.size_bytes)
    if rng:
        iterator, meta = await object_store.get_object_stream(f.s3_key, range_header=f"bytes={rng.start}-{rng.end}")
        total_bytes = rng.length
        headers = {
            "Content-Length": str(rng.length),
            "Content-Range": f"bytes {rng.start}-{rng.end}/{f.size_bytes}",
            "Accept-Ranges": "bytes",
        }
        status_code = 206
    else:
        iterator, meta = await object_store.get_object_stream(f.s3_key)
        total_bytes = f.size_bytes
        headers = {"Content-Length": str(f.size_bytes), "Accept-Ranges": "bytes"}
        status_code = 200
    if attachment:
        headers["Content-Disposition"] = f"attachment; filename*=UTF-8''{quote(f.name)}"
        iterator = await download_service.track_stream(
            iterator,
            file_id=f.id,
            filename=f.name,
            source="direct",
            total_bytes=total_bytes,
            user_id=user_id,
            username=username,
            ip=ip,
        )
    headers["X-Content-Type-Options"] = "nosniff"
    return StreamingResponse(iterator, status_code=status_code, media_type=f.content_type, headers=headers)


@router.get("/{file_id}/raw")
async def raw(file_id: int, user: CurrentUser, db: AsyncSession = Depends(get_db),
              range: str | None = Header(default=None)):
    return await _stream_file_response(file_id, db, range, attachment=False)


@router.get("/{file_id}/download")
async def download(file_id: int, request: Request, user: CurrentUser, db: AsyncSession = Depends(get_db),
                   range: str | None = Header(default=None)):
    # TODO(data-migration): user.sub is a UUID string; audit log expects integer user_id
    await audit_repo.log(db, user_id=user.id, action="download", entity_type="file", entity_id=file_id, ip=_ip(request))
    return await _stream_file_response(
        file_id,
        db,
        range,
        attachment=True,
        user_id=getattr(user, "id", None),
        username=getattr(user, "username", None) or getattr(user, "sub", None),
        ip=_ip(request),
    )


# --- tags on files ---
@router.post("/{file_id}/tags/{tag_id}", status_code=204, dependencies=[Depends(require_csrf)])
async def attach_tag(file_id: int, tag_id: int, user: CurrentUser, db: AsyncSession = Depends(get_db)):
    await files_repo.get(db, file_id)
    await tags_repo.get(db, tag_id)
    await tags_repo.attach(db, file_id, tag_id)
    return None


@router.delete("/{file_id}/tags/{tag_id}", status_code=204, dependencies=[Depends(require_csrf)])
async def detach_tag(file_id: int, tag_id: int, user: CurrentUser, db: AsyncSession = Depends(get_db)):
    await tags_repo.detach(db, file_id, tag_id)
    return None

