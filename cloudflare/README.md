# Pop It Logic — Cloudflare D1 level storage

This folder contains the D1 schema, seed data, and Worker API. Level JSON, SVG markup, and optional script text are stored directly in SQL columns; **R2 is not used**.

## 1. Create the D1 database

From this folder:

```sh
npx wrangler d1 create pop-it-logic
```

Copy the returned database ID into `database_id` in `wrangler.toml`.

## 2. Apply migrations

```sh
npx wrangler d1 migrations apply pop-it-logic --remote
```

Migration 0001 creates the `levels` table. Migration 0002 imports the two existing example levels (`level_001` and `level_002`) as editable manual bubble data, including the SVG source.

## 3. Configure and deploy the Worker API

Set the editor's exact deployed origin in `EDITOR_ORIGIN` in `wrangler.toml`, then configure a long random editor token:

```sh
npx wrangler secret put EDITOR_API_TOKEN
npx wrangler deploy
```

The API base URL is the Worker URL shown by Wrangler, for example `https://pop-it-logic-api.<account>.workers.dev`.

## 4. Publish the editor

Deploy the contents of the `editor/` directory as a Cloudflare Pages static site. The editor does not require a build step. In the editor's **Cloudflare D1 API** panel, enter the Worker API URL and the `EDITOR_API_TOKEN`, then select **Hubungkan**.

For local preview, serve `editor/` with a static HTTP server and set `EDITOR_ORIGIN` to that exact local origin (for example `http://localhost:8788`).

## API

- `GET /api/levels` — public level list.
- `GET /api/levels/:id` — public level detail, including SVG text.
- `POST /api/levels` — create/upsert a level; requires `Authorization: Bearer <EDITOR_API_TOKEN>`.
- `PUT /api/levels/:id` — update a level; requires the same token.
- `DELETE /api/levels/:id` — delete a level; requires the same token.

The Worker validates IDs, normalized coordinates, bubble types, and payload size. The editor stores SVG and script text in D1. Script text is **not executed**; a safe script runtime and a defined scripting API are separate future work.

## Data shape

The editor writes `level_json` in the game's centered-normalized coordinate system. Each manual bubble has:

```json
{
  "id": "bubble_1",
  "x": 0,
  "y": 0,
  "type": "normal",
  "frozenLevel": 0,
  "radius": 0.055
}
```

`radius` is a fraction of the board width. Existing grid-based level JSON is converted to manual bubble data on import. The Android engine has been updated to read optional per-bubble `radius`; levels without it retain the existing automatic radius.

## Security and size

Keep `EDITOR_API_TOKEN` private. Do not commit it to GitHub or put it in the Worker source. Reads are public for game clients; all write operations require the token. D1 stores the SVG source as text. The Worker currently limits a level payload to about 900 KB; large image assets should be embedded efficiently as SVG vectors rather than base64 bitmap blobs.
