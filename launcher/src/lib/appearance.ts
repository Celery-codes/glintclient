// Puts the chosen look onto the page: theme, accent color, fonts and whether things move.
// Everything is CSS variables and two attributes on the root element, so no component
// needs to know what was picked.
import { getCurrentWebview } from "@tauri-apps/api/webview";
import { PALETTE } from "../theme/palette";
import { DEFAULT_APPEARANCE, type Appearance } from "./ipc";

export interface HeadingFont {
  id: string;
  name: string;
  family: string;
  /** Archivo has a width axis and is set wide; the others have one width. */
  stretch: string;
  weight: number;
  tracking: string;
}

export const HEADING_FONTS: HeadingFont[] = [
  {
    id: "archivo",
    name: "Archivo",
    family: '"Archivo Variable"',
    stretch: "125%",
    weight: 700,
    tracking: "-0.012em",
  },
  {
    id: "bricolage",
    name: "Bricolage Grotesque",
    family: '"Bricolage Grotesque Variable"',
    stretch: "100%",
    weight: 700,
    tracking: "-0.022em",
  },
  {
    id: "fraunces",
    name: "Fraunces",
    family: '"Fraunces Variable"',
    stretch: "100%",
    weight: 650,
    tracking: "-0.015em",
  },
  {
    id: "monocraft",
    name: "Monocraft",
    family: '"Monocraft"',
    stretch: "100%",
    weight: 400,
    tracking: "-0.02em",
  },
];

export interface SmallFont {
  id: string;
  name: string;
  family: string;
  /** Each face is set at the size it reads cleanly at. */
  size: string;
}

export const SMALL_FONTS: SmallFont[] = [
  // Drawn on a 9-unit grid; 13.5px is one and a half screen pixels per unit, which
  // keeps strokes even.
  { id: "monocraft", name: "Monocraft", family: '"Monocraft"', size: "13.5px" },
  { id: "pixelify", name: "Pixelify Sans", family: '"Pixelify Sans Variable"', size: "14.5px" },
  { id: "archivo", name: "Archivo", family: '"Archivo Variable"', size: "13px" },
  { id: "archivo-bold", name: "Archivo Bold", family: '"Archivo Bold"', size: "13px" },
];

export const MIN_SCALE = 80;
export const MAX_SCALE = 125;
const clampScale = (scale: number) =>
  Number.isFinite(scale) ? Math.min(MAX_SCALE, Math.max(MIN_SCALE, Math.round(scale))) : 100;

export const ACCENT_PRESETS: { name: string; color: string }[] = [
  { name: "Gold", color: "#F2C14E" },
  { name: "Copper", color: "#F0934B" },
  { name: "Redstone", color: "#EC5B52" },
  { name: "Axolotl", color: "#F07FB0" },
  { name: "Lapis", color: "#5B9CF5" },
  { name: "Diamond", color: "#4FD6CB" },
  { name: "Emerald", color: "#5FD08A" },
  { name: "Iron", color: "#CBD3E1" },
];

export const headingFont = (id: string) =>
  HEADING_FONTS.find((font) => font.id === id) ?? HEADING_FONTS[0];
export const smallFont = (id: string) =>
  SMALL_FONTS.find((font) => font.id === id) ?? SMALL_FONTS[0];

// ------------------------------------------------------------------- color

type Rgb = [number, number, number];

export function parseHex(hex: string): Rgb | null {
  const match = /^#?([0-9a-f]{6})$/i.exec(hex.trim());
  if (!match) return null;
  const value = Number.parseInt(match[1], 16);
  return [(value >> 16) & 255, (value >> 8) & 255, value & 255];
}

const toHex = (rgb: Rgb) =>
  `#${rgb.map((channel) => Math.round(channel).toString(16).padStart(2, "0")).join("")}`.toUpperCase();

function luminance(rgb: Rgb): number {
  const [r, g, b] = rgb.map((channel) => {
    const c = channel / 255;
    return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
  });
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

function contrast(a: Rgb, b: Rgb): number {
  const [hi, lo] = [luminance(a), luminance(b)].sort((x, y) => y - x);
  return (hi + 0.05) / (lo + 0.05);
}

const mix = (a: Rgb, b: Rgb, amount: number): Rgb => [
  a[0] + (b[0] - a[0]) * amount,
  a[1] + (b[1] - a[1]) * amount,
  a[2] + (b[2] - a[2]) * amount,
];

const WHITE: Rgb = [255, 255, 255];
const BLACK: Rgb = [0, 0, 0];
/** Accent-colored text, icons and outlines have to be readable on the page. */
const READABLE = 4.5;
/** A fill only has to stand apart from the page; what is written on it does the rest. */
const VISIBLE = 1.4;

interface AccentColors {
  /** For fills: buttons, switches, the selected tab. */
  accent: string;
  hover: string;
  /** Text on a fill. */
  on: string;
  /** For text, icons, outlines and rings in the accent color. */
  text: string;
  textHover: string;
  /** Even the fill had to be moved away from the color that was picked. */
  adjusted: boolean;
}

/**
 * The accent as one theme shows it. A color too close to the page behind it is moved
 * toward black (on the light theme) or white (on the dark one), keeping its hue, only
 * as far as it takes: a little for fills, further for text.
 */
export function accentFor(theme: "dark" | "light", picked: string): AccentColors {
  const page = parseHex(PALETTE[theme].bg) ?? BLACK;
  const base = parseHex(picked) ?? parseHex(DEFAULT_APPEARANCE.accent) ?? WHITE;
  const toward = theme === "dark" ? WHITE : BLACK;
  const reach = (target: number): [Rgb, number] => {
    let color = base;
    let steps = 0;
    while (contrast(color, page) < target && steps < 50) {
      steps += 1;
      color = mix(base, toward, steps / 50);
    }
    return [color, steps];
  };
  const [fill, fillSteps] = reach(VISIBLE);
  const [text] = reach(READABLE);
  // Text on a fill: near-black or white, whichever reads better, tinted with the
  // accent so it doesn't look pasted on.
  const dark = mix(fill, BLACK, 0.88);
  const on = contrast(dark, fill) >= contrast(WHITE, fill) ? dark : WHITE;
  return {
    accent: toHex(fill),
    hover: toHex(mix(fill, theme === "dark" ? WHITE : BLACK, theme === "dark" ? 0.22 : 0.1)),
    on: toHex(on),
    text: toHex(text),
    textHover: toHex(mix(text, toward, 0.22)),
    adjusted: fillSteps > 0,
  };
}

// ------------------------------------------------------------------- apply

const CACHE_KEY = "glint.appearance";
const STYLE_ID = "glint-appearance";
const system = window.matchMedia("(prefers-color-scheme: light)");
let current: Appearance = DEFAULT_APPEARANCE;
let zoom = 100;

export function resolveTheme(theme: Appearance["theme"]): "dark" | "light" {
  if (theme === "system") return system.matches ? "light" : "dark";
  return theme === "light" ? "light" : "dark";
}

/** The look saved on the last run, so the window opens in it without a flash. */
export function cachedAppearance(): Appearance {
  try {
    const saved = JSON.parse(localStorage.getItem(CACHE_KEY) ?? "null");
    return saved && typeof saved === "object"
      ? { ...DEFAULT_APPEARANCE, ...saved }
      : DEFAULT_APPEARANCE;
  } catch {
    return DEFAULT_APPEARANCE;
  }
}

export function applyAppearance(appearance: Appearance) {
  current = appearance;
  const root = document.documentElement;
  root.dataset.theme = resolveTheme(appearance.theme);
  root.dataset.motion = appearance.animations ? "on" : "off";

  // The size of everything is the webview's own zoom, so text, layout and pictures
  // all scale together and stay sharp.
  const scale = clampScale(appearance.scale);
  if (scale !== zoom) {
    zoom = scale;
    getCurrentWebview()
      .setZoom(scale / 100)
      .catch(() => {});
  }

  const heading = headingFont(appearance.heading_font);
  const small = smallFont(appearance.small_font);
  const accents = (["dark", "light"] as const).map((theme) => {
    const { accent, hover, on, text, textHover } = accentFor(theme, appearance.accent);
    // Both forms: the page as a whole, and a part of it set to the other theme.
    return `:root[data-theme="${theme}"], :root [data-theme="${theme}"] {
  --glint-color-accent: ${accent};
  --glint-color-accent-hover: ${hover};
  --glint-color-on-accent: ${on};
  --glint-color-accent-text: ${text};
  --glint-color-accent-text-hover: ${textHover};
}`;
  });

  let style = document.getElementById(STYLE_ID);
  if (!style) {
    style = document.createElement("style");
    style.id = STYLE_ID;
    document.head.appendChild(style);
  }
  style.textContent = `${accents.join("\n")}
:root {
  --glint-font-display: ${heading.family};
  --glint-font-display-stretch: ${heading.stretch};
  --glint-font-display-weight: ${heading.weight};
  --glint-font-display-tracking: ${heading.tracking};
  --glint-font-small: ${small.family};
  --glint-font-small-size: ${small.size};
}`;

  try {
    localStorage.setItem(CACHE_KEY, JSON.stringify(appearance));
  } catch {
    // Only costs a flash of the default look on the next start.
  }
}

// Follow Windows when it switches between light and dark.
system.addEventListener("change", () => {
  if (current.theme === "system") applyAppearance(current);
});
