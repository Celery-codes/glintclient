// Who wears which cape, and the capes each player uploaded.
//
// - `player:<uuid>` holds a player's record as JSON (see library.js).
// - `texture:<uuid>:<hash>` holds an uploaded cape's PNG as base64. It is served at
//   `/t/<uuid>/<hash>.png` (api/texture.js); the hash is of the image, so an address
//   never changes what it shows and anything may cache it for good.
//
// Everything is one small Redis command, or one batch. An earlier version kept these
// as files in Vercel Blob and found the newest by listing them, which used up the Blob
// plan's month of listing operations within days and got the store suspended.
import { command, pipeline } from "./redis.js";
import { isEmpty, normalize } from "./library.js";

/** Where this service is reached, for the addresses of uploaded textures. */
export const PUBLIC_URL = (process.env.GLINT_CAPES_URL || "https://glintclient-capes.vercel.app").replace(/\/+$/, "");

const playerKey = (uuid) => `player:${uuid}`;
const textureKey = (uuid, hash) => `texture:${uuid}:${hash}`;

/** `{ uuid, hash }` for an uploaded texture's address, or null for any other address. */
export function parseTextureUrl(url) {
  const match = /\/t\/([0-9a-f]{32})\/([0-9a-f]{24})\.png$/.exec(String(url ?? ""));
  return match ? { uuid: match[1], hash: match[2] } : null;
}

export function textureUrl(uuid, hash) {
  return `${PUBLIC_URL}/t/${uuid}/${hash}.png`;
}

/** A stored record in the current shape, or null if what is stored can't be read. */
export function parseRecord(stored) {
  if (typeof stored !== "string") return null;
  try {
    return normalize(JSON.parse(stored));
  } catch {
    return null;
  }
}

/**
 * The records for these players (lower-case uuids), in the current shape. Players
 * without one are absent.
 */
export async function readPlayers(uuids) {
  if (uuids.length === 0) return {};
  const stored = await command("MGET", ...uuids.map(playerKey));
  const found = {};
  uuids.forEach((uuid, i) => {
    const record = parseRecord(stored[i]);
    if (record) found[uuid] = record;
  });
  return found;
}

/** One player's record; an empty one if they have none. */
export async function readPlayer(uuid) {
  return (await readPlayers([uuid]))[uuid] ?? normalize(null);
}

/** Store a player's record, or remove it when nothing is left in it. */
export async function writePlayer(uuid, record) {
  if (isEmpty(record)) await command("DEL", playerKey(uuid));
  else await command("SET", playerKey(uuid), JSON.stringify(record));
}

/** Keep an uploaded cape's image; returns the address it is served at. */
export async function saveTexture(uuid, hash, bytes) {
  await command("SET", textureKey(uuid, hash), bytes.toString("base64"));
  return textureUrl(uuid, hash);
}

/** An uploaded cape's image, or null if there is none at that address. */
export async function readTexture(uuid, hash) {
  const stored = await command("GET", textureKey(uuid, hash));
  return typeof stored === "string" ? Buffer.from(stored, "base64") : null;
}

/** Remove an uploaded texture nothing uses any more. Failing to is only untidy. */
export async function deleteTexture(url) {
  const parsed = parseTextureUrl(url);
  if (!parsed) return;
  try {
    await command("DEL", textureKey(parsed.uuid, parsed.hash));
  } catch (error) {
    console.error("couldn't remove an unused cape texture", error);
  }
}

/** Several records, textures and Glint players at once, for bringing old data in. */
export async function importAll({ players = {}, textures = [], glint = [] }) {
  const commands = [];
  for (const [uuid, record] of Object.entries(players)) commands.push(["SET", playerKey(uuid), JSON.stringify(record)]);
  for (const { uuid, hash, bytes } of textures) commands.push(["SET", textureKey(uuid, hash), bytes.toString("base64")]);
  if (glint.length > 0) commands.push(["SADD", "glint", ...glint]);
  await pipeline(commands);
}
