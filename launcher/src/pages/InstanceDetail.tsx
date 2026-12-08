import { open as openFileDialog } from "@tauri-apps/plugin-dialog";
import { ArrowLeft, Copy, FolderOpen, Save, Settings2, Trash2, Upload } from "lucide-react";
import { useEffect, useState } from "react";
import { Navigate, useNavigate, useParams, useSearchParams } from "react-router-dom";
import { ExportDialog } from "../components/ExportDialog";
import { CopySettingsDialog } from "../components/CopySettings";
import { SaveProfileDialog } from "../components/ProfileDialogs";
import { InstanceContent } from "../components/InstanceContent";
import { InstanceScreenshots } from "../components/InstanceScreenshots";
import { InstanceServers } from "../components/InstanceServers";
import { InstanceWorlds } from "../components/InstanceWorlds";
import { LogView } from "../components/LogView";
import { MemorySlider } from "../components/MemorySlider";
import { PlayButton, RunStatus } from "../components/PlayButton";
import { Button, Dialog, Field, Input, Select } from "../components/ui";
import { cx } from "../lib/format";
import { ipc, toAppError, type GcPreset, type Instance } from "../lib/ipc";
import { recommendedLoader, useGameVersions, useLoaderVersions } from "../lib/useVersions";
import { useMods, useResourcePacks, useShaders } from "../stores/content";
import { useInstances } from "../stores/instances";
import { useProfiles } from "../stores/profiles";
import { useSystem } from "../stores/system";
import { toast } from "../stores/toasts";

const TABS = [
  { id: "log", label: "Log" },
  { id: "mods", label: "Mods" },
  { id: "resourcepacks", label: "Resource packs" },
  { id: "shaderpacks", label: "Shaders" },
  { id: "worlds", label: "Worlds" },
  { id: "servers", label: "Servers" },
  { id: "screenshots", label: "Screenshots" },
  { id: "settings", label: "Settings" },
] as const;
type Tab = (typeof TABS)[number]["id"];

const GC_HINTS: Record<GcPreset, string> = {
  g1: "Tuned for short, steady pauses. The safe choice for almost every setup.",
  zgc: "Near-zero pauses at the cost of some CPU and memory. Worth trying with 8 GB or more allocated and a CPU with cores to spare. Needs Java 21 or newer.",
};

export function InstanceDetail() {
  const { id = "" } = useParams();
  const navigate = useNavigate();
  const instance = useInstances((s) => s.instances.find((i) => i.id === id));
  const loaded = useInstances((s) => s.loaded);
  const movedTo = useInstances((s) => s.moved[id]);
  const run = useInstances((s) => s.runs[id]);
  const offlineLaunch = useSystem((s) => s.info?.offline_launch ?? false);
  const { play, remove, duplicate } = useInstances.getState();
  // The tab lives in the URL so other pages can link straight to one.
  const [params, setParams] = useSearchParams();
  const tab: Tab = TABS.find((t) => t.id === params.get("tab"))?.id ?? "log";
  const setTab = (next: Tab) => setParams(next === "log" ? {} : { tab: next }, { replace: true });
  const [confirmingDelete, setConfirmingDelete] = useState(false);
  const [copyingSettings, setCopyingSettings] = useState(false);
  const [savingProfile, setSavingProfile] = useState(false);
  const [exporting, setExporting] = useState(false);
  const hasOthers = useInstances((s) => s.instances.length > 1);
  const hasProfiles = useProfiles((s) => s.profiles.length > 0);
  const hasSources = hasOthers || hasProfiles;
  useEffect(() => {
    // For whether there is anything to apply; the dialogs load the list again.
    void useProfiles
      .getState()
      .load()
      .catch(() => {});
  }, []);

  if (!instance && movedTo) {
    // Renamed: its folder, and so its id, changed under this page.
    return <Navigate to={`/instances/${movedTo}?${params}`} replace />;
  }
  if (!instance) {
    // Deleted, or a stale link.
    return loaded ? <Navigate to="/instances" replace /> : null;
  }

  const guard = (action: () => Promise<unknown>) => () =>
    void action().catch((e) => toast.error(toAppError(e).message));

  return (
    <div className="flex h-full flex-col">
      <header className="flex shrink-0 flex-col gap-4 px-8 pt-5 pb-4">
        <div className="flex items-center gap-3">
          <Button
            variant="ghost"
            aria-label="Back to instances"
            onClick={() => navigate("/instances")}
            icon={<ArrowLeft size={18} />}
          />
          <div className="min-w-0 flex-1">
            <h1 className="font-display truncate text-[22px]">{instance.name}</h1>
            <p className="text-small text-muted">
              Minecraft {instance.mc_version} with Fabric Loader {instance.loader_version}
            </p>
          </div>
          <Button
            variant="ghost"
            title="Open this instance's root folder, where the game keeps everything"
            onClick={guard(() => ipc.openInstanceFolder(instance.id))}
            icon={<FolderOpen size={16} />}
          >
            Instance folder
          </Button>
          {offlineLaunch && !run && (
            <Button
              title="Development builds only: start without signing in"
              onClick={() => play(instance.id, true)}
            >
              Play offline
            </Button>
          )}
          <PlayButton id={instance.id} className="min-w-24" />
        </div>
        {run && (
          <div className="max-w-md">
            <RunStatus run={run} />
          </div>
        )}
        <div className="flex gap-1 border-b border-border" role="tablist">
          {TABS.map((t) => (
            <button
              key={t.id}
              type="button"
              role="tab"
              aria-selected={tab === t.id}
              onClick={() => setTab(t.id)}
              className={cx(
                "-mb-px border-b-2 px-3 pb-2.5 font-medium transition-colors",
                tab === t.id
                  ? "border-accent text-text"
                  : "border-transparent text-muted hover:text-text",
              )}
            >
              {t.label}
            </button>
          ))}
        </div>
      </header>

      <div className="min-h-0 flex-1 px-8 pb-6">
        {tab === "log" ? (
          <LogView id={instance.id} />
        ) : tab === "mods" || tab === "resourcepacks" || tab === "shaderpacks" ? (
          <InstanceContent
            key={`${instance.id}/${tab}`}
            kind={tab}
            instance={instance}
            running={!!run}
          />
        ) : tab === "worlds" ? (
          <InstanceWorlds key={instance.id} instance={instance} running={!!run} />
        ) : tab === "servers" ? (
          <InstanceServers key={instance.id} instance={instance} running={!!run} />
        ) : tab === "screenshots" ? (
          <InstanceScreenshots key={instance.id} instance={instance} />
        ) : (
          <div className="h-full overflow-y-auto pr-2">
            {/* Keyed so switching instances resets the form. */}
            <SettingsForm key={instance.id} instance={instance} />
            <section className="mt-8 flex max-w-xl flex-wrap items-center gap-2 border-t border-border pt-5">
              <Button
                disabled={!!run}
                onClick={guard(async () => {
                  const copy = await duplicate(instance.id);
                  navigate(`/instances/${copy.id}`);
                })}
                icon={<Copy size={15} />}
              >
                Duplicate
              </Button>
              <Button
                disabled={!!run || !hasSources}
                title={
                  hasSources
                    ? "Bring in keybinds, game settings and Glint config from a saved profile or another instance"
                    : "There's no saved profile or other instance to apply settings from"
                }
                onClick={() => setCopyingSettings(true)}
                icon={<Settings2 size={15} />}
              >
                Apply settings…
              </Button>
              <Button
                disabled={!!run}
                title="Save this instance's keybinds, game settings and Glint config as a profile any instance can use"
                onClick={() => setSavingProfile(true)}
                icon={<Save size={15} />}
              >
                Save as profile…
              </Button>
              <Button
                title="Save this instance as a pack file that Glint and other launchers can import"
                onClick={() => setExporting(true)}
                icon={<Upload size={15} />}
              >
                Export…
              </Button>
              <Button
                variant="danger"
                disabled={!!run}
                onClick={() => setConfirmingDelete(true)}
                icon={<Trash2 size={15} />}
              >
                Delete
              </Button>
            </section>
          </div>
        )}
      </div>

      {exporting && (
        <ExportDialog instance={instance} running={!!run} onClose={() => setExporting(false)} />
      )}
      {savingProfile && (
        <SaveProfileDialog instanceId={instance.id} onClose={() => setSavingProfile(false)} />
      )}
      {copyingSettings && (
        <CopySettingsDialog instance={instance} onClose={() => setCopyingSettings(false)} />
      )}

      {confirmingDelete && (
        <Dialog
          title={`Delete ${instance.name}?`}
          onClose={() => setConfirmingDelete(false)}
          footer={
            <>
              <Button variant="ghost" onClick={() => setConfirmingDelete(false)}>
                Keep it
              </Button>
              <Button
                className="bg-danger font-semibold text-on-accent hover:bg-danger/85"
                onClick={guard(async () => {
                  await remove(instance.id);
                  navigate("/instances");
                })}
              >
                Delete instance
              </Button>
            </>
          }
        >
          <p className="text-muted">
            This permanently deletes the instance's worlds, mods, screenshots and settings. It can't
            be undone.
          </p>
        </Dialog>
      )}
    </div>
  );
}

function SettingsForm({ instance }: { instance: Instance }) {
  const limits = useSystem((s) => s.info?.memory);
  const update = useInstances((s) => s.update);
  const [draft, setDraft] = useState(instance);
  const [saving, setSaving] = useState(false);

  // Snapshots stay listed if this instance already uses one.
  const versions = useGameVersions(/-|w/.test(instance.mc_version));
  const { loaders } = useLoaderVersions(draft.mc_version);

  // A different Minecraft version has its own loader list: move to its recommended
  // loader if the current one isn't available there.
  useEffect(() => {
    if (!loaders || loaders.some((l) => l.version === draft.loader_version)) return;
    const loader = recommendedLoader(loaders);
    if (loader) setDraft((d) => ({ ...d, loader_version: loader }));
  }, [loaders, draft.loader_version]);

  const set = <K extends keyof Instance>(key: K, value: Instance[K]) =>
    setDraft((d) => ({ ...d, [key]: value }));
  const dirty = JSON.stringify(draft) !== JSON.stringify(instance);
  const valid = draft.name.trim() !== "";

  const save = async () => {
    setSaving(true);
    try {
      const saved = await update({ ...draft, name: draft.name.trim() });
      setDraft(saved);
      if (saved.mc_version === instance.mc_version) {
        toast.success("Settings saved");
      } else {
        // What is installed was chosen for the old version: have each tab ask again.
        for (const store of [useMods, useResourcePacks, useShaders]) {
          store.getState().forgetCheck(instance.id);
          store.getState().forgetCheck(saved.id);
        }
        toast.success(
          `Now on Minecraft ${saved.mc_version}. Open Mods and choose "Switch to ${saved.mc_version}" to move the mods to their builds for it.`,
        );
      }
    } catch (e) {
      toast.error(toAppError(e).message);
    } finally {
      setSaving(false);
    }
  };

  const browseJava = async () => {
    const picked = await openFileDialog({
      title: "Choose a Java executable",
      multiple: false,
      filters: [{ name: "Java", extensions: ["exe"] }],
    });
    if (typeof picked === "string") set("java_path", picked);
  };

  const dimension = (key: "width" | "height") => (
    <Input
      inputMode="numeric"
      placeholder={key === "width" ? "Width" : "Height"}
      aria-label={key === "width" ? "Window width" : "Window height"}
      value={draft[key] ?? ""}
      onChange={(e) => {
        const n = Number.parseInt(e.target.value.replace(/\D/g, ""), 10);
        set(key, Number.isNaN(n) ? null : Math.min(n, 16384));
      }}
    />
  );

  return (
    <form
      className="flex max-w-xl flex-col gap-5"
      onSubmit={(e) => {
        e.preventDefault();
        if (dirty && valid) void save();
      }}
    >
      <Field label="Name">
        {(id) => (
          <Input
            id={id}
            value={draft.name}
            maxLength={60}
            onChange={(e) => set("name", e.target.value)}
          />
        )}
      </Field>

      <div className="grid grid-cols-2 gap-3">
        <Field label="Minecraft version">
          {(id) => (
            <Select
              id={id}
              value={draft.mc_version}
              onChange={(e) => set("mc_version", e.target.value)}
            >
              {/* Keeps the current value selectable while the list loads. */}
              {!versions.data?.versions.some((v) => v.id === draft.mc_version) && (
                <option value={draft.mc_version}>{draft.mc_version}</option>
              )}
              {versions.data?.versions.map((v) => (
                <option key={v.id} value={v.id}>
                  {v.id}
                </option>
              ))}
            </Select>
          )}
        </Field>
        <Field label="Fabric Loader">
          {(id) => (
            <Select
              id={id}
              value={draft.loader_version}
              onChange={(e) => set("loader_version", e.target.value)}
            >
              {!loaders?.some((l) => l.version === draft.loader_version) && (
                <option value={draft.loader_version}>{draft.loader_version}</option>
              )}
              {loaders?.map((l) => (
                <option key={l.version} value={l.version}>
                  {l.version}
                  {l.stable ? "" : " (unstable)"}
                </option>
              ))}
            </Select>
          )}
        </Field>
      </div>

      {limits && (
        <Field label="Memory">
          {(id) => (
            <MemorySlider
              id={id}
              value={draft.memory_mb}
              limits={limits}
              onChange={(mb) => set("memory_mb", mb)}
            />
          )}
        </Field>
      )}

      <label className="flex items-start gap-2.5">
        <input
          type="checkbox"
          checked={draft.glint_mod}
          onChange={(e) => set("glint_mod", e.target.checked)}
          className="mt-1 accent-accent"
        />
        <span className="flex flex-col gap-0.5">
          <span className="text-small font-medium">Include the Glint client mod</span>
          <span className="text-small leading-snug text-muted">
            {draft.glint_mod
              ? "Glint's HUD, menu and capes in the game. Kept up to date each time you play, along with Fabric API, which it needs."
              : "This instance runs without Glint's HUD, menu and capes. The mod is taken out the next time you play."}
          </span>
        </span>
      </label>

      <Field label="Garbage collector" hint={GC_HINTS[draft.gc]}>
        {(id) => (
          <Select id={id} value={draft.gc} onChange={(e) => set("gc", e.target.value as GcPreset)}>
            <option value="g1">G1 (recommended)</option>
            <option value="zgc">ZGC</option>
          </Select>
        )}
      </Field>

      <Field
        label="Extra JVM arguments"
        hint="Added after Glint's own flags, so anything here overrides them. Leave empty unless you know you need it."
      >
        {(id) => (
          <Input
            id={id}
            className="font-mono text-[13px]"
            placeholder="-Dexample=true"
            value={draft.jvm_args}
            onChange={(e) => set("jvm_args", e.target.value)}
          />
        )}
      </Field>

      <Field
        label="Java"
        hint="Leave empty and Glint downloads the Java version this Minecraft version needs."
      >
        {(id) => (
          <div className="flex gap-2">
            <Input
              id={id}
              placeholder="Managed by Glint"
              value={draft.java_path ?? ""}
              onChange={(e) => set("java_path", e.target.value || null)}
            />
            <Button onClick={() => void browseJava()}>Browse</Button>
          </div>
        )}
      </Field>

      <Field label="Window size" hint="Leave empty to use the game's default.">
        {() => (
          <div className="flex max-w-60 items-center gap-2">
            {dimension("width")}
            <span className="text-faint">×</span>
            {dimension("height")}
          </div>
        )}
      </Field>

      <div className="flex items-center gap-2">
        <Button type="submit" variant="primary" disabled={!dirty || !valid || saving}>
          {saving ? "Saving…" : "Save changes"}
        </Button>
        {dirty && (
          <Button variant="ghost" onClick={() => setDraft(instance)}>
            Discard
          </Button>
        )}
      </div>
    </form>
  );
}
