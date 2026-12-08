// What a share looks like in a chat, and what the person receiving it can do with it.
// Nothing here happens on its own: every card waits for a click, and each dialog says
// what it is about to do first.
import { listen } from "@tauri-apps/api/event";
import { Boxes, Shirt, SlidersHorizontal, Undo2 } from "lucide-react";
import { useEffect, useState, type ReactNode } from "react";
import { useNavigate } from "react-router-dom";
import { expired, type Message } from "../lib/chat";
import { formatBytes, stageLabel } from "../lib/format";
import { ipc, toAppError, type PackProgress } from "../lib/ipc";
import {
  changeLine,
  featureName,
  instanceParts,
  shareIpc,
  type InstanceContents,
  type SettingsPreview,
  type Share,
} from "../lib/share";
import { useChat } from "../stores/chat";
import { useInstances } from "../stores/instances";
import { toast } from "../stores/toasts";
import { CapeFront } from "./ShareDialogs";
import { Button, Dialog, Input } from "./ui";

const report = (error: unknown) => toast.error(toAppError(error).message);

/** Download a share's file and check it against the hash in its message. */
async function fetchShare(share: Share, extension: "zip" | "json" | "png"): Promise<string> {
  const url = await useChat.getState().fileUrl(share.file.path);
  if (!url) throw new Error("That file is gone. Shared files are deleted after 30 days.");
  return shareIpc.fetch(url, share.file.sha256, extension);
}

function Card({
  icon,
  title,
  lines,
  children,
}: {
  icon: ReactNode;
  title: string;
  lines: ReactNode[];
  children?: ReactNode;
}) {
  return (
    <div className="mt-1 flex w-[380px] max-w-full items-start gap-3 rounded-lg border border-border bg-surface p-3">
      <span className="flex h-10 w-10 shrink-0 items-center justify-center rounded-md bg-accent/14 text-accent">
        {icon}
      </span>
      <div className="min-w-0 flex-1">
        <div className="truncate font-semibold">{title}</div>
        {lines.filter(Boolean).map((line, index) => (
          <div key={index} className="text-[13px] text-muted">
            {line}
          </div>
        ))}
        {children && <div className="mt-2 flex flex-wrap items-center gap-2">{children}</div>}
      </div>
    </div>
  );
}

const Expired = () => <span className="text-small text-faint">Expired</span>;

function List({ title, items }: { title: string; items: string[] }) {
  if (items.length === 0) return null;
  return (
    <div>
      <h3 className="pb-1 font-medium">
        {title} <span className="text-faint">{items.length}</span>
      </h3>
      <p className="max-h-28 overflow-y-auto text-[13px] leading-relaxed text-muted">
        {items.join(", ")}
      </p>
    </div>
  );
}

/** Check a shared instance, show exactly what is in it, and install it if asked. */
function InstallInstanceDialog({ share, onClose }: { share: Share & { type: "instance" }; onClose: () => void }) {
  const [token, setToken] = useState<string | null>(null);
  const [contents, setContents] = useState<InstanceContents | null>(null);
  const [failed, setFailed] = useState<string | null>(null);
  const [name, setName] = useState(share.summary.name);
  const [installing, setInstalling] = useState(false);
  const [progress, setProgress] = useState<PackProgress | null>(null);
  const navigate = useNavigate();

  useEffect(() => {
    let live = true;
    let fetched: string | null = null;
    void (async () => {
      try {
        fetched = await fetchShare(share, "zip");
        const inside = await shareIpc.inspectInstance(fetched);
        if (!live) return;
        setToken(fetched);
        setContents(inside);
        if (inside.name.trim()) setName(inside.name);
      } catch (error) {
        if (live) setFailed(toAppError(error).message);
      }
    })();
    return () => {
      live = false;
      // Left unused, the downloaded file has no reason to stay.
      if (fetched) void shareIpc.discard(fetched);
    };
  }, [share]);

  useEffect(() => {
    if (!installing) return;
    const stop = listen<PackProgress>("modpack-progress", (e) => setProgress(e.payload));
    return () => {
      void stop.then((unlisten) => unlisten());
    };
  }, [installing]);

  const install = async () => {
    if (!token || !contents) return;
    setInstalling(true);
    try {
      const result = await shareIpc.installInstance(token, name.trim() || null);
      // Mods only CurseForge has are fetched one by one, as the mod browser would.
      const missed = [
        ...result.failed.map((f) => f.project),
        ...result.manual.map((m) => m.title),
      ];
      for (const mod of contents.curseforge) {
        try {
          const outcome = await ipc.installMod(
            result.instance.id,
            "mods",
            "curseforge",
            // By number only: it is the one thing about the mod the check vouches for.
            mod.project_id,
          );
          if (outcome.failed.length > 0 || outcome.manual.length > 0) missed.push(mod.title);
        } catch {
          missed.push(mod.title);
        }
      }
      await useInstances.getState().load();
      if (missed.length > 0) {
        toast.info(
          `Installed ${result.instance.name}. These need adding by hand: ${missed.join(", ")}.`,
        );
      } else {
        toast.success(`Installed ${result.instance.name}.`, "complete");
      }
      onClose();
      navigate(`/instances/${encodeURIComponent(result.instance.id)}`);
    } catch (error) {
      report(error);
      setInstalling(false);
    }
  };

  const settings = contents
    ? [
        contents.config_files > 0 && `${contents.config_files} mod config files`,
        contents.options && "keybinds and video settings",
        contents.glint && "Glint settings and HUD layout",
      ].filter(Boolean)
    : [];

  return (
    <Dialog
      title="Install shared instance"
      onClose={installing ? () => {} : onClose}
      width="max-w-xl"
      footerNote={
        installing && progress
          ? `${stageLabel(progress.stage)} ${progress.done} / ${progress.total}`
          : undefined
      }
      footer={
        <>
          <Button disabled={installing} onClick={onClose}>
            Cancel
          </Button>
          <Button
            variant="primary"
            disabled={!contents || installing}
            onClick={() => void install()}
          >
            {installing ? "Installing…" : "Install as a new instance"}
          </Button>
        </>
      }
    >
      {failed ? (
        <p className="text-danger">{failed}</p>
      ) : !contents ? (
        <p className="text-muted">Downloading and checking the file…</p>
      ) : (
        <div className="flex flex-col gap-4">
          <p className="text-muted">
            Minecraft {contents.mc_version} with Fabric {contents.loader_version}. Glint checked
            the file: it holds no programs, and every mod is downloaded from Modrinth and checked
            against its hash
            {contents.download_size > 0 && ` (${formatBytes(contents.download_size)} to download)`}.
            Nothing of yours is changed; this makes a new instance.
          </p>
          <label className="flex flex-col gap-1.5">
            <span className="text-small text-muted">Name</span>
            <Input value={name} maxLength={60} onChange={(e) => setName(e.target.value)} />
          </label>
          <List title="Mods, by file name" items={contents.mods} />
          <List
            title="Mods from CurseForge (newest build for this version)"
            items={contents.curseforge.map(
              (mod) => `project ${mod.project_id} (sent as "${mod.title}")`,
            )}
          />
          <List title="Resource packs" items={contents.resource_packs} />
          <List title="Shader packs" items={contents.shaders} />
          <div>
            <h3 className="pb-1 font-medium">Settings</h3>
            <p className="text-[13px] text-muted">
              {settings.length > 0 ? settings.join(", ") : "None. The instance starts on defaults."}
            </p>
          </div>
          {contents.left_out.length > 0 && (
            <p className="text-[13px] text-warning">
              Not included (not on Modrinth or CurseForge): {contents.left_out.join(", ")}.
            </p>
          )}
        </div>
      )}
    </Dialog>
  );
}

/** Where a set of shared settings was applied, so the card can offer to undo it. */
interface AppliedTo {
  instance: string;
  name: string;
  backup: string;
}

const appliedKey = (message: string) => `glint-share-applied:${message}`;

function readApplied(message: string): AppliedTo | null {
  try {
    return JSON.parse(localStorage.getItem(appliedKey(message)) ?? "null");
  } catch {
    return null;
  }
}

function writeApplied(message: string, applied: AppliedTo | null) {
  try {
    if (applied) localStorage.setItem(appliedKey(message), JSON.stringify(applied));
    else localStorage.removeItem(appliedKey(message));
  } catch {
    // Undo is then offered for this run only.
  }
}

/** Pick an instance, see what the shared settings would change in it, then apply. */
function ApplySettingsDialog({
  share,
  onApplied,
  onClose,
}: {
  share: Share & { type: "settings" };
  onApplied: (applied: AppliedTo) => void;
  onClose: () => void;
}) {
  const instances = useInstances((s) => s.instances);
  const runs = useInstances((s) => s.runs);
  const [token, setToken] = useState<string | null>(null);
  const [failed, setFailed] = useState<string | null>(null);
  const [id, setId] = useState(
    [...instances].sort((a, b) => (b.last_played ?? 0) - (a.last_played ?? 0))[0]?.id ?? "",
  );
  const [preview, setPreview] = useState<SettingsPreview | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    let live = true;
    let fetched: string | null = null;
    fetchShare(share, "json")
      .then((got) => {
        fetched = got;
        if (live) setToken(got);
      })
      .catch((error) => live && setFailed(toAppError(error).message));
    return () => {
      live = false;
      if (fetched) void shareIpc.discard(fetched);
    };
  }, [share]);

  useEffect(() => {
    if (!token || !id) return;
    let live = true;
    setPreview(null);
    shareIpc
      .glintPreview(id, token)
      .then((result) => live && setPreview(result))
      .catch((error) => live && setFailed(toAppError(error).message));
    return () => {
      live = false;
    };
  }, [token, id]);

  const running = Boolean(runs[id]);
  const nothing = preview && preview.changes.length === 0 && preview.profiles.length === 0;
  const apply = async () => {
    const instance = instances.find((i) => i.id === id);
    if (!token || !instance) return;
    setBusy(true);
    try {
      const applied = await shareIpc.glintApply(id, token);
      toast.success(`Applied to ${instance.name}.`);
      onApplied({ instance: id, name: instance.name, backup: applied.backup });
      onClose();
    } catch (error) {
      report(error);
      setBusy(false);
    }
  };

  return (
    <Dialog
      title="Apply Glint settings"
      onClose={onClose}
      width="max-w-lg"
      footer={
        <>
          <Button onClick={onClose}>Cancel</Button>
          <Button
            variant="primary"
            disabled={!preview || busy || running || Boolean(nothing)}
            onClick={() => void apply()}
          >
            Apply
          </Button>
        </>
      }
    >
      {failed ? (
        <p className="text-danger">{failed}</p>
      ) : instances.length === 0 ? (
        <p className="text-muted">You have no instances to apply them to yet.</p>
      ) : (
        <div className="flex flex-col gap-4">
          <label className="flex flex-col gap-1.5">
            <span className="text-small text-muted">Apply to</span>
            <select
              value={id}
              onChange={(e) => setId(e.target.value)}
              className="h-9 w-full rounded-md border border-border bg-bg px-3 text-text focus:border-accent focus:outline-none"
            >
              {instances.map((instance) => (
                <option key={instance.id} value={instance.id}>
                  {instance.name} · Minecraft {instance.mc_version}
                </option>
              ))}
            </select>
          </label>
          {running && (
            <p className="text-warning">
              This instance is running. Close the game first: it saves its own settings over
              these when it exits.
            </p>
          )}
          {!preview ? (
            <p className="text-muted">Working out what would change…</p>
          ) : nothing ? (
            <p className="text-muted">Nothing would change: this instance already matches.</p>
          ) : (
            <div className="flex flex-col gap-3">
              {preview.changes.length > 0 && (
                <div>
                  <h3 className="pb-1 font-medium">
                    What will change <span className="text-faint">{preview.changes.length}</span>
                  </h3>
                  <ul className="flex max-h-56 flex-col gap-1 overflow-y-auto text-[13px]">
                    {preview.changes.map((change) => (
                      <li key={change.feature} className="flex justify-between gap-4">
                        <span className="truncate">{featureName(change.feature)}</span>
                        <span className="shrink-0 text-muted">{changeLine(change)}</span>
                      </li>
                    ))}
                  </ul>
                </div>
              )}
              {preview.unchanged > 0 && (
                <p className="text-[13px] text-muted">
                  {preview.unchanged} more already match and stay as they are.
                </p>
              )}
              {preview.profiles.length > 0 && (
                <p className="text-[13px] text-muted">
                  Adds {preview.profiles.length === 1 ? "the settings profile" : "settings profiles"}{" "}
                  {preview.profiles.join(", ")} to your Profiles page.
                </p>
              )}
              <p className="text-small text-muted">
                A copy of the current settings is kept. Undo from the card puts them back.
              </p>
            </div>
          )}
        </div>
      )}
    </Dialog>
  );
}

function SettingsCard({ message, share, mine }: { message: Message; share: Share & { type: "settings" }; mine: boolean }) {
  const [open, setOpen] = useState(false);
  const [applied, setApplied] = useState<AppliedTo | null>(() => readApplied(message.id));
  const [busy, setBusy] = useState(false);
  const gone = expired(message);

  const remember = (next: AppliedTo | null) => {
    writeApplied(message.id, next);
    setApplied(next);
  };
  const undo = () => {
    if (!applied) return;
    setBusy(true);
    shareIpc
      .glintUndo(applied.instance, applied.backup)
      .then(() => {
        toast.success(`Put ${applied.name}'s settings back.`);
        remember(null);
      })
      .catch(report)
      .finally(() => setBusy(false));
  };

  const what = [
    share.features.length > 0 &&
      (share.features.length <= 3
        ? share.features.map(featureName).join(", ")
        : `${share.features.length} features`),
    share.hud && share.features.length > 0 && "HUD layout",
    share.profiles.length > 0 &&
      `${share.profiles.length} ${share.profiles.length === 1 ? "profile" : "profiles"}`,
  ]
    .filter(Boolean)
    .join(" · ");

  return (
    <Card
      icon={<SlidersHorizontal size={20} />}
      title="Glint settings"
      lines={[`From ${share.from}`, what]}
    >
      {applied ? (
        <>
          <span className="text-small text-muted">Applied to {applied.name}</span>
          <Button size="sm" disabled={busy} icon={<Undo2 size={14} />} onClick={undo}>
            Undo
          </Button>
        </>
      ) : gone ? (
        <Expired />
      ) : (
        !mine && (
          <Button size="sm" variant="primary" onClick={() => setOpen(true)}>
            See changes…
          </Button>
        )
      )}
      {open && (
        <ApplySettingsDialog share={share} onApplied={remember} onClose={() => setOpen(false)} />
      )}
    </Card>
  );
}

function CapeCard({ message, share, mine }: { message: Message; share: Share & { type: "cape" }; mine: boolean }) {
  const [url, setUrl] = useState<string | null>(null);
  const [state, setState] = useState<"idle" | "adding" | "added">("idle");
  const gone = expired(message);

  useEffect(() => {
    if (gone) return;
    let live = true;
    void useChat
      .getState()
      .fileUrl(share.file.path)
      .then((link) => live && setUrl(link));
    return () => {
      live = false;
    };
  }, [share.file.path, gone]);

  const add = async () => {
    setState("adding");
    try {
      const token = await fetchShare(share, "png");
      await shareIpc.addCape(token, share.name, share.frame_ms);
      toast.success(`Added ${share.name} to your capes. Put it on from the Cosmetics page.`);
      setState("added");
    } catch (error) {
      report(error);
      setState("idle");
    }
  };

  return (
    <Card
      icon={url ? <CapeFront url={url} frames={share.frames} scale={2} /> : <Shirt size={20} />}
      title={share.name}
      lines={[share.frames > 1 ? "Animated cape" : "Cape"]}
    >
      {gone ? (
        <Expired />
      ) : state === "added" ? (
        <span className="text-small text-muted">Added to your capes</span>
      ) : (
        !mine && (
          <Button size="sm" variant="primary" disabled={state === "adding"} onClick={() => void add()}>
            {state === "adding" ? "Adding…" : "Add to my capes"}
          </Button>
        )
      )}
    </Card>
  );
}

function InstanceCard({ message, share, mine }: { message: Message; share: Share & { type: "instance" }; mine: boolean }) {
  const [open, setOpen] = useState(false);
  const { summary } = share;
  const skipped = summary.left_out.length + summary.packs_left_out.length;
  return (
    <Card
      icon={<Boxes size={20} />}
      title={summary.name}
      lines={[
        `Minecraft ${summary.mc_version} · Fabric`,
        instanceParts(summary),
        skipped > 0 && `${skipped} not included`,
      ]}
    >
      {expired(message) ? (
        <Expired />
      ) : (
        <Button size="sm" variant={mine ? "secondary" : "primary"} onClick={() => setOpen(true)}>
          {mine ? "See what was sent…" : "See what's inside…"}
        </Button>
      )}
      {open && <InstallInstanceDialog share={share} onClose={() => setOpen(false)} />}
    </Card>
  );
}

/** The card for a message that shares something. */
export function ShareCard({ message, mine }: { message: Message; mine: boolean }) {
  const share = message.share;
  if (!share) return null;
  switch (share.type) {
    case "instance":
      return <InstanceCard message={message} share={share} mine={mine} />;
    case "cape":
      return <CapeCard message={message} share={share} mine={mine} />;
    case "settings":
      return <SettingsCard message={message} share={share} mine={mine} />;
    default:
      // A kind of share from a newer Glint: the message's own line says what it is.
      return <p className="selectable break-words whitespace-pre-wrap">{message.body}</p>;
  }
}
