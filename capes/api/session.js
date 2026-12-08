// POST /api/session: prove who you are once and get a token for later calls. The body
// is { uuid, username, serverId, challenge }: `serverId` and `challenge` come from
// /api/challenge, and the client has just done Mojang's join handshake with that
// server id (see lib/mojang.js). Only a handshake we set up counts, so a pair learned
// by some game server you joined can't be replayed here.
import { verifyJoin } from "../lib/mojang.js";
import { issueToken, verifyChallenge } from "../lib/token.js";
import { isServerId, isUsername, isUuid } from "../lib/validate.js";

export default async function handler(req, res) {
  if (req.method !== "POST") {
    res.setHeader("Allow", "POST");
    return res.status(405).json({ error: "Method not allowed" });
  }
  const { uuid, username, serverId, challenge } = req.body ?? {};
  if (!isUuid(uuid) || !isUsername(username) || !isServerId(serverId)) {
    return res.status(400).json({ error: "Expected uuid, username, serverId and challenge." });
  }
  let challengeOk;
  try {
    challengeOk = verifyChallenge(challenge, serverId);
  } catch (error) {
    console.error(error);
    return res.status(500).json({ error: "The cape service isn't configured to issue tokens." });
  }
  if (!challengeOk) {
    return res.status(401).json({ error: "That handshake wasn't started here, or took too long. Try again." });
  }
  let profile;
  try {
    profile = await verifyJoin(username, serverId);
  } catch (error) {
    console.error(error);
    return res.status(502).json({ error: "Couldn't reach Mojang to check the sign-in." });
  }
  if (!profile || profile.id !== uuid.toLowerCase()) {
    return res.status(401).json({ error: "Mojang didn't confirm this sign-in." });
  }
  const { token, expires } = issueToken(profile.id);
  res.status(200).json({ token, expires, name: profile.name });
}
