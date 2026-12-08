import { getCurrentWindow } from "@tauri-apps/api/window";
import { useSyncExternalStore } from "react";

/**
 * Whether anyone is looking. The launcher draws a 3D figure, a moving sky and weather,
 * and all of it is wasted behind another window, and worse than wasted beside a running
 * game, where it takes processor and graphics time from the game.
 *
 * "In front" is a focused, visible window. "Awake" is in front with no game running.
 * Drawing follows awake; looking things up (a file the game may have changed) follows
 * in front, since that is exactly what someone who switched over from the game wants.
 *
 * The page's own `document.hidden` is not enough: the webview does not report a window
 * that is merely covered or out of focus, so focus is taken from the window as well.
 */

let focused = typeof document === "undefined" ? true : document.hasFocus();
let gameRunning = false;
let front = false;
let awake = false;
let started = false;
const listeners = new Set<() => void>();

function recompute() {
  const nowFront = focused && !document.hidden;
  const nowAwake = nowFront && !gameRunning;
  if (nowFront === front && nowAwake === awake) return;
  front = nowFront;
  awake = nowAwake;
  // Styles read this to hold the scene's endless animations still.
  if (awake) delete document.documentElement.dataset.asleep;
  else document.documentElement.dataset.asleep = "";
  for (const listener of [...listeners]) listener();
}

function start() {
  if (started) return;
  started = true;
  const focus = (now: boolean) => {
    if (focused === now) return;
    focused = now;
    recompute();
  };
  window.addEventListener("focus", () => focus(true));
  window.addEventListener("blur", () => focus(false));
  document.addEventListener("visibilitychange", recompute);
  // The window's own word on focus, for the cases the page doesn't hear about.
  try {
    void getCurrentWindow()
      .onFocusChanged((event) => focus(event.payload))
      .catch(() => {});
  } catch {
    // Not inside the app's window (a plain browser): the page's events are all there is.
  }
  front = !(focused && !document.hidden);
  recompute();
}

/** In front and no game running: the time to animate. */
export function isAwake(): boolean {
  start();
  return awake;
}

/** Focused and visible, whether or not a game is running. */
export function isFront(): boolean {
  start();
  return front;
}

/** Called whenever being awake or in front changes. Returns the way to stop. */
export function onAwakeChange(listener: () => void): () => void {
  start();
  listeners.add(listener);
  return () => listeners.delete(listener);
}

/** Drawing stops for as long as a game is running. */
export function setGameRunningForAwake(running: boolean) {
  start();
  if (gameRunning === running) return;
  gameRunning = running;
  recompute();
}

export function useAwake(): boolean {
  return useSyncExternalStore(onAwakeChange, isAwake);
}

export function useFront(): boolean {
  return useSyncExternalStore(onAwakeChange, isFront);
}
