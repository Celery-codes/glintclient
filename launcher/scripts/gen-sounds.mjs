// Makes the launcher's interface sounds: `node scripts/gen-sounds.mjs`.
//
// Every effect is built here from sine tones, so they are Glint's own and share one
// voice: the same soft attack, the same bell-like decay, notes from one scale (D major).
// To use a different sound, replace its file in public/sounds with one of the same name;
// running this script again would overwrite it.
//
// `node scripts/gen-sounds.mjs <folder>` also writes there what only the game uses: the
// quiet loop behind Glint's menu (`menu.wav`). client-mod/tools/make-sounds.mjs turns
// all of it into the mod's OGG files.
import { mkdirSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const RATE = 44100;
const OUT = join(dirname(fileURLToPath(import.meta.url)), "..", "public", "sounds");

const D5 = 587.33;
const FS5 = 739.99;
const A5 = 880.0;
const D6 = 1174.66;
const FS6 = 1479.98;
const A4 = 440.0;
const FS4 = 369.99;
const E5 = 659.25;
const E6 = 1318.51;
const D3 = 146.83;
const A3 = 220.0;
const D4 = 293.66;

/**
 * One note: a sine with a quieter octave above it, a 3 ms attack so it never clicks
 * (`attack` seconds, for one that swells in), and a decay that has fallen to a
 * thousandth by `length` seconds. `glide` bends the pitch toward `freq * glide` as it
 * plays.
 */
function note(samples, { at = 0, freq, length, gain = 1, glide = 1, bright = 0.18, attack: rise = 0.003 }) {
  const start = Math.round(at * RATE);
  const count = Math.round(length * RATE);
  const attack = rise * RATE;
  let phase = 0;
  for (let i = 0; i < count && start + i < samples.length; i++) {
    const t = i / count;
    const f = freq * (1 + (glide - 1) * t);
    phase += (2 * Math.PI * f) / RATE;
    const envelope = Math.min(1, i / attack) * Math.exp(-6.9 * t);
    samples[start + i] +=
      gain * envelope * (Math.sin(phase) + bright * Math.sin(2 * phase)) * (1 / (1 + bright));
  }
}

function sound(seconds, notes) {
  const samples = new Float64Array(Math.round(seconds * RATE));
  for (const n of notes) note(samples, n);
  // The last few milliseconds fade to nothing, so the end is as clean as the start.
  const tail = Math.min(samples.length, Math.round(0.004 * RATE));
  for (let i = 0; i < tail; i++) samples[samples.length - 1 - i] *= i / tail;
  return samples;
}

/** A WAV file of one channel, or of two (left, right) the same length. */
function wav(...channels) {
  const frames = channels[0].length;
  const count = channels.length;
  const data = Buffer.alloc(44 + frames * count * 2);
  data.write("RIFF", 0);
  data.writeUInt32LE(36 + frames * count * 2, 4);
  data.write("WAVEfmt ", 8);
  data.writeUInt32LE(16, 16);
  data.writeUInt16LE(1, 20); // PCM
  data.writeUInt16LE(count, 22);
  data.writeUInt32LE(RATE, 24);
  data.writeUInt32LE(RATE * count * 2, 28);
  data.writeUInt16LE(count * 2, 32);
  data.writeUInt16LE(16, 34);
  data.write("data", 36);
  data.writeUInt32LE(frames * count * 2, 40);
  for (let i = 0; i < frames; i++) {
    for (let c = 0; c < count; c++) {
      const v = Math.max(-1, Math.min(1, channels[c][i]));
      data.writeInt16LE(Math.round(v * 32767), 44 + (i * count + c) * 2);
    }
  }
  return data;
}

/**
 * The loop behind Glint's menu in the game: a held D chord that breathes, with a far-off
 * bell now and then. Every tone and every swell fits the length a whole number of times,
 * and the bells run round from the end to the start, so it has no seam.
 */
function menuLoop(seconds) {
  const frames = Math.round(seconds * RATE);
  const left = new Float64Array(frames);
  const right = new Float64Array(frames);
  const TAU = 2 * Math.PI;
  /** The nearest pitch that fits the loop a whole number of times. */
  const fit = (freq) => Math.round(freq * seconds) / seconds;
  // swell: how many times it rises and falls in the loop; drift: how many times it crosses from ear to ear.
  const voices = [
    { freq: D3, gain: 0.3, swell: 1, drift: 1, phase: 0.0 },
    { freq: A3, gain: 0.24, swell: 2, drift: 1, phase: 0.31 },
    { freq: D4, gain: 0.2, swell: 3, drift: 2, phase: 0.62 },
    { freq: FS4, gain: 0.13, swell: 2, drift: 3, phase: 0.12 },
    { freq: A4, gain: 0.09, swell: 5, drift: 2, phase: 0.83 },
    { freq: E5, gain: 0.04, swell: 3, drift: 1, phase: 0.47 },
  ];
  for (const v of voices) {
    // Two tones a hair apart beat slowly against each other: that is the warmth.
    const a = fit(v.freq);
    const b = a + Math.max(1, Math.round(v.freq * 0.0025 * seconds)) / seconds;
    for (let i = 0; i < frames; i++) {
      const t = i / RATE;
      const turn = t / seconds;
      const tone =
        Math.sin(TAU * a * t) + Math.sin(TAU * b * t + 1) + 0.12 * Math.sin(TAU * 2 * a * t);
      const level = v.gain * (0.62 + 0.38 * Math.sin(TAU * (v.swell * turn + v.phase)));
      const side = 0.5 + 0.28 * Math.sin(TAU * (v.drift * turn + v.phase * 3));
      left[i] += tone * level * Math.sqrt(1 - side);
      right[i] += tone * level * Math.sqrt(side);
    }
  }
  const bells = [
    { at: 1.6, freq: A5, side: 0.3 },
    { at: 5.1, freq: D6, side: 0.7 },
    { at: 8.3, freq: FS5, side: 0.45 },
    { at: 11.8, freq: E6, side: 0.2 },
    { at: 15.2, freq: A5, side: 0.75 },
    { at: 18.5, freq: FS6, side: 0.4 },
    { at: 21.4, freq: D6, side: 0.6 },
  ];
  for (const bell of bells) {
    const start = Math.round(bell.at * RATE);
    const count = Math.round(3.2 * RATE);
    for (let i = 0; i < count; i++) {
      const t = i / RATE;
      const ring = 0.075 * Math.min(1, i / (0.012 * RATE)) * Math.exp(-2.1 * t);
      const tone = Math.sin(TAU * bell.freq * t) + 0.2 * Math.sin(TAU * 2 * bell.freq * t);
      const at = (start + i) % frames;
      left[at] += tone * ring * Math.sqrt(1 - bell.side);
      right[at] += tone * ring * Math.sqrt(bell.side);
    }
  }
  let peak = 0;
  for (let i = 0; i < frames; i++) peak = Math.max(peak, Math.abs(left[i]), Math.abs(right[i]));
  for (let i = 0; i < frames; i++) {
    left[i] *= 0.5 / peak;
    right[i] *= 0.5 / peak;
  }
  return [left, right];
}

// Peaks are kept alike (about half scale) so no effect jumps out; the player trims
// the few that should sit lower still, like hover.
const SOUNDS = {
  // A tick, barely there.
  hover: sound(0.035, [{ freq: FS6, length: 0.035, gain: 0.3, bright: 0.05 }]),
  // A short drop, like a key going down.
  click: sound(0.07, [{ freq: A5, length: 0.07, gain: 0.5, glide: 0.8 }]),
  // Two notes up for on, the same two down for off.
  toggle_on: sound(0.16, [
    { freq: FS5, length: 0.08, gain: 0.42 },
    { at: 0.05, freq: A5, length: 0.11, gain: 0.5 },
  ]),
  toggle_off: sound(0.16, [
    { freq: A5, length: 0.08, gain: 0.42 },
    { at: 0.05, freq: FS5, length: 0.11, gain: 0.5 },
  ]),
  // Softer and lower than a click: a page turning over, not a button.
  tab: sound(0.11, [
    { freq: D5, length: 0.11, gain: 0.45, glide: 1.12 },
    { freq: A5, length: 0.07, gain: 0.14 },
  ]),
  // The chord climbing: something is starting.
  launch: sound(0.9, [
    { at: 0.0, freq: D5, length: 0.5, gain: 0.3 },
    { at: 0.09, freq: A5, length: 0.5, gain: 0.3 },
    { at: 0.18, freq: D6, length: 0.55, gain: 0.3 },
    { at: 0.27, freq: FS6, length: 0.63, gain: 0.26 },
  ]),
  // Something comes forward: a note that swells in, rising, with a glint on top.
  open: sound(0.2, [
    { freq: A4, length: 0.19, gain: 0.8, glide: 1.5, attack: 0.02 },
    { at: 0.07, freq: D6, length: 0.13, gain: 0.12, bright: 0.05 },
  ]),
  // The same note falling away: it goes back.
  close: sound(0.17, [{ freq: E5, length: 0.17, gain: 0.56, glide: 0.667, attack: 0.008 }]),
  // One clear high pip: this one, out of several.
  select: sound(0.08, [
    { freq: D6, length: 0.08, gain: 0.4, bright: 0.08 },
    { freq: A5, length: 0.05, gain: 0.12 },
  ]),
  // A notch on a slider. Played higher or lower with where the slider is.
  slide: sound(0.028, [{ freq: A5, length: 0.028, gain: 0.34, bright: 0.1 }]),
  // A section unfolding, and folding away: low and round, under the switches.
  expand: sound(0.1, [{ freq: A4, length: 0.1, gain: 0.48, glide: 1.335, bright: 0.1 }]),
  collapse: sound(0.1, [{ freq: D5, length: 0.1, gain: 0.48, glide: 0.749, bright: 0.1 }]),
  // Yes: a firm step up. Saving, adding, applying.
  confirm: sound(0.3, [
    { freq: FS5, length: 0.12, gain: 0.42 },
    { at: 0.07, freq: D6, length: 0.23, gain: 0.44 },
  ]),
  // Gone: one low note dropping. Deleting, removing, resetting.
  remove: sound(0.16, [
    { freq: A4, length: 0.16, gain: 0.52, glide: 0.6, bright: 0.3 },
    { freq: D5, length: 0.05, gain: 0.14 },
  ]),
  // Two notes that settle: done.
  complete: sound(0.7, [
    { at: 0.0, freq: A5, length: 0.35, gain: 0.4 },
    { at: 0.12, freq: D6, length: 0.58, gain: 0.42 },
  ]),
  // One bell.
  notify: sound(0.4, [
    { freq: FS5, length: 0.4, gain: 0.42 },
    { freq: FS6, length: 0.2, gain: 0.1 },
  ]),
  // Low, falling, and duller than the rest, without being a buzzer.
  error: sound(0.42, [
    { at: 0.0, freq: A4, length: 0.2, gain: 0.5, bright: 0.35 },
    { at: 0.13, freq: FS4, length: 0.29, gain: 0.5, bright: 0.35, glide: 0.96 },
  ]),
};

mkdirSync(OUT, { recursive: true });
for (const [name, samples] of Object.entries(SOUNDS)) {
  let peak = 0;
  for (const v of samples) peak = Math.max(peak, Math.abs(v));
  if (peak > 0.99) throw new Error(`${name} clips (peak ${peak.toFixed(2)})`);
  writeFileSync(join(OUT, `${name}.wav`), wav(samples));
  console.log(
    `${name}.wav  ${Math.round((samples.length / RATE) * 1000)} ms  peak ${peak.toFixed(2)}`,
  );
}

const extra = process.argv[2];
if (extra) {
  mkdirSync(extra, { recursive: true });
  writeFileSync(join(extra, "menu.wav"), wav(...menuLoop(24)));
  console.log(`menu.wav  24 s loop, in ${extra}`);
}
