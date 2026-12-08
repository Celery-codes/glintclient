// POST /api/equip: wear a cape (or none) with a style. The body is
// { uuid, cape, style, token, id? }, with `token` from /api/session. `cape` may be
// "custom" for a cape the player uploaded with /api/custom; `id` says which (the
// newest when absent). Answers with the player's record, library included.
import { view, wear } from "../lib/library.js";
import { readPlayer, writePlayer } from "../lib/store.js";
import { verifyToken } from "../lib/token.js";
import { parseEquip } from "../lib/validate.js";

export default async function handler(req, res) {
  if (req.method !== "POST") {
    res.setHeader("Allow", "POST");
    return res.status(405).json({ error: "Method not allowed" });
  }
  const parsed = parseEquip(req.body);
  if (typeof parsed === "string") return res.status(400).json({ error: parsed });

  let tokenUuid;
  try {
    tokenUuid = verifyToken(req.body.token);
  } catch (error) {
    console.error(error);
    return res.status(500).json({ error: "The cape service isn't configured to check tokens." });
  }
  if (tokenUuid !== parsed.uuid) {
    return res.status(401).json({ error: "This sign-in wasn't accepted. Sign in again." });
  }

  try {
    const record = await readPlayer(parsed.uuid);
    const problem = wear(record, parsed.cape, parsed.id, parsed.style);
    if (problem) return res.status(400).json({ error: problem });
    await writePlayer(parsed.uuid, record);
    res.status(200).json({ uuid: parsed.uuid, ...view(record, true) });
  } catch (error) {
    console.error(error);
    res.status(502).json({ error: "Couldn't save the cape." });
  }
}
