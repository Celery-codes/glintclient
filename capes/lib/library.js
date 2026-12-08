// A player's record: what they wear, and the capes they have uploaded. Pure functions
// over plain objects, shared by the API functions and their tests; storage is in
// store.js.
//
// A record is
//   { cape, id?, style, updated, capes: [{ id, name, url, frames, frame_ms, updated }] }
// where `cape` is a catalog id, "custom" (then `id` names one of `capes`), or null.
// Records written before players could keep several capes held a single upload inline;
// `normalize` reads those as a library of one.
import { STYLES } from "./validate.js";

/** How many uploaded capes a player may keep. */
export const MAX_CUSTOM = 8;
export const MAX_NAME = 32;
/** The id given to the single upload of an old record. */
export const LEGACY_ID = "0".repeat(12);

export function isCapeId(value) {
  return typeof value === "string" && /^[0-9a-f]{12}$/.test(value);
}

/** A name fit to show: one line, trimmed, at most MAX_NAME characters; "" if nothing is left. */
export function cleanName(value) {
  if (typeof value !== "string") return "";
  // Control characters out, runs of whitespace to one space.
  const flat = value.replace(/[\u0000-\u001f\u007f]/g, " ").replace(/\s+/g, " ").trim();
  return [...flat].slice(0, MAX_NAME).join("").trim();
}

/** The first "Cape N" no cape in the library is called. */
export function defaultName(capes) {
  const taken = new Set(capes.map((c) => c.name.toLowerCase()));
  for (let n = capes.length + 1; ; n++) {
    if (!taken.has(`cape ${n}`)) return `Cape ${n}`;
  }
}

function cleanCape(cape) {
  if (!cape || typeof cape.url !== "string" || !isCapeId(cape.id)) return null;
  return {
    id: cape.id,
    name: cleanName(cape.name) || "Cape",
    url: cape.url,
    frames: Number.isInteger(cape.frames) && cape.frames > 0 ? cape.frames : 1,
    frame_ms: Number.isInteger(cape.frame_ms) && cape.frame_ms > 0 ? cape.frame_ms : 0,
    updated: Number.isFinite(cape.updated) ? cape.updated : 0,
  };
}

/** A stored record (either generation, or nothing) in the current shape. */
export function normalize(stored) {
  const record = { cape: null, style: "wavy", updated: 0, capes: [] };
  if (!stored || typeof stored !== "object") return record;
  if (STYLES.includes(stored.style)) record.style = stored.style;
  if (Number.isFinite(stored.updated)) record.updated = stored.updated;
  if (Array.isArray(stored.capes)) {
    record.capes = stored.capes.map(cleanCape).filter(Boolean).slice(0, MAX_CUSTOM);
  } else {
    // Old shape: the upload sat inline when worn, under `custom` otherwise.
    const old = stored.cape === "custom" && stored.url ? stored : stored.custom;
    const cape = old?.url ? cleanCape({ ...old, id: LEGACY_ID, name: "My cape" }) : null;
    if (cape) record.capes = [cape];
  }
  if (stored.cape === "custom") {
    const worn = record.capes.find((c) => c.id === stored.id) ?? (Array.isArray(stored.capes) ? null : record.capes[0]);
    if (worn) {
      record.cape = "custom";
      record.id = worn.id;
    }
  } else if (typeof stored.cape === "string" && stored.cape) {
    record.cape = stored.cape;
  }
  return record;
}

/** Whether there is anything worth keeping a record for. */
export function isEmpty(record) {
  return !record.cape && record.capes.length === 0;
}

/** The uploaded cape a record wears, or null. */
export function worn(record) {
  return record.cape === "custom" ? (record.capes.find((c) => c.id === record.id) ?? null) : null;
}

/**
 * What the API says about a player. A worn upload's texture comes inline (`url`,
 * `frames`, `frame_ms`, `updated`), which is all the game needs; `full` adds the whole
 * library, for the player's own launcher and menu. `custom` is what launchers before
 * the library read.
 */
export function view(record, full = false) {
  const entry = { cape: record.cape, style: record.style };
  const cape = worn(record);
  if (cape) {
    entry.id = cape.id;
    entry.name = cape.name;
    entry.url = cape.url;
    entry.frames = cape.frames;
    entry.frame_ms = cape.frame_ms;
    entry.updated = cape.updated;
  }
  const legacy = cape ?? record.capes[0];
  if (legacy) {
    entry.custom = { url: legacy.url, frames: legacy.frames, frame_ms: legacy.frame_ms, updated: legacy.updated };
  }
  if (full) entry.capes = record.capes;
  return entry;
}

/** Wear a catalog cape, an uploaded one (`id`, or the newest when absent), or nothing. Returns an error string if it can't. */
export function wear(record, cape, id, style, now = Date.now()) {
  if (cape === "custom") {
    const chosen = id
      ? record.capes.find((c) => c.id === id)
      : [...record.capes].sort((a, b) => b.updated - a.updated)[0];
    if (!chosen) return record.capes.length === 0 ? "Upload a cape first." : "That cape isn't in your library any more.";
    record.cape = "custom";
    record.id = chosen.id;
  } else {
    record.cape = cape;
    delete record.id;
  }
  record.style = style;
  record.updated = now;
  return null;
}

/**
 * Add an uploaded cape, or give an existing one (`id`) a new image. Returns
 * `{ cape, replacedUrl }` (the image no longer used, if any) or an error string.
 */
export function putCape(record, { id, newId, name, url, frames, frameMs }, now = Date.now()) {
  const frame_ms = frames > 1 ? frameMs : 0;
  if (id) {
    const cape = record.capes.find((c) => c.id === id);
    if (!cape) return "That cape isn't in your library any more.";
    const replacedUrl = cape.url === url ? null : cape.url;
    Object.assign(cape, { url, frames, frame_ms, updated: now });
    if (cleanName(name)) cape.name = cleanName(name);
    return { cape, replacedUrl };
  }
  if (record.capes.length >= MAX_CUSTOM) {
    return `You can keep up to ${MAX_CUSTOM} capes. Delete one to make room.`;
  }
  const cape = { id: newId, name: cleanName(name) || defaultName(record.capes), url, frames, frame_ms, updated: now };
  record.capes.push(cape);
  return { cape, replacedUrl: null };
}

/** Returns an error string, or null when renamed. */
export function renameCape(record, id, name) {
  const cape = record.capes.find((c) => c.id === id);
  if (!cape) return "That cape isn't in your library any more.";
  const clean = cleanName(name);
  if (!clean) return "Give the cape a name.";
  cape.name = clean;
  return null;
}

/** Remove a cape; taken off first if worn. Returns `{ removedUrl }` or an error string. */
export function removeCape(record, id, now = Date.now()) {
  const cape = record.capes.find((c) => c.id === id);
  if (!cape) return "That cape isn't in your library any more.";
  record.capes = record.capes.filter((c) => c.id !== id);
  if (record.cape === "custom" && record.id === id) {
    record.cape = null;
    delete record.id;
    record.updated = now;
  }
  return { removedUrl: cape.url };
}

/** Whether any cape in the library still uses this image. */
export function inUse(record, url) {
  return record.capes.some((c) => c.url === url);
}
