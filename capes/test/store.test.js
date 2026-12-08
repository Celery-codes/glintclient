// The storage and the endpoints that use it, against a stand-in for the database: the
// few Redis commands the service sends, kept in memory.
import assert from "node:assert/strict";
import { beforeEach, test } from "node:test";
import { deflateSync } from "node:zlib";

process.env.KV_REST_API_URL = "https://database.test";
process.env.KV_REST_API_TOKEN = "database-token";
process.env.GLINT_CAPES_SECRET = "test-secret";

const { glintUsers, markGlint } = await import("../lib/presence.js");
const store = await import("../lib/store.js");
const { issueToken } = await import("../lib/token.js");
const players = (await import("../api/players.js")).default;
const equip = (await import("../api/equip.js")).default;
const custom = (await import("../api/custom.js")).default;
const texture = (await import("../api/texture.js")).default;
const hello = (await import("../api/hello.js")).default;

const uuid = "0123456789abcdef0123456789abcdef";
const other = "fedcba9876543210fedcba9876543210";

let strings;
let sets;
/** Every command sent since the last reset, as its name. */
let sent;

function run([name, ...args]) {
  sent.push(name);
  switch (name) {
    case "GET":
      return strings.get(args[0]) ?? null;
    case "MGET":
      return args.map((key) => strings.get(key) ?? null);
    case "SET":
      strings.set(args[0], args[1]);
      return "OK";
    case "DEL":
      return strings.delete(args[0]) ? 1 : 0;
    case "SADD": {
      const set = sets.get(args[0]) ?? new Set();
      sets.set(args[0], set);
      args.slice(1).forEach((member) => set.add(member));
      return args.length - 1;
    }
    case "SMISMEMBER":
      return args.slice(1).map((member) => (sets.get(args[0])?.has(member) ? 1 : 0));
    default:
      throw new Error(`the stand-in database doesn't know ${name}`);
  }
}

globalThis.fetch = async (url, options) => {
  assert.equal(options.headers.Authorization, "Bearer database-token");
  const body = JSON.parse(options.body);
  const answer = String(url).endsWith("/pipeline") ? body.map((one) => ({ result: run(one) })) : { result: run(body) };
  return new Response(JSON.stringify(answer), { status: 200, headers: { "Content-Type": "application/json" } });
};

beforeEach(() => {
  strings = new Map();
  sets = new Map();
  sent = [];
});

/** Call an endpoint the way Vercel would; resolves with what it answered. */
async function call(handler, { method = "GET", query = {}, body } = {}) {
  const answer = { status: 0, headers: {}, body: undefined };
  const res = {
    setHeader: (name, value) => (answer.headers[name.toLowerCase()] = value),
    status(code) {
      answer.status = code;
      return res;
    },
    json: (value) => (answer.body = value),
    send: (value) => (answer.body = value),
  };
  await handler({ method, query, body }, res);
  return answer;
}

function chunk(type, data) {
  const head = Buffer.alloc(8);
  head.writeUInt32BE(data.length, 0);
  head.write(type, 4, "latin1");
  // The service reads sizes from the header and doesn't check the CRCs.
  return Buffer.concat([head, data, Buffer.alloc(4)]);
}

/** A real, blank PNG of this size. */
function png(width, height, shade = 0) {
  const header = Buffer.alloc(13);
  header.writeUInt32BE(width, 0);
  header.writeUInt32BE(height, 4);
  header.set([8, 6, 0, 0, 0], 8);
  const rows = Buffer.alloc((width * 4 + 1) * height, shade);
  for (let y = 0; y < height; y++) rows[y * (width * 4 + 1)] = 0;
  return Buffer.concat([
    Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
    chunk("IHDR", header),
    chunk("IDAT", deflateSync(rows)),
    chunk("IEND", Buffer.alloc(0)),
  ]);
}

test("a record is stored, read back, and removed when nothing is left in it", async () => {
  assert.deepEqual(await store.readPlayers([uuid]), {});
  const record = await store.readPlayer(uuid);
  record.cape = "glint";
  await store.writePlayer(uuid, record);
  assert.equal((await store.readPlayer(uuid)).cape, "glint");
  assert.deepEqual(Object.keys(await store.readPlayers([other, uuid])), [uuid]);
  record.cape = null;
  await store.writePlayer(uuid, record);
  assert.equal(strings.size, 0);
});

test("a stored record that can't be read counts as none", async () => {
  strings.set(`player:${uuid}`, "{not json");
  assert.deepEqual(await store.readPlayers([uuid]), {});
});

test("a texture's address names its player and its image, and nothing else is one", () => {
  const url = store.textureUrl(uuid, "a".repeat(24));
  assert.equal(url, `https://glintclient-capes.vercel.app/t/${uuid}/${"a".repeat(24)}.png`);
  assert.deepEqual(store.parseTextureUrl(url), { uuid, hash: "a".repeat(24) });
  assert.equal(store.parseTextureUrl(`https://x.public.blob.vercel-storage.com/custom/${uuid}/${"a".repeat(24)}.png`), null);
  assert.equal(store.parseTextureUrl(null), null);
});

test("Glint players are remembered", async () => {
  assert.deepEqual(await glintUsers([uuid, other]), []);
  await markGlint(other);
  await markGlint(other);
  assert.deepEqual(await glintUsers([uuid, other]), [other]);
  assert.deepEqual(await glintUsers([]), []);
});

test("wearing a catalog cape shows to everyone asking about the player", async () => {
  const { token } = issueToken(uuid);
  const refused = await call(equip, { method: "POST", body: { uuid, cape: "glint", style: "wavy", token: issueToken(other).token } });
  assert.equal(refused.status, 401);
  const worn = await call(equip, { method: "POST", body: { uuid, cape: "glint", style: "wavy", token } });
  assert.equal(worn.status, 200);
  assert.equal(worn.body.cape, "glint");

  sent = [];
  const seen = await call(players, { query: { uuids: `${uuid},${other}` } });
  assert.equal(seen.status, 200);
  assert.deepEqual(seen.body.players, { [uuid]: { cape: "glint", style: "wavy" } });
  assert.deepEqual(seen.body.glint, [uuid]);
  // One question for the records and one for the badges: nothing that grows with use.
  assert.deepEqual(sent.sort(), ["MGET", "SMISMEMBER"]);

  sent = [];
  const mine = await call(players, { query: { uuids: uuid, full: "1" } });
  assert.deepEqual(mine.body.players[uuid].capes, []);
  assert.deepEqual(sent, ["MGET"]);

  const off = await call(equip, { method: "POST", body: { uuid, cape: null, style: "wavy", token } });
  assert.equal(off.status, 200);
  assert.deepEqual((await call(players, { query: { uuids: uuid } })).body.players, {});
});

test("an uploaded cape is kept, served at an address of its own, and removed with its cape", async () => {
  const { token } = issueToken(uuid);
  const image = png(64, 32);
  const added = await call(custom, { method: "POST", body: { uuid, token, png: image.toString("base64"), name: "Mine" } });
  assert.equal(added.status, 200, JSON.stringify(added.body));
  assert.equal(added.body.cape, "custom");
  assert.equal(added.body.capes.length, 1);
  const address = store.parseTextureUrl(added.body.url);
  assert.ok(address, added.body.url);
  assert.equal(address.uuid, uuid);

  const served = await call(texture, { query: { uuid, file: `${address.hash}.png` } });
  assert.equal(served.status, 200);
  assert.equal(served.headers["content-type"], "image/png");
  assert.match(served.headers["cache-control"], /immutable/);
  assert.deepEqual(served.body, image);
  assert.equal((await call(texture, { query: { uuid, file: `${"0".repeat(24)}.png` } })).status, 404);
  assert.equal((await call(texture, { query: { uuid: "../x", file: "y" } })).status, 404);

  // What other players are told carries the address, so the game can draw it.
  const seen = await call(players, { query: { uuids: uuid } });
  assert.equal(seen.body.players[uuid].url, added.body.url);

  // A new image for the same cape has a new address, and the old image goes.
  const replaced = await call(custom, {
    method: "POST",
    body: { uuid, token, id: added.body.capes[0].id, png: png(64, 64, 9).toString("base64") },
  });
  assert.equal(replaced.status, 200, JSON.stringify(replaced.body));
  assert.notEqual(replaced.body.url, added.body.url);
  assert.equal(replaced.body.frames, 2);
  assert.equal((await call(texture, { query: { uuid, file: `${address.hash}.png` } })).status, 404);

  const gone = await call(custom, { method: "POST", body: { uuid, token, action: "delete", id: added.body.capes[0].id } });
  assert.equal(gone.status, 200);
  assert.equal(strings.size, 0);
});

test("saying hello puts the player on the badge list", async () => {
  const done = await call(hello, { method: "POST", body: { uuid: other, token: issueToken(other).token } });
  assert.equal(done.status, 200);
  assert.deepEqual((await call(players, { query: { uuids: `${uuid},${other}` } })).body.glint, [other]);
});

test("a database that is down is reported, not hidden", async () => {
  const working = globalThis.fetch;
  globalThis.fetch = async () => new Response(JSON.stringify({ error: "down" }), { status: 500 });
  try {
    assert.equal((await call(players, { query: { uuids: uuid } })).status, 502);
    assert.equal((await call(equip, { method: "POST", body: { uuid, cape: "glint", style: "wavy", token: issueToken(uuid).token } })).status, 502);
  } finally {
    globalThis.fetch = working;
  }
});

test("old data is brought in as one batch", async () => {
  await store.importAll({
    players: { [uuid]: { cape: "ember", style: "wavy", updated: 1, capes: [] } },
    textures: [{ uuid, hash: "b".repeat(24), bytes: Buffer.from("png") }],
    glint: [uuid, other],
  });
  assert.equal((await store.readPlayer(uuid)).cape, "ember");
  assert.deepEqual(await store.readTexture(uuid, "b".repeat(24)), Buffer.from("png"));
  assert.deepEqual(await glintUsers([other]), [other]);
});
