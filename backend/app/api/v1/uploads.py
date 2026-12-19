from __future__ import annotations

import uuid as uuid_lib

from fastapi import APIRouter, Depends, Form, HTTPException, Path, Request, UploadFile, status
from sqlalchemy.ext.asyncio import AsyncSession

from app.auth.dependencies import CurrentUser, require_csrf
from app.core.config import settings
from app.auth.api_key import check_api_key
from app.core.errors import BadRequest, TooLarge
from app.db.session import get_db
from app.schemas import (
    UploadCompleteOut,
    UploadCreate,
    UploadInitOut,
    UploadOut,
    UploadPartInfo,
    FileOut,
    BundleOut,
)
from app.repositories import files as files_repo
from app.repositories import folders as folders_repo
from app.services import upload_service
from app.utils.filenames import sanitize_name
from app.utils.ratelimit import RateLimiter

router = APIRouter()

# Counts only WRONG sortout keys per IP; a blocked IP is refused even with the right key.
_sortout_limiter = RateLimiter(settings.MAX_LOGIN_ATTEMPTS_PER_15MIN, 900)
_bundle_limiter = RateLimiter(settings.MAX_LOGIN_ATTEMPTS_PER_15MIN, 900)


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
    check_api_key(request, settings.SORTOUT_API_KEY, _sortout_limiter, "sortout")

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


@router.put("/bundle/{bundle_id}", response_model=BundleOut)
async def put_bundle(
    bundle_id: uuid_lib.UUID,
    request: Request,
    files: list[UploadFile],
    db: AsyncSession = Depends(get_db),
):
    """Set the files of one bundle: sub-folder `<bundle_id>` of BUNDLE_PARENT_FOLDER_ID gets exactly these files.

    Machine-to-machine (X-API-Key, internal network only). Repeating the call overwrites: same-name files are
    replaced whatever their size, files missing from the new set go to the trash.
    Not transactional across S3 and the DB: a failure part-way leaves old versions in the trash; repeat the call.
    """
    check_api_key(request, settings.BUNDLE_API_KEY, _bundle_limiter, "bundle")
    if not files:
        raise BadRequest("At least one file is required")
    if len(files) > settings.BUNDLE_MAX_FILES:
        raise BadRequest(f"At most {settings.BUNDLE_MAX_FILES} files per bundle")
    names = [sanitize_name(f.filename or "") for f in files]
    if len({n.lower() for n in names}) != len(names):
        raise BadRequest("Duplicate file names in one bundle")

    user_id, ip = settings.BUNDLE_USER_ID, (request.client.host if request.client else None)
    name = str(bundle_id)
    folder = next((f for f in await folders_repo.list_children(db, settings.BUNDLE_PARENT_FOLDER_ID) if f.name.lower() == name), None)
    if folder is None:
        folder = await folders_repo.create(db, settings.BUNDLE_PARENT_FOLDER_ID, name, user_id)

    done = []
    for upload, file_name in zip(files, names):
        body = await upload.read()
        existing = await files_repo.get_by_name(db, folder.id, file_name)
        if existing is not None:  # replace even when the size is equal (init_upload would skip that)
            await files_repo.soft_delete(db, existing)
        up = await upload_service.init_upload(
            db, user_id=user_id, folder_id=folder.id, filename=file_name, size_bytes=len(body),
            content_type=upload.content_type or "application/octet-stream", ip=ip,
        )
        chunk = settings.CHUNK_SIZE_BYTES
        for i in range(up.total_parts):
            await upload_service.receive_part(
                db, upload_id=up.id, user_id=user_id, part_number=i + 1, body=body[i * chunk : (i + 1) * chunk]
            )
        done.append(await upload_service.complete_upload(db, upload_id=up.id, user_id=user_id, ip=ip))

    kept = {f.id for f in done}
    for stale in await files_repo.list_in_folder(db, folder.id):
        if stale.id not in kept:
            await files_repo.soft_delete(db, stale)
    return BundleOut(folder_id=folder.id, bundle_id=bundle_id, files=[FileOut.model_validate(f) for f in done])


@router.delete("/{upload_id}", status_code=status.HTTP_204_NO_CONTENT, dependencies=[Depends(require_csrf)])
async def abort(upload_id: uuid_lib.UUID, request: Request, user: CurrentUser, db: AsyncSession = Depends(get_db)):
    await upload_service.abort_upload(db, upload_id=upload_id, user_id=user.id, ip=_ip(request))
    return None

