from __future__ import annotations

import uuid as uuid_lib

from fastapi import APIRouter, Depends, Form, HTTPException, Path, Request, UploadFile, status
from sqlalchemy.ext.asyncio import AsyncSession

from app.auth.dependencies import CurrentUser, require_csrf
from app.core.config import settings
from app.core.errors import TooLarge
from app.db.session import get_db
from app.schemas import (
    UploadCompleteOut,
    UploadCreate,
    UploadInitOut,
    UploadOut,
    UploadPartInfo,
    FileOut,
)
from app.services import upload_service

router = APIRouter()


def _ip(r: Request) -> str | None:
    return r.client.host if r.client else None


def _to_out(up) -> UploadOut:
    return UploadOut(
        id=up.id,
        folder_id=up.folder_id,
        filename=up.filename,
        size_bytes=up.size_bytes,
        content_type=up.content_type,
        chunk_size=up.chunk_size,
        total_parts=up.total_parts,
        status=up.status,
        parts=[UploadPartInfo(part_number=p.part_number, size=p.size_bytes, etag=p.etag) for p in up.parts],
    )


@router.post("", response_model=UploadInitOut, dependencies=[Depends(require_csrf)])
async def init(payload: UploadCreate, request: Request, user: CurrentUser, db: AsyncSession = Depends(get_db)):
    result = await upload_service.init_upload(
        db,
        user_id=user.id,
        folder_id=payload.folder_id,
        filename=payload.filename,
        size_bytes=payload.size_bytes,
        content_type=payload.content_type,
        on_conflict=payload.on_conflict,
        ip=_ip(request),
    )
    if isinstance(result, dict) and result.get("action") == "skipped":
        return UploadInitOut(action="skipped", file=FileOut.model_validate(result["file"]))
    return UploadInitOut(action="uploading", upload=_to_out(result))


@router.get("/{upload_id}", response_model=UploadOut)
async def info(upload_id: uuid_lib.UUID, user: CurrentUser, db: AsyncSession = Depends(get_db)):
    up = await upload_service.resume_info(db, upload_id=upload_id, user_id=user.id)
    return _to_out(up)


@router.put("/{upload_id}/parts/{part_number}", dependencies=[Depends(require_csrf)])
async def upload_part(
    upload_id: uuid_lib.UUID,
    part_number: int = Path(..., ge=1, le=10000),
    user: CurrentUser = None,
    db: AsyncSession = Depends(get_db),
    request: Request = None,
):
    body = await request.body()
    if len(body) > settings.CHUNK_SIZE_BYTES + 1024:
        raise TooLarge("Chunk too large")
    etag = await upload_service.receive_part(
        db, upload_id=upload_id, user_id=user.id, part_number=part_number, body=body
    )
    return {"part_number": part_number, "size": len(body), "etag": etag}


@router.post("/{upload_id}/complete", response_model=UploadCompleteOut, dependencies=[Depends(require_csrf)])
async def complete(upload_id: uuid_lib.UUID, request: Request, user: CurrentUser, db: AsyncSession = Depends(get_db)):
    file = await upload_service.complete_upload(db, upload_id=upload_id, user_id=user.id, ip=_ip(request))
    return UploadCompleteOut(file=FileOut.model_validate(file))


@router.post("/sortout", response_model=FileOut)
async def sortout(
    request: Request,
    file: UploadFile,
    folder_id: int = Form(...),
    db: AsyncSession = Depends(get_db),
):
    """Single-shot upload for the file-uploader bot; authenticated via X-API-Key header."""
    if not settings.SORTOUT_API_KEY or request.headers.get("X-API-Key") != settings.SORTOUT_API_KEY:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Invalid API key")

    body = await file.read()
    filename = file.filename or "upload"
    content_type = file.content_type or "application/octet-stream"
    ip = request.client.host if request.client else None

    result = await upload_service.init_upload(
        db,
        user_id=settings.SORTOUT_USER_ID,
        folder_id=folder_id,
        filename=filename,
        size_bytes=len(body),
        content_type=content_type,
        ip=ip,
    )
    if isinstance(result, dict) and result.get("action") == "skipped":
        return FileOut.model_validate(result["file"])

    up = result
    chunk = settings.CHUNK_SIZE_BYTES
    for i in range(up.total_parts):
        await upload_service.receive_part(
            db,
            upload_id=up.id,
            user_id=settings.SORTOUT_USER_ID,
            part_number=i + 1,
            body=body[i * chunk : (i + 1) * chunk],
        )

    completed = await upload_service.complete_upload(
        db, upload_id=up.id, user_id=settings.SORTOUT_USER_ID, ip=ip
    )
    return FileOut.model_validate(completed)


@router.delete("/{upload_id}", status_code=status.HTTP_204_NO_CONTENT, dependencies=[Depends(require_csrf)])
async def abort(upload_id: uuid_lib.UUID, request: Request, user: CurrentUser, db: AsyncSession = Depends(get_db)):
    await upload_service.abort_upload(db, upload_id=upload_id, user_id=user.id, ip=_ip(request))
    return None

