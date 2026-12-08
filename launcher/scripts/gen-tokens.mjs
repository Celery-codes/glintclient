// Brings the shared branding into the launcher: branding/tokens.json (also used by the
// client mod) becomes CSS variables, and the logo becomes the page icon.
// Runs before `dev` and `build`; edit the files in branding/, not the generated copies.
import { copyFileSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const source = resolve(here, "../../branding/tokens.json");
const themeDir = resolve(here, "../src/theme");

const tokens = JSON.parse(readFileSync(source, "utf8"));
const kebab = (name) => name.replace(/[A-Z]/g, (c) => `-${c.toLowerCase()}`);
const colors = (palette) =>
  Object.entries(palette).map(([name, value]) => `  --glint-color-${kebab(name)}: ${value};`);
const radii = Object.entries(tokens.radius).map(
  ([name, value]) => `  --glint-radius-${kebab(name)}: ${value}px;`,
);

// `color` is the dark theme, the one the mod uses too; `colorLight` is the launcher's
// light theme. A theme can be set on the page or on any part of it with `data-theme`.
const css = [
  "/* Generated from branding/tokens.json by scripts/gen-tokens.mjs. Do not edit. */",
  ':root,\n[data-theme="dark"] {',
  "  color-scheme: dark;",
  ...colors(tokens.color),
  "}",
  '[data-theme="light"] {',
  "  color-scheme: light;",
  ...colors(tokens.colorLight),
  "}",
  ":root {",
  ...radii,
  "}",
  "",
].join("\n");

mkdirSync(themeDir, { recursive: true });
writeFileSync(resolve(themeDir, "tokens.css"), css);
// The same colors for code that has to do arithmetic on them.
writeFileSync(
  resolve(themeDir, "palette.ts"),
  "// Generated from branding/tokens.json by scripts/gen-tokens.mjs. Do not edit.\n" +
    `export const PALETTE = ${JSON.stringify({ dark: tokens.color, light: tokens.colorLight }, null, 2)} as const;\n`,
);

const publicDir = resolve(here, "../public");
mkdirSync(publicDir, { recursive: true });
copyFileSync(resolve(here, "../../branding/logo.svg"), resolve(publicDir, "logo.svg"));
