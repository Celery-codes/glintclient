// GET /api/players?uuids=a,b,c: what those players wear. Players wearing nothing are
// simply absent. The game asks this for everyone in view, so it is cheap and cacheable.
// A worn uploaded cape comes with its texture details.
//
// With `full=1` each player's uploaded capes come too, and players who have a library
// but wear nothing are included (`cape: null`): the launcher and the in-game menu ask
// this about the signed-in player.
//
// `glint` lists which of the players asked about play with Glint (see /api/hello).
import { view } from "../lib/library.js";
import { glintUsers } from "../lib/presence.js";
import { readPlayers } from "../lib/store.js";
import { parseUuids } from "../lib/validate.js";

export default async function handler(req, res) {
  if (req.method !== "GET") {
    res.setHeader("Allow", "GET");
    return res.status(405).json({ error: "Method not allowed" });
  }
  const uuids = parseUuids(req.query.uuids);
  if (uuids.length === 0) {
    return res.status(400).json({ error: "Pass uuids=<32-hex>,<32-hex>,... (up to 100)." });
  }
  const full = req.query.full === "1";
  try {
    // A player looking at their own library (the launcher, while its page is open) has
    // no use for the badge list, so that question is not asked for them.
    const [players, hello] = await Promise.all([readPlayers(uuids), full ? [] : glintUsers(uuids)]);
    const found = {};
    for (const [uuid, record] of Object.entries(players)) {
      if (!record.cape && !(full && record.capes.length > 0)) continue;
      found[uuid] = view(record, full);
    }
    // Who plays with Glint, for the badge on name tags: those who said hello, and
    // anyone with a record (only Glint writes those).
    const glint = uuids.filter((uuid) => uuid in players || hello.includes(uuid));
    // A player looking at their own library wants what they just changed.
    res.setHeader("Cache-Control", full ? "no-store" : "public, max-age=30, s-maxage=30");
    res.setHeader("Access-Control-Allow-Origin", "*");
    res.status(200).json({ players: found, glint });
  } catch (error) {
    console.error(error);
    res.status(502).json({ error: "Couldn't read the player list." });
  }
}
