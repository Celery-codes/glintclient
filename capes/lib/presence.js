// Who plays with Glint: a set of uuids, added to when a signed-in Glint client says
// hello. The game asks about the players in view and draws a Glint badge on their name
// tags. A player with a cape record counts too: only Glint writes those.
import { command } from "./redis.js";

const KEY = "glint";

/** Remember that this player uses Glint. Saying it again changes nothing. */
export async function markGlint(uuid) {
  await command("SADD", KEY, uuid);
}

/** Which of these players (lower-case uuids) have said hello. */
export async function glintUsers(uuids) {
  if (uuids.length === 0) return [];
  const flags = await command("SMISMEMBER", KEY, ...uuids);
  return uuids.filter((_, i) => flags[i] === 1);
}
