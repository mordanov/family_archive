import pytest

from app.api.v1 import uploads
from app.core.config import settings
from app.utils.ratelimit import RateLimiter

KEY = "s3cret-key"


@pytest.fixture
def sortout(monkeypatch):
    monkeypatch.setattr(settings, "SORTOUT_API_KEY", KEY)
    monkeypatch.setattr(uploads, "_sortout_limiter", RateLimiter(3, 900))


async def _post(client, key, name="bot.txt"):
    headers = {"X-API-Key": key} if key is not None else {}
    return await client.post(
        "/api/v1/uploads/sortout", headers=headers, data={"folder_id": "1"}, files={"file": (name, b"hello", "text/plain")}
    )


async def test_valid_key_uploads(client, sortout):
    r = await _post(client, KEY, "sortout-ok.txt")

    assert r.status_code == 200, r.text
    assert r.json()["name"] == "sortout-ok.txt"


@pytest.mark.parametrize("key", [None, "", "wrong", "s3cret-keyX"])
async def test_wrong_or_missing_key_is_401(client, sortout, key):
    assert (await _post(client, key)).status_code == 401


async def test_unconfigured_key_rejects_everything(client, monkeypatch):
    monkeypatch.setattr(settings, "SORTOUT_API_KEY", "")
    monkeypatch.setattr(uploads, "_sortout_limiter", RateLimiter(3, 900))

    assert (await _post(client, "")).status_code == 401


async def test_non_ascii_key_is_401_not_500(client, sortout):
    r = await client.post(
        "/api/v1/uploads/sortout", headers={"X-API-Key": "k\xe9y".encode("latin-1")},
        data={"folder_id": "1"}, files={"file": ("a.txt", b"x", "text/plain")},
    )

    assert r.status_code == 401


async def test_repeated_wrong_keys_block_even_the_right_key(client, sortout):
    for _ in range(3):
        assert (await _post(client, "wrong")).status_code in (401, 429)

    assert (await _post(client, "wrong")).status_code == 429
    assert (await _post(client, KEY)).status_code == 429


async def test_successful_uploads_do_not_count_against_the_limit(client, sortout):
    for i in range(5):
        assert (await _post(client, KEY, f"many-{i}.txt")).status_code == 200
