# Glint capes service

The small web service behind Glint capes: the catalog of capes anyone with the
launcher can wear, and a record of which cape each player wears. The launcher's
Cosmetics page writes to it; the Glint mod reads it for every player in view.

Deployed on Vercel as `glint-capes` at <https://glintclient-capes.vercel.app>, with a
Redis database (Upstash, through Vercel's Marketplace; `KV_REST_API_URL` and
`KV_REST_API_TOKEN` in the project's environment) holding each player's record and the
capes they uploaded.

## Endpoints

| Method and path | Purpose |
|---|---|
| `GET /api/catalog` | Every cape: `id`, `name`, `frames`, `frame_ms`, texture `url`. |
| `GET /api/players?uuids=a,b,c` | `{ players: { uuid: { cape, style } } }` for the players (up to 100) who wear a cape. A worn uploaded cape adds `id`, `name`, `url`, `frames`, `frame_ms`, `updated`. With `&full=1` each player's uploaded `capes` come too, uncached, and players with a library but no cape are included. `glint` lists which of the players asked about play with Glint: those who said hello, and anyone with a record. |
| `POST /api/hello` | Body `{ uuid, token }`. Remembers that this player plays with Glint (a member of the `glint` set), for the badge on name tags. The mod sends it once a game session. |
| `GET /api/challenge` | A `serverId` to use for Mojang's join handshake, plus a sealed `challenge` proving this service issued it (valid two minutes). |
| `POST /api/session` | Body `{ uuid, username, serverId, challenge }` after the handshake. Returns a `token` good for 12 hours. |
| `POST /api/equip` | Body `{ uuid, cape, style, token, id? }`. Sets or clears (`cape: null`) the caller's cape. `style` is `wavy` or `rigid`; `cape` may be `custom` for one of the caller's uploaded capes, with `id` saying which (the newest when absent). |
| `POST /api/custom` | Body `{ uuid, token, action, ... }`, the caller's own capes (up to 8). `upload` (the default): `{ png, name?, id?, frameMs?, wear?, style? }` adds a cape (base64 PNG, 64x32 or a multiple, frames stacked vertically, up to 512 KB) and wears it, or with `id` replaces that cape's image. `rename`: `{ id, name }`. `delete`: `{ id }`. |

`/api/equip` and `/api/custom` answer with the caller's whole record, library included.

Textures are static files under `public/capes/`. An animated cape is a vertical strip
of 64x32 frames; `frames` and `frame_ms` in the catalog say how to play it.

## Storage

Three kinds of thing, each one Redis command to read or write (`lib/store.js`,
`lib/presence.js`, over Upstash's HTTPS interface in `lib/redis.js`):

- `player:<uuid>`: the player's record, as JSON.
- `texture:<uuid>:<hash>`: an uploaded cape's PNG, as base64, served at
  `/t/<uuid>/<hash>.png` (`api/texture.js`). **An uploaded texture's address is its
  content** (the first 24 hex digits of its SHA-256): replacing a cape's image gives it
  a new address, so the launcher's card, its 3D preview and the game can never show
  different images for the same cape, and everything (clients, Vercel's cache) may keep
  an address for good. After the first request for an image the function isn't run for
  it again. The old image is deleted once no cape uses it.
- `glint`: the set of players who have said hello.

`/api/players` is two commands however many players are asked about (one with
`full=1`), and it is what the game asks once a minute, so use stays far inside the
database's free plan.

**Why not files.** Until November 2026 all of this was files in Vercel Blob, with a
player's record found by listing their files and taking the newest (the Blob CDN keeps
serving an overwritten file's old content, so records could not be overwritten in
place). Listing is one of Blob's "advanced operations", the free plan allows 2,000 a
month, and every `/api/players` call made two: the month's allowance went in a few days
of play and Vercel suspended the store, which made every change fail with "Couldn't
save the cape" and every uploaded cape unreadable. `scripts/import-blob.mjs` brings the
records and uploads that were in the Blob store into the database; it can only run once
that store is readable again (when its usage period rolls over).

A record is `{ cape, id?, style, updated, capes: [{ id, name, url, frames, frame_ms, updated }] }`
(`lib/library.js`).

Uploads are only checked for shape and size here, not content; the launcher also
checks that the image follows the game's cape layout before sending it. Anyone with
the launcher can see what a friend uploads; there is no moderation beyond removing a
texture's key by hand.

## Who can equip

Only the player themself. The client asks `/api/challenge` for a `serverId`, performs
Mojang's server-join handshake (`POST sessionserver.mojang.com/session/minecraft/join`)
with it, which needs the player's Minecraft session token, then calls `/api/session`.
The service checks the challenge is one it issued (so a handshake a player made with
some game server can't be relayed here by that server's operator), asks Mojang
`hasJoined?username&serverId`, and Mojang names the player who made that join. If it
isn't the `uuid` in the request, no token is issued. The token then authorizes
`/api/equip` for 12 hours, so Mojang's rate-limited handshake happens once per session.

## Adding a cape

1. Add a drawing function to `scripts/make-capes.py` and list it in `CAPES`, or drop a
   finished `64x(32*frames)` PNG into `public/capes/` and add it to `catalog.json`.
2. `python scripts/make-capes.py` (if generated), then deploy.
3. The launcher and mod pick the new cape up from the catalog; no release needed.

## Developing

```sh
npm install
npm test          # validation, records, and the endpoints against a stand-in database
```

Deploying needs the Vercel project; the deploy is done from the Glint release
tooling with the Vercel API, or with `vercel deploy --prod` from this folder.
