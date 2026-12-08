import assert from "node:assert/strict";
import { test } from "node:test";
import { issueChallenge, issueToken, verifyChallenge, verifyToken } from "../lib/token.js";
import { checkCape } from "../lib/png.js";
import { CAPE_IDS, parseEquip, parseUuids } from "../lib/validate.js";

process.env.GLINT_CAPES_SECRET = "test-secret";

const good = {
  uuid: "069A79F444E94726A5BEFCA90E38AAF5",
  cape: "glint",
  style: "wavy",
};

test("catalog has capes", () => {
  assert.ok(CAPE_IDS.has("glint"));
  assert.ok(CAPE_IDS.size >= 3);
});

test("a good equip request is normalized", () => {
  const parsed = parseEquip(good);
  assert.equal(typeof parsed, "object");
  assert.equal(parsed.uuid, good.uuid.toLowerCase());
  assert.equal(parsed.cape, "glint");
  assert.equal(parseEquip({ ...good, cape: null }).cape, null);
});

test("bad equip requests are explained", () => {
  assert.match(parseEquip(null), /JSON/);
  assert.match(parseEquip({ ...good, uuid: "069a79f4-44e9" }), /uuid/);
  assert.match(parseEquip({ ...good, cape: "nope" }), /Unknown cape/);
  assert.match(parseEquip({ ...good, style: "floppy" }), /style/);
});

test("uuid lists are cleaned and capped", () => {
  assert.deepEqual(parseUuids(undefined), []);
  assert.deepEqual(parseUuids(`${good.uuid}, ${good.uuid},junk`), [good.uuid.toLowerCase()]);
  const many = Array.from({ length: 150 }, (_, i) => i.toString(16).padStart(32, "0")).join(",");
  assert.equal(parseUuids(many).length, 100);
});

function png(width, height) {
  const bytes = Buffer.alloc(33);
  Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]).copy(bytes, 0);
  bytes.writeUInt32BE(13, 8);
  bytes.write("IHDR", 12, "latin1");
  bytes.writeUInt32BE(width, 16);
  bytes.writeUInt32BE(height, 20);
  return bytes;
}

test("custom cape images are checked", () => {
  assert.deepEqual(checkCape(png(64, 32)), { frames: 1 });
  assert.deepEqual(checkCape(png(64, 32 * 12)), { frames: 12 });
  assert.deepEqual(checkCape(png(128, 64 * 3)), { frames: 3 });
  assert.match(checkCape(png(100, 50)), /64 pixels wide/);
  assert.match(checkCape(png(64, 40)), /multiple/);
  assert.match(checkCape(png(64, 32 * 65)), /At most/);
  assert.match(checkCape(Buffer.from("GIF89a")), /PNG/);
  assert.match(checkCape(Buffer.alloc(600 * 1024)), /bigger/);
  assert.equal(parseEquip({ uuid: "0".repeat(32), cape: "custom", style: "wavy" }).cape, "custom");
});

test("challenges bind the server id and expire quickly", () => {
  const { serverId, challenge, expires } = issueChallenge(1000);
  assert.match(serverId, /^[0-9a-f]{40}$/);
  assert.ok(verifyChallenge(challenge, serverId, 2000));
  assert.ok(!verifyChallenge(challenge, "0".repeat(40), 2000), "another server id");
  assert.ok(!verifyChallenge(challenge, serverId, expires + 1), "expired");
  // A session token is not a challenge, even though both are sealed the same way.
  assert.ok(!verifyChallenge(issueToken("abc", 1000).token, serverId, 2000));
  assert.notEqual(issueChallenge().serverId, serverId);
});

test("tokens round-trip, expire, and resist tampering", () => {
  const uuid = good.uuid.toLowerCase();
  const { token, expires } = issueToken(uuid, 1000);
  assert.ok(expires > 1000);
  assert.equal(verifyToken(token, 2000), uuid);
  assert.equal(verifyToken(token, expires + 1), null, "expired");
  assert.equal(verifyToken(token.slice(0, -2) + "xx", 2000), null, "bad signature");
  const [payload] = token.split(".");
  assert.equal(verifyToken(`${payload}x.${token.split(".")[1]}`, 2000), null, "altered payload");
  assert.equal(verifyToken("garbage", 2000), null);
  assert.equal(verifyToken(undefined, 2000), null);
});
