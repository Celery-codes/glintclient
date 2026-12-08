// Checks on what clients send, shared by the API functions and their tests.
import catalog from "../catalog.json" with { type: "json" };

export const STYLES = ["wavy", "rigid"];
export const CAPE_IDS = new Set(catalog.capes.map((c) => c.id));
/** How many players one look-up may ask about. */
export const MAX_LOOKUP = 100;

export function isUuid(value) {
  return typeof value === "string" && /^[0-9a-f]{32}$/i.test(value);
}

/** Mojang usernames: 3 to 16 word characters. */
export function isUsername(value) {
  return typeof value === "string" && /^\w{3,16}$/.test(value);
}

/** The server id a client used for Mojang's join handshake: hex, up to 40 chars. */
export function isServerId(value) {
  return typeof value === "string" && /^[0-9a-f]{16,40}$/i.test(value);
}

/**
 * Validate an equip request body (who it is for and what to wear; how it is
 * authenticated is checked separately). Returns the clean request, or a string saying
 * what is wrong with it.
 */
export function parseEquip(body) {
  if (!body || typeof body !== "object") return "Expected a JSON object.";
  const { uuid, cape, style, id } = body;
  if (!isUuid(uuid)) return "uuid must be 32 hex characters.";
  if (cape !== null && cape !== "custom" && !CAPE_IDS.has(cape)) return "Unknown cape.";
  if (!STYLES.includes(style)) return `style must be one of ${STYLES.join(", ")}.`;
  // Which uploaded cape, when `cape` is "custom"; absent means the newest.
  if (id != null && !/^[0-9a-f]{12}$/.test(id)) return "id must be 12 hex characters.";
  return { uuid: uuid.toLowerCase(), cape, style, id: cape === "custom" ? (id ?? null) : null };
}

/** Parse the `uuids` query parameter of a look-up: comma-separated, lower-cased. */
export function parseUuids(raw) {
  if (typeof raw !== "string" || raw === "") return [];
  const unique = [...new Set(raw.split(",").map((u) => u.trim().toLowerCase()))];
  return unique.filter(isUuid).slice(0, MAX_LOOKUP);
}
