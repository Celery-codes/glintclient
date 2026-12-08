// The wavy cape's simulation, for the 3D figure: the same maths the Glint mod runs in
// the game (client-mod, cosmetics/CapeSim.java), so the preview moves as the cape will.
// Keep the two in step.
//
// A cape is a short chain of segments hanging from the shoulders. Each has an angle
// away from the body and a sideways lean, pulled toward where the wearer's movement
// says it should be by a damped spring; segments further down are pulled more softly,
// so they follow a little later. An angle never goes below a small minimum, so the cape
// cannot pass through the back.
//
// Cape space, in model pixels: x toward the player's right, y down the back, z away
// from the back. Row 0 is the shoulder edge.

export const SEGMENTS = 10;
const LENGTH = 16 / SEGMENTS;
const DEG = Math.PI / 180;
const REST = 6 * DEG;
const MIN_PITCH = 2 * DEG;
const MAX_PITCH = 150 * DEG;
const MAX_SWAY = 35 * DEG;

/** How the cape moves, each from 0 to 1. */
export interface Feel {
  /** 0 is stiff and quick to settle, 1 is loose and slow. */
  flow: number;
  /** A breeze that lifts and stirs the cape even when standing still. */
  wind: number;
  /** Ripples that run down the cape, stronger the faster the player moves. */
  wave: number;
}

export const DEFAULT_FEEL: Feel = { flow: 0.6, wind: 0.3, wave: 0.4 };

/** What the wearer did this tick; see CapeSim.Motion in the mod. */
export interface Motion {
  lean: number;
  flap: number;
  side: number;
  /** Degrees the body turned this tick; positive is clockwise seen from above. */
  turn: number;
  speed: number;
  /** 0 in still air, 1 in a storm. */
  gust: number;
}

const clamp = (value: number, min: number, max: number) => Math.min(Math.max(value, min), max);

export class CapeSim {
  private readonly pitch = new Float32Array(SEGMENTS);
  private readonly pitchSpeed = new Float32Array(SEGMENTS);
  private readonly sway = new Float32Array(SEGMENTS);
  private readonly swaySpeed = new Float32Array(SEGMENTS);
  private phase = 0;
  private settled = false;

  // Where each row is, this tick and last, and which way its surface faces.
  private readonly rows = { x: row(), y: row(), z: row(), normalY: row(), normalZ: row() };
  private readonly last = { x: row(), y: row(), z: row(), normalY: row(), normalZ: row() };

  constructor() {
    this.reset();
  }

  /** Hang at rest. The next tick starts from where the movement says, without a swing. */
  reset(): void {
    this.pitch.fill(REST);
    this.pitchSpeed.fill(0);
    this.sway.fill(0);
    this.swaySpeed.fill(0);
    this.settled = false;
    this.place();
    this.keep();
  }

  /** Advance one game tick (a twentieth of a second). */
  tick(motion: Motion, feel: Feel): void {
    this.keep();
    const pull = 0.5 - 0.36 * feel.flow;
    const keepSpeed = 0.62 + 0.22 * feel.flow;
    const pace = Math.min(motion.speed / 0.28, 1.5);
    this.phase += 0.3 + 0.5 * pace;
    if (this.phase > 1000) this.phase -= 1000;

    const turnLift = Math.min(Math.abs(motion.turn) * 0.01, 0.3);
    const lift = Math.max(0, REST + (motion.lean * 0.5 + motion.flap) * DEG + turnLift);
    const breeze = feel.wind * (0.05 + 0.07 * motion.gust);
    const ripple = feel.wave * (0.02 + 0.1 * pace) + breeze * 0.5;
    const swing = motion.side * 0.8 * DEG - clamp(motion.turn * 0.02, -0.5, 0.5);

    for (let i = 0; i < SEGMENTS; i++) {
      // 0 at the shoulders, 1 at the hem.
      const reach = (i + 0.5) / SEGMENTS;
      const softness = 1 - 0.5 * reach;
      const wantPitch =
        lift * (0.55 + 0.9 * reach) +
        breeze * reach * (1 + 0.6 * Math.sin(this.phase * 0.21 + i * 0.4)) +
        ripple * reach * Math.sin(this.phase - i * 0.7);
      const wantSway = swing * reach + breeze * 0.8 * reach * Math.sin(this.phase * 0.13 + 1.7 + i * 0.3);
      if (!this.settled) {
        this.pitch[i] = wantPitch;
        this.sway[i] = wantSway;
      } else {
        this.pitchSpeed[i] = (this.pitchSpeed[i] + (wantPitch - this.pitch[i]) * pull * softness) * keepSpeed;
        this.pitch[i] += this.pitchSpeed[i];
        this.swaySpeed[i] = (this.swaySpeed[i] + (wantSway - this.sway[i]) * pull * softness) * keepSpeed;
        this.sway[i] += this.swaySpeed[i];
      }
      // At a limit the segment stops there; it doesn't bounce.
      if (this.pitch[i] < MIN_PITCH) {
        this.pitch[i] = MIN_PITCH;
        this.pitchSpeed[i] = Math.max(0, this.pitchSpeed[i]);
      } else if (this.pitch[i] > MAX_PITCH) {
        this.pitch[i] = MAX_PITCH;
        this.pitchSpeed[i] = Math.min(0, this.pitchSpeed[i]);
      }
      if (this.sway[i] < -MAX_SWAY || this.sway[i] > MAX_SWAY) {
        this.sway[i] = clamp(this.sway[i], -MAX_SWAY, MAX_SWAY);
        this.swaySpeed[i] = 0;
      }
    }
    if (!this.settled) {
      this.settled = true;
      this.place();
      this.keep();
    } else {
      this.place();
    }
  }

  private keep(): void {
    this.last.x.set(this.rows.x);
    this.last.y.set(this.rows.y);
    this.last.z.set(this.rows.z);
    this.last.normalY.set(this.rows.normalY);
    this.last.normalZ.set(this.rows.normalZ);
  }

  /** Lay the rows out from the angles: each segment continues from the one above. */
  private place(): void {
    const { x, y, z, normalY, normalZ } = this.rows;
    x[0] = 0;
    y[0] = 0;
    z[0] = 0;
    let aboveY = 0;
    let aboveZ = 0;
    for (let i = 0; i < SEGMENTS; i++) {
      const sinPitch = Math.sin(this.pitch[i]);
      const cosPitch = Math.cos(this.pitch[i]);
      const along = Math.cos(this.sway[i]) * LENGTH;
      x[i + 1] = x[i] + Math.sin(this.sway[i]) * LENGTH;
      y[i + 1] = y[i] + cosPitch * along;
      z[i + 1] = z[i] + sinPitch * along;
      // A row sits between two segments and faces the average of their directions.
      const outY = -sinPitch;
      const outZ = cosPitch;
      normalY[i] = i === 0 ? outY : (aboveY + outY) * 0.5;
      normalZ[i] = i === 0 ? outZ : (aboveZ + outZ) * 0.5;
      aboveY = outY;
      aboveZ = outZ;
    }
    normalY[SEGMENTS] = aboveY;
    normalZ[SEGMENTS] = aboveZ;
  }

  /** Row `i`, `alpha` of the way from last tick to this one. */
  x(i: number, alpha: number): number {
    return this.last.x[i] + (this.rows.x[i] - this.last.x[i]) * alpha;
  }

  y(i: number, alpha: number): number {
    return this.last.y[i] + (this.rows.y[i] - this.last.y[i]) * alpha;
  }

  /** How far off the back row `i` is; never negative. */
  z(i: number, alpha: number): number {
    return this.last.z[i] + (this.rows.z[i] - this.last.z[i]) * alpha;
  }

  normalY(i: number, alpha: number): number {
    return this.last.normalY[i] + (this.rows.normalY[i] - this.last.normalY[i]) * alpha;
  }

  normalZ(i: number, alpha: number): number {
    return this.last.normalZ[i] + (this.rows.normalZ[i] - this.last.normalZ[i]) * alpha;
  }
}

function row(): Float32Array {
  return new Float32Array(SEGMENTS + 1);
}
