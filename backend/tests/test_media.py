"""Media endpoints for the TV: presigned stream URLs, Recent feed, Random images."""
import uuid
from datetime import datetime, timedelta, timezone
from urllib.parse import parse_qs, urlparse

import httpx


async def _db():
    from app.db import session as ses
    return ses.AsyncSessionLocal()


async def _insert_file(
    name: str,
    content_type: str,
    *,
    created_at: datetime | None = None,
    deleted: bool = False,
    s3_key: str | None = None,
) -> int:
    """Insert a File row directly (no S3 object unless the caller uploads one to s3_key)."""
    from app.core.time import utcnow
    from app.models import File
    async with await _db() as db:
        f = File(
            folder_id=1,
            name=f"{uuid.uuid4().hex[:8]}-{name}",
            size_bytes=10,
            content_type=content_type,
            s3_key=s3_key or f"test/{uuid.uuid4()}",
            created_at=created_at or utcnow(),
            deleted_at=utcnow() if deleted else None,
        )
        db.add(f)
        await db.commit()
        return f.id


async def test_stream_url_is_presigned_for_images(auth_client):
    from app.storage.object_store import object_store
    key = f"test/{uuid.uuid4()}.jpg"
    await object_store.put_object(key, b"jpeg-bytes", "image/jpeg")
    fid = await _insert_file("photo.jpg", "image/jpeg", s3_key=key)

    r = await auth_client.get(f"/api/v1/files/{fid}/stream-url")
    assert r.status_code == 200, r.text
    body = r.json()
    query = parse_qs(urlparse(body["url"]).query)
    assert query["X-Amz-Expires"] == ["21600"]
    assert query["response-content-type"] == ["image/jpeg"]
    ttl = datetime.fromisoformat(body["expires_at"]) - datetime.now(timezone.utc)
    assert timedelta(hours=5, minutes=59) < ttl <= timedelta(hours=6)

    async with httpx.AsyncClient() as s3:
        got = await s3.get(body["url"])
    assert got.status_code == 200
    assert got.content == b"jpeg-bytes"


async def test_stream_url_only_for_media(auth_client):
    video = await _insert_file("clip.mp4", "video/mp4")
    pdf = await _insert_file("doc.pdf", "application/pdf")
    r = await auth_client.get(f"/api/v1/files/{video}/stream-url")
    assert r.status_code == 200
    assert parse_qs(urlparse(r.json()["url"]).query)["response-content-type"] == ["video/mp4"]
    assert (await auth_client.get(f"/api/v1/files/{pdf}/stream-url")).status_code == 415


async def test_stream_url_not_for_deleted_files(auth_client):
    fid = await _insert_file("gone.jpg", "image/jpeg", deleted=True)
    assert (await auth_client.get(f"/api/v1/files/{fid}/stream-url")).status_code == 404
