// One-off: bring the records and uploaded capes from the old Vercel Blob store into
// the database. The Blob store was suspended (its plan's operations ran out) when the
// service moved, so its files could not be read then; run this once it can be read:
//
//   BLOB_READ_WRITE_TOKEN=... KV_REST_API_URL=... KV_REST_API_TOKEN=... node scripts/import-blob.mjs
//
// A player who already has a record in the database is left alone: what they did since
// the move is newer than anything in the old store. `--dry-run` only prints.
import { createHash } from "node:crypto";
import { list } from "@vercel/blob";
import { normalize } from "../lib/library.js";
import { importAll, readPlayers, textureUrl } from "../lib/store.js";

const dryRun = process.argv.includes("--dry-run");

const blobs = [];
let cursor;
do {
  const page = await list({ limit: 1000, cursor });
  blobs.push(...page.blobs);
  cursor = page.hasMore ? page.cursor : undefined;
} while (cursor);

/** uuid -> the newest record blob. */
const newest = new Map();
const glint = [];
for (const blob of blobs) {
  const record = /^players\/([0-9a-f]{32})(?:\/(\d{1,15}))?\.json$/.exec(blob.pathname);
  if (record) {
    const stamp = record[2] ? Number(record[2]) : 0;
    if (!newest.has(record[1]) || newest.get(record[1]).stamp < stamp) newest.set(record[1], { stamp, url: blob.url });
  }
  const marker = /^glint\/([0-9a-f]{32})\.json$/.exec(blob.pathname);
  if (marker) glint.push(marker[1]);
}

async function fetchOk(url) {
  const response = await fetch(url, { cache: "no-store" });
  if (!response.ok) throw new Error(`${response.status} for ${url}`);
  return response;
}

const already = await readPlayers([...newest.keys()]);
const players = {};
const textures = [];
for (const [uuid, { url }] of newest) {
  if (already[uuid]) {
    console.log(`${uuid}: has a record in the database already, left alone`);
    continue;
  }
  const record = normalize(await (await fetchOk(url)).json());
  for (const cape of record.capes) {
    const bytes = Buffer.from(await (await fetchOk(cape.url)).arrayBuffer());
    const hash = createHash("sha256").update(bytes).digest("hex").slice(0, 24);
    textures.push({ uuid, hash, bytes });
    cape.url = textureUrl(uuid, hash);
  }
  players[uuid] = record;
  console.log(`${uuid}: wears ${record.cape ?? "nothing"}, ${record.capes.length} uploaded cape(s)`);
}
console.log(`${Object.keys(players).length} record(s), ${textures.length} texture(s), ${glint.length} Glint player(s)`);
if (dryRun) {
  console.log("Dry run: nothing written.");
} else {
  await importAll({ players, textures, glint });
  console.log("Imported.");
}
