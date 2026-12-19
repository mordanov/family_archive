HDR = {"X-Requested-With": "fetch"}


async def test_create_list_rename_delete_folder(auth_client):
    # Create
    r = await auth_client.post("/api/v1/folders", json={"parent_id": 1, "name": "Photos"}, headers=HDR)
    assert r.status_code == 201, r.text
    fid = r.json()["id"]

    # Duplicate name → conflict
    r2 = await auth_client.post("/api/v1/folders", json={"parent_id": 1, "name": "photos"}, headers=HDR)
    assert r2.status_code == 409

    # List children of root
    r = await auth_client.get("/api/v1/folders/1/children")
    assert any(f["id"] == fid for f in r.json()["folders"])

    # Rename
    r = await auth_client.patch(f"/api/v1/folders/{fid}", json={"name": "Pics"}, headers=HDR)
    assert r.status_code == 200
    assert r.json()["name"] == "Pics"

    # Delete (soft)
    r = await auth_client.delete(f"/api/v1/folders/{fid}", headers=HDR)
    assert r.status_code == 204

    # Now invisible
    r = await auth_client.get("/api/v1/folders/1/children")
    assert not any(f["id"] == fid for f in r.json()["folders"])


async def test_cannot_delete_root(auth_client):
    r = await auth_client.delete("/api/v1/folders/1", headers=HDR)
    assert r.status_code == 409



async def _upload_to(client, folder_id, name, body):
    init = await client.post(
        "/api/v1/uploads",
        json={"folder_id": folder_id, "filename": name, "size_bytes": len(body), "content_type": "application/octet-stream"},
        headers=HDR,
    )
    up = init.json()["upload"]
    await client.put(f"/api/v1/uploads/{up['id']}/parts/1", content=body, headers={**HDR, "Content-Type": "application/octet-stream"})
    await client.post(f"/api/v1/uploads/{up['id']}/complete", headers=HDR)


async def _tree(client, tag):
    """Top (1 file) -> Mid (2 files) -> Leaf (1 file), plus an empty folder next to Mid."""
    top = (await client.post("/api/v1/folders", json={"parent_id": 1, "name": f"Top{tag}"}, headers=HDR)).json()["id"]
    mid = (await client.post("/api/v1/folders", json={"parent_id": top, "name": "Mid"}, headers=HDR)).json()["id"]
    leaf = (await client.post("/api/v1/folders", json={"parent_id": mid, "name": "Leaf"}, headers=HDR)).json()["id"]
    await client.post("/api/v1/folders", json={"parent_id": top, "name": "Empty"}, headers=HDR)
    await _upload_to(client, top, "t.txt", b"top")
    await _upload_to(client, mid, "m1.txt", b"mid-one")
    await _upload_to(client, mid, "m2.txt", b"mid-two!")
    await _upload_to(client, leaf, "l.txt", b"leaf")
    return top, mid, leaf


async def test_listing_has_direct_counts_only(auth_client):
    top, mid, _ = await _tree(auth_client, "A")

    r = await auth_client.get(f"/api/v1/folders/{top}/children")

    by_name = {f["name"]: f for f in r.json()["folders"]}
    assert (by_name["Mid"]["folder_count"], by_name["Mid"]["file_count"]) == (1, 2)  # Leaf's file is not counted
    assert (by_name["Empty"]["folder_count"], by_name["Empty"]["file_count"]) == (0, 0)
    root = {f["name"]: f for f in (await auth_client.get("/api/v1/folders/1/children")).json()["folders"]}
    assert (root["TopA"]["folder_count"], root["TopA"]["file_count"]) == (2, 1)


async def test_stats_are_recursive_and_skip_deleted(auth_client):
    top, mid, leaf = await _tree(auth_client, "B")

    r = await auth_client.get(f"/api/v1/folders/{top}/stats")
    assert r.json() == {"file_count": 4, "total_bytes": len(b"top") + len(b"mid-one") + len(b"mid-two!") + len(b"leaf")}

    await auth_client.delete(f"/api/v1/folders/{leaf}", headers=HDR)
    assert (await auth_client.get(f"/api/v1/folders/{top}/stats")).json()["file_count"] == 3
    assert (await auth_client.get("/api/v1/folders/999999/stats")).status_code == 404


async def test_folder_download_is_a_zip_with_relative_paths(auth_client):
    import io
    import zipfile

    top, _, _ = await _tree(auth_client, "C")

    r = await auth_client.get(f"/api/v1/folders/{top}/download")

    assert r.status_code == 200
    assert r.headers["content-type"] == "application/zip"
    assert "TopC.zip" in r.headers["content-disposition"]
    z = zipfile.ZipFile(io.BytesIO(r.content))
    assert z.testzip() is None
    assert {n: z.read(n) for n in z.namelist()} == {
        "t.txt": b"top", "Mid/m1.txt": b"mid-one", "Mid/m2.txt": b"mid-two!", "Mid/Leaf/l.txt": b"leaf",
    }


async def test_empty_folder_download_is_a_valid_empty_zip(auth_client):
    import io
    import zipfile

    empty = (await auth_client.post("/api/v1/folders", json={"parent_id": 1, "name": "Nothing"}, headers=HDR)).json()["id"]

    r = await auth_client.get(f"/api/v1/folders/{empty}/download")

    assert r.status_code == 200
    assert zipfile.ZipFile(io.BytesIO(r.content)).namelist() == []
