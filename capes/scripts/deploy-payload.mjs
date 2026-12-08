// Builds the `files` list for a Vercel deployment of this folder, for the release
// tooling (which sends it to Vercel's deployments API). Text files are inlined as
// UTF-8, textures as base64. Prints JSON to stdout.
import { readdirSync, readFileSync, statSync } from "node:fs";
import { join, relative } from "node:path";

const root = new URL("..", import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, "$1");
const INCLUDE = ["package.json", "vercel.json", "catalog.json", "api", "lib", "public"];

function walk(path, out) {
  for (const name of readdirSync(path)) {
    const full = join(path, name);
    if (statSync(full).isDirectory()) walk(full, out);
    else out.push(full);
  }
  return out;
}

const files = [];
for (const entry of INCLUDE) {
  const full = join(root, entry);
  const list = statSync(full).isDirectory() ? walk(full, []) : [full];
  for (const file of list) {
    const rel = relative(root, file).split("\\").join("/");
    const binary = /\.(png|jpg|gif|woff2?)$/i.test(rel);
    files.push({
      file: rel,
      data: readFileSync(file).toString(binary ? "base64" : "utf-8"),
      encoding: binary ? "base64" : "utf-8",
    });
  }
}
process.stdout.write(JSON.stringify(files));
