// The launcher's sound: a quiet track behind it and short sounds for its controls.
//
// Everything goes through one Web Audio graph:
//
//   effect buffers ─ trim ─ effects ─┐
//                                    ├─ master ─ speakers
//   <audio> track ─ fade ─ ambient ──┘
//
// The effects are tiny and decoded once at startup, so they play the instant they are
// asked for. The track is a media element, so it streams instead of sitting decoded in
// memory. When nothing should be heard (window in the background, or a game running
// with the window away) the whole graph is suspended and costs nothing.
import { getCurrentWindow } from "@tauri-apps/api/window";
import { DEFAULT_SOUND, type Sound } from "./ipc";

/** Each effect is `public/sounds/<name>.wav`; `trim` sets it against the others. */
const EFFECTS = {
  hover: { trim: 0.55 },
  click: { trim: 0.9 },
  toggle_on: { trim: 0.9 },
  toggle_off: { trim: 0.9 },
  tab: { trim: 0.85 },
  launch: { trim: 1 },
  open: { trim: 0.85 },
  close: { trim: 0.8 },
  select: { trim: 0.8 },
  slide: { trim: 0.6 },
  expand: { trim: 0.8 },
  collapse: { trim: 0.8 },
  confirm: { trim: 0.9 },
  remove: { trim: 0.9 },
  complete: { trim: 1 },
  notify: { trim: 0.9 },
  error: { trim: 0.9 },
} as const;

export type Effect = keyof typeof EFFECTS;

const AMBIENT = "ambient.ogg";
const FADE_IN_FIRST = 2.5;
const FADE_IN = 1.2;
const FADE_OUT = 0.5;
/** Hover sounds never start closer together than this, however fast the pointer moves. */
const HOVER_GAP_MS = 90;
/** Nor a slider's notches, however fast it is dragged. */
const SLIDE_GAP_MS = 45;

let settings: Sound = DEFAULT_SOUND;
let ctx: AudioContext | null = null;
let master: GainNode;
let effects: GainNode;
let ambient: GainNode;
let fade: GainNode;
let track: HTMLAudioElement | null = null;
const buffers = new Map<Effect, AudioBuffer>();

let focused = true;
let gameRunning = false;
/** The track is playing, or fading in. */
let ambientOn = false;
let firstFade = true;
let pauseTimer: ReturnType<typeof setTimeout> | undefined;
let settleTimer: ReturnType<typeof setTimeout> | undefined;
/** Until when (performance.now) an effect is still sounding. */
let busyUntil = 0;
let hoverFreeAt = 0;
let slideFreeAt = 0;
const lastPlayed: Partial<Record<Effect, number>> = {};

const url = (file: string) => `${import.meta.env.BASE_URL}sounds/${file}`;

/** A slider's 0 to 100 as a gain. Squared, so the low end of the slider is usable. */
function gain(volume: number): number {
  const v = Math.min(100, Math.max(0, volume)) / 100;
  return v * v;
}

/** The window is in front and can be seen. */
const inFront = () => focused && document.visibilityState === "visible";

function ramp(param: AudioParam, to: number, seconds: number) {
  if (!ctx) return;
  const now = ctx.currentTime;
  param.cancelScheduledValues(now);
  param.setValueAtTime(param.value, now);
  param.linearRampToValueAtTime(to, now + seconds);
}

function applyGains() {
  if (!ctx) return;
  const now = ctx.currentTime;
  master.gain.setTargetAtTime(settings.muted ? 0 : gain(settings.master), now, 0.03);
  effects.gain.setTargetAtTime(settings.effects ? gain(settings.effects_volume) : 0, now, 0.03);
  ambient.gain.setTargetAtTime(gain(settings.ambient_volume), now, 0.03);
}

function ambientWanted(): boolean {
  return (
    settings.ambient &&
    !settings.muted &&
    settings.master > 0 &&
    settings.ambient_volume > 0 &&
    inFront() &&
    !gameRunning
  );
}

function ambientTrack(): HTMLAudioElement {
  if (!track && ctx) {
    track = new Audio();
    // Fetched only when it is first played, and read as it plays.
    track.preload = "none";
    track.loop = true;
    track.src = url(AMBIENT);
    ctx.createMediaElementSource(track).connect(fade);
  }
  return track!;
}

function startAmbient() {
  clearTimeout(pauseTimer);
  pauseTimer = undefined;
  ambientOn = true;
  ambientTrack()
    .play()
    .then(() => {
      if (!ambientOn) return;
      ramp(fade.gain, 1, firstFade ? FADE_IN_FIRST : FADE_IN);
      firstFade = false;
    })
    .catch(() => {
      // The webview wants a click or key press first; `unlock` tries again then.
      ambientOn = false;
    });
}

function stopAmbient() {
  ambientOn = false;
  ramp(fade.gain, 0, FADE_OUT);
  clearTimeout(pauseTimer);
  pauseTimer = setTimeout(
    () => {
      pauseTimer = undefined;
      track?.pause();
      settle();
    },
    FADE_OUT * 1000 + 60,
  );
}

/**
 * Run the audio graph only while something can be heard: the window is in front (so a
 * control's sound starts at once), the track is fading out, or an effect is sounding.
 */
function settle() {
  if (!ctx) return;
  clearTimeout(settleTimer);
  const busyFor = busyUntil - performance.now();
  if (inFront() || ambientOn || pauseTimer !== undefined || busyFor > 0) {
    if (ctx.state === "suspended") void ctx.resume().catch(() => {});
    if (!inFront() && !ambientOn && busyFor > 0) settleTimer = setTimeout(settle, busyFor + 30);
  } else if (ctx.state === "running") {
    void ctx.suspend().catch(() => {});
  }
}

/** Bring what is playing in line with the settings and with what the window is doing. */
function update() {
  if (!ctx) return;
  const wanted = ambientWanted();
  if (wanted && !ambientOn) startAmbient();
  else if (!wanted && ambientOn) stopAmbient();
  settle();
}

/**
 * Play one of the interface sounds. Safe to call anywhere, at any time. `rate` plays it
 * higher or lower than it was made (1 is as made).
 */
export function playEffect(name: Effect, rate = 1) {
  if (!ctx || !settings.effects || settings.muted) return;
  const buffer = buffers.get(name);
  if (!buffer) return;
  // With the window in the background only news is worth a sound, and not over a game.
  const news = name === "complete" || name === "notify" || name === "error";
  if (!inFront() && (!news || gameRunning)) return;

  const now = performance.now();
  if (name === "hover") {
    if (now < hoverFreeAt) return;
    hoverFreeAt = now + Math.max(HOVER_GAP_MS, buffer.duration * 1000);
  }
  if (name === "slide") {
    if (now < slideFreeAt) return;
    slideFreeAt = now + SLIDE_GAP_MS;
  } else if (now - (lastPlayed[name] ?? -1000) < 80) {
    // The same sound twice in one moment is only louder, never clearer.
    return;
  }
  lastPlayed[name] = now;

  const audio = ctx;
  const start = () => {
    // A sound held up waiting for the graph to wake is dropped rather than played late.
    if (audio.state !== "running" || performance.now() - now > 250) return;
    const source = audio.createBufferSource();
    const trim = audio.createGain();
    trim.gain.value = EFFECTS[name].trim;
    source.buffer = buffer;
    source.playbackRate.value = rate;
    source.connect(trim).connect(effects);
    source.start();
  };
  busyUntil = Math.max(busyUntil, now + buffer.duration * 1000 + 120);
  if (audio.state === "running") start();
  else void audio.resume().then(start, () => {});
  settle();
}

/** The settings changed, or were read from disk. */
export function applySound(next: Sound) {
  settings = next;
  applyGains();
  update();
}

/** Whether a game started from the launcher is running; the track waits while one is. */
export function setGameRunning(running: boolean) {
  if (gameRunning === running) return;
  gameRunning = running;
  update();
}

// ---- The controls' own sounds --------------------------------------------------------

/** What counts as a control. `data-sound` names a sound for one, or "none" for silence. */
const CONTROL =
  'button, a[href], summary, select, input[type="checkbox"], input[type="radio"], ' +
  '[role="button"], [role="tab"], [role="switch"], [role="radio"], [role="option"], ' +
  '[role="menuitem"], [data-sound]';

function control(target: EventTarget | null): HTMLElement | null {
  const el = target instanceof Element ? target.closest<HTMLElement>(CONTROL) : null;
  if (!el || el.dataset.sound === "none") return null;
  if (el.matches(':disabled, [aria-disabled="true"]')) return null;
  return el;
}

function clickSound(el: HTMLElement): Effect {
  const named = el.dataset.sound;
  if (named && named in EFFECTS) return named as Effect;
  // This runs before the control's own handler, so a switch still shows its old state.
  if (el.matches('[role="switch"]')) {
    return el.getAttribute("aria-checked") === "true" ? "toggle_off" : "toggle_on";
  }
  // A checkbox has already changed by the time its click is sent.
  if (el instanceof HTMLInputElement && el.type === "checkbox") {
    return el.checked ? "toggle_on" : "toggle_off";
  }
  if (el.matches('[role="tab"], nav a[href]')) return "tab";
  if (el.matches('[role="radio"], [role="option"], input[type="radio"]')) return "select";
  // Still in its old state here too: an open section is about to fold away.
  if (el.tagName === "SUMMARY") return el.closest("details")?.open ? "collapse" : "expand";
  if (el.hasAttribute("aria-expanded")) {
    return el.getAttribute("aria-expanded") === "true" ? "collapse" : "expand";
  }
  return byWords(el) ?? (el.matches('[role="menuitem"]') ? "select" : "click");
}

/** What a button's first word says it does. */
const WORDS: Record<string, Effect> = {};
for (const [effect, words] of [
  ["remove", "delete remove uninstall reset clear discard forget revoke"],
  ["close", "back cancel close dismiss done later skip no quit exit"],
  ["confirm", "save create install add apply import export confirm copy update use wear duplicate yes ok finish"],
  ["open", "open browse new edit change manage choose select view show more settings"],
  ["tab", "next previous older newer"],
] as const) {
  for (const word of words.split(" ")) WORDS[word] = effect;
}

/**
 * The sound for a button from what it is called: "Delete", "Back to instances", "Open
 * folder". Only a short name counts (a whole card is a button too, and its text is not
 * a name), and only its first word, which is the verb.
 */
function byWords(el: HTMLElement): Effect | undefined {
  const text = (el.getAttribute("aria-label") ?? el.title ?? "") || (el.textContent ?? "");
  const name = text.trim().toLowerCase();
  if (!name || name.length > 32) return undefined;
  if (name.startsWith("sign out") || name.startsWith("log out")) return "remove";
  if (name.startsWith("sign in") || name.startsWith("log in")) return "confirm";
  if (name.startsWith("not now")) return "close";
  return WORDS[name.split(/[^a-z]+/)[0]];
}

/**
 * One pair of listeners on the document gives every control its sounds, present and
 * future, with nothing to add to the controls themselves.
 */
function listenToControls() {
  // Where the pointer last was. A control that slides under a still pointer (a page
  // change, a scroll) is not a hover.
  let x = -1;
  let y = -1;
  let over: HTMLElement | null = null;
  document.addEventListener(
    "pointermove",
    (e) => {
      x = e.clientX;
      y = e.clientY;
    },
    { passive: true, capture: true },
  );
  document.addEventListener(
    "pointerover",
    (e) => {
      if (e.pointerType !== "mouse") return;
      const el = control(e.target);
      const moved = e.clientX !== x || e.clientY !== y;
      if (el && el !== over && moved) playEffect("hover");
      over = el;
    },
    { passive: true, capture: true },
  );
  document.addEventListener(
    "click",
    (e) => {
      const el = control(e.target);
      // A slider speaks as it moves, below; a click on it adds nothing.
      if (el && !el.matches('input[type="range"]')) playEffect(clickSound(el));
    },
    { capture: true },
  );
  // A slider: a notch for each new value, higher the further along it is.
  document.addEventListener(
    "input",
    (e) => {
      const el = e.target;
      if (!(el instanceof HTMLInputElement) || el.type !== "range" || el.dataset.sound === "none") return;
      const min = Number(el.min || 0);
      const max = Number(el.max || 100);
      const along = max > min ? (Number(el.value) - min) / (max - min) : 0.5;
      playEffect("slide", 0.8 + 0.5 * Math.min(1, Math.max(0, along)));
    },
    { passive: true, capture: true },
  );
}

// ---- Startup -------------------------------------------------------------------------

async function loadEffects(audio: AudioContext) {
  await Promise.all(
    (Object.keys(EFFECTS) as Effect[]).map(async (name) => {
      try {
        const response = await fetch(url(`${name}.wav`));
        if (!response.ok) return;
        buffers.set(name, await audio.decodeAudioData(await response.arrayBuffer()));
      } catch {
        // A missing or unreadable file only means that one sound is silent.
      }
    }),
  );
}

/** Set the sound up. Called once, when the window opens. */
export function startSound() {
  if (ctx) return;
  try {
    ctx = new AudioContext({ latencyHint: "interactive" });
  } catch {
    return; // No audio device, or no Web Audio: the launcher is simply silent.
  }
  master = ctx.createGain();
  effects = ctx.createGain();
  ambient = ctx.createGain();
  fade = ctx.createGain();
  fade.gain.value = 0;
  fade.connect(ambient).connect(master);
  effects.connect(master);
  master.connect(ctx.destination);
  master.gain.value = settings.muted ? 0 : gain(settings.master);
  effects.gain.value = settings.effects ? gain(settings.effects_volume) : 0;
  ambient.gain.value = gain(settings.ambient_volume);

  void loadEffects(ctx);
  listenToControls();

  focused = document.hasFocus();
  const focus = (now: boolean) => {
    if (focused === now) return;
    focused = now;
    update();
  };
  window.addEventListener("focus", () => focus(true));
  window.addEventListener("blur", () => focus(false));
  document.addEventListener("visibilitychange", update);
  // The window's own word on focus, for the cases the page doesn't hear about.
  void getCurrentWindow()
    .onFocusChanged((event) => focus(event.payload))
    .catch(() => {});

  // If the webview holds sound back until the first click or key press, start then.
  const unlock = () => update();
  window.addEventListener("pointerdown", unlock, { capture: true, passive: true });
  window.addEventListener("keydown", unlock, { capture: true, passive: true });

  if (import.meta.env.DEV) {
    // For checking by script what can't be checked by ear.
    (window as unknown as Record<string, unknown>).__glintSound = () => ({
      context: ctx?.state,
      focused,
      gameRunning,
      ambientOn,
      trackPaused: track ? track.paused : null,
      trackTime: track ? track.currentTime : null,
      trackDuration: track ? track.duration : null,
      fade: fade.gain.value,
      master: master.gain.value,
      effects: effects.gain.value,
      ambient: ambient.gain.value,
      loaded: [...buffers.keys()],
      lastPlayed: { ...lastPlayed },
    });
  }

  update();
}
