// GET /t/<uuid>/<hash>.png (rewritten to /api/texture?uuid=&file=): an uploaded cape's
// image. The hash in the address is of the image itself, so it never changes: browsers,
// the game, and Vercel's own cache may keep it for good, and after the first request
// for an image this function is not run for it again.
import { readTexture } from "../lib/store.js";

export default async function handler(req, res) {
  if (req.method !== "GET" && req.method !== "HEAD") {
    res.setHeader("Allow", "GET");
    return res.status(405).json({ error: "Method not allowed" });
  }
  const uuid = String(req.query.uuid ?? "").toLowerCase();
  const file = /^([0-9a-f]{24})\.png$/.exec(String(req.query.file ?? "").toLowerCase());
  res.setHeader("Access-Control-Allow-Origin", "*");
  if (!/^[0-9a-f]{32}$/.test(uuid) || !file) return res.status(404).json({ error: "No such cape." });
  try {
    const bytes = await readTexture(uuid, file[1]);
    if (!bytes) {
      res.setHeader("Cache-Control", "public, max-age=60");
      return res.status(404).json({ error: "No such cape." });
    }
    res.setHeader("Content-Type", "image/png");
    res.setHeader("Cache-Control", "public, max-age=31536000, s-maxage=31536000, immutable");
    res.status(200).send(bytes);
  } catch (error) {
    console.error(error);
    res.status(502).json({ error: "Couldn't read the cape." });
  }
}
