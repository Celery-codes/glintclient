// Writes the smooth icons the mod draws: src/client/resources/assets/glintclient/ui/icons.txt
//
// The launcher's icons are Lucide's (ISC license). For the game, each one is flattened
// here into plain lines on Lucide's 24 by 24 grid, so the mod only has to draw strokes:
// it holds no SVG reader. One line of the file per icon:
//
//   NAME|x,y x,y x,y;x,y x,y
//
// which is one or more pen strokes (separated by ";"), each a run of points.
//
// Run from client-mod:  node tools/make-icons.mjs
import { writeFileSync } from "node:fs";
import { pathToFileURL } from "node:url";
import { resolve, dirname } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const lucide = resolve(here, "../../launcher/node_modules/lucide-react/dist/esm/icons");
const out = resolve(here, "../src/client/resources/assets/glintclient/ui/icons.txt");

/** Glint's icon names and the Lucide icon each one is. GLINT is Glint's own mark, drawn by the mod. */
const ICONS = {
  PIN: "pin",
  ALL: "layout-grid",
  TAB_LIST: "list",
  HUD: "monitor",
  PVP: "sword",
  QOL: "settings-2",
  VISUAL: "eye",
  MODS: "boxes",
  SETTINGS: "settings",
  MOVE: "move",
  SEARCH: "search",
  BACK: "chevron-left",
  FORWARD: "chevron-right",
  DOWN: "chevron-down",
  FPS: "chart-no-axes-column",
  SOUND: "volume-2",
  MUTED: "volume-x",
  BRIGHT: "sun",
  ZOOM: "zoom-in",
  ARMOR: "shield",
  POTION: "flask-round",
  COORDS: "map-pin",
  KEYS: "keyboard",
  CROSSHAIR: "crosshair",
  HIT: "heart-crack",
  HITBOX: "box",
  NAMETAG: "tag",
  PARTICLES: "sparkles",
  TIME: "clock",
  WEATHER: "cloud-rain",
  BLUR: "wind",
  SPRINT: "footprints",
  CHAT: "message-square",
  FREECAM: "video",
  CLICK: "mouse-pointer-click",
  SPEED: "gauge",
  TNT: "bomb",
  MAP: "map",
  BUILDER: "brick-wall",
  SPARKLE: "sparkle",
  NOTE: "sticky-note",
  USER: "user",
  USERS: "users",
  CAMERA: "camera",
  LAYERS: "layers",
  POWER: "power",
  WINDOW: "app-window",
  IMAGE: "image",
  SLIDERS: "sliders-horizontal",
};

/** Icons Lucide has no drawing for, in the same style: 24 by 24, a 2 wide round pen. */
const OWN = {
  // A cape hanging from two shoulder clasps.
  CAPE: [
    ["path", { d: "M8 3h8" }],
    ["path", { d: "M8 3 4.5 19.2a1.5 1.5 0 0 0 1.47 1.8h12.06a1.5 1.5 0 0 0 1.47-1.8L16 3" }],
    ["path", { d: "M8 3a4 4 0 0 0 8 0" }],
  ],
};

// ---------------------------------------------------------------- SVG paths

const STEP = 0.35; // The longest a piece of a flattened curve may be, in grid units.

function tokens(d) {
  const found = [];
  const pattern = /([MmLlHhVvCcSsQqTtAaZz])|(-?(?:\d+\.?\d*|\.\d+)(?:e[-+]?\d+)?)/g;
  let match;
  while ((match = pattern.exec(d))) {
    found.push(match[1] ?? Number(match[2]));
  }
  return found;
}

/** An arc's flags may be written without a space after them ("a2 2 0 012 2"): read them one digit at a time. */
function arcTokens(d) {
  // Split into commands first, so the flags of arcs can be read on their own.
  const commands = [];
  const pattern = /([MmLlHhVvCcSsQqTtAaZz])([^MmLlHhVvCcSsQqTtAaZz]*)/g;
  let match;
  while ((match = pattern.exec(d))) {
    const letter = match[1];
    const rest = match[2];
    if (letter !== "A" && letter !== "a") {
      commands.push(letter, ...tokens(rest));
      continue;
    }
    const numbers = [];
    const number = /\s*,?\s*(-?(?:\d+\.?\d*|\.\d+)(?:e[-+]?\d+)?)/y;
    const flag = /\s*,?\s*([01])/y;
    let at = 0;
    for (;;) {
      const index = numbers.length % 7;
      const reader = index === 3 || index === 4 ? flag : number;
      reader.lastIndex = at;
      const found = reader.exec(rest);
      if (!found) {
        break;
      }
      numbers.push(Number(found[1]));
      at = reader.lastIndex;
    }
    commands.push(letter, ...numbers);
  }
  return commands;
}

function cubic(points, p0, p1, p2, p3) {
  const length = Math.hypot(p1[0] - p0[0], p1[1] - p0[1]) + Math.hypot(p2[0] - p1[0], p2[1] - p1[1]) + Math.hypot(p3[0] - p2[0], p3[1] - p2[1]);
  const steps = Math.max(2, Math.ceil(length / STEP));
  for (let i = 1; i <= steps; i++) {
    const t = i / steps;
    const u = 1 - t;
    points.push([
      u * u * u * p0[0] + 3 * u * u * t * p1[0] + 3 * u * t * t * p2[0] + t * t * t * p3[0],
      u * u * u * p0[1] + 3 * u * u * t * p1[1] + 3 * u * t * t * p2[1] + t * t * t * p3[1],
    ]);
  }
}

/** An SVG arc from one point to another, as points. The arithmetic is the SVG specification's. */
function arc(points, from, rx, ry, turn, large, sweep, to) {
  if (rx === 0 || ry === 0) {
    points.push(to);
    return;
  }
  rx = Math.abs(rx);
  ry = Math.abs(ry);
  const phi = (turn * Math.PI) / 180;
  const cos = Math.cos(phi);
  const sin = Math.sin(phi);
  const dx = (from[0] - to[0]) / 2;
  const dy = (from[1] - to[1]) / 2;
  const x1 = cos * dx + sin * dy;
  const y1 = -sin * dx + cos * dy;
  const lambda = (x1 * x1) / (rx * rx) + (y1 * y1) / (ry * ry);
  if (lambda > 1) {
    rx *= Math.sqrt(lambda);
    ry *= Math.sqrt(lambda);
  }
  const top = rx * rx * ry * ry - rx * rx * y1 * y1 - ry * ry * x1 * x1;
  const bottom = rx * rx * y1 * y1 + ry * ry * x1 * x1;
  const factor = (large === sweep ? -1 : 1) * Math.sqrt(Math.max(0, top / bottom));
  const cx1 = (factor * rx * y1) / ry;
  const cy1 = (-factor * ry * x1) / rx;
  const cx = cos * cx1 - sin * cy1 + (from[0] + to[0]) / 2;
  const cy = sin * cx1 + cos * cy1 + (from[1] + to[1]) / 2;
  const angle = (ux, uy, vx, vy) => {
    const value = Math.atan2(ux * vy - uy * vx, ux * vx + uy * vy);
    return value;
  };
  const start = angle(1, 0, (x1 - cx1) / rx, (y1 - cy1) / ry);
  let sweepAngle = angle((x1 - cx1) / rx, (y1 - cy1) / ry, (-x1 - cx1) / rx, (-y1 - cy1) / ry);
  if (!sweep && sweepAngle > 0) {
    sweepAngle -= 2 * Math.PI;
  } else if (sweep && sweepAngle < 0) {
    sweepAngle += 2 * Math.PI;
  }
  const steps = Math.max(2, Math.ceil((Math.abs(sweepAngle) * Math.max(rx, ry)) / STEP));
  for (let i = 1; i <= steps; i++) {
    const a = start + (sweepAngle * i) / steps;
    const x = rx * Math.cos(a);
    const y = ry * Math.sin(a);
    points.push([cos * x - sin * y + cx, sin * x + cos * y + cy]);
  }
  points[points.length - 1] = to;
}

/** A path's "d" as strokes: each a list of points. */
function pathStrokes(d) {
  const list = arcTokens(d);
  const strokes = [];
  let stroke = null;
  let at = [0, 0];
  let start = [0, 0];
  let lastControl = null;
  let lastCommand = "";
  let i = 0;
  const next = () => list[i++];
  let command = "";
  while (i < list.length) {
    if (typeof list[i] === "string") {
      command = next();
    } else if (command === "M") {
      command = "L";
    } else if (command === "m") {
      command = "l";
    }
    const relative = command === command.toLowerCase();
    const ox = relative ? at[0] : 0;
    const oy = relative ? at[1] : 0;
    switch (command.toUpperCase()) {
      case "M": {
        at = [ox + next(), oy + next()];
        start = at;
        stroke = [at];
        strokes.push(stroke);
        lastControl = null;
        break;
      }
      case "L": {
        at = [ox + next(), oy + next()];
        stroke.push(at);
        lastControl = null;
        break;
      }
      case "H": {
        at = [ox + next(), at[1]];
        stroke.push(at);
        lastControl = null;
        break;
      }
      case "V": {
        at = [at[0], oy + next()];
        stroke.push(at);
        lastControl = null;
        break;
      }
      case "C": {
        const c1 = [ox + next(), oy + next()];
        const c2 = [ox + next(), oy + next()];
        const to = [ox + next(), oy + next()];
        cubic(stroke, at, c1, c2, to);
        lastControl = c2;
        at = to;
        break;
      }
      case "S": {
        const c1 = lastControl && "CS".includes(lastCommand.toUpperCase()) ? [2 * at[0] - lastControl[0], 2 * at[1] - lastControl[1]] : at;
        const c2 = [ox + next(), oy + next()];
        const to = [ox + next(), oy + next()];
        cubic(stroke, at, c1, c2, to);
        lastControl = c2;
        at = to;
        break;
      }
      case "Q": {
        const q = [ox + next(), oy + next()];
        const to = [ox + next(), oy + next()];
        cubic(stroke, at, [at[0] + (2 / 3) * (q[0] - at[0]), at[1] + (2 / 3) * (q[1] - at[1])],
          [to[0] + (2 / 3) * (q[0] - to[0]), to[1] + (2 / 3) * (q[1] - to[1])], to);
        lastControl = q;
        at = to;
        break;
      }
      case "T": {
        const q = lastControl && "QT".includes(lastCommand.toUpperCase()) ? [2 * at[0] - lastControl[0], 2 * at[1] - lastControl[1]] : at;
        const to = [ox + next(), oy + next()];
        cubic(stroke, at, [at[0] + (2 / 3) * (q[0] - at[0]), at[1] + (2 / 3) * (q[1] - at[1])],
          [to[0] + (2 / 3) * (q[0] - to[0]), to[1] + (2 / 3) * (q[1] - to[1])], to);
        lastControl = q;
        at = to;
        break;
      }
      case "A": {
        const rx = next();
        const ry = next();
        const turn = next();
        const large = next();
        const sweep = next();
        const to = [ox + next(), oy + next()];
        arc(stroke, at, rx, ry, turn, large, sweep, to);
        lastControl = null;
        at = to;
        break;
      }
      case "Z": {
        stroke.push(start);
        at = start;
        // Whatever follows without a move starts from here.
        stroke = [at];
        strokes.push(stroke);
        lastControl = null;
        break;
      }
      default:
        throw new Error("Unknown path command " + command);
    }
    lastCommand = command;
  }
  return strokes;
}

function rounded(x, y, w, h, rx, ry) {
  if (!rx && !ry) {
    return `M${x} ${y}h${w}v${h}h${-w}z`;
  }
  rx = Math.min(rx || ry, w / 2);
  ry = Math.min(ry || rx, h / 2);
  return `M${x + rx} ${y}h${w - 2 * rx}a${rx} ${ry} 0 0 1 ${rx} ${ry}v${h - 2 * ry}a${rx} ${ry} 0 0 1 ${-rx} ${ry}h${-(w - 2 * rx)}`
    + `a${rx} ${ry} 0 0 1 ${-rx} ${-ry}v${-(h - 2 * ry)}a${rx} ${ry} 0 0 1 ${rx} ${-ry}z`;
}

function strokesOf(node) {
  const strokes = [];
  for (const [tag, a] of node) {
    const n = (key) => Number(a[key] ?? 0);
    switch (tag) {
      case "path":
        strokes.push(...pathStrokes(a.d));
        break;
      case "circle":
        strokes.push(...pathStrokes(`M${n("cx") - n("r")} ${n("cy")}a${n("r")} ${n("r")} 0 1 0 ${2 * n("r")} 0a${n("r")} ${n("r")} 0 1 0 ${-2 * n("r")} 0z`));
        break;
      case "ellipse":
        strokes.push(...pathStrokes(`M${n("cx") - n("rx")} ${n("cy")}a${n("rx")} ${n("ry")} 0 1 0 ${2 * n("rx")} 0a${n("rx")} ${n("ry")} 0 1 0 ${-2 * n("rx")} 0z`));
        break;
      case "rect":
        strokes.push(...pathStrokes(rounded(n("x"), n("y"), n("width"), n("height"), n("rx"), n("ry"))));
        break;
      case "line":
        strokes.push([[n("x1"), n("y1")], [n("x2"), n("y2")]]);
        break;
      case "polyline":
      case "polygon": {
        const numbers = String(a.points).trim().split(/[\s,]+/).map(Number);
        const points = [];
        for (let i = 0; i + 1 < numbers.length; i += 2) {
          points.push([numbers[i], numbers[i + 1]]);
        }
        if (tag === "polygon") {
          points.push(points[0]);
        }
        strokes.push(points);
        break;
      }
      default:
        throw new Error("Unknown shape " + tag);
    }
  }
  // A lone point is a dot: keep it as a stroke of no length.
  return strokes.filter((stroke) => stroke.length > 0).map((stroke) => (stroke.length === 1 ? [stroke[0], stroke[0]] : stroke));
}

const round = (value) => String(Math.round(value * 100) / 100);
const lines = [];
for (const [name, source] of Object.entries(ICONS)) {
  const { __iconData } = await import(pathToFileURL(resolve(lucide, source + ".mjs")).href);
  lines.push(name + "|" + strokesOf(__iconData.node).map((stroke) => stroke.map(([x, y]) => round(x) + "," + round(y)).join(" ")).join(";"));
}
for (const [name, node] of Object.entries(OWN)) {
  lines.push(name + "|" + strokesOf(node).map((stroke) => stroke.map(([x, y]) => round(x) + "," + round(y)).join(" ")).join(";"));
}
writeFileSync(out, lines.join("\n") + "\n");
console.log(`${lines.length} icons, ${Math.round(lines.join("\n").length / 1024)} KB -> ${out}`);
