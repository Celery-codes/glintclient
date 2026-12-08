import assert from "node:assert/strict";
import { test } from "node:test";
import {
  LEGACY_ID, MAX_CUSTOM, cleanName, inUse, isEmpty, normalize, putCape, removeCape, renameCape, view, wear,
} from "../lib/library.js";
import { parseEquip } from "../lib/validate.js";

const uuid = "069a79f444e94726a5befca90e38aaf5";
const id = (n) => n.toString(16).padStart(12, "0");
const add = (record, n, extra = {}) =>
  putCape(record, { newId: id(n), url: `https://blob/custom/${uuid}/${n}.png`, frames: 1, frameMs: 100, ...extra }, 1000 + n);

test("old records read as a library of one", () => {
  const wornOld = normalize({ cape: "custom", style: "rigid", url: "https://blob/c.png", frames: 4, frame_ms: 100, updated: 7 });
  assert.equal(wornOld.cape, "custom");
  assert.equal(wornOld.id, LEGACY_ID);
  assert.deepEqual(wornOld.capes, [{ id: LEGACY_ID, name: "My cape", url: "https://blob/c.png", frames: 4, frame_ms: 100, updated: 7 }]);

  const kept = normalize({ cape: "glint", style: "wavy", updated: 9, custom: { url: "https://blob/c.png" } });
  assert.equal(kept.cape, "glint");
  assert.equal(kept.capes.length, 1);
  assert.equal(kept.capes[0].frames, 1);

  assert.ok(isEmpty(normalize(null)));
  assert.ok(isEmpty(normalize({ cape: "custom", style: "wavy", id: id(5), capes: [] })), "a worn cape that is gone is no cape");
});

test("the view keeps what older launchers and mods read", () => {
  const record = normalize(null);
  add(record, 1, { name: "  Dragon\n wings " });
  add(record, 2);
  wear(record, "custom", id(2), "rigid", 50);
  const seen = view(record);
  assert.equal(seen.cape, "custom");
  assert.equal(seen.url, `https://blob/custom/${uuid}/2.png`);
  assert.equal(seen.updated, 1002, "the texture's own time, so a changed image is a new texture to the game");
  assert.equal(seen.custom.url, seen.url);
  assert.equal(seen.capes, undefined, "the library is only for the player themself");
  assert.deepEqual(view(record, true).capes.map((c) => c.name), ["Dragon wings", "Cape 2"]);

  wear(record, "glint", null, "wavy");
  assert.equal(view(record).url, undefined);
  assert.equal(view(record).custom.url, `https://blob/custom/${uuid}/1.png`);
});

test("wearing an upload needs one, and defaults to the newest", () => {
  const record = normalize(null);
  assert.match(wear(record, "custom", null, "wavy"), /Upload a cape first/);
  add(record, 1);
  add(record, 2);
  assert.equal(wear(record, "custom", null, "wavy"), null);
  assert.equal(record.id, id(2));
  assert.match(wear(record, "custom", id(9), "wavy"), /isn't in your library/);
  assert.equal(parseEquip({ uuid, cape: "custom", style: "wavy", id: id(2) }).id, id(2));
  assert.equal(parseEquip({ uuid, cape: "glint", style: "wavy", id: id(2) }).id, null);
  assert.match(parseEquip({ uuid, cape: "custom", style: "wavy", id: "../x" }), /id/);
});

test("replacing an image gives the cape a new address and frees the old one", () => {
  const record = normalize(null);
  add(record, 1);
  const replaced = putCape(record, { id: id(1), url: "https://blob/new.png", frames: 3, frameMs: 80 }, 5000);
  assert.equal(replaced.replacedUrl, `https://blob/custom/${uuid}/1.png`);
  assert.deepEqual(record.capes[0], { id: id(1), name: "Cape 1", url: "https://blob/new.png", frames: 3, frame_ms: 80, updated: 5000 });
  assert.ok(!inUse(record, replaced.replacedUrl));
  // The same image again changes nothing worth deleting.
  assert.equal(putCape(record, { id: id(1), url: "https://blob/new.png", frames: 3, frameMs: 80 }).replacedUrl, null);
  assert.match(putCape(record, { id: id(7), url: "x", frames: 1, frameMs: 0 }), /isn't in your library/);
});

test("the library has a limit, names are tidy, and deleting takes a worn cape off", () => {
  const record = normalize(null);
  for (let n = 1; n <= MAX_CUSTOM; n++) assert.equal(typeof add(record, n), "object");
  assert.match(add(record, 99), /up to 8 capes/);

  assert.equal(renameCape(record, id(1), "x".repeat(50)), null);
  assert.equal(record.capes[0].name.length, 32);
  assert.match(renameCape(record, id(1), "   "), /name/);
  assert.equal(cleanName("a\u0007b\t c"), "a b c");

  wear(record, "custom", id(3), "wavy");
  const removed = removeCape(record, id(3));
  assert.equal(removed.removedUrl, `https://blob/custom/${uuid}/3.png`);
  assert.equal(record.cape, null);
  assert.equal(record.capes.length, MAX_CUSTOM - 1);
  // A name freed by deleting can be handed out again, but never one in use.
  assert.equal(add(record, 50).cape.name, "Cape 9");
});
