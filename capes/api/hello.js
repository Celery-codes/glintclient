// POST /api/hello: a Glint client says its player plays with Glint, so other Glint
// players see a badge on their name tag. The body is { uuid, token }, with `token`
// from /api/session, so only the player themself can say it.
import { markGlint } from "../lib/presence.js";
import { verifyToken } from "../lib/token.js";
import { isUuid } from "../lib/validate.js";

export default async function handler(req, res) {
  if (req.method !== "POST") {
    res.setHeader("Allow", "POST");
    return res.status(405).json({ error: "Method not allowed" });
  }
  const uuid = typeof req.body?.uuid === "string" ? req.body.uuid.toLowerCase() : "";
  if (!isUuid(uuid)) return res.status(400).json({ error: "Pass the player's uuid (32 hex digits)." });

  let tokenUuid;
  try {
    tokenUuid = verifyToken(req.body.token);
  } catch (error) {
    console.error(error);
    return res.status(500).json({ error: "The cape service isn't configured to check tokens." });
  }
  if (tokenUuid !== uuid) {
    return res.status(401).json({ error: "This sign-in wasn't accepted. Sign in again." });
  }

  try {
    await markGlint(uuid);
    res.status(200).json({ uuid, glint: true });
  } catch (error) {
    console.error(error);
    res.status(502).json({ error: "Couldn't save that." });
  }
}
