// GET /api/challenge: the server id to use for Mojang's join handshake, with a sealed
// proof that this service issued it. Send both to /api/session within two minutes.
import { issueChallenge } from "../lib/token.js";

export default function handler(req, res) {
  if (req.method !== "GET") {
    res.setHeader("Allow", "GET");
    return res.status(405).json({ error: "Method not allowed" });
  }
  try {
    res.setHeader("Cache-Control", "no-store");
    res.status(200).json(issueChallenge());
  } catch (error) {
    console.error(error);
    res.status(500).json({ error: "The cape service isn't configured to issue challenges." });
  }
}
