# TV device roles: Family and Guest — design

Status: approved (autopilot; decisions recorded below)

## Goal

When pairing a TV, the confirming family member chooses a **role**:

- **Family** — today's behaviour: the TV sees the whole archive.
- **Guest** — the TV sees only the Guest folder (prod: folder #337 "Guest") and everything under it.

The role is fixed at pairing. To change it, revoke the TV on the Devices page and pair it again.

## Decisions

1. **The role lives on the device token.** New columns on `device_tokens`:
   - `role`: `family` | `guest`, default `family`;
   - `root_folder_id`: nullable FK to `folders`, `ON DELETE CASCADE`.
   - A CHECK constraint enforces `role = 'family' OR root_folder_id IS NOT NULL`, so a guest can never have an unlimited token.
   - `device_pairings` gets the same two columns, filled at confirm and copied to the token at poll-consume.
2. **The guest folder comes from the setting `GUEST_FOLDER_ID`**, which defaults to `337`, the prod Guest folder. It is copied onto the token at confirm time. Changing the setting later does not widen or move existing guest TVs.
   - If the folder does not exist or is deleted when confirming as guest, confirm returns 409.
3. **Server-side enforcement, deny by default.** The single place is `_get_current_user`. A guest Bearer token may call only these routes, and only with GET:
   - `/auth/me`;
   - `/folders/{folder_id}` and `/folders/{folder_id}/children`;
   - `/files/{file_id}`, `/files/{file_id}/stream-url`, `/files/{file_id}/thumbnail` and `/files/{file_id}/poster`;
   - `/media/recent` and `/media/random`.

   How each request is checked:
   - Any other route or method → 403 `Guest access is limited to the Guest folder`.
   - `folder_id`: the folder must be the guest root or a descendant of it, otherwise 404 (do not reveal that it exists).
   - `file_id`: the file's folder must be inside the guest subtree, otherwise 404.
   - Feeds (`recent`, `random`) are filtered to files in non-deleted folders of the guest subtree.
   - Breadcrumbs (`GET /folders/{id}`) are trimmed to start at the guest root.
   - Session (browser) users and family tokens are unaffected.
4. **`GET /auth/me`** additionally returns `role` and `root_folder_id`. For family it returns `1`, the archive root.
5. **Pairing confirm** takes an optional `role` (default `family`). The role is meaningful for `tv` pairings. A phone pairing with `guest` → 422, because phones upload and only family can do that.
6. **The Devices page** has a role choice (Семья / Гость) next to the code input, defaulting to Семья. The devices table shows a **Role** column. `DeviceOut` gains `role`.
7. **The TV app** reads `/auth/me` after pairing and at every app start:
   - it stores `role` and `root_folder_id`, and Browse starts at that root instead of the hard-coded `1`;
   - the root crumb is labelled with the root folder's name ("Home" for family, the folder name for guest);
   - while offline it uses the cached values;
   - a guest TV shows a small "Гость" badge in the top nav;
   - Recent and Photo frame use the same filtered endpoints, so they need no client changes.
8. **Phone tokens** (password login) are always `family`.
9. **Audit:** `device_pairing_confirm` and `device_token_create` include `role` in `extra`.

## Migration 0006

- Add `role` (default `'family'`) and `root_folder_id` to `device_tokens` and `device_pairings`.
- Add the check constraints.
- Existing rows become `family`.

## Testing

- **Backend:** the allowlist returns 403 for a non-listed route, such as `DELETE /files/{id}` with a guest token.
  - A folder or file outside the subtree → 404; inside it → 200.
  - Recent and random contain only subtree files.
  - The breadcrumb is trimmed.
  - `/auth/me` returns the role.
  - Confirm with guest → the polled token is a guest token.
  - A phone pairing with guest → 422.
  - Family tokens and sessions are unchanged.
- **Frontend:** the role select is sent with confirm, and the role column renders.
- **TV:** the root comes from `/me` (MockWebServer acceptance test: pair as guest → browse starts at 337); the cached root is used offline.

## Success criteria

A TV paired as Guest shows only the contents of "Guest" (folders, Recent, Photo frame), and every other request made with its token fails on the server. A Family TV behaves exactly as before.
