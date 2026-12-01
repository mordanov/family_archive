"""on_conflict=rename: app uploads never overwrite; same name + same size is skipped."""
import uuid

HDR = {"X-Requested-With": "fetch"}


async def _folder(client) -> int:
    r = await client.post("/api/v1/folders", json={"parent_id": 1, "name": f"rename-{uuid.uuid4().hex[:8]}"}, headers=HDR)
    assert r.status_code == 201, r.text
    return r.json()["id"]


async def _init(client, folder_id, name, body, on_conflict=None):
    payload = {"folder_id": folder_id, "filename": name, "size_bytes": len(body),
               "content_type": "application/octet-stream"}
    if on_conflict:
        payload["on_conflict"] = on_conflict
    r = await client.post("/api/v1/uploads", json=payload, headers=HDR)
    assert r.status_code == 200, r.text
    return r.json()


async def _finish(client, upload, body):
    r = await client.put(f"/api/v1/uploads/{upload['id']}/parts/1", content=body,
                         headers={**HDR, "Content-Type": "application/octet-stream"})
    assert r.status_code == 200, r.text
    r = await client.post(f"/api/v1/uploads/{upload['id']}/complete", headers=HDR)
    assert r.status_code == 200, r.text
    return r.json()["file"]


async def _upload(client, folder_id, name, body, on_conflict=None):
    init = await _init(client, folder_id, name, body, on_conflict)
    if init["action"] == "skipped":
        return "skipped", init["file"]
    return "uploaded", await _finish(client, init["upload"], body)


async def _names(client, folder_id):
    r = await client.get(f"/api/v1/folders/{folder_id}/children")
    assert r.status_code == 200, r.text
    return sorted((f["name"], f["size_bytes"]) for f in r.json()["files"])


async def test_default_still_replaces(auth_client):
    folder = await _folder(auth_client)
    await _upload(auth_client, folder, "a.txt", b"one")
    await _upload(auth_client, folder, "a.txt", b"three")
    assert await _names(auth_client, folder) == [("a.txt", 5)]


async def test_rename_skips_same_name_and_size(auth_client):
    folder = await _folder(auth_client)
    await _upload(auth_client, folder, "a.txt", b"abc", "rename")
    action, file = await _upload(auth_client, folder, "a.txt", b"xyz", "rename")
    assert action == "skipped"
    assert file["name"] == "a.txt"
    assert await _names(auth_client, folder) == [("a.txt", 3)]


async def test_rename_numbers_different_sizes_and_skips_numbered_duplicates(auth_client):
    folder = await _folder(auth_client)
    await _upload(auth_client, folder, "IMG.jpg", b"1", "rename")
    _, second = await _upload(auth_client, folder, "IMG.jpg", b"22", "rename")
    _, third = await _upload(auth_client, folder, "IMG.jpg", b"333", "rename")
    assert second["name"] == "IMG (2).jpg"
    assert third["name"] == "IMG (3).jpg"
    action, dup = await _upload(auth_client, folder, "IMG.jpg", b"xx", "rename")
    assert (action, dup["name"]) == ("skipped", "IMG (2).jpg")
    assert await _names(auth_client, folder) == [("IMG (2).jpg", 2), ("IMG (3).jpg", 3), ("IMG.jpg", 1)]


async def test_rename_without_extension(auth_client):
    folder = await _folder(auth_client)
    await _upload(auth_client, folder, "README", b"1", "rename")
    _, f = await _upload(auth_client, folder, "README", b"22", "rename")
    assert f["name"] == "README (2)"


async def test_rename_rechecks_name_at_complete(auth_client):
    """Two phones start uploading the same name before either completes."""
    folder = await _folder(auth_client)
    a = await _init(auth_client, folder, "WA0001.jpg", b"a", "rename")
    b = await _init(auth_client, folder, "WA0001.jpg", b"bb", "rename")
    assert a["upload"]["filename"] == b["upload"]["filename"] == "WA0001.jpg"
    assert (await _finish(auth_client, a["upload"], b"a"))["name"] == "WA0001.jpg"
    assert (await _finish(auth_client, b["upload"], b"bb"))["name"] == "WA0001 (2).jpg"


async def test_rename_skips_identical_duplicate_at_complete(auth_client):
    """The same file is queued twice and both inits pass before either completes."""
    folder = await _folder(auth_client)
    a = await _init(auth_client, folder, "IMG.jpg", b"same", "rename")
    b = await _init(auth_client, folder, "IMG.jpg", b"same", "rename")
    assert (await _finish(auth_client, a["upload"], b"same"))["name"] == "IMG.jpg"
    assert (await _finish(auth_client, b["upload"], b"same"))["name"] == "IMG.jpg"
    assert await _names(auth_client, folder) == [("IMG.jpg", 4)]


async def test_rename_complete_rechecks_status_after_lock(auth_client, monkeypatch):
    """A retried complete waits on the folder lock while the first attempt commits: it must not complete again."""
    from sqlalchemy import update

    from app.db import session as ses
    from app.models import Upload
    from app.services import upload_service

    folder = await _folder(auth_client)
    up = (await _init(auth_client, folder, "IMG.jpg", b"abc", "rename"))["upload"]
    r = await auth_client.put(f"/api/v1/uploads/{up['id']}/parts/1", content=b"abc",
                              headers={**HDR, "Content-Type": "application/octet-stream"})
    assert r.status_code == 200, r.text

    real_lock = upload_service._lock_folder_names

    async def lock_after_other_complete(db, folder_id):
        async with ses.AsyncSessionLocal() as other:
            await other.execute(update(Upload).where(Upload.id == uuid.UUID(up["id"])).values(status="completed"))
            await other.commit()
        await real_lock(db, folder_id)

    monkeypatch.setattr(upload_service, "_lock_folder_names", lock_after_other_complete)
    r = await auth_client.post(f"/api/v1/uploads/{up['id']}/complete", headers=HDR)
    assert r.status_code == 409, r.text
    assert await _names(auth_client, folder) == []
