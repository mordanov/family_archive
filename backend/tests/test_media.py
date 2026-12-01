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


async def _all_recent_ids(client, limit: int = 2) -> list[int]:
    ids: list[int] = []
    cursor = None
    for _ in range(1000):
        params = {"limit": limit}
        if cursor:
            params["cursor"] = cursor
        r = await client.get("/api/v1/media/recent", params=params)
        assert r.status_code == 200, r.text
        body = r.json()
        assert len(body["files"]) <= limit
        for f in body["files"]:
            assert f["content_type"].split("/")[0] in ("image", "video")
        ids += [f["id"] for f in body["files"]]
        cursor = body["next_cursor"]
        if cursor is None:
            return ids
    raise AssertionError("recent paging did not terminate")


async def test_recent_newest_first_paged_and_filtered(auth_client):
    base = datetime(2001, 1, 1, tzinfo=timezone.utc)
    old = await _insert_file("old.jpg", "image/jpeg", created_at=base)
    tie_a = await _insert_file("tie-a.jpg", "image/jpeg", created_at=base + timedelta(hours=1))
    tie_b = await _insert_file("tie-b.png", "image/png", created_at=base + timedelta(hours=1))
    video = await _insert_file("clip.mp4", "video/mp4", created_at=base + timedelta(minutes=90))
    newest = await _insert_file("new.heic", "image/heic", created_at=base + timedelta(hours=2))
    deleted = await _insert_file("deleted.jpg", "image/jpeg", created_at=base + timedelta(hours=3), deleted=True)
    pdf = await _insert_file("doc.pdf", "application/pdf", created_at=base + timedelta(hours=4))

    ids = await _all_recent_ids(auth_client, limit=2)

    assert len(ids) == len(set(ids))
    expected = [newest, video, tie_b, tie_a, old]
    assert [i for i in ids if i in set(expected)] == expected
    assert deleted not in ids
    assert pdf not in ids


async def test_recent_limits_and_bad_cursor(auth_client):
    r = await auth_client.get("/api/v1/media/recent")
    assert r.status_code == 200
    assert len(r.json()["files"]) <= 60
    assert (await auth_client.get("/api/v1/media/recent", params={"limit": 0})).status_code == 422
    assert (await auth_client.get("/api/v1/media/recent", params={"limit": 201})).status_code == 422
    assert (await auth_client.get("/api/v1/media/recent", params={"cursor": "garbage"})).status_code == 400


async def test_random_returns_only_images(auth_client):
    image = await _insert_file("frame.jpg", "image/jpeg")
    video = await _insert_file("frame.mp4", "video/mp4")
    pdf = await _insert_file("frame.pdf", "application/pdf")
    gone = await _insert_file("frame-gone.jpg", "image/jpeg", deleted=True)

    r = await auth_client.get("/api/v1/media/random", params={"count": 200})
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["next_cursor"] is None
    ids = [f["id"] for f in body["files"]]
    assert all(f["content_type"].startswith("image/") for f in body["files"])
    assert image in ids
    assert video not in ids and pdf not in ids and gone not in ids

    small = await auth_client.get("/api/v1/media/random", params={"count": 1})
    assert len(small.json()["files"]) == 1
    assert (await auth_client.get("/api/v1/media/random", params={"count": 0})).status_code == 422
