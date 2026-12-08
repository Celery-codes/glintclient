import { forwardRef, useEffect, useImperativeHandle, useRef, useState } from "react";
import { PlayerAnimation, SkinViewer as Viewer, type PlayerObject } from "skinview3d";
import { isAwake, onAwakeChange } from "../lib/awake";
import { loadSkin } from "../lib/skin";
import { ClothCape } from "./clothCape";
import { DEFAULT_FEEL, type Feel } from "../lib/cloth";

export type SkinView = "front" | "back" | "left" | "right";

/** A cape to drape on the figure. An animated cape's texture stacks its frames. */
export interface ViewerCape {
  /** Texture URL (data or https; https needs CORS, which the cape service sends). */
  url: string;
  frames: number;
  frameMs: number;
  /** Drawn as cloth, as the game does with wavy capes on; otherwise the stiff cape. */
  wavy: boolean;
  /** How the cloth moves; the game's defaults when absent. */
  feel?: Feel;
}

/** Cut a frame strip into one canvas per frame, each a plain 64x32-shaped cape texture. */
async function sliceCape(url: string, frames: number): Promise<HTMLCanvasElement[]> {
  const image = new Image();
  image.crossOrigin = "anonymous";
  await new Promise<void>((resolve, reject) => {
    image.onload = () => resolve();
    image.onerror = () => reject(new Error("cape texture failed to load"));
    image.src = url;
  });
  const width = image.width;
  const height = width / 2;
  const count = Math.max(1, Math.min(frames, Math.floor(image.height / height)));
  const canvases: HTMLCanvasElement[] = [];
  for (let i = 0; i < count; i++) {
    const canvas = document.createElement("canvas");
    canvas.width = width;
    canvas.height = height;
    canvas.getContext("2d")?.drawImage(image, 0, i * height, width, height, 0, 0, width, height);
    canvases.push(canvas);
  }
  return canvases;
}

/** What a parent can ask of the viewer. */
export interface SkinViewerHandle {
  /** Swing the camera round to look at the player from this side. */
  look: (view: SkinView) => void;
}

/** Where the camera sits for each view, as a direction from the player. The player
 *  faces +z, so "left" is the player's own left. */
const VIEW_DIRECTIONS: Record<SkinView, [number, number, number]> = {
  front: [0, 0, 1],
  back: [0, 0, -1],
  left: [1, 0, 0],
  right: [-1, 0, 0],
};

/**
 * A plain gray figure for when there is no skin to show: nobody signed in, or the
 * account uses a default skin. Drawn here so the launcher ships none of Mojang's art.
 */
function mannequin(): HTMLCanvasElement {
  const canvas = document.createElement("canvas");
  canvas.width = 64;
  canvas.height = 64;
  const context = canvas.getContext("2d");
  if (context) {
    context.fillStyle = "#8793A8";
    context.fillRect(0, 0, 64, 64);
    // Head a shade lighter; the front face is the 8x8 square at (8, 8).
    context.fillStyle = "#A3AEC0";
    context.fillRect(0, 0, 32, 16);
    context.fillStyle = "#2A3345";
    context.fillRect(9, 12, 2, 1);
    context.fillRect(13, 12, 2, 1);
    // The second layer (hat, jacket, sleeves) must be empty, or it covers the first.
    context.clearRect(32, 0, 32, 16);
    context.clearRect(0, 32, 64, 16);
    context.clearRect(0, 48, 16, 16);
    context.clearRect(48, 48, 16, 16);
  }
  return canvas;
}

// Kept modest so the face never turns out of view, even with the pointer in a corner.
const MAX_YAW = (48 * Math.PI) / 180;
const MAX_PITCH = (24 * Math.PI) / 180;
/** How much of a turn of the head the body follows. */
const BODY_SHARE = 0.3;

/**
 * Stands idle and watches a point: the head turns to it, and the body follows a
 * little so the neck never looks twisted. The targets are angles, set from outside.
 */
class WatchAnimation extends PlayerAnimation {
  targetYaw = 0;
  targetPitch = 0;
  /** False is the game's stiff cape swaying in a breeze; true is simulated cloth. */
  wavy = false;
  /** The cloth cape, once the figure exists. */
  cloth: ClothCape | null = null;
  hasCape = false;
  private yaw = 0;
  private pitch = 0;

  protected animate(player: PlayerObject, delta: number): void {
    // Ease toward the target; quick enough to feel attentive, slow enough not to snap.
    const ease = Math.min(1, delta * 9);
    this.yaw += (this.targetYaw - this.yaw) * ease;
    this.pitch += (this.targetPitch - this.pitch) * ease;

    const bodyYaw = this.yaw * BODY_SHARE;
    player.rotation.y = bodyYaw;
    player.skin.head.rotation.y = this.yaw - bodyYaw;
    player.skin.head.rotation.x = this.pitch;

    // The slight arm sway of someone standing still.
    const t = this.progress * 2;
    const rest = Math.PI * 0.02;
    player.skin.leftArm.rotation.z = Math.cos(t) * 0.03 + rest;
    player.skin.rightArm.rotation.z = Math.cos(t + Math.PI) * 0.03 - rest;
    // The stiff cape in a breeze: a slow lift with a quicker flutter on top, and a
    // little side sway. The cloth cape, when chosen, does its own moving.
    const hang = Math.PI * 0.06;
    const breeze = this.progress * 1.7;
    player.cape.rotation.x = hang + 0.16 + Math.sin(breeze) * 0.14 + Math.sin(breeze * 2.6) * 0.04;
    player.cape.rotation.z = Math.sin(breeze * 0.8) * 0.03;
    this.cloth?.update(delta, this.wavy, this.hasCape);
  }
}

interface SkinViewerProps {
  /** The account to show, or null for the placeholder figure. */
  uuid: string | null;
  /**
   * A skin to show instead of looking the account's up: the Cosmetics page has the
   * latest one in hand. `null` means the default skin; leave undefined to look it up.
   */
  skin?: { data_url: string; slim: boolean } | null;
  /** The cape to drape on the figure, or null for none. */
  cape?: ViewerCape | null;
  /** Let the user drag to spin the figure in any direction. */
  interactive?: boolean;
  /** Smaller shows more of the figure. The Home scene uses the default. */
  zoom?: number;
  /** Dims the figure at night so it sits in the scene. */
  light?: number;
  className?: string;
}

/** The player, in 3D, watching the pointer wherever it goes in the window. */
export const SkinViewer = forwardRef<SkinViewerHandle, SkinViewerProps>(function SkinViewer(
  { uuid, skin, cape, interactive = false, zoom = 0.86, light = 1, className },
  ref,
) {
  const holder = useRef<HTMLDivElement>(null);
  const viewer = useRef<Viewer | null>(null);
  const watch = useRef<WatchAnimation | null>(null);
  const [ready, setReady] = useState(false);
  const swing = useRef<number | null>(null);
  /**
   * Draws one frame while the figure is held still (a game is running, or the window
   * is not in front). Whatever changes what it shows then calls this: without it a
   * figure made, resized or given its skin while held still would never be drawn at all.
   */
  const still = useRef<() => void>(() => {});

  useImperativeHandle(ref, () => ({
    look: (view) => {
      const instance = viewer.current;
      if (!instance) return;
      if (swing.current !== null) cancelAnimationFrame(swing.current);
      const { camera, controls } = instance;
      const target = controls.target.clone();
      const from = camera.position.clone().sub(target);
      const distance = from.length();
      const [x, y, z] = VIEW_DIRECTIONS[view];
      const to = from.clone().set(x, y, z).normalize().multiplyScalar(distance);
      // A short swing rather than a cut, so the eye follows which way it turned.
      const started = performance.now();
      const step = (now: number) => {
        const t = Math.min(1, (now - started) / 280);
        const eased = 1 - (1 - t) * (1 - t);
        const position = from.clone().lerp(to, eased).normalize().multiplyScalar(distance);
        camera.position.copy(target).add(position);
        controls.update();
        swing.current = t < 1 ? requestAnimationFrame(step) : null;
      };
      swing.current = requestAnimationFrame(step);
    },
  }));

  useEffect(() => {
    const element = holder.current;
    if (!element) return;
    const canvas = document.createElement("canvas");
    element.appendChild(canvas);
    const instance = new Viewer({
      canvas,
      width: element.clientWidth || 300,
      height: element.clientHeight || 400,
      fov: 38,
      zoom,
    });
    instance.controls.enableZoom = false;
    instance.controls.enablePan = false;
    // On Home the figure looks around by itself, so the camera stays put; on the
    // Cosmetics page the user spins it to see every side.
    instance.controls.enableRotate = interactive;
    instance.controls.minPolarAngle = 0.2;
    instance.controls.maxPolarAngle = Math.PI - 0.2;
    // Turn first, then nod: the order a neck moves in. The default order tilts the
    // head sideways when it does both at once.
    instance.playerObject.skin.head.rotation.order = "YXZ";
    const animation = new WatchAnimation();
    animation.cloth = new ClothCape(instance.playerObject);
    instance.animation = animation;
    watch.current = animation;
    instance.loadSkin(mannequin());
    viewer.current = instance;

    const onPointerMove = (event: PointerEvent) => {
      // With animations off (Settings), the figure faces forward and stays there.
      if (document.documentElement.dataset.motion === "off") {
        animation.targetYaw = 0;
        animation.targetPitch = 0;
        return;
      }
      const box = element.getBoundingClientRect();
      if (box.width === 0) return;
      // The head sits about a third of the way down the figure.
      const headX = box.left + box.width / 2;
      const headY = box.top + box.height * 0.3;
      // As if the pointer were on a pane of glass this far in front of the face.
      const depth = box.height * 1.3;
      animation.targetYaw = Math.max(-MAX_YAW, Math.min(MAX_YAW, Math.atan2(event.clientX - headX, depth)));
      animation.targetPitch = Math.max(-MAX_PITCH, Math.min(MAX_PITCH, Math.atan2(event.clientY - headY, depth)));
    };
    window.addEventListener("pointermove", onPointerMove);

    let stillFrame: number | null = null;
    const drawStill = () => {
      if (stillFrame !== null || !instance.renderPaused) return;
      stillFrame = requestAnimationFrame(() => {
        stillFrame = null;
        if (instance.disposed || !instance.renderPaused) return;
        if (instance.renderer.getContext().isContextLost()) return;
        // One step of the pose (arms at rest, the cape hung) and one picture of it.
        animation.update(instance.playerObject, 1 / 60);
        instance.render();
      });
    };
    still.current = drawStill;
    // Dragging the figure round, or a swing to another side, while it is held still.
    instance.controls.addEventListener("change", drawStill);

    const observer = new ResizeObserver(() => {
      if (element.clientWidth > 0 && element.clientHeight > 0) {
        instance.setSize(element.clientWidth, element.clientHeight);
        // A new size empties the picture.
        drawStill();
      }
    });
    observer.observe(element);
    // No point animating a window nobody is looking at, and every reason not to
    // beside a running game. The figure stays, standing still.
    const onAwake = () => {
      const paused = !isAwake();
      if (instance.renderPaused !== paused) instance.renderPaused = paused;
      // Also when the window comes back in front with a game still running: a picture
      // the system dropped while the window was hidden or covered is drawn again.
      drawStill();
    };
    onAwake();
    const stopAwake = onAwakeChange(onAwake);
    return () => {
      still.current = () => {};
      if (stillFrame !== null) cancelAnimationFrame(stillFrame);
      if (swing.current !== null) cancelAnimationFrame(swing.current);
      animation.cloth?.dispose();
      stopAwake();
      window.removeEventListener("pointermove", onPointerMove);
      observer.disconnect();
      instance.dispose();
      canvas.remove();
      viewer.current = null;
    };
    // Interaction and zoom are fixed for a viewer's lifetime.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  useEffect(() => {
    const instance = viewer.current;
    if (!instance) return;
    let canceled = false;
    if (!uuid || skin === null) {
      instance.loadSkin(mannequin());
      still.current();
      setReady(true);
      return;
    }
    setReady(false);
    (skin ? Promise.resolve(skin) : loadSkin(uuid))
      .then(async (skin) => {
        if (canceled || instance.disposed) return;
        if (skin) {
          await instance.loadSkin(skin.data_url, { model: skin.slim ? "slim" : "default" });
        } else {
          instance.loadSkin(mannequin());
        }
        still.current();
      })
      // A skin that won't load isn't worth an error message: the placeholder stays.
      .catch(() => {})
      .finally(() => {
        if (!canceled) setReady(true);
      });
    return () => {
      canceled = true;
    };
  }, [uuid, skin]);

  // The cape's texture and animation. Frames are cut once; a timer then swaps them.
  const capeUrl = cape?.url ?? null;
  const capeFrames = cape?.frames ?? 1;
  const capeFrameMs = cape?.frameMs ?? 0;
  useEffect(() => {
    const instance = viewer.current;
    if (!instance) return;
    if (!capeUrl) {
      instance.resetCape();
      if (watch.current) watch.current.hasCape = false;
      still.current();
      return;
    }
    let canceled = false;
    let timer: number | undefined;
    sliceCape(capeUrl, capeFrames)
      .then((frames) => {
        if (canceled || instance.disposed) return;
        let index = 0;
        instance.loadCape(frames[0]);
        if (watch.current) watch.current.hasCape = true;
        still.current();
        if (frames.length > 1 && capeFrameMs > 0) {
          timer = window.setInterval(() => {
            if (!isAwake()) return;
            index = (index + 1) % frames.length;
            instance.loadCape(frames[index]);
          }, capeFrameMs);
        }
      })
      .catch(() => {
        if (!canceled && !instance.disposed) {
          instance.resetCape();
          still.current();
        }
      });
    return () => {
      canceled = true;
      if (timer !== undefined) window.clearInterval(timer);
    };
  }, [capeUrl, capeFrames, capeFrameMs]);

  const wavy = cape?.wavy ?? false;
  const flow = cape?.feel?.flow ?? DEFAULT_FEEL.flow;
  const wind = cape?.feel?.wind ?? DEFAULT_FEEL.wind;
  const wave = cape?.feel?.wave ?? DEFAULT_FEEL.wave;
  useEffect(() => {
    if (!watch.current) return;
    watch.current.wavy = wavy;
    watch.current.cloth?.setFeel({ flow, wind, wave });
    still.current();
  }, [wavy, flow, wind, wave]);

  useEffect(() => {
    const instance = viewer.current;
    if (instance) {
      instance.globalLight.intensity = 3 * light;
      instance.cameraLight.intensity = 0.6 * light;
      still.current();
    }
  }, [light]);

  return (
    <div
      ref={holder}
      className={className}
      style={{
        opacity: ready ? 1 : 0,
        transition: "opacity 320ms ease-out",
        cursor: interactive ? "grab" : undefined,
        touchAction: interactive ? "none" : undefined,
      }}
    />
  );
});
