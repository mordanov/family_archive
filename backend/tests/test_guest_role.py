"""TV device roles: a guest token sees only the Guest folder subtree; family tokens and sessions are unchanged."""
import uuid

import pytest

HDR = {"X-Requested-With": "fetch"}
CONFIRM = "/api/v1/auth/pairings/confirm"


async def _db():
    from app.db import session as ses
    return ses.AsyncSessionLocal()


async def _tester_id() -> int:
    from app.repositories import users as users_repo
    async with await _db() as db:
        return (await users_repo.get_by_username(db, "tester")).id


async def _folder(parent_id: int, name: str = "f", *, deleted: bool = False) -> int:
    from app.core.time import utcnow
    from app.models import Folder
    async with await _db() as db:
        f = Folder(
            parent_id=parent_id,
            name=f"{name}-{uuid.uuid4().hex[:8]}",
            deleted_at=utcnow() if deleted else None,
        )
        db.add(f)
        await db.commit()
        return f.id


async def _file(folder_id: int, name: str = "photo.jpg", content_type: str = "image/jpeg") -> int:
    from app.models import File
    async with await _db() as db:
        f = File(
            folder_id=folder_id,
            name=f"{uuid.uuid4().hex[:8]}-{name}",
            size_bytes=10,
            content_type=content_type,
            s3_key=f"test/{uuid.uuid4()}",
        )
        db.add(f)
        await db.commit()
        return f.id


async def _token(role: str = "family", root_folder_id: int | None = None, kind: str = "tv") -> str:
    from app.repositories import device_tokens as repo
    async with await _db() as db:
        _, raw = await repo.create(
            db, user_id=await _tester_id(), name=f"{role} TV", kind=kind,
            role=role, root_folder_id=root_folder_id,
        )
        await db.commit()
        return raw


def _bearer(raw: str) -> dict:
    return {"Authorization": f"Bearer {raw}"}


async def test_guest_token_requires_root_folder(client):
    from sqlalchemy.exc import IntegrityError
    with pytest.raises(IntegrityError):
        await _token(role="guest", root_folder_id=None)


async def test_guest_root_folder_delete_cascades_to_token(client):
    from sqlalchemy import delete, select
    from app.models import DeviceToken, Folder
    from app.repositories.device_tokens import hash_token
    root = await _folder(1, "Guest")
    raw = await _token(role="guest", root_folder_id=root)
    async with await _db() as db:
        await db.execute(delete(Folder).where(Folder.id == root))
        await db.commit()
        row = (await db.execute(select(DeviceToken).where(DeviceToken.token_hash == hash_token(raw)))).first()
    assert row is None


# ---------- pairing with a role ----------
async def _pair(client, role: str | None, kind: str = "tv"):
    r = await client.post("/api/v1/auth/pairings", json={"device_name": f"{kind} {role}", "device_kind": kind})
    assert r.status_code == 201, r.text
    p = r.json()
    body = {"code": p["code"]} if role is None else {"code": p["code"], "role": role}
    return p, await client.post(CONFIRM, json=body, headers=HDR)


async def _poll(client, p: dict):
    return await client.post(
        f"/api/v1/auth/pairings/{p['pairing_id']}/poll", json={"poll_secret": p["poll_secret"]}
    )


@pytest.fixture
async def guest_root(client, monkeypatch):
    from app.api.v1 import auth
    root = await _folder(1, "Guest")
    monkeypatch.setattr(auth.settings, "GUEST_FOLDER_ID", root)
    return root


async def test_confirm_as_guest_issues_guest_token(auth_client, guest_root):
    from sqlalchemy import select
    from app.models import AuditLog, DeviceToken

    p, r = await _pair(auth_client, "guest")
    assert r.status_code == 200, r.text
    assert r.json() == {"device_name": "tv guest", "device_kind": "tv", "role": "guest"}
    r = await _poll(auth_client, p)
    assert r.status_code == 200, r.text
    issued = r.json()

    me = await auth_client.get("/api/v1/auth/me", headers=_bearer(issued["token"]))
    assert me.status_code == 200
    assert me.json() == {
        "id": await _tester_id(), "username": "tester", "role": "guest", "root_folder_id": guest_root,
    }
    async with await _db() as db:
        token = await db.get(DeviceToken, issued["device_token_id"])
        confirm_log = (await db.execute(select(AuditLog).where(
            AuditLog.action == "device_pairing_confirm",
            AuditLog.extra_data["pairing_id"].astext == p["pairing_id"],
        ))).scalar_one()
        create_log = (await db.execute(select(AuditLog).where(
            AuditLog.action == "device_token_create", AuditLog.entity_id == token.id,
        ))).scalar_one()
    assert (token.role, token.root_folder_id) == ("guest", guest_root)
    assert confirm_log.extra_data["role"] == "guest"
    assert create_log.extra_data["role"] == "guest"


async def test_confirm_defaults_to_family(auth_client, guest_root):
    p, r = await _pair(auth_client, None)
    assert r.status_code == 200, r.text
    assert r.json()["role"] == "family"
    issued = (await _poll(auth_client, p)).json()
    me = await auth_client.get("/api/v1/auth/me", headers=_bearer(issued["token"]))
    assert me.json()["role"] == "family"
    assert me.json()["root_folder_id"] == 1


async def test_confirm_guest_for_phone_is_422_and_keeps_pairing_pending(auth_client, guest_root):
    p, r = await _pair(auth_client, "guest", kind="phone")
    assert r.status_code == 422
    assert (await _poll(auth_client, p)).status_code == 202
    assert (await auth_client.post(CONFIRM, json={"code": p["code"]}, headers=HDR)).status_code == 200


async def test_confirm_rejects_unknown_role(auth_client):
    _, r = await _pair(auth_client, "admin")
    assert r.status_code == 422


@pytest.mark.parametrize("deleted", [False, True])
async def test_confirm_guest_without_guest_folder_is_409(auth_client, monkeypatch, deleted):
    from app.api.v1 import auth
    missing = await _folder(1, "Gone", deleted=True) if deleted else 10**12
    monkeypatch.setattr(auth.settings, "GUEST_FOLDER_ID", missing)
    p, r = await _pair(auth_client, "guest")
    assert r.status_code == 409
    assert (await _poll(auth_client, p)).status_code == 202


async def test_me_for_session_and_password_token_is_family(auth_client):
    me = await auth_client.get("/api/v1/auth/me")
    assert me.json()["role"] == "family"
    assert me.json()["root_folder_id"] == 1
    r = await auth_client.post(
        "/api/v1/auth/device-tokens",
        json={"username": "tester", "password": "testpass", "device_name": "Phone"},
    )
    assert r.status_code == 201
    me = await auth_client.get("/api/v1/auth/me", headers=_bearer(r.json()["token"]))
    assert (me.json()["role"], me.json()["root_folder_id"]) == ("family", 1)


async def test_devices_list_shows_role(auth_client, guest_root):
    from app.repositories import device_tokens as repo
    family = await _token()
    guest = await _token(role="guest", root_folder_id=guest_root)
    async with await _db() as db:
        family_id = (await repo.get_active(db, family)).id
        guest_id = (await repo.get_active(db, guest)).id
        await db.commit()
    r = await auth_client.get("/api/v1/devices")
    assert r.status_code == 200
    roles = {d["id"]: d["role"] for d in r.json()}
    assert roles[family_id] == "family"
    assert roles[guest_id] == "guest"


# ---------- guest enforcement ----------
@pytest.fixture
async def tree(client):
    """1 -> parent -> guest root -> child -> grandchild; 1 -> parent -> sibling; guest root -> deleted subfolder."""
    parent = await _folder(1, "Parent")
    root = await _folder(parent, "Guest")
    child = await _folder(root, "Child")
    grandchild = await _folder(child, "Grandchild")
    sibling = await _folder(parent, "Sibling")
    trashed = await _folder(root, "Trashed", deleted=True)
    t = {
        "parent": parent, "root": root, "child": child, "grandchild": grandchild,
        "sibling": sibling, "trashed": trashed,
        "root_file": await _file(root),
        "child_video": await _file(child, "clip.mp4", "video/mp4"),
        "grandchild_file": await _file(grandchild),
        "sibling_file": await _file(sibling),
        "trashed_file": await _file(trashed),
        "outside_file": await _file(1),
    }
    t["guest"] = _bearer(await _token(role="guest", root_folder_id=root))
    t["family"] = _bearer(await _token())
    return t


async def test_guest_sees_folders_inside_subtree_only(client, tree):
    g = tree["guest"]
    for fid in ("root", "child", "grandchild"):
        assert (await client.get(f"/api/v1/folders/{tree[fid]}", headers=g)).status_code == 200, fid
        assert (await client.get(f"/api/v1/folders/{tree[fid]}/children", headers=g)).status_code == 200, fid
    for fid in ("parent", "sibling", "trashed"):
        assert (await client.get(f"/api/v1/folders/{tree[fid]}", headers=g)).status_code == 404, fid
        assert (await client.get(f"/api/v1/folders/{tree[fid]}/children", headers=g)).status_code == 404, fid
    assert (await client.get("/api/v1/folders/1", headers=g)).status_code == 404
    assert (await client.get("/api/v1/folders/1/children", headers=g)).status_code == 404
    assert (await client.get("/api/v1/folders/999999999", headers=g)).status_code == 404


async def test_guest_listing_and_trimmed_breadcrumb(client, tree):
    g = tree["guest"]
    r = await client.get(f"/api/v1/folders/{tree['root']}/children", headers=g)
    body = r.json()
    assert [f["id"] for f in body["folders"]] == [tree["child"]]
    assert [f["id"] for f in body["files"]] == [tree["root_file"]]

    r = await client.get(f"/api/v1/folders/{tree['grandchild']}", headers=g)
    assert [c["id"] for c in r.json()["breadcrumb"]] == [tree["root"], tree["child"], tree["grandchild"]]
    assert r.json()["breadcrumb"][0]["name"].startswith("Guest-")
    r = await client.get(f"/api/v1/folders/{tree['root']}", headers=g)
    assert [c["id"] for c in r.json()["breadcrumb"]] == [tree["root"]]


async def test_guest_file_access_follows_folder(client, tree):
    g = tree["guest"]
    for key in ("root_file", "child_video", "grandchild_file"):
        assert (await client.get(f"/api/v1/files/{tree[key]}", headers=g)).status_code == 200, key
    assert (await client.get(f"/api/v1/files/{tree['child_video']}/stream-url", headers=g)).status_code == 200
    # A file in a sibling/ancestor/trashed folder must not open a door to that folder.
    for key in ("sibling_file", "outside_file", "trashed_file"):
        fid = tree[key]
        for suffix in ("", "/stream-url", "/thumbnail", "/poster", "/meta", "/pdf/info", "/pdf/page/0"):
            r = await client.get(f"/api/v1/files/{fid}{suffix}", headers=g)
            assert r.status_code == 404, (key, suffix, r.status_code)
    # PDF routes are open to a guest inside the subtree (404 here = the fake file is not a PDF, not a refusal).
    doc = await _file(tree["root"], "a.txt", "text/plain")  # /meta of a non-media file never touches S3
    assert (await client.get(f"/api/v1/files/{doc}/meta", headers=g)).status_code == 200
    for suffix in ("/pdf/info", "/pdf/page/0"):
        assert (await client.get(f"/api/v1/files/{tree['root_file']}{suffix}", headers=g)).status_code != 403, suffix
    assert (await client.get(f"/api/v1/folders/{tree['sibling']}/children", headers=g)).status_code == 404
    assert (await client.get("/api/v1/files/999999999", headers=g)).status_code == 404


@pytest.mark.parametrize("method,path", [
    ("DELETE", "/api/v1/files/{root_file}"),
    ("PATCH", "/api/v1/files/{root_file}"),
    ("POST", "/api/v1/folders"),
    ("DELETE", "/api/v1/folders/{child}"),
    ("GET", "/api/v1/devices"),
    ("GET", "/api/v1/files/{root_file}/download"),
    ("GET", "/api/v1/files/{root_file}/raw"),
    ("GET", "/api/v1/auth/device-tokens"),
    ("GET", "/api/v1/trash"),
    ("GET", "/api/v1/tags"),
])
async def test_guest_forbidden_routes(client, tree, method, path):
    r = await client.request(method, path.format(**tree), headers=tree["guest"], json={})
    assert r.status_code == 403, r.text
    assert "Guest" in r.text
    assert (await client.get(f"/api/v1/files/{tree['root_file']}", headers=tree["family"])).status_code == 200


async def test_guest_feeds_contain_only_subtree_files(client, tree):
    g = tree["guest"]
    inside = {tree["root_file"], tree["child_video"], tree["grandchild_file"]}
    r = await client.get("/api/v1/media/recent", params={"limit": 200}, headers=g)
    assert r.status_code == 200
    assert {f["id"] for f in r.json()["files"]} == inside
    r = await client.get("/api/v1/media/random", params={"count": 200}, headers=g)
    assert r.status_code == 200
    assert {f["id"] for f in r.json()["files"]} == inside - {tree["child_video"]}


async def test_family_token_and_session_unrestricted(auth_client, tree):
    f = tree["family"]
    assert (await auth_client.get("/api/v1/folders/1", headers=f)).status_code == 200
    r = await auth_client.get(f"/api/v1/folders/{tree['grandchild']}", headers=f)
    assert r.json()["breadcrumb"][0]["id"] == 1
    assert (await auth_client.get(f"/api/v1/files/{tree['sibling_file']}", headers=f)).status_code == 200
    assert (await auth_client.get("/api/v1/devices", headers=f)).status_code == 200
    assert (await auth_client.get("/api/v1/folders/1")).status_code == 200
    recent = await auth_client.get("/api/v1/media/recent", params={"limit": 200}, headers=f)
    assert tree["outside_file"] in {x["id"] for x in recent.json()["files"]}


def test_guest_allowlist_matches_mounted_get_routes():
    from fastapi.routing import APIRoute
    from app.auth.dependencies import GUEST_ROUTES
    from app.main import app
    mounted = {r.path_format for r in app.routes if isinstance(r, APIRoute) and "GET" in r.methods}
    assert GUEST_ROUTES <= mounted
