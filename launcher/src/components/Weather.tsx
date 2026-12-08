import { useEffect, useRef } from "react";
import { isAwake, onAwakeChange } from "../lib/awake";
import type { Weather as WeatherSettings } from "../lib/ipc";

/**
 * Rain or snow, drawn on a canvas in the game's blocky manner: flakes are squares and
 * the snow that settles is a stepped drift. Snow builds up where it lands, slides off
 * anything too steep, and melts away when the weather changes.
 */

/** Where the ground is under a point, in the canvas's own pixels. */
export type Ground = (x: number, width: number, height: number) => number;

interface WeatherProps {
  weather: WeatherSettings;
  /** Remembers the settled snow under this name while the canvas is away. */
  name: string;
  /** Defaults to the bottom edge. */
  ground?: Ground;
  /** How deep snow can get, in pixels. */
  maxPile: number;
  /** Colors as `r g b` triplets, so they suit whatever is behind. */
  snowColor: string;
  rainColor: string;
  /** Nothing falls while this is false; snow already on the ground stays. */
  moving: boolean;
  className?: string;
}

interface Particle {
  x: number;
  y: number;
  /** Side of a flake, or length of a raindrop's streak. */
  size: number;
  /** How fast this one falls compared with the rest: nearer ones are quicker. */
  pace: number;
  /** Where it is in its side-to-side drift. */
  sway: number;
  rain: boolean;
}

/** Drifts are kept in columns this wide. */
const COLUMN = 4;
const piles = new Map<string, Float32Array>();

export function Weather({
  weather,
  name,
  ground,
  maxPile,
  snowColor,
  rainColor,
  moving,
  className,
}: WeatherProps) {
  const canvas = useRef<HTMLCanvasElement>(null);
  // The loop reads the latest settings each frame, so moving a slider doesn't restart
  // the weather or throw away the snow.
  const live = useRef({ weather, ground, maxPile, snowColor, rainColor, moving });
  live.current = { weather, ground, maxPile, snowColor, rainColor, moving };
  const wake = useRef<() => void>(() => {});

  useEffect(() => {
    const element = canvas.current;
    const context = element?.getContext("2d");
    if (!element || !context) return;
    let width = 0;
    let height = 0;
    let pile: Float32Array = new Float32Array(0);
    let particles: Particle[] = [];
    let frame = 0;
    let last = 0;

    const resize = () => {
      const ratio = Math.min(window.devicePixelRatio || 1, 2);
      width = element.clientWidth;
      height = element.clientHeight;
      element.width = Math.max(1, Math.round(width * ratio));
      element.height = Math.max(1, Math.round(height * ratio));
      context.setTransform(ratio, 0, 0, ratio, 0, 0);
      const columns = Math.ceil(width / COLUMN) + 1;
      const kept = piles.get(name);
      // A drift only makes sense for the width it formed on.
      pile = kept && kept.length === columns ? kept : new Float32Array(columns);
      piles.set(name, pile);
      wake.current();
    };

    const groundAt = (x: number) => live.current.ground?.(x, width, height) ?? height;

    const spawn = (rain: boolean, anywhere: boolean): Particle => ({
      // Wider than the canvas, so wind has something to blow in from the sides.
      x: -width * 0.3 + Math.random() * width * 1.6,
      y: anywhere ? Math.random() * height : -20 - Math.random() * 60,
      size: rain ? 9 + Math.random() * 10 : Math.random() < 0.25 ? 4 : Math.random() < 0.6 ? 3 : 2,
      pace: 0.7 + Math.random() * 0.6,
      sway: Math.random() * Math.PI * 2,
      rain,
    });

    const settle = (column: number, amount: number) => {
      const { maxPile } = live.current;
      let at = column;
      // Snow slides downhill until it finds somewhere level enough to stay.
      for (let hop = 0; hop < 6; hop++) {
        const left = at > 0 ? pile[at - 1] : Infinity;
        const right = at < pile.length - 1 ? pile[at + 1] : Infinity;
        const lower = left < right ? at - 1 : at + 1;
        if (Math.min(left, right) + COLUMN * 0.75 < pile[at]) at = lower;
        else break;
      }
      pile[at] = Math.min(maxPile, pile[at] + amount);
    };

    const step = (now: number) => {
      frame = 0;
      const seconds = Math.min(0.05, last ? (now - last) / 1000 : 0.016);
      last = now;
      const { weather, moving, snowColor, rainColor } = live.current;
      const falling = moving && weather.kind !== "clear";
      const rain = weather.kind === "rain";
      const piling = moving && weather.kind === "snow" && weather.pile_up;

      // More sky means more weather: the count follows the canvas's area.
      const area = (width * height) / (1280 * 720);
      const wanted = falling
        ? Math.round((rain ? 40 + weather.amount * 4.5 : 40 + weather.amount * 5) * area)
        : 0;
      const fresh = particles.length === 0;
      while (particles.length < wanted) particles.push(spawn(rain, fresh));

      const quickness = 0.35 + (weather.speed / 100) * 1.5;
      const push = (weather.wind / 100) * (rain ? 260 : 110);
      let surplus = particles.length - wanted;
      particles = particles.filter((p) => {
        const fall = p.rain ? 620 * p.pace * quickness : (26 + p.size * 9) * p.pace * quickness;
        p.sway += seconds * 1.4;
        p.x += (push + (p.rain ? 0 : Math.sin(p.sway) * 14)) * seconds;
        p.y += fall * seconds;
        const column = Math.max(0, Math.min(pile.length - 1, Math.floor(p.x / COLUMN)));
        const floor = groundAt(p.x) - pile[column];
        if (p.y < floor && p.y < height + 20) return true;
        if (!p.rain && piling && p.x >= 0 && p.x <= width) settle(column, p.size * 1.5);
        // Landed. It goes back to the top unless there are now too many, or it is the
        // wrong kind for the weather as it is now.
        if (surplus > 0 || p.rain !== rain || !falling) {
          surplus -= 1;
          return false;
        }
        Object.assign(p, spawn(rain, false));
        return true;
      });

      // Snow that is no longer being added to melts.
      let settled = 0;
      for (let i = 0; i < pile.length; i++) {
        if (!piling && moving) pile[i] = Math.max(0, pile[i] - seconds * 5);
        settled += pile[i];
      }

      context.clearRect(0, 0, width, height);
      if (settled > 0) {
        context.fillStyle = `rgb(${snowColor})`;
        for (let i = 0; i < pile.length; i++) {
          // Whole steps of two pixels: a drift made of little blocks.
          const depth = Math.floor(pile[i] / 2) * 2;
          if (depth <= 0) continue;
          const x = i * COLUMN;
          context.fillRect(x, Math.round(groundAt(x + COLUMN / 2)) - depth, COLUMN, depth);
        }
      }
      const lean = push / (620 * quickness);
      for (const p of particles) {
        if (p.rain) {
          context.fillStyle = `rgb(${rainColor} / ${0.3 + p.pace * 0.3})`;
          // A streak of three stacked blocks, leaning with the wind.
          for (let block = 0; block < 3; block++) {
            const along = (block / 3) * p.size;
            context.fillRect(
              Math.round(p.x - lean * along),
              Math.round(p.y - along),
              2,
              p.size / 3,
            );
          }
        } else {
          context.fillStyle = `rgb(${snowColor} / ${0.55 + p.pace * 0.35})`;
          context.fillRect(Math.round(p.x), Math.round(p.y), p.size, p.size);
        }
      }

      // Keep going while anything is in the air or melting; otherwise rest.
      const melting = settled > 0 && !piling && moving;
      if ((particles.length > 0 || melting) && isAwake()) frame = requestAnimationFrame(step);
      else last = 0;
    };

    wake.current = () => {
      if (!frame && isAwake()) frame = requestAnimationFrame(step);
    };
    const observer = new ResizeObserver(resize);
    observer.observe(element);
    resize();
    // Back in front: carry on from where the weather stopped.
    const stopAwake = onAwakeChange(() => wake.current());
    return () => {
      stopAwake();
      observer.disconnect();
      cancelAnimationFrame(frame);
      wake.current = () => {};
    };
  }, [name]);

  // Any change to the settings is a reason to look again.
  useEffect(() => wake.current());

  return <canvas ref={canvas} aria-hidden className={className} />;
}
