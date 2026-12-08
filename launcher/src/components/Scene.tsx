import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { usePreferences } from "../stores/preferences";
import { Weather, type Ground } from "./Weather";

/**
 * Home's backdrop: a blocky landscape in layers that shift against each other as the
 * pointer moves. The sky follows the local clock, so it is morning in the launcher
 * when it is morning outside, with Minecraft's square sun and moon. Which landscape
 * it is, and the weather over it, are chosen in Settings.
 *
 * Everything is generated from a fixed seed, so a scene is the same on every visit.
 */

export type Phase = "night" | "dawn" | "day" | "dusk";

interface Palette {
  /** Sky gradient, top to horizon. */
  sky: [string, string, string];
  far: string;
  mid: string;
  near: string;
  cloud: string;
  /** Sun or moon. */
  orb: string;
  stars: number;
}

const PALETTES: Record<Phase, Palette> = {
  night: {
    sky: ["#060A14", "#0E1830", "#1A2947"],
    far: "#15213A",
    mid: "#0F192C",
    near: "#090F1C",
    cloud: "#243352",
    orb: "#DCE5F5",
    stars: 1,
  },
  dawn: {
    sky: ["#1C2A4A", "#B7715A", "#F3BE7C"],
    far: "#51597A",
    mid: "#2C3852",
    near: "#161F31",
    cloud: "#F6D2A8",
    orb: "#FFE2A6",
    stars: 0.25,
  },
  day: {
    sky: ["#2F6FB8", "#69A3DC", "#B4D5F1"],
    far: "#6F97B8",
    mid: "#3F7A5C",
    near: "#234A39",
    cloud: "#F4F8FC",
    orb: "#FFF3C4",
    stars: 0,
  },
  dusk: {
    sky: ["#14213F", "#B55B3C", "#F0A557"],
    far: "#3B4467",
    mid: "#1F2A45",
    near: "#101829",
    cloud: "#E9A070",
    orb: "#FFC872",
    stars: 0.35,
  },
};

export function phaseAt(date: Date): Phase {
  const hour = date.getHours();
  if (hour >= 5 && hour < 8) return "dawn";
  if (hour >= 8 && hour < 17) return "day";
  if (hour >= 17 && hour < 21) return "dusk";
  return "night";
}

/** How far through its arc the sun (by day) or moon (by night) is, from 0 to 1. */
function orbProgress(date: Date): number {
  const hours = date.getHours() + date.getMinutes() / 60;
  // Sun: 5:00 to 21:00. Moon: 21:00 to 5:00.
  return hours >= 5 && hours < 21 ? (hours - 5) / 16 : ((hours + 24 - 21) % 24) / 8;
}

// The drawing space. Layers are anchored bottom-right and cropped to fill.
export const SCENE_WIDTH = 1600;
export const SCENE_HEIGHT = 900;
/** Where the player stands: a flat shelf on the nearest layer, in scene units. */
export const LEDGE = { left: 1010, right: 1500, top: SCENE_HEIGHT - 235 };

/** Small deterministic random generator (mulberry32). */
function random(seed: number) {
  let state = seed;
  return () => {
    state |= 0;
    state = (state + 0x6d2b79f5) | 0;
    let t = Math.imul(state ^ (state >>> 15), 1 | state);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

type Plant = "oak" | "spruce" | "cactus";

interface Terrain {
  seed: number;
  /** Block size: bigger blocks read as closer. */
  block: number;
  /** Average height of the ridge above the bottom edge. */
  base: number;
  /** How far the ridge wanders up and down. */
  swing: number;
  trees: number;
  plant?: Plant;
  /** Heights snap to this many blocks, which makes flat-topped mesas. */
  plateau?: number;
  ledge?: boolean;
}

interface Ridge {
  path: string;
  /** The ground's height in each column, as a y in scene units. */
  tops: number[];
  block: number;
}

/** A stepped ridge line as an SVG path, with blocky plants standing on it. */
function ridge({
  seed,
  block,
  base,
  swing,
  trees,
  plant = "oak",
  plateau = 1,
  ledge,
}: Terrain): Ridge {
  const rand = random(seed);
  const phase1 = rand() * 10;
  const phase2 = rand() * 10;
  const columns = Math.ceil(SCENE_WIDTH / block) + 1;
  const tops: number[] = [];
  for (let i = 0; i < columns; i++) {
    const x = i * block;
    const wave =
      Math.sin(x / 260 + phase1) * 0.6 + Math.sin(x / 97 + phase2) * 0.3 + (rand() - 0.5) * 0.35;
    let height = base + wave * swing;
    if (ledge && x + block > LEDGE.left && x < LEDGE.right) {
      height = SCENE_HEIGHT - LEDGE.top;
    }
    // Snap to whole blocks: that is what makes it read as Minecraft terrain.
    const snap = ledge && x + block > LEDGE.left && x < LEDGE.right ? block : block * plateau;
    tops.push(SCENE_HEIGHT - Math.round(height / snap) * snap);
  }

  let path = `M0 ${SCENE_HEIGHT}`;
  for (let i = 0; i < columns; i++) {
    path += `V${tops[i]}H${(i + 1) * block}`;
  }
  path += `V${SCENE_HEIGHT}Z`;

  for (let t = 0; t < trees; t++) {
    const column = 1 + Math.floor(rand() * (columns - 3));
    const x = column * block;
    if (ledge && x + block * 2 > LEDGE.left && x - block < LEDGE.right) continue;
    const ground = tops[column];
    const tall = Math.floor(rand() * 2);
    /** A rectangle `wide` blocks across, centered on the trunk, between two heights in blocks. */
    const slab = (wide: number, from: number, to: number) => {
      const left = x - ((wide - 1) / 2) * block;
      path += `M${left} ${ground - from * block}V${ground - to * block}H${left + wide * block}V${ground - from * block}Z`;
    };
    if (plant === "cactus") {
      // A column with one arm, which side and how high left to chance.
      const height = 3 + tall;
      const side = rand() < 0.5 ? -1 : 1;
      slab(1, 0, height);
      path += `M${x + side * block} ${ground - block}V${ground - block * 2}H${x + side * block + block}V${ground - block}Z`;
      path += `M${x + side * 2 * block} ${ground - block}V${ground - block * 3}H${x + side * 2 * block + block}V${ground - block}Z`;
    } else if (plant === "spruce") {
      // A short trunk under tiers that narrow to a point.
      slab(1, 0, 1);
      slab(5, 1, 2);
      slab(3, 2, 3);
      slab(5, 3, 4);
      slab(3, 4, 5 + tall);
      slab(1, 5 + tall, 6 + tall);
    } else {
      // Trunk, then an oak's crown: five blocks wide, narrowing to three.
      const trunk = 2 + tall;
      slab(1, 0, trunk);
      slab(5, trunk, trunk + 2);
      slab(3, trunk + 2, trunk + 4);
    }
  }
  return { path, tops, block };
}

type LayerColors = Pick<Palette, "far" | "mid" | "near">;

interface BackdropSpec {
  id: string;
  name: string;
  far: Terrain;
  mid: Terrain;
  near: Terrain;
  /** The land's colors at each time of day; the sky's come from `PALETTES`. */
  colors: Record<Phase, LayerColors>;
  /** A sky of its own that ignores the clock, with no sun, moon, stars or clouds. */
  sky?: [string, string, string];
  /** Whether rain and snow fall here. */
  weather: boolean;
}

const NETHER_COLORS: LayerColors = { far: "#4A1410", mid: "#2E0A09", near: "#160404" };

/** The scenes Home can show. The first is the default. */
export const BACKDROPS: BackdropSpec[] = [
  {
    id: "hills",
    name: "Oak hills",
    far: { seed: 11, block: 18, base: 400, swing: 110, trees: 0 },
    mid: { seed: 23, block: 26, base: 300, swing: 80, trees: 9 },
    near: { seed: 37, block: 38, base: 170, swing: 60, trees: 3, ledge: true },
    colors: PALETTES,
    weather: true,
  },
  {
    id: "taiga",
    name: "Snowy taiga",
    far: { seed: 51, block: 18, base: 430, swing: 170, trees: 0 },
    mid: { seed: 63, block: 26, base: 290, swing: 70, trees: 14, plant: "spruce" },
    near: { seed: 77, block: 38, base: 170, swing: 50, trees: 4, plant: "spruce", ledge: true },
    colors: {
      night: { far: "#1A2740", mid: "#22314D", near: "#2E3F5E" },
      dawn: { far: "#6A6F90", mid: "#9A98AE", near: "#7F7A8C" },
      day: { far: "#93B0CC", mid: "#C9D9E8", near: "#9DB1C8" },
      dusk: { far: "#4B5078", mid: "#7A7693", near: "#5F5B74" },
    },
    weather: true,
  },
  {
    id: "desert",
    name: "Desert mesas",
    far: { seed: 91, block: 18, base: 380, swing: 150, trees: 0, plateau: 4 },
    mid: { seed: 103, block: 26, base: 270, swing: 60, trees: 6, plant: "cactus", plateau: 2 },
    near: { seed: 117, block: 38, base: 165, swing: 40, trees: 3, plant: "cactus", ledge: true },
    colors: {
      night: { far: "#1B2038", mid: "#171B2E", near: "#0E111D" },
      dawn: { far: "#8A6272", mid: "#5E4150", near: "#34242E" },
      day: { far: "#E0BE94", mid: "#CFA56B", near: "#A9793F" },
      dusk: { far: "#7A4E55", mid: "#52323C", near: "#2C1B22" },
    },
    weather: true,
  },
  {
    id: "nether",
    name: "Nether",
    far: { seed: 131, block: 18, base: 470, swing: 200, trees: 0 },
    mid: { seed: 143, block: 26, base: 320, swing: 130, trees: 0 },
    near: { seed: 157, block: 38, base: 170, swing: 70, trees: 0, ledge: true },
    colors: { night: NETHER_COLORS, dawn: NETHER_COLORS, day: NETHER_COLORS, dusk: NETHER_COLORS },
    sky: ["#120303", "#3D0B08", "#8A2C12"],
    weather: false,
  },
];

export const backdrop = (id: string) => BACKDROPS.find((b) => b.id === id) ?? BACKDROPS[0];

const ridges = new Map<string, { far: Ridge; mid: Ridge; near: Ridge }>();
/** A backdrop's three ridges, worked out once. */
function ridgesOf(spec: BackdropSpec) {
  let made = ridges.get(spec.id);
  if (!made) {
    made = { far: ridge(spec.far), mid: ridge(spec.mid), near: ridge(spec.near) };
    ridges.set(spec.id, made);
  }
  return made;
}

const gradient = (sky: [string, string, string]) =>
  `linear-gradient(to bottom, ${sky[0]} 0%, ${sky[1]} 58%, ${sky[2]} 100%)`;

/** A backdrop in miniature, by day, for choosing between them. */
export function BackdropSketch({ id, className }: { id: string; className?: string }) {
  const spec = backdrop(id);
  const paths = ridgesOf(spec);
  const colors = spec.colors.day;
  return (
    <span
      aria-hidden
      className={`relative block overflow-hidden ${className ?? ""}`}
      style={{ background: gradient(spec.sky ?? PALETTES.day.sky) }}
    >
      <svg
        viewBox={`0 0 ${SCENE_WIDTH} ${SCENE_HEIGHT}`}
        preserveAspectRatio="xMaxYMax slice"
        className="absolute inset-0 h-full w-full"
      >
        <path d={paths.far.path} fill={colors.far} />
        <path d={paths.mid.path} fill={colors.mid} />
        <path d={paths.near.path} fill={colors.near} />
      </svg>
    </span>
  );
}

/** The grey that rain and snow pull across the sky, and what they are drawn in. */
const OVERCAST: Record<Phase, { sky: [string, string, string]; snow: string; rain: string }> = {
  night: { sky: ["#070A12", "#121826", "#1E2635"], snow: "186 200 226", rain: "150 172 214" },
  dawn: { sky: ["#333A4B", "#6B6876", "#9A8E90"], snow: "240 232 230", rain: "205 214 236" },
  day: { sky: ["#5F6C7E", "#8793A3", "#B3BCC8"], snow: "246 249 255", rain: "214 228 250" },
  dusk: { sky: ["#262C3D", "#5C5563", "#8C7A78"], snow: "232 222 222", rain: "196 204 228" },
};

interface Star {
  x: number;
  y: number;
  size: number;
  group: number;
}

function makeStars(): Star[] {
  const rand = random(7);
  return Array.from({ length: 90 }, () => ({
    x: rand() * SCENE_WIDTH,
    y: rand() * SCENE_HEIGHT * 0.62,
    size: rand() < 0.2 ? 5 : 3,
    group: Math.floor(rand() * 3),
  }));
}

/** Flat, blocky clouds, as in the game: each is a few overlapping slabs. */
function makeClouds() {
  const rand = random(21);
  return Array.from({ length: 5 }, (_, i) => {
    const x = (i / 5) * SCENE_WIDTH + rand() * 160;
    const y = 90 + rand() * 250;
    const unit = 26 + rand() * 12;
    return { x, y, unit, wide: 4 + Math.floor(rand() * 4) };
  });
}

/**
 * Every layer is the same box, larger than the frame by more than any layer travels, so
 * no edge ever shows and they all share one scale.
 */
const BLEED_X = 64;
const BLEED_Y = 20;
const BLEED_BOX = {
  left: -BLEED_X,
  top: -BLEED_Y,
  width: `calc(100% + ${BLEED_X * 2}px)`,
  height: `calc(100% + ${BLEED_Y * 2}px)`,
} as const;

/** One full-bleed layer. `depth` is how many pixels it shifts at the pointer's extreme. */
function Layer({
  depth,
  children,
  className,
}: {
  depth: number;
  children: ReactNode;
  className?: string;
}) {
  return (
    <svg
      viewBox={`0 0 ${SCENE_WIDTH} ${SCENE_HEIGHT}`}
      preserveAspectRatio="xMaxYMax slice"
      aria-hidden
      className={`scene-layer absolute ${className ?? ""}`}
      style={{
        ...BLEED_BOX,
        transform: `translate3d(calc(var(--px, 0) * ${depth}px), calc(var(--py, 0) * ${depth * 0.35}px), 0)`,
      }}
    >
      {children}
    </svg>
  );
}

/**
 * The time the scene shows. In development, `localStorage["glint.scene.hour"]` (0 to 24,
 * decimals allowed) overrides the clock so each time of day can be checked.
 */
function currentTime(): Date {
  const now = new Date();
  const override = import.meta.env.DEV
    ? Number.parseFloat(localStorage.getItem("glint.scene.hour") ?? "")
    : NaN;
  if (!Number.isNaN(override)) {
    now.setHours(Math.floor(override), Math.round((override % 1) * 60), 0, 0);
  }
  return now;
}

/** What the sky shows: the real time of day, or a fixed day or night. */
export type SkyMode = "auto" | "day" | "night";

interface SceneProps {
  /** Rendered over the nearest hills, positioned in scene units via `--scene-scale`. */
  children?: ReactNode;
  mode?: SkyMode;
  onPhase?: (phase: Phase) => void;
}

export function Scene({ children, mode = "auto", onPhase }: SceneProps) {
  const root = useRef<HTMLDivElement>(null);
  const [now, setNow] = useState(currentTime);
  const phase = mode === "auto" ? phaseAt(now) : mode;
  const palette = PALETTES[phase];

  useEffect(() => {
    const timer = setInterval(() => setNow(currentTime()), 5 * 60 * 1000);
    return () => clearInterval(timer);
  }, []);

  useEffect(() => onPhase?.(phase), [phase, onPhase]);

  const appearance = usePreferences((s) => s.preferences.appearance);
  const spec = backdrop(appearance.background);
  const paths = ridgesOf(spec);
  const colors = spec.colors[phase];
  const weather = appearance.weather;
  const wet = spec.weather && weather.kind !== "clear";
  const overcast = wet && weather.overcast;
  // The sun, moon, stars and clouds: not in a place with a sky of its own.
  const heavens = spec.sky ? 0 : 1;

  // Snow lands on the nearest ridge. The canvas covers the same box as that layer and
  // the artwork is fitted to it bottom-right, so this is that fit, done by hand.
  const near = paths.near;
  const ground = useCallback<Ground>(
    (x, width, height) => {
      const scale = Math.max(width / SCENE_WIDTH, height / SCENE_HEIGHT);
      const sceneX = (x - (width - SCENE_WIDTH * scale)) / scale;
      const column = Math.max(0, Math.min(near.tops.length - 1, Math.floor(sceneX / near.block)));
      return height - (SCENE_HEIGHT - near.tops[column]) * scale;
    },
    [near],
  );
  const stars = useMemo(makeStars, []);
  const clouds = useMemo(makeClouds, []);
  const parallax = usePreferences(
    (s) => s.preferences.appearance.parallax && s.preferences.appearance.animations,
  );

  // Parallax: ease two CSS variables toward the pointer. Writing variables on one
  // element keeps React out of the per-frame path entirely.
  useEffect(() => {
    const element = root.current;
    if (!element) return;
    const reduced = window.matchMedia("(prefers-reduced-motion: reduce)");
    let targetX = 0;
    let targetY = 0;
    let x = 0;
    let y = 0;
    let frame = 0;

    const step = () => {
      x += (targetX - x) * 0.07;
      y += (targetY - y) * 0.07;
      element.style.setProperty("--px", x.toFixed(4));
      element.style.setProperty("--py", y.toFixed(4));
      frame =
        Math.abs(targetX - x) + Math.abs(targetY - y) > 0.0005 ? requestAnimationFrame(step) : 0;
    };
    const onMove = (event: PointerEvent) => {
      if (reduced.matches || !parallax) return;
      const box = element.getBoundingClientRect();
      // -1 at the left/top edge, 1 at the right/bottom. Layers move against the pointer.
      targetX = -(((event.clientX - box.left) / box.width) * 2 - 1);
      targetY = -(((event.clientY - box.top) / box.height) * 2 - 1);
      if (!frame) frame = requestAnimationFrame(step);
    };
    // The scale the "slice" fit applies, so overlays can be placed in scene units.
    const measure = () => {
      const scale = Math.max(
        (element.clientWidth + BLEED_X * 2) / SCENE_WIDTH,
        (element.clientHeight + BLEED_Y * 2) / SCENE_HEIGHT,
      );
      element.style.setProperty("--scene-scale", scale.toFixed(4));
    };
    measure();
    if (!parallax) {
      // Turned off: settle every layer back where it was drawn.
      element.style.setProperty("--px", "0");
      element.style.setProperty("--py", "0");
    }
    const observer = new ResizeObserver(measure);
    observer.observe(element);
    window.addEventListener("pointermove", onMove);
    return () => {
      window.removeEventListener("pointermove", onMove);
      observer.disconnect();
      cancelAnimationFrame(frame);
    };
  }, [parallax]);

  // A fixed sky gets a fixed sun or moon, partway up its climb, clear of the player.
  const progress = mode === "auto" ? orbProgress(now) : 0.36;
  // An arc across the frame: up from the left, over the top, down to the right.
  const orbLeft = 10 + progress * 80;
  const orbTop = 56 - Math.sin(progress * Math.PI) * 44;
  const orbSize = phase === "night" ? "5.5vmin" : "7.5vmin";

  return (
    <div ref={root} className="scene absolute inset-0 overflow-hidden" data-phase={phase}>
      {/* One sky per time of day, cross-faded. A gradient can't be animated directly,
          so each is its own sheet and only the current one is opaque. */}
      {(Object.keys(PALETTES) as Phase[]).map((name) => (
        <div
          key={name}
          className="scene-fade absolute inset-0"
          style={{
            opacity: name === phase ? 1 : 0,
            background: gradient(PALETTES[name].sky),
          }}
        />
      ))}
      {/* Skies that sit over the clock's: a place's own, and the grey of bad weather. */}
      {BACKDROPS.map(
        (b) =>
          b.sky && (
            <div
              key={b.id}
              className="scene-fade absolute inset-0"
              style={{ opacity: b.id === spec.id ? 1 : 0, background: gradient(b.sky) }}
            />
          ),
      )}
      <div
        className="scene-fade absolute inset-0"
        style={{ opacity: overcast ? 0.86 : 0, background: gradient(OVERCAST[phase].sky) }}
      />

      <Layer depth={4}>
        <g className="scene-fade" style={{ opacity: overcast ? 0 : palette.stars * heavens }}>
          {stars.map((star, i) => (
            <rect
              key={i}
              x={star.x}
              y={star.y}
              width={star.size}
              height={star.size}
              fill="#F4F7FF"
              className={`scene-star-${star.group}`}
            />
          ))}
        </g>
      </Layer>

      {/* Square, like the game's. The ring is a soft halo of the same shape. */}
      <div
        className="scene-fade absolute"
        style={{
          left: `${orbLeft}%`,
          top: `${orbTop}%`,
          width: orbSize,
          height: orbSize,
          background: palette.orb,
          opacity: overcast ? 0.18 : heavens,
          boxShadow: `0 0 0 calc(${orbSize} * 0.5) color-mix(in srgb, ${palette.orb} 10%, transparent)`,
          transform:
            "translate3d(calc(-50% + var(--px, 0) * 5px), calc(-50% + var(--py, 0) * 2px), 0)",
        }}
      />

      <Layer depth={9} className="scene-clouds">
        <g
          fill={overcast ? OVERCAST[phase].sky[2] : palette.cloud}
          opacity={heavens === 0 ? 0 : overcast ? 0.9 : phase === "night" ? 0.5 : 0.82}
        >
          {clouds.map((cloud, i) => (
            <g key={i}>
              <rect x={cloud.x} y={cloud.y} width={cloud.unit * cloud.wide} height={cloud.unit} />
              <rect
                x={cloud.x + cloud.unit}
                y={cloud.y - cloud.unit}
                width={cloud.unit * (cloud.wide - 2)}
                height={cloud.unit}
              />
            </g>
          ))}
        </g>
      </Layer>

      <Layer depth={14} className="scene-rise scene-rise-1">
        <path d={paths.far.path} fill={colors.far} />
      </Layer>
      <Layer depth={26} className="scene-rise scene-rise-2">
        <path d={paths.mid.path} fill={colors.mid} />
      </Layer>
      <Layer depth={44} className="scene-rise scene-rise-3">
        <path d={paths.near.path} fill={colors.near} />
      </Layer>

      {/* Whatever stands on the ledge moves with the nearest layer. */}
      <div
        className="scene-rise scene-rise-3 pointer-events-none absolute"
        style={{
          ...BLEED_BOX,
          transform: "translate3d(calc(var(--px, 0) * 44px), calc(var(--py, 0) * 15.4px), 0)",
        }}
      >
        {spec.weather && (
          <Weather
            name={`home-${spec.id}`}
            weather={weather}
            ground={ground}
            maxPile={18}
            snowColor={OVERCAST[phase].snow}
            rainColor={OVERCAST[phase].rain}
            moving={appearance.animations}
            className="absolute inset-0 h-full w-full"
          />
        )}
        {children}
      </div>
    </div>
  );
}
