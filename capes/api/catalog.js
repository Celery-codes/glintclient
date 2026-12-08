// GET /api/catalog: every cape there is, with absolute texture URLs.
import catalog from "../catalog.json" with { type: "json" };

export default function handler(req, res) {
  if (req.method !== "GET") {
    res.setHeader("Allow", "GET");
    return res.status(405).json({ error: "Method not allowed" });
  }
  const base = `https://${req.headers.host}`;
  res.setHeader("Cache-Control", "public, max-age=300, s-maxage=300");
  res.setHeader("Access-Control-Allow-Origin", "*");
  res.status(200).json({
    capes: catalog.capes.map((cape) => ({ ...cape, url: `${base}/${cape.file}` })),
  });
}
