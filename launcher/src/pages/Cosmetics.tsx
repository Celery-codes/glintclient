import { open as openFileDialog } from "@tauri-apps/plugin-dialog";
import { Check, ImagePlus, Loader2, LogIn, Pencil, Plus, RotateCcw, Save, Shirt, Trash2, Upload, UserPlus } from "lucide-react";
import { useEffect, useRef, useState, type ReactNode } from "react";
import { SkinViewer, type SkinView, type SkinViewerHandle, type ViewerCape } from "../components/SkinViewer";
import { Button, Dialog, EmptyState, Field, Input } from "../components/ui";
import { isAwake, isFront } from "../lib/awake";
import { cx } from "../lib/format";
import { DEFAULT_CAPE_SETTINGS, type CapeSettings, type CustomCape, type SavedSkin } from "../lib/ipc";
import { useAccounts } from "../stores/accounts";
import { useCosmetics } from "../stores/cosmetics";

function Section({ title, aside, children }: { title: string; aside?: ReactNode; children: ReactNode }) {
  return (
    <section className="flex flex-col gap-3 border-b border-border py-5 first:pt-0 last:border-0">
      <div className="flex items-center justify-between gap-3">
        <h2 className="font-display text-[15px]">{title}</h2>
        {aside}
      </div>
      {children}
    </section>
  );
}

/** The front of a skin, head and body, drawn from its texture. */
function SkinFront({ dataUrl, slim, size = 48 }: { dataUrl: string; slim: boolean; size?: number }) {
  const canvas = useRef<HTMLCanvasElement>(null);
  useEffect(() => {
    const image = new Image();
    image.onload = () => {
      const context = canvas.current?.getContext("2d");
      if (!context) return;
      context.imageSmoothingEnabled = false;
      context.clearRect(0, 0, 16, 32);
      const legacy = image.height === 32;
      const arm = slim ? 3 : 4;
      // Base layer: head, body, arms, legs, then the second layer over each.
      context.drawImage(image, 8, 8, 8, 8, 4, 0, 8, 8);
      context.drawImage(image, 20, 20, 8, 12, 4, 8, 8, 12);
      context.drawImage(image, 44, 20, arm, 12, 4 - arm, 8, arm, 12);
      context.drawImage(image, legacy ? 44 : 36, legacy ? 20 : 52, arm, 12, 12, 8, arm, 12);
      context.drawImage(image, 4, 20, 4, 12, 4, 20, 4, 12);
      context.drawImage(image, legacy ? 4 : 20, legacy ? 20 : 52, 4, 12, 8, 20, 4, 12);
      context.drawImage(image, 40, 8, 8, 8, 4, 0, 8, 8);
      if (!legacy) {
        context.drawImage(image, 20, 36, 8, 12, 4, 8, 8, 12);
        context.drawImage(image, 44, 36, arm, 12, 4 - arm, 8, arm, 12);
        context.drawImage(image, 52, 52, arm, 12, 12, 8, arm, 12);
        context.drawImage(image, 4, 36, 4, 12, 4, 20, 4, 12);
        context.drawImage(image, 4, 52, 4, 12, 8, 20, 4, 12);
      }
    };
    image.src = dataUrl;
  }, [dataUrl, slim]);
  return (
    <canvas
      ref={canvas}
      width={16}
      height={32}
      aria-hidden
      style={{ width: size / 2, height: size, imageRendering: "pixelated" }}
    />
  );
}

/** The front panel of a cape texture. */
function CapeFront({ dataUrl, size = 64 }: { dataUrl: string; size?: number }) {
  const canvas = useRef<HTMLCanvasElement>(null);
  useEffect(() => {
    const image = new Image();
    image.onload = () => {
      const context = canvas.current?.getContext("2d");
      if (!context) return;
      context.imageSmoothingEnabled = false;
      context.clearRect(0, 0, 10, 16);
      // Cape textures are 64x32 (or scaled up); the front is the 10x16 panel at (1, 1).
      const scale = image.width / 64;
      context.drawImage(image, 1 * scale, 1 * scale, 10 * scale, 16 * scale, 0, 0, 10, 16);
    };
    image.src = dataUrl;
  }, [dataUrl]);
  return (
    <canvas
      ref={canvas}
      width={10}
      height={16}
      aria-hidden
      style={{ width: (size * 10) / 16, height: size, imageRendering: "pixelated" }}
    />
  );
}

/** How many capes of their own a player can keep; the cape service enforces it. */
const MAX_CUSTOM_CAPES = 8;

/**
 * A Glint cape's outer face, playing its frames. The texture is a vertical strip of
 * 64x32 frames (or a whole multiple) served with CORS, so it can be drawn from its URL.
 * The URL is the image's identity: a cape whose image changes gets a new one.
 */
function GlintCapeFront({ url, frames, frameMs, size = 64 }: { url: string; frames: number; frameMs: number; size?: number }) {
  const canvas = useRef<HTMLCanvasElement>(null);
  useEffect(() => {
    const image = new Image();
    image.crossOrigin = "anonymous";
    // An image that finishes loading after the cape has changed must not draw over
    // the new one, or start a timer nobody will stop.
    let current = true;
    let timer: number | undefined;
    let frame = 0;
    const draw = () => {
      const context = canvas.current?.getContext("2d");
      if (!context) return;
      const scale = image.width / 64;
      context.imageSmoothingEnabled = false;
      context.clearRect(0, 0, 10, 16);
      context.drawImage(image, scale, (1 + frame * 32) * scale, 10 * scale, 16 * scale, 0, 0, 10, 16);
    };
    image.onload = () => {
      if (!current) return;
      draw();
      if (frames > 1 && frameMs > 0) {
        timer = window.setInterval(() => {
          if (!isAwake()) return;
          frame = (frame + 1) % frames;
          draw();
        }, frameMs);
      }
    };
    canvas.current?.getContext("2d")?.clearRect(0, 0, 10, 16);
    image.src = url;
    return () => {
      current = false;
      if (timer !== undefined) window.clearInterval(timer);
    };
  }, [url, frames, frameMs]);
  return (
    <canvas
      ref={canvas}
      width={10}
      height={16}
      aria-hidden
      style={{ width: (size * 10) / 16, height: size, imageRendering: "pixelated" }}
    />
  );
}

/** The cape settings that are sliders, which "Reset to defaults" puts back. */
const SLIDERS = ["flow", "wind", "wave", "wavy_distance"] as const;

/** One setting: what it is on the left, its control on the right. */
function SettingRow({ label, hint, dimmed, children }: { label: string; hint: string; dimmed?: boolean; children: ReactNode }) {
  return (
    <div className="flex items-center justify-between gap-6 rounded-lg bg-surface px-3 py-2">
      <div className={cx("min-w-0 transition-opacity", dimmed && "opacity-50")}>
        <div className="font-medium">{label}</div>
        <div className="text-small text-faint">{hint}</div>
      </div>
      {children}
    </div>
  );
}

function Switch({ label, checked, onChange }: { label: string; checked: boolean; onChange: (checked: boolean) => void }) {
  return (
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      aria-label={label}
      onClick={() => onChange(!checked)}
      className={cx("relative h-5 w-9 shrink-0 rounded-full transition-colors", checked ? "bg-accent" : "bg-border")}
    >
      <span
        className={cx(
          "absolute top-0.5 left-0.5 h-4 w-4 rounded-full transition-transform",
          checked ? "translate-x-4 bg-on-accent" : "bg-muted",
        )}
      />
    </button>
  );
}

function Range({
  label,
  value,
  min,
  max,
  step,
  unit,
  disabled,
  onChange,
}: {
  label: string;
  value: number;
  min: number;
  max: number;
  step: number;
  unit: string;
  disabled?: boolean;
  onChange: (value: number) => void;
}) {
  return (
    <div className="flex shrink-0 items-center gap-3">
      <span className="w-20 text-right text-small text-muted tabular-nums">
        {value}
        {unit}
      </span>
      <input
        type="range"
        aria-label={label}
        min={min}
        max={max}
        step={step}
        value={value}
        disabled={disabled}
        onChange={(e) => onChange(Number(e.target.value))}
        className="h-9 w-44 disabled:opacity-50"
      />
    </div>
  );
}

function Choice({
  selected,
  disabled,
  onClick,
  label,
  children,
}: {
  selected: boolean;
  disabled?: boolean;
  onClick: () => void;
  label: string;
  children: ReactNode;
}) {
  return (
    <button
      type="button"
      disabled={disabled}
      aria-pressed={selected}
      onClick={onClick}
      className={cx(
        "relative flex w-24 flex-col items-center gap-2 rounded-lg border px-2 pt-3 pb-2 transition-colors disabled:opacity-50",
        selected ? "border-accent bg-accent/10" : "border-border bg-surface hover:border-faint",
      )}
    >
      <div className="flex h-16 items-center justify-center">{children}</div>
      <span className="w-full truncate text-center text-small">{label}</span>
      {selected && (
        <span className="absolute top-1.5 right-1.5 flex h-4 w-4 items-center justify-center rounded-full bg-accent text-on-accent">
          <Check size={11} strokeWidth={3} />
        </span>
      )}
    </button>
  );
}

/** One of the player's own capes: click to wear it; rename, change its image or delete it below. */
function CustomCapeTile({
  cape,
  selected,
  busy,
  onWear,
  onRename,
  onReplace,
  onDelete,
}: {
  cape: CustomCape;
  selected: boolean;
  busy: boolean;
  onWear: () => void;
  onRename: (name: string) => void;
  onReplace: () => void;
  onDelete: () => void;
}) {
  const [draft, setDraft] = useState<string | null>(null);
  const finish = (keep: boolean) => {
    const name = draft?.trim();
    setDraft(null);
    if (keep && name && name !== cape.name) onRename(name);
  };
  return (
    <div
      className={cx(
        "relative flex w-28 flex-col items-center rounded-lg border transition-colors",
        selected ? "border-accent bg-accent/10" : "border-border bg-surface hover:border-faint",
      )}
    >
      <button
        type="button"
        disabled={busy}
        aria-pressed={selected}
        aria-label={selected ? `${cape.name}, worn` : `Wear ${cape.name}`}
        onClick={onWear}
        className="flex h-[76px] w-full items-end justify-center disabled:opacity-50"
      >
        <GlintCapeFront url={cape.url} frames={cape.frames} frameMs={cape.frame_ms} size={64} />
      </button>
      {selected && (
        <span className="pointer-events-none absolute top-1.5 right-1.5 flex h-4 w-4 items-center justify-center rounded-full bg-accent text-on-accent">
          <Check size={11} strokeWidth={3} />
        </span>
      )}
      {draft === null ? (
        <button
          type="button"
          disabled={busy}
          title="Rename"
          onClick={() => setDraft(cape.name)}
          className="mt-2 w-full truncate px-2 text-center text-small hover:text-accent"
        >
          {cape.name}
        </button>
      ) : (
        <input
          autoFocus
          aria-label="Cape name"
          value={draft}
          maxLength={32}
          spellCheck={false}
          onFocus={(e) => e.target.select()}
          onChange={(e) => setDraft(e.target.value)}
          onBlur={() => finish(true)}
          onKeyDown={(e) => {
            if (e.key === "Enter") finish(true);
            if (e.key === "Escape") {
              // Only the rename is canceled, not whatever else Escape would close.
              e.stopPropagation();
              finish(false);
            }
          }}
          className="mt-1.5 h-6 w-[calc(100%-12px)] rounded border border-accent bg-bg px-1 text-center text-small focus:outline-none"
        />
      )}
      <div className="flex w-full justify-center gap-0.5 px-1 pt-0.5 pb-1 text-muted">
        {(
          [
            ["Rename", <Pencil size={13} key="i" />, () => setDraft(cape.name)],
            ["Replace image", <ImagePlus size={13} key="i" />, onReplace],
            ["Delete", <Trash2 size={13} key="i" />, onDelete],
          ] as const
        ).map(([label, icon, action]) => (
          <button
            key={label}
            type="button"
            disabled={busy}
            aria-label={`${label}: ${cape.name}`}
            title={label}
            onClick={action}
            className={cx(
              "flex h-7 w-7 items-center justify-center rounded-md transition-colors hover:bg-raised disabled:opacity-50",
              label === "Delete" ? "hover:text-danger" : "hover:text-text",
            )}
          >
            {icon}
          </button>
        ))}
      </div>
    </div>
  );
}

async function pickPng(): Promise<string | null> {
  const picked = await openFileDialog({
    title: "Choose a skin",
    multiple: false,
    filters: [{ name: "PNG image", extensions: ["png"] }],
  });
  return typeof picked === "string" ? picked : null;
}

export function Cosmetics() {
  const accounts = useAccounts((s) => s.accounts);
  const active = accounts.accounts.find((a) => a.uuid === accounts.active) ?? null;
  const { profile, library, glint, glintError, capeSettings, loading, busy, error, errorKind } = useCosmetics();
  const viewer = useRef<SkinViewerHandle>(null);
  const {
    load,
    loadGlint,
    uploadSkin,
    setModel,
    resetSkin,
    setCape,
    saveToLibrary,
    removeFromLibrary,
    wearFromLibrary,
    equipGlint,
    uploadCustomCape,
    renameCustomCape,
    deleteCustomCape,
    loadCapeSettings,
    setCapeSettings,
    refreshGlint,
    reset,
  } = useCosmetics.getState();
  const [saving, setSaving] = useState<{ path?: string; slim: boolean } | null>(null);
  const [saveName, setSaveName] = useState("");
  const [deleting, setDeleting] = useState<CustomCape | null>(null);

  const uuid = active?.uuid ?? null;
  useEffect(() => {
    reset();
    if (uuid) void load();
  }, [uuid, load, reset]);

  // The game's own menu changes the same things: the settings file (looked at often,
  // it is a small local file) and the cape worn (asked of the service now and then,
  // and whenever the window comes back to the front).
  useEffect(() => {
    if (!uuid) return;
    // Only while the launcher is in front: behind the game there is nobody to show
    // a change to, and coming back to the front looks again at once (below).
    const settings = window.setInterval(() => {
      if (isFront()) void loadCapeSettings();
    }, 1000);
    // Once a minute, and only while the window is in front: every question costs the
    // cape service a little, and a hidden window has nobody to show the answer to.
    const worn = window.setInterval(() => {
      if (isFront()) void refreshGlint();
    }, 60000);
    const onFocus = () => {
      void loadCapeSettings();
      void refreshGlint();
    };
    window.addEventListener("focus", onFocus);
    return () => {
      window.clearInterval(settings);
      window.clearInterval(worn);
      window.removeEventListener("focus", onFocus);
    };
  }, [uuid, loadCapeSettings, refreshGlint]);

  if (!active) {
    return (
      <div className="flex h-full flex-col">
        <header className="flex h-16 shrink-0 items-center px-8">
          <h1 className="font-display text-[22px]">Cosmetics</h1>
        </header>
        <EmptyState
          icon={<Shirt size={36} strokeWidth={1.5} />}
          title="Sign in to change your skin"
          action={
            <Button variant="primary" icon={<UserPlus size={16} />} onClick={() => void useAccounts.getState().beginLogin()}>
              Sign in with Microsoft
            </Button>
          }
        >
          Your skin and capes are part of your Minecraft account, so Glint needs you signed in to change them.
        </EmptyState>
      </div>
    );
  }

  const slim = profile?.skin?.slim ?? false;
  const activeCape = profile?.capes.find((c) => c.active) ?? null;
  // The service still records a style with each cape; how capes move is now the
  // viewer's own setting, so it is passed along unchanged.
  const style = glint?.equipped.style ?? "wavy";
  const moves = capeSettings ?? DEFAULT_CAPE_SETTINGS;
  const feel = { flow: moves.flow / 100, wind: moves.wind / 100, wave: moves.wave / 100 };
  const customCapes = glint?.equipped.capes ?? [];
  const wornCustom =
    glint?.equipped.cape === "custom" ? (customCapes.find((c) => c.id === glint.equipped.id) ?? null) : null;
  const equippedGlint = wornCustom ?? glint?.capes.find((c) => c.id === glint.equipped.cape) ?? null;

  // The figure wears the Glint cape when there is one, since that is what other
  // Glint players see; otherwise the Mojang cape. Both sway as the style says.
  const viewerCape: ViewerCape | null = equippedGlint
    ? { url: equippedGlint.url, frames: equippedGlint.frames, frameMs: equippedGlint.frame_ms, wavy: moves.wavy, feel }
    : activeCape
      ? { url: activeCape.data_url, frames: 1, frameMs: 0, wavy: false }
      : null;

  const upload = async () => {
    const path = await pickPng();
    if (path) await uploadSkin(path, slim);
  };
  /** Add a cape from a file, or with `replace` give that cape a new image. */
  const uploadCape = async (replace?: CustomCape) => {
    const picked = await openFileDialog({
      title: replace ? `Choose a new image for ${replace.name}` : "Choose a cape texture",
      multiple: false,
      filters: [{ name: "PNG image", extensions: ["png"] }],
    });
    if (typeof picked === "string") await uploadCustomCape(picked, style, replace?.id ?? null);
  };
  const addFileToLibrary = async () => {
    const path = await pickPng();
    if (path) {
      setSaveName(path.split(/[\\/]/).pop()?.replace(/\.png$/i, "") ?? "");
      setSaving({ path, slim });
    }
  };

  return (
    <div className="flex h-full flex-col">
      <header className="flex h-16 shrink-0 items-center justify-between px-8">
        <h1 className="font-display text-[22px]">Cosmetics</h1>
        <span className="text-small text-muted">{active.username}</span>
      </header>
      <div className="flex min-h-0 flex-1 gap-8 px-8 pb-8">
        <div className="flex w-80 shrink-0 flex-col overflow-hidden rounded-lg border border-border bg-surface">
          <SkinViewer
            ref={viewer}
            uuid={uuid}
            skin={profile?.skin ? { data_url: profile.skin.data_url, slim: profile.skin.slim } : profile === null ? undefined : null}
            cape={viewerCape}
            interactive
            zoom={0.6}
            className="min-h-0 w-full flex-1"
          />
          <div className="flex shrink-0 items-center justify-center gap-1 border-t border-border p-2">
            {(
              [
                ["front", "Front"],
                ["back", "Back"],
                ["left", "Left"],
                ["right", "Right"],
              ] as const
            ).map(([view, label]) => (
              <Button key={view} size="sm" variant="ghost" onClick={() => viewer.current?.look(view as SkinView)}>
                {label}
              </Button>
            ))}
          </div>
        </div>

        <div className="min-w-0 flex-1 overflow-y-auto pr-2">
          {profile === undefined || loading ? (
            <div className="flex h-full items-center justify-center text-muted">
              <Loader2 size={20} className="animate-spin" />
            </div>
          ) : profile === null ? (
            <EmptyState
              icon={<Shirt size={36} strokeWidth={1.5} />}
              title={errorKind?.startsWith("auth_") ? "Glint needs to sign in again" : "Couldn't load your profile"}
              action={
                <div className="flex gap-2">
                  {errorKind?.startsWith("auth_") && (
                    <Button
                      variant="primary"
                      icon={<LogIn size={15} />}
                      onClick={() => void useAccounts.getState().beginLogin(() => void load())}
                    >
                      Sign in again
                    </Button>
                  )}
                  <Button onClick={() => void load()}>Try again</Button>
                </div>
              }
            >
              {error}
            </EmptyState>
          ) : (
            <>
              <Section title="Skin">
                <div className="flex flex-wrap items-center gap-2">
                  <Button variant="primary" disabled={busy} icon={<Upload size={15} />} onClick={() => void upload()}>
                    Upload skin…
                  </Button>
                  <Button
                    disabled={busy || !profile.skin}
                    icon={<Save size={15} />}
                    onClick={() => {
                      setSaveName("");
                      setSaving({ slim });
                    }}
                  >
                    Save current to library
                  </Button>
                  <Button
                    variant="ghost"
                    disabled={busy || !profile.skin}
                    icon={<RotateCcw size={15} />}
                    onClick={() => void resetSkin()}
                  >
                    Reset to default
                  </Button>
                </div>
                <div className="flex items-center gap-3">
                  <span className="text-small text-muted">Arm model</span>
                  <div className="flex overflow-hidden rounded-md border border-border">
                    {[
                      ["classic", "Classic", false],
                      ["slim", "Slim", true],
                    ].map(([key, label, value]) => (
                      <button
                        key={key as string}
                        type="button"
                        disabled={busy || !profile.skin || slim === value}
                        aria-pressed={slim === value}
                        onClick={() => void setModel(value as boolean)}
                        className={cx(
                          "h-8 px-3 text-small transition-colors disabled:cursor-default",
                          slim === value ? "bg-accent/15 text-accent" : "text-muted hover:bg-raised hover:text-text",
                        )}
                      >
                        {label}
                      </button>
                    ))}
                  </div>
                  {!profile.skin && <span className="text-small text-faint">Upload a skin to choose its model.</span>}
                </div>
              </Section>

              <Section
                title="Saved skins"
                aside={
                  <Button size="sm" variant="ghost" disabled={busy} icon={<Plus size={14} />} onClick={() => void addFileToLibrary()}>
                    Add a file
                  </Button>
                }
              >
                {library.length === 0 ? (
                  <p className="text-small text-muted">
                    Keep skins here to switch between them in a click. Save the one you're wearing, or add PNG files.
                  </p>
                ) : (
                  <ul className="grid grid-cols-[repeat(auto-fill,minmax(220px,1fr))] gap-2">
                    {library.map((saved: SavedSkin) => (
                      <li key={saved.id} className="flex items-center gap-3 rounded-lg border border-border bg-surface px-3 py-2">
                        <SkinFront dataUrl={saved.data_url} slim={saved.slim} size={44} />
                        <div className="min-w-0 flex-1">
                          <div className="truncate font-medium">{saved.name}</div>
                          <div className="text-small text-faint">{saved.slim ? "Slim" : "Classic"}</div>
                        </div>
                        <Button size="sm" disabled={busy} onClick={() => void wearFromLibrary(saved.id)}>
                          Wear
                        </Button>
                        <Button
                          size="sm"
                          variant="ghost"
                          disabled={busy}
                          aria-label={`Remove ${saved.name}`}
                          title={`Remove ${saved.name}`}
                          icon={<Trash2 size={14} />}
                          onClick={() => void removeFromLibrary(saved.id)}
                        />
                      </li>
                    ))}
                  </ul>
                )}
              </Section>

              <Section title="Glint cape">
                <p className="text-small text-muted">
                  Capes everyone with Glint can wear. Other Glint players see it in the game; it doesn't
                  change your Minecraft account.
                </p>
                {glint === undefined ? (
                  <div className="flex h-16 items-center text-muted">
                    <Loader2 size={18} className="animate-spin" />
                  </div>
                ) : glint === null ? (
                  <div className="flex items-center gap-3 text-small text-muted">
                    <span>Couldn't reach the cape service. {glintError}</span>
                    <Button size="sm" onClick={() => void loadGlint()}>
                      Try again
                    </Button>
                  </div>
                ) : (
                  <div className="flex flex-wrap gap-2">
                    <Choice
                      selected={!glint.equipped.cape}
                      disabled={busy}
                      label="None"
                      onClick={() => void equipGlint(null, style)}
                    >
                      <span className="text-small text-faint">No cape</span>
                    </Choice>
                    {glint.capes.map((cape) => (
                      <Choice
                        key={cape.id}
                        selected={glint.equipped.cape === cape.id}
                        disabled={busy}
                        label={cape.name}
                        onClick={() => void equipGlint(cape.id, style)}
                      >
                        <GlintCapeFront url={cape.url} frames={cape.frames} frameMs={cape.frame_ms} size={64} />
                      </Choice>
                    ))}
                  </div>
                )}
                {glint && (
                  <>
                    <div className="mt-2 flex items-baseline justify-between gap-3">
                      <h3 className="text-small font-medium">Your capes</h3>
                      <span className="text-small text-faint">
                        {customCapes.length} of {MAX_CUSTOM_CAPES}
                      </span>
                    </div>
                    <p className="text-small text-muted">
                      Upload your own: a 64x32 PNG in the game's cape layout, or a taller one with animation
                      frames stacked top to bottom. Click a cape to wear it, or its name to rename it.
                    </p>
                    <div className="flex flex-wrap gap-2">
                      {customCapes.map((cape) => (
                        <CustomCapeTile
                          key={cape.id}
                          cape={cape}
                          selected={wornCustom?.id === cape.id}
                          busy={busy}
                          onWear={() => void equipGlint("custom", style, cape.id)}
                          onRename={(name) => void renameCustomCape(cape.id, name)}
                          onReplace={() => void uploadCape(cape)}
                          onDelete={() => setDeleting(cape)}
                        />
                      ))}
                      <button
                        type="button"
                        disabled={busy || customCapes.length >= MAX_CUSTOM_CAPES}
                        title={
                          customCapes.length >= MAX_CUSTOM_CAPES
                            ? `You have ${MAX_CUSTOM_CAPES} capes, the most you can keep. Delete one to add another.`
                            : undefined
                        }
                        onClick={() => void uploadCape()}
                        className="flex min-h-[134px] w-28 flex-col items-center justify-center gap-2 rounded-lg border border-dashed border-border px-2 text-muted transition-colors hover:border-faint hover:text-text disabled:opacity-50 disabled:hover:border-border disabled:hover:text-muted"
                      >
                        <ImagePlus size={22} strokeWidth={1.6} />
                        <span className="text-small">Add a cape</span>
                      </button>
                    </div>
                  </>
                )}
              </Section>

              <Section
                title="How Glint capes look to you"
                aside={
                  <Button
                    size="sm"
                    variant="ghost"
                    icon={<RotateCcw size={14} />}
                    disabled={!capeSettings || SLIDERS.every((key) => moves[key] === DEFAULT_CAPE_SETTINGS[key])}
                    onClick={() =>
                      // The sliders go back; the two switches stay as they are, as in the game.
                      setCapeSettings(Object.fromEntries(SLIDERS.map((key) => [key, DEFAULT_CAPE_SETTINGS[key]])))
                    }
                  >
                    Reset to defaults
                  </Button>
                }
              >
                <p className="text-small text-muted">
                  Your own settings for every Glint cape you see, yours and other players'. They are shared with
                  the game: a change here reaches a running game within a second, and a change in the game's
                  Glint menu shows here.
                </p>
                <div className="flex flex-col gap-1">
                  <SettingRow
                    label="Wavy capes"
                    hint="Capes move like cloth instead of the game's stiff cape. The figure on the left shows it."
                  >
                    <Switch label="Wavy capes" checked={moves.wavy} onChange={(wavy) => setCapeSettings({ wavy })} />
                  </SettingRow>
                  {(
                    [
                      ["flow", "Flow", "Low is stiff and quick to settle; high is loose and trails behind."],
                      ["wind", "Wind", "A breeze that stirs the cape even when you stand still."],
                      ["wave", "Wave intensity", "Ripples that run down the cape as you move."],
                    ] as const
                  ).map(([key, label, hint]) => (
                    <SettingRow key={key} label={label} hint={hint} dimmed={!moves.wavy}>
                      <Range
                        label={label}
                        value={moves[key]}
                        min={0}
                        max={100}
                        step={5}
                        unit="%"
                        disabled={!moves.wavy}
                        onChange={(value) => setCapeSettings({ [key]: value } as Partial<CapeSettings>)}
                      />
                    </SettingRow>
                  ))}
                  <SettingRow
                    label="Wavy cape distance"
                    hint="Players further away than this keep the game's stiff cape, which costs nothing."
                    dimmed={!moves.wavy}
                  >
                    <Range
                      label="Wavy cape distance"
                      value={moves.wavy_distance}
                      min={8}
                      max={96}
                      step={4}
                      unit=" blocks"
                      disabled={!moves.wavy}
                      onChange={(wavy_distance) => setCapeSettings({ wavy_distance })}
                    />
                  </SettingRow>
                  <SettingRow label="Show other players' Glint capes" hint="Turn off to see only your own.">
                    <Switch
                      label="Show other players' Glint capes"
                      checked={moves.others}
                      onChange={(others) => setCapeSettings({ others })}
                    />
                  </SettingRow>
                </div>
              </Section>

              <Section title="Minecraft cape">
                {profile.capes.length === 0 ? (
                  <p className="text-small text-muted">
                    This account has no Minecraft capes. Glint capes above work regardless.
                  </p>
                ) : (
                  <div className="flex flex-wrap gap-2">
                    <Choice selected={!activeCape} disabled={busy} label="None" onClick={() => void setCape(null)}>
                      <span className="text-small text-faint">No cape</span>
                    </Choice>
                    {profile.capes.map((cape) => (
                      <Choice
                        key={cape.id}
                        selected={cape.active}
                        disabled={busy}
                        label={cape.alias}
                        onClick={() => void setCape(cape.id)}
                      >
                        <CapeFront dataUrl={cape.data_url} size={64} />
                      </Choice>
                    ))}
                  </div>
                )}
              </Section>
            </>
          )}
        </div>
      </div>

      {deleting && (
        <Dialog
          title="Delete cape"
          onClose={() => setDeleting(null)}
          footer={
            <>
              <Button variant="ghost" onClick={() => setDeleting(null)}>
                Cancel
              </Button>
              <Button
                variant="danger"
                autoFocus
                icon={<Trash2 size={15} />}
                onClick={() => {
                  const { id } = deleting;
                  setDeleting(null);
                  void deleteCustomCape(id);
                }}
              >
                Delete
              </Button>
            </>
          }
        >
          <div className="flex items-center gap-4">
            <GlintCapeFront url={deleting.url} frames={deleting.frames} frameMs={deleting.frame_ms} size={64} />
            <p className="text-small leading-relaxed text-muted">
              Delete <span className="font-medium text-text">{deleting.name}</span>? Its image is removed from Glint for
              good; keep your own copy of the file if you may want it back.
              {wornCustom?.id === deleting.id && " You're wearing it, so you'll be left with no Glint cape."}
            </p>
          </div>
        </Dialog>
      )}

      {saving && (
        <Dialog
          title="Save skin"
          onClose={() => setSaving(null)}
          footer={
            <>
              <Button variant="ghost" onClick={() => setSaving(null)}>
                Cancel
              </Button>
              <Button
                variant="primary"
                disabled={busy}
                onClick={() => {
                  const { path, slim } = saving;
                  setSaving(null);
                  void saveToLibrary(saveName, path, slim);
                }}
              >
                Save
              </Button>
            </>
          }
        >
          <form
            className="flex flex-col gap-4"
            onSubmit={(e) => {
              e.preventDefault();
              const { path, slim } = saving;
              setSaving(null);
              void saveToLibrary(saveName, path, slim);
            }}
          >
            <Field label="Name">
              {(id) => <Input id={id} autoFocus value={saveName} maxLength={40} onChange={(e) => setSaveName(e.target.value)} />}
            </Field>
            {saving.path && (
              <Field label="Arm model" hint="Which model the skin was drawn for. Slim skins have three-pixel-wide arms.">
                {() => (
                  <div className="flex overflow-hidden rounded-md border border-border self-start">
                    {[
                      ["Classic", false],
                      ["Slim", true],
                    ].map(([label, value]) => (
                      <button
                        key={label as string}
                        type="button"
                        aria-pressed={saving.slim === value}
                        onClick={() => setSaving({ ...saving, slim: value as boolean })}
                        className={cx(
                          "h-8 px-3 text-small transition-colors",
                          saving.slim === value ? "bg-accent/15 text-accent" : "text-muted hover:bg-raised hover:text-text",
                        )}
                      >
                        {label}
                      </button>
                    ))}
                  </div>
                )}
              </Field>
            )}
          </form>
        </Dialog>
      )}
    </div>
  );
}
