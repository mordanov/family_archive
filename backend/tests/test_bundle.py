import uuid

import pytest

from app.api.v1 import uploads
from app.core.config import settings
from app.utils.ratelimit import RateLimiter

KEY = "bundle-key"
HDR = {"X-Requested-With": "fetch"}


@pytest.fixture
def bundle(monkeypatch):
    monkeypatch.setattr(settings, "BUNDLE_API_KEY", KEY)
    monkeypatch.setattr(settings, "BUNDLE_MAX_FILES", 3)
    monkeypatch.setattr(uploads, "_bundle_limiter", RateLimiter(3, 900))


async def _put(client, bundle_id, files, key=KEY):
    headers = {"X-API-Key": key} if key is not None else {}
    return await client.put(
        f"/api/v1/uploads/bundle/{bundle_id}", headers=headers,
        files=[("files", (name, body, "text/markdown")) for name, body in files],
    )


async def _names(client, folder_id):
    listing = (await client.get(f"/api/v1/folders/{folder_id}/children")).json()
    return {f["name"] for f in listing["files"]}


async def test_creates_folder_named_by_uuid_with_all_files(auth_client, bundle):
    bid = uuid.uuid4()

    r = await _put(auth_client, bid, [("a.md", b"# a"), ("b.md", b"# b")])

    assert r.status_code == 200, r.text
    body = r.json()
    assert body["bundle_id"] == str(bid) and {f["name"] for f in body["files"]} == {"a.md", "b.md"}
    assert await _names(auth_client, body["folder_id"]) == {"a.md", "b.md"}
    root = (await auth_client.get("/api/v1/folders/1/children")).json()["folders"]
    assert any(f["name"] == str(bid) and f["file_count"] == 2 for f in root)  # visible as its own folder with a count


async def test_repeat_overwrites_even_with_same_size_and_drops_missing_files(auth_client, bundle):
    bid = uuid.uuid4()
    first = (await _put(auth_client, bid, [("a.md", b"AAAA"), ("b.md", b"bbbb")])).json()

    second = await _put(auth_client, bid, [("a.md", b"ZZZZ")])  # same size, different content; b.md omitted

    assert second.status_code == 200, second.text
    assert second.json()["folder_id"] == first["folder_id"]
    assert await _names(auth_client, first["folder_id"]) == {"a.md"}
    new_id = second.json()["files"][0]["id"]
    assert (await auth_client.get(f"/api/v1/files/{new_id}/raw")).content == b"ZZZZ"


@pytest.mark.parametrize("files", [[], [("a.md", b"1"), ("A.md", b"2")], [("a.md", b"1")] * 4])
async def test_invalid_file_sets_are_400(auth_client, bundle, files):
    r = await _put(auth_client, uuid.uuid4(), files)

    assert r.status_code in (400, 422), r.text


async def test_bad_uuid_is_422(auth_client, bundle):
    assert (await _put(auth_client, "not-a-uuid", [("a.md", b"1")])).status_code == 422


@pytest.mark.parametrize("key", [None, "", "wrong"])
async def test_wrong_key_is_401(auth_client, bundle, key):
    assert (await _put(auth_client, uuid.uuid4(), [("a.md", b"1")], key=key)).status_code == 401


async def test_disabled_when_no_key_configured(auth_client, monkeypatch):
    monkeypatch.setattr(settings, "BUNDLE_API_KEY", "")
    monkeypatch.setattr(uploads, "_bundle_limiter", RateLimiter(3, 900))

    assert (await _put(auth_client, uuid.uuid4(), [("a.md", b"1")], key="")).status_code == 401


async def test_repeated_wrong_keys_block_the_right_key(auth_client, bundle):
    for _ in range(3):
        await _put(auth_client, uuid.uuid4(), [("a.md", b"1")], key="wrong")

    assert (await _put(auth_client, uuid.uuid4(), [("a.md", b"1")])).status_code == 429
