// What the sender sees: picking an instance, screenshots, a cape or Glint settings to
// share in a chat. Each dialog says what will be sent before it is.
import { Check } from "lucide-react";
import { useEffect, useMemo, useState, type ReactNode } from "react";
import { MAX_IMAGES } from "../lib/chat";
import { cx, formatBytes } from "../lib/format";
import { ipc, toAppError, type CustomCape, type Instance, type Screenshot } from "../lib/ipc";
import {
  featureName,
  instanceParts,
  shareIpc,
  type InstanceParts,
  type InstanceSummary,
} from "../lib/share";
import { useChat } from "../stores/chat";
import { useInstances } from "../stores/instances";
import { useProfiles } from "../stores/profiles";
import { toast } from "../stores/toasts";
import { Button, Dialog } from "./ui";

const report = (error: unknown) => toast.error(toAppError(error).message);

/** Instances, most recently played first. */
function useSortedInstances(): Instance[] {
  const instances = useInstances((s) => s.instances);
  return useMemo(
    () => [...instances].sort((a, b) => (b.last_played ?? 0) - (a.last_played ?? 0)),
    [instances],
  );
}

function InstanceSelect({
  value,
  onChange,
  instances,
}: {
  value: string;
  onChange: (id: string) => void;
  instances: Instance[];
}) {
  return (
    <select
      value={value}
      onChange={(e) => onChange(e.target.value)}
      aria-label="Instance"
      className="h-9 w-full rounded-md border border-border bg-bg px-3 text-text focus:border-accent focus:outline-none"
    >
      {instances.map((instance) => (
        <option key={instance.id} value={instance.id}>
          {instance.name} · Minecraft {instance.mc_version}
        </option>
      ))}
    </select>
  );
}

function Check2({
  checked,
  onChange,
  label,
  hint,
  disabled,
}: {
  checked: boolean;
  onChange: (checked: boolean) => void;
  label: ReactNode;
  hint?: ReactNode;
  disabled?: boolean;
}) {
  return (
    <label className={cx("flex cursor-pointer items-start gap-3", disabled && "opacity-55")}>
      <input
        type="checkbox"
        className="mt-1"
        checked={checked}
        disabled={disabled}
        onChange={(e) => onChange(e.target.checked)}
      />
      <span className="min-w-0">
        <span className="block">{label}</span>
        {hint && <span className="block text-small text-muted">{hint}</span>}
      </span>
    </label>
  );
}

const NoInstances = () => (
  <p className="text-muted">You have no instances yet. Make one on the Instances page.</p>
);

/** The lines of "what will be sent" for an instance, once it has been packed. */
function PackedSummary({ summary, size }: { summary: InstanceSummary; size: number }) {
  const skipped = [...summary.left_out, ...summary.packs_left_out];
  return (
    <div className="flex flex-col gap-2 rounded-md border border-border bg-bg p-3 text-[13px]">
      <div>
        <span className="font-medium">Ready to send:</span> {instanceParts(summary)}{" "}
        <span className="text-faint">({formatBytes(size)})</span>
      </div>
      <p className="text-muted">
        Mods are sent as a list. Your friend's launcher downloads each one itself and checks it;
        no mod files leave your computer.
      </p>
      {summary.curseforge.length > 0 && (
        <p className="text-muted">
          From CurseForge, fetched at the other end as the newest build for the version:{" "}
          {summary.curseforge.map((mod) => mod.title).join(", ")}.
        </p>
      )}
      {skipped.length > 0 && (
        <p className="text-warning">
          Not included, because they aren't on Modrinth or CurseForge or are too large:{" "}
          {skipped.join(", ")}.
        </p>
      )}
    </div>
  );
}

export function ShareInstanceDialog({ chat, onClose }: { chat: string; onClose: () => void }) {
  const instances = useSortedInstances();
  const [id, setId] = useState(instances[0]?.id ?? "");
  const [parts, setParts] = useState<InstanceParts>({ settings: false, packs: false, glint: false });
  const [packed, setPacked] = useState<Awaited<ReturnType<typeof shareIpc.packInstance>> | null>(
    null,
  );
  const [busy, setBusy] = useState(false);

  // What was packed is only good for the choices it was packed with.
  const forget = () => {
    if (packed) void shareIpc.discard(packed.token);
    setPacked(null);
  };
  const pick = (patch: Partial<InstanceParts>) => {
    forget();
    setParts({ ...parts, ...patch });
  };

  const prepare = () => {
    setBusy(true);
    shareIpc
      .packInstance(id, parts)
      .then(setPacked)
      .catch(report)
      .finally(() => setBusy(false));
  };
  const send = async () => {
    if (!packed) return;
    setBusy(true);
    const sent = await useChat
      .getState()
      .sendShare(
        chat,
        { type: "instance", summary: packed.summary },
        { token: packed.token, sha256: packed.sha256, extension: "zip" },
      );
    setBusy(false);
    if (sent) onClose();
    else setPacked(null);
  };
  const close = () => {
    forget();
    onClose();
  };

  return (
    <Dialog
      title="Share an instance"
      onClose={close}
      width="max-w-lg"
      footer={
        packed ? (
          <Button variant="primary" disabled={busy} onClick={() => void send()}>
            {busy ? "Sending…" : "Send"}
          </Button>
        ) : (
          <Button variant="primary" disabled={busy || !id} onClick={prepare}>
            {busy ? "Looking up mods…" : "Review"}
          </Button>
        )
      }
    >
      {instances.length === 0 ? (
        <NoInstances />
      ) : (
        <div className="flex flex-col gap-4">
          <InstanceSelect
            value={id}
            instances={instances}
            onChange={(next) => {
              forget();
              setId(next);
            }}
          />
          <div className="flex flex-col gap-3">
            <Check2 checked disabled onChange={() => {}} label="Minecraft version, Fabric and the mod list" />
            <Check2
              checked={parts.settings}
              onChange={(settings) => pick({ settings })}
              label="Mod configs, keybinds and video settings"
            />
            <Check2
              checked={parts.packs}
              onChange={(packs) => pick({ packs })}
              label="Resource packs and shaders"
              hint="By link when they're on Modrinth; otherwise the file is sent, if it fits."
            />
            <Check2
              checked={parts.glint}
              onChange={(glint) => pick({ glint })}
              label="Glint settings and HUD layout"
            />
          </div>
          {packed && <PackedSummary summary={packed.summary} size={packed.size} />}
          <p className="text-small text-muted">
            Your friend chooses whether to install it, as a new instance of their own. Worlds and
            your server list are never sent.
          </p>
        </div>
      )}
    </Dialog>
  );
}

function Thumbnail({ instance, shot }: { instance: string; shot: Screenshot }) {
  const [url, setUrl] = useState<string | null>(null);
  useEffect(() => {
    let live = true;
    let made: string | null = null;
    void ipc
      .screenshotThumbnail(instance, shot.name)
      .then((bytes) => {
        if (!live) return;
        made = URL.createObjectURL(new Blob([bytes], { type: "image/jpeg" }));
        setUrl(made);
      })
      .catch(() => {});
    return () => {
      live = false;
      if (made) URL.revokeObjectURL(made);
    };
  }, [instance, shot.name]);
  return url ? (
    <img src={url} alt={shot.name} draggable={false} className="h-full w-full object-cover" />
  ) : null;
}

/** Pick screenshots from an instance. They go into the message being written. */
export function ShareScreenshotsDialog({
  room,
  onPick,
  onClose,
}: {
  /** How many more images the message has room for. */
  room: number;
  onPick: (files: File[]) => void;
  onClose: () => void;
}) {
  const instances = useSortedInstances();
  const [id, setId] = useState(instances[0]?.id ?? "");
  const [shots, setShots] = useState<Screenshot[] | null>(null);
  const [picked, setPicked] = useState<string[]>([]);
  const [busy, setBusy] = useState(false);
  const limit = Math.min(room, MAX_IMAGES);

  useEffect(() => {
    if (!id) return;
    let live = true;
    setShots(null);
    setPicked([]);
    ipc
      .listScreenshots(id)
      .then((list) => live && setShots([...list].sort((a, b) => b.taken - a.taken)))
      .catch((error) => {
        if (live) setShots([]);
        report(error);
      });
    return () => {
      live = false;
    };
  }, [id]);

  const add = async () => {
    setBusy(true);
    try {
      const files: File[] = [];
      for (const name of picked) {
        const bytes = await ipc.screenshotImage(id, name);
        files.push(new File([bytes], name, { type: "image/png" }));
      }
      onPick(files);
      onClose();
    } catch (error) {
      report(error);
    } finally {
      setBusy(false);
    }
  };

  return (
    <Dialog
      title="Share screenshots"
      onClose={onClose}
      width="max-w-2xl"
      footerNote={`${picked.length} of up to ${limit} picked`}
      footer={
        <Button variant="primary" disabled={busy || picked.length === 0} onClick={() => void add()}>
          {busy ? "Adding…" : "Add to message"}
        </Button>
      }
    >
      {instances.length === 0 ? (
        <NoInstances />
      ) : (
        <div className="flex flex-col gap-3">
          <InstanceSelect value={id} instances={instances} onChange={setId} />
          {shots === null ? (
            <p className="text-muted">Loading…</p>
          ) : shots.length === 0 ? (
            <p className="text-muted">
              This instance has no screenshots. Press F2 in the game to take one.
            </p>
          ) : (
            <ul className="grid max-h-80 grid-cols-4 gap-2 overflow-y-auto">
              {shots.map((shot) => {
                const on = picked.includes(shot.name);
                return (
                  <li key={shot.name}>
                    <button
                      type="button"
                      aria-pressed={on}
                      title={shot.name}
                      disabled={!on && picked.length >= limit}
                      onClick={() =>
                        setPicked((held) =>
                          held.includes(shot.name)
                            ? held.filter((name) => name !== shot.name)
                            : [...held, shot.name],
                        )
                      }
                      className={cx(
                        "relative block aspect-video w-full overflow-hidden rounded-md border-2 bg-raised disabled:opacity-40",
                        on ? "border-accent" : "border-transparent hover:border-faint",
                      )}
                    >
                      <Thumbnail instance={id} shot={shot} />
                      {on && (
                        <span className="absolute top-1 right-1 flex h-5 w-5 items-center justify-center rounded-full bg-accent text-on-accent">
                          <Check size={13} />
                        </span>
                      )}
                    </button>
                  </li>
                );
              })}
            </ul>
          )}
        </div>
      )}
    </Dialog>
  );
}

/** The front of a cape, cut from its texture and shown with hard pixel edges. */
export function CapeFront({ url, frames, scale = 5 }: { url: string; frames: number; scale?: number }) {
  // The texture is 64 wide and 32 tall a frame; the cape's front is the 10x16 at (1, 1).
  return (
    <span
      aria-hidden
      className="block shrink-0 rounded-sm"
      style={{
        width: 10 * scale,
        height: 16 * scale,
        backgroundImage: `url("${url}")`,
        backgroundSize: `${64 * scale}px ${32 * Math.max(1, frames) * scale}px`,
        backgroundPosition: `-${scale}px -${scale}px`,
        imageRendering: "pixelated",
      }}
    />
  );
}

export function ShareCapeDialog({ chat, onClose }: { chat: string; onClose: () => void }) {
  const [capes, setCapes] = useState<CustomCape[] | null>(null);
  const [busy, setBusy] = useState<string | null>(null);

  useEffect(() => {
    let live = true;
    ipc
      .glintCapes()
      .then((all) => live && setCapes(all.equipped.capes))
      .catch((error) => {
        if (live) setCapes([]);
        report(error);
      });
    return () => {
      live = false;
    };
  }, []);

  const send = async (cape: CustomCape) => {
    setBusy(cape.id);
    try {
      const [token, sha256] = await shareIpc.capeFile(cape.url);
      const sent = await useChat
        .getState()
        .sendShare(
          chat,
          {
            type: "cape",
            name: cape.name || "Cape",
            frames: cape.frames,
            frame_ms: cape.frame_ms,
          },
          { token, sha256, extension: "png" },
        );
      if (sent) onClose();
    } catch (error) {
      report(error);
    } finally {
      setBusy(null);
    }
  };

  return (
    <Dialog title="Share a cape" onClose={onClose}>
      {capes === null ? (
        <p className="text-muted">Loading…</p>
      ) : capes.length === 0 ? (
        <p className="text-muted">
          You have no capes of your own yet. Add one on the Cosmetics page; capes from Glint's
          catalog are already there for everyone.
        </p>
      ) : (
        <div className="flex flex-col gap-3">
          <p className="text-muted">
            Pick one of your capes. Your friend can add it to their own capes.
          </p>
          <ul className="grid grid-cols-3 gap-2">
            {capes.map((cape) => (
              <li key={cape.id}>
                <button
                  type="button"
                  disabled={busy !== null}
                  onClick={() => void send(cape)}
                  className="flex w-full flex-col items-center gap-2 rounded-md border border-border bg-bg p-3 transition-colors hover:border-accent disabled:opacity-50"
                >
                  <CapeFront url={cape.url} frames={cape.frames} />
                  <span className="w-full truncate text-center text-[13px]">
                    {busy === cape.id ? "Sending…" : cape.name || "Cape"}
                  </span>
                </button>
              </li>
            ))}
          </ul>
        </div>
      )}
    </Dialog>
  );
}

export function ShareSettingsDialog({ chat, onClose }: { chat: string; onClose: () => void }) {
  const instances = useSortedInstances();
  const profiles = useProfiles((s) => s.profiles);
  const [id, setId] = useState(instances[0]?.id ?? "");
  const [features, setFeatures] = useState<string[] | null>(null);
  const [everything, setEverything] = useState(true);
  const [picked, setPicked] = useState<string[]>([]);
  const [hud, setHud] = useState(true);
  const [sentProfiles, setSentProfiles] = useState<string[]>([]);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    void useProfiles.getState().load().catch(() => {});
  }, []);

  useEffect(() => {
    if (!id) return;
    let live = true;
    setFeatures(null);
    setPicked([]);
    shareIpc
      .glintFeatures(id)
      .then((list) => live && setFeatures([...list].sort()))
      .catch((error) => {
        if (live) setFeatures([]);
        report(error);
      });
    return () => {
      live = false;
    };
  }, [id]);

  const instance = instances.find((i) => i.id === id);
  const chosen = everything ? (features ?? []) : picked;
  const nothing = chosen.length === 0 && sentProfiles.length === 0;
  const toggle = (list: string[], value: string) =>
    list.includes(value) ? list.filter((v) => v !== value) : [...list, value];

  const send = async () => {
    if (!instance) return;
    setBusy(true);
    try {
      // With no features picked, only the profiles go.
      const only = everything ? null : picked;
      const [token, sha256] = await shareIpc.glintBuild(id, only, hud, sentProfiles);
      const sent = await useChat.getState().sendShare(
        chat,
        {
          type: "settings",
          from: instance.name,
          features: chosen,
          hud,
          profiles: profiles.filter((p) => sentProfiles.includes(p.id)).map((p) => p.name),
        },
        { token, sha256, extension: "json" },
      );
      if (sent) onClose();
    } catch (error) {
      report(error);
    } finally {
      setBusy(false);
    }
  };

  return (
    <Dialog
      title="Share Glint settings"
      onClose={onClose}
      width="max-w-lg"
      footer={
        <Button variant="primary" disabled={busy || nothing} onClick={() => void send()}>
          {busy ? "Sending…" : "Send"}
        </Button>
      }
    >
      {instances.length === 0 ? (
        <NoInstances />
      ) : (
        <div className="flex flex-col gap-4">
          <InstanceSelect value={id} instances={instances} onChange={setId} />
          {features === null ? (
            <p className="text-muted">Loading…</p>
          ) : features.length === 0 ? (
            <p className="text-muted">
              This instance has no Glint settings yet. Start it once with the Glint mod.
            </p>
          ) : (
            <div className="flex flex-col gap-3">
              <div className="flex gap-2">
                <Button
                  size="sm"
                  variant={everything ? "primary" : "secondary"}
                  onClick={() => setEverything(true)}
                >
                  Everything
                </Button>
                <Button
                  size="sm"
                  variant={everything ? "secondary" : "primary"}
                  onClick={() => setEverything(false)}
                >
                  Pick features
                </Button>
              </div>
              {!everything && (
                <div className="grid max-h-44 grid-cols-2 gap-x-4 gap-y-2 overflow-y-auto rounded-md border border-border bg-bg p-3">
                  {features.map((feature) => (
                    <Check2
                      key={feature}
                      checked={picked.includes(feature)}
                      onChange={() => setPicked(toggle(picked, feature))}
                      label={featureName(feature)}
                    />
                  ))}
                </div>
              )}
              <Check2
                checked={hud}
                onChange={setHud}
                label="Include HUD layout"
                hint="Where each HUD element sits on screen."
              />
            </div>
          )}
          {profiles.length > 0 && (
            <div className="flex flex-col gap-2">
              <h3 className="font-medium">Settings profiles</h3>
              <div className="grid max-h-32 grid-cols-2 gap-x-4 gap-y-2 overflow-y-auto">
                {profiles.map((profile) => (
                  <Check2
                    key={profile.id}
                    checked={sentProfiles.includes(profile.id)}
                    onChange={() => setSentProfiles(toggle(sentProfiles, profile.id))}
                    label={profile.name}
                  />
                ))}
              </div>
            </div>
          )}
          <p className="text-small text-muted">
            Your friend sees what would change before applying anything, and can undo it.
          </p>
        </div>
      )}
    </Dialog>
  );
}
