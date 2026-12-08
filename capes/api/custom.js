// POST /api/custom: the player's own capes. The body is { uuid, token, action, ... }:
//
// - action "upload" (the default): { png, name?, id?, frameMs?, wear?, style? }. `png`
//   is the texture as base64, a 64x32 cape (or a whole multiple) with animation frames
//   stacked vertically; `frameMs` is the time per frame. With `id` the image replaces
//   that cape's; without, a new cape is added. Worn straight away unless `wear` is false.
// - action "rename": { id, name }.
// - action "delete": { id }. A worn cape is taken off.
//
// Every answer is the player's record, library included.
import { createHash, randomBytes } from "node:crypto";
import { inUse, isCapeId, putCape, removeCape, renameCape, view, wear } from "../lib/library.js";
import { checkCape } from "../lib/png.js";
import { deleteTexture, readPlayer, saveTexture, writePlayer } from "../lib/store.js";
import { verifyToken } from "../lib/token.js";
import { STYLES, isUuid } from "../lib/validate.js";

export const config = { api: { bodyParser: { sizeLimit: "1mb" } } };

export default async function handler(req, res) {
  if (req.method !== "POST") {
    res.setHeader("Allow", "POST");
    return res.status(405).json({ error: "Method not allowed" });
  }
  const body = req.body ?? {};
  if (!isUuid(body.uuid)) return res.status(400).json({ error: "uuid must be 32 hex characters." });
  const uuid = body.uuid.toLowerCase();
  const action = body.action ?? "upload";
  if (!["upload", "rename", "delete"].includes(action)) {
    return res.status(400).json({ error: "action must be upload, rename or delete." });
  }
  if (body.id != null && !isCapeId(body.id)) return res.status(400).json({ error: "id must be 12 hex characters." });
  if (action !== "upload" && !body.id) return res.status(400).json({ error: "Say which cape with id." });

  let tokenUuid;
  try {
    tokenUuid = verifyToken(body.token);
  } catch (error) {
    console.error(error);
    return res.status(500).json({ error: "The cape service isn't configured to check tokens." });
  }
  if (tokenUuid !== uuid) {
    return res.status(401).json({ error: "This sign-in wasn't accepted. Sign in again." });
  }

  try {
    const record = await readPlayer(uuid);
    /** An image no cape may need any more, checked once the record is stored. */
    let dropped = null;

    if (action === "rename") {
      const problem = renameCape(record, body.id, body.name);
      if (problem) return res.status(400).json({ error: problem });
    } else if (action === "delete") {
      const removed = removeCape(record, body.id);
      if (typeof removed === "string") return res.status(400).json({ error: removed });
      dropped = removed.removedUrl;
    } else {
      const bytes = Buffer.from(String(body.png ?? ""), "base64");
      const checked = checkCape(bytes);
      if (typeof checked === "string") return res.status(400).json({ error: checked });
      const frameMs = Number.isInteger(body.frameMs) && body.frameMs >= 20 && body.frameMs <= 5000 ? body.frameMs : 100;
      // The image's address is its content: a changed image always has a new address,
      // so nothing that cached the old one can show it in place of the new.
      const hash = createHash("sha256").update(bytes).digest("hex").slice(0, 24);
      // Check the library has room before storing anything.
      const trial = putCape(structuredClone(record), { id: body.id, newId: "0".repeat(12), name: body.name, url: "", frames: 1, frameMs });
      if (typeof trial === "string") return res.status(400).json({ error: trial });
      const url = await saveTexture(uuid, hash, bytes);
      const added = putCape(record, {
        id: body.id,
        newId: randomBytes(6).toString("hex"),
        name: body.name,
        url,
        frames: checked.frames,
        frameMs,
      });
      dropped = added.replacedUrl;
      const wearing = record.cape === "custom" && record.id === added.cape.id;
      if (body.wear !== false || wearing) {
        wear(record, "custom", added.cape.id, STYLES.includes(body.style) ? body.style : record.style);
      }
    }

    await writePlayer(uuid, record);
    if (dropped && !inUse(record, dropped)) await deleteTexture(dropped);
    res.status(200).json({ uuid, ...view(record, true) });
  } catch (error) {
    console.error(error);
    res.status(502).json({ error: "Couldn't save the cape." });
  }
}
