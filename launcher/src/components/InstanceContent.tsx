import { open as openFileDialog } from "@tauri-apps/plugin-dialog";
import { ArrowUpCircle, FilePlus2, Loader2, Plus, RefreshCw, Search, Trash2 } from "lucide-react";
import { useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";
import { CONTENT, type ContentKind } from "../lib/content";
import { cx } from "../lib/format";
import type { InstalledMod, Instance, ModUpdate } from "../lib/ipc";
import { busyKey, contentStore, isProject, missingPresetMods, useMods } from "../stores/content";
import { toast } from "../stores/toasts";
import { useGlintModMissing } from "../lib/glintMod";
import { ModIcon } from "./ModIcon";
import { OpenFolderButton } from "./OpenFolderButton";
import { Button, Dialog, EmptyState, Input } from "./ui";

const SOURCE_LABEL = { modrinth: "Modrinth", curseforge: "CurseForge" } as const;

function Toggle({
  checked,
  disabled,
  label,
  onChange,
}: {
  checked: boolean;
  disabled: boolean;
  label: string;
  onChange: (checked: boolean) => void;
}) {
  return (
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      aria-label={label}
      title={label}
      disabled={disabled}
      onClick={() => onChange(!checked)}
      className={cx(
        "relative h-5 w-9 shrink-0 rounded-full transition-colors disabled:opacity-45",
        checked ? "bg-accent" : "bg-border",
      )}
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

function ItemRow({
  kind,
  instanceId,
  item,
  update,
  noBuildFor,
  locked,
  onRemove,
}: {
  kind: ContentKind;
  instanceId: string;
  item: InstalledMod;
  update: ModUpdate | undefined;
  /** The instance's Minecraft version, when this item isn't for it and has no build that is. */
  noBuildFor: string | null;
  /** The game is running, so files can't be changed. */
  locked: boolean;
  onRemove: (item: InstalledMod) => void;
}) {
  const copy = CONTENT[kind];
  const useStore = contentStore(kind);
  const busy = useStore((s) => s.busy[busyKey(instanceId, item.filename)]) ?? false;
  const { setEnabled, update: applyUpdate } = useStore.getState();
  const blocked = busy || locked;

  return (
    <li
      className={cx(
        "flex items-center gap-3 rounded-lg border border-border bg-surface px-3 py-2.5",
        !item.enabled && "opacity-60",
      )}
    >
      <ModIcon url={item.icon_url} kind={kind} size={36} />
      <div className="min-w-0 flex-1">
        <div className="truncate font-medium">{item.title}</div>
        <div className="truncate text-small text-faint">
          {[
            item.version_name || item.filename,
            item.source ? SOURCE_LABEL[item.source] : "Added by hand",
            !item.enabled && copy.offWord,
            noBuildFor && `not for Minecraft ${noBuildFor}`,
          ]
            .filter(Boolean)
            .join(", ")}
        </div>
      </div>
      {update && (
        <Button
          size="sm"
          disabled={blocked}
          title={
            update.for_version
              ? `Switch to ${update.new_version}, the build for this instance's Minecraft version`
              : `Update to ${update.new_version}`
          }
          onClick={() => void applyUpdate(instanceId, item.filename)}
          icon={
            busy ? (
              <Loader2 size={14} className="animate-spin" />
            ) : (
              <ArrowUpCircle size={14} className="text-accent" />
            )
          }
        >
          {update.for_version ? "Switch" : "Update"}
        </Button>
      )}
      <Toggle
        checked={item.enabled}
        disabled={blocked}
        label={copy.toggleLabel(item.title, item.enabled)}
        onChange={(enabled) => void setEnabled(instanceId, item.filename, enabled)}
      />
      <Button
        size="sm"
        variant="ghost"
        disabled={blocked}
        aria-label={`Remove ${item.title}`}
        title={`Remove ${item.title}`}
        onClick={() => onRemove(item)}
        icon={<Trash2 size={15} />}
      />
    </li>
  );
}

/** Says so when the instance's Minecraft version has no Glint mod build. */
function GlintModNotice({ mcVersion }: { mcVersion: string }) {
  const missing = useGlintModMissing(mcVersion);
  if (!missing) return null;
  return (
    <p className="shrink-0 rounded-lg border border-border bg-surface px-4 py-3 text-small text-muted">
      {missing} This instance still plays; it just doesn't have Glint's HUD or capes in the game.
    </p>
  );
}

/** Whether an installed item matches what was typed: every word, in its name, file name or version. */
function matchesFilter(item: InstalledMod, filter: string): boolean {
  const haystack = `${item.title} ${item.filename} ${item.version_name}`.toLowerCase();
  return filter
    .toLowerCase()
    .split(/\s+/)
    .every((word) => haystack.includes(word));
}

/** Whether a mod in the list is Mod Menu, which Glint's in-game menu uses to find other mods' settings. */
function isModMenu(mod: InstalledMod): boolean {
  return isProject(mod, "modrinth", "modmenu") || /^modmenu[-_]/i.test(mod.filename);
}

/** Remembers that the offer to add Mod Menu was turned down, so it isn't made again. */
const MOD_MENU_DISMISSED_KEY = "glint.modMenuOffer.dismissed";

/**
 * Offers to add Mod Menu, which lets Glint's in-game menu open other mods' settings
 * screens. It is only an offer: "No thanks" puts it away for good.
 */
function ModMenuOffer({ instance, mods }: { instance: Instance; mods: InstalledMod[] }) {
  const id = instance.id;
  const installing = useMods((s) => s.busy[busyKey(id, "modrinth/modmenu")]) ?? false;
  const [dismissed, setDismissed] = useState(() => localStorage.getItem(MOD_MENU_DISMISSED_KEY) === "1");

  // Nothing to configure until there are other mods, and nothing to offer once it is there.
  if (dismissed || mods.length === 0 || mods.some(isModMenu)) return null;

  const dismiss = () => {
    localStorage.setItem(MOD_MENU_DISMISSED_KEY, "1");
    setDismissed(true);
  };

  return (
    <div className="flex shrink-0 items-center justify-between gap-4 rounded-lg border border-border bg-surface px-4 py-3">
      <span className="text-muted">
        Want to change your other mods' settings from Glint's in-game menu? That needs the Mod Menu
        mod, which Glint can add to this instance.
      </span>
      <div className="flex shrink-0 items-center gap-2">
        <Button variant="ghost" disabled={installing} onClick={dismiss}>
          No thanks
        </Button>
        <Button
          variant="primary"
          disabled={installing}
          onClick={() => void useMods.getState().install(id, "modrinth", "modmenu", "Mod Menu")}
          icon={installing ? <Loader2 size={15} className="animate-spin" /> : undefined}
        >
          {installing ? "Installing" : "Install Mod Menu"}
        </Button>
      </div>
    </div>
  );
}

/** Whether a mod in the list is Iris, the mod that loads shader packs. */
function isIris(mod: InstalledMod): boolean {
  return isProject(mod, "modrinth", "iris") || /^iris[-_]/i.test(mod.filename);
}

/** Shader packs do nothing without Iris: says so, and offers to put it right. */
function IrisNotice({ instance, locked }: { instance: Instance; locked: boolean }) {
  const id = instance.id;
  const mods = useMods((s) => s.installed[id]);
  const installing = useMods((s) => s.busy[busyKey(id, "modrinth/iris")]) ?? false;
  const { load, install, setEnabled } = useMods.getState();
  useEffect(() => {
    void load(id).catch(() => {});
  }, [id, load]);

  // Unknown until the mods are listed; nothing to say if Iris is there and on.
  if (!mods) return null;
  const iris = mods.find(isIris);
  if (iris?.enabled) return null;

  return (
    <div className="flex shrink-0 items-center justify-between gap-4 rounded-lg border border-warning/40 bg-warning/8 px-4 py-3">
      <span className="text-muted">
        {iris
          ? "Shaders need the Iris mod, which is installed in this instance but disabled."
          : `Shaders need the Iris mod, which isn't installed in this instance. Glint can add it, along with the Sodium mod it depends on, for Minecraft ${instance.mc_version}.`}
      </span>
      {iris ? (
        <Button disabled={locked} onClick={() => void setEnabled(id, iris.filename, true)}>
          Enable Iris
        </Button>
      ) : (
        <Button
          variant="primary"
          disabled={installing}
          onClick={() => void install(id, "modrinth", "iris", "Iris Shaders")}
          icon={installing ? <Loader2 size={15} className="animate-spin" /> : undefined}
        >
          {installing ? "Installing" : "Install Iris"}
        </Button>
      )}
    </div>
  );
}

/** The mods, resource packs or shader packs installed in an instance, with toggles and updates. */
export function InstanceContent({
  kind,
  instance,
  running,
}: {
  kind: ContentKind;
  instance: Instance;
  running: boolean;
}) {
  const copy = CONTENT[kind];
  const useStore = contentStore(kind);
  const navigate = useNavigate();
  const id = instance.id;
  const items = useStore((s) => s.installed[id]);
  const updates = useStore((s) => s.updates[id]) ?? [];
  const noBuild = useStore((s) => s.noBuild[id]) ?? [];
  const installingPreset = useStore((s) => s.installingPreset[id]) ?? false;
  const checking = useStore((s) => s.checkingUpdates[id]) ?? false;
  const { load, checkUpdates, updateAll, installPreset, remove, addFiles, setEnabled } =
    useStore.getState();
  const [removing, setRemoving] = useState<InstalledMod | null>(null);
  // Narrows the installed list as you type. Mods only: the other lists are short.
  const [filter, setFilter] = useState("");
  // Which of the installed mods to list: all of them, or only those switched on or off.
  const [show, setShow] = useState<"all" | "enabled" | "disabled">("all");

  useEffect(() => {
    void load(id)
      // A quiet check on open, so update buttons appear without being asked for.
      .then(() => checkUpdates(id, true))
      .catch((e) => toast.error(String(e?.message ?? e)));
  }, [id, load, checkUpdates]);

  const browse = () => navigate(`${copy.route}?instance=${id}`);
  const addButton = (
    <Button variant="primary" onClick={browse} icon={<Plus size={16} />}>
      Add {copy.plural}
    </Button>
  );
  const pickFiles = async () => {
    const picked = await openFileDialog({
      title: `Choose ${copy.noun} files to add`,
      multiple: true,
      filters: [{ name: copy.title, extensions: ["zip"] }],
    });
    if (picked && picked.length > 0) await addFiles(id, picked);
  };
  // Shader packs are often downloaded by hand, so those can be added from a file too.
  const addFromFileButton = kind === "shaderpacks" && (
    <Button onClick={() => void pickFiles()} icon={<FilePlus2 size={15} />}>
      Add from file
    </Button>
  );

  if (!items) return null;
  const missing = kind === "mods" ? missingPresetMods(instance, items) : [];
  const Icon = copy.icon;
  const active = items.filter((i) => i.enabled).length;
  const searchable = kind === "mods";
  const query = searchable ? filter.trim() : "";
  const showing = searchable ? show : "all";
  const shown = items.filter(
    (item) =>
      (showing === "all" || item.enabled === (showing === "enabled")) &&
      (!query || matchesFilter(item, query)),
  );

  // After the instance's Minecraft version is changed: builds to switch, and items with
  // none for the new version.
  const switching = updates.filter((u) => u.for_version).length;
  const stranded = items.filter((item) => noBuild.includes(item.filename));
  const strandedOn = stranded.filter((item) => item.enabled);
  const turnOffStranded = async () => {
    for (const item of strandedOn) await setEnabled(id, item.filename, false);
  };

  const requestRemove = (item: InstalledMod) => {
    // Something Glint installed can be installed again in a click. A file the user
    // put there themselves can't, so that one is confirmed first.
    if (item.source) void remove(id, item);
    else setRemoving(item);
  };

  return (
    <div className="flex h-full flex-col gap-3">
      {kind === "shaderpacks" && <IrisNotice instance={instance} locked={running} />}
      {/* Both are about the Glint mod, which an instance can be kept without. */}
      {kind === "mods" && instance.glint_mod && <GlintModNotice mcVersion={instance.mc_version} />}
      {kind === "mods" && instance.glint_mod && <ModMenuOffer instance={instance} mods={items} />}
      {installingPreset ? (
        <div className="flex items-center gap-3 rounded-lg border border-border bg-surface px-4 py-3 text-muted">
          <Loader2 size={16} className="animate-spin" />
          Installing this preset's mods…
        </div>
      ) : (
        missing.length > 0 && (
          <div className="flex items-center justify-between gap-4 rounded-lg border border-border bg-surface px-4 py-3">
            <span className="text-muted">
              {missing.length === instance.mods.length
                ? `This instance's preset comes with ${missing.length} mods that aren't installed yet.`
                : `${missing.length} of this preset's mods ${missing.length === 1 ? "isn't" : "aren't"} installed.`}
            </span>
            <Button onClick={() => void installPreset(id)}>Install them</Button>
          </div>
        )
      )}

      {switching > 0 && (
        <div className="flex items-center justify-between gap-4 rounded-lg border border-border bg-surface px-4 py-3">
          <span className="text-muted">
            {switching === 1
              ? `1 ${copy.noun} is a build for another Minecraft version.`
              : `${switching} ${copy.plural} are builds for another Minecraft version.`}{" "}
            Updating switches {switching === 1 ? "it" : "them"} to the build for{" "}
            {instance.mc_version}.
          </span>
          <Button disabled={running} onClick={() => void updateAll(id)}>
            Switch to {instance.mc_version}
          </Button>
        </div>
      )}
      {stranded.length > 0 && (
        <div className="flex items-center justify-between gap-4 rounded-lg border border-border bg-surface px-4 py-3">
          <span className="min-w-0 text-muted">
            {stranded.length === 1
              ? `1 ${copy.noun} isn't`
              : `${stranded.length} ${copy.plural} aren't`}{" "}
            for Minecraft {instance.mc_version}, and Glint found no build that is. The game may
            not start with {stranded.length === 1 ? "it" : "them"} on:{" "}
            <span className="text-text">{stranded.map((item) => item.title).join(", ")}</span>.
          </span>
          {strandedOn.length > 0 && (
            <Button className="shrink-0" disabled={running} onClick={() => void turnOffStranded()}>
              Turn {strandedOn.length === 1 ? "it" : "them"} off
            </Button>
          )}
        </div>
      )}

      {items.length === 0 ? (
        <div className="min-h-0 flex-1">
          <EmptyState
            icon={<Icon size={32} strokeWidth={1.5} />}
            title={`No ${copy.plural} yet`}
            action={
              <div className="flex items-center gap-2">
                <OpenFolderButton id={id} folder={kind} />
                {addFromFileButton}
                {addButton}
              </div>
            }
          >
            {`Browse Modrinth and CurseForge, or drop ${copy.noun} files into this instance's ${copy.folder} folder.`}
          </EmptyState>
        </div>
      ) : (
        <>
          <div className="flex shrink-0 flex-wrap items-center gap-2">
            {searchable && (
              <div className="relative w-40 shrink-0">
                <Search
                  size={15}
                  className="pointer-events-none absolute top-1/2 left-3 -translate-y-1/2 text-faint"
                />
                <Input
                  className="pl-9"
                  placeholder="Search mods"
                  aria-label="Search installed mods"
                  value={filter}
                  onChange={(e) => setFilter(e.target.value)}
                  onKeyDown={(e) => {
                    if (e.key === "Escape" && filter) {
                      // Clear the search first; a second Escape is left for whatever else wants it.
                      e.stopPropagation();
                      setFilter("");
                    }
                  }}
                />
              </div>
            )}
            {searchable && (
              <div
                className="flex shrink-0 overflow-hidden rounded-md border border-border"
                role="group"
                aria-label="Which mods to list"
              >
                {(
                  [
                    ["all", "All", items.length],
                    ["enabled", "Enabled", active],
                    ["disabled", "Disabled", items.length - active],
                  ] as const
                ).map(([value, label, count]) => (
                  <button
                    key={value}
                    type="button"
                    aria-pressed={show === value}
                    onClick={() => setShow(value)}
                    className={cx(
                      "h-9 px-2.5 text-small whitespace-nowrap transition-colors",
                      show === value
                        ? "bg-accent/15 text-accent"
                        : "text-muted hover:bg-raised hover:text-text",
                    )}
                  >
                    {label} <span className="tabular-nums opacity-70">{count}</span>
                  </button>
                ))}
              </div>
            )}
            <span className="min-w-0 flex-1 truncate text-small text-muted">
              {searchable
                ? // The buttons beside it already count the mods; this only has to say what a search left.
                  query && `${shown.length} found`
                : items.length === 1
                  ? `1 ${copy.noun}`
                  : `${items.length} ${copy.plural}`}
              {kind === "resourcepacks" && `, ${active} on`}
              {kind === "shaderpacks" && (active ? ", 1 on" : ", shaders off")}
              {running && ". Stop the game to change them."}
            </span>
            {updates.length > 0 && (
              <Button disabled={running} onClick={() => void updateAll(id)}>
                Update all ({updates.length})
              </Button>
            )}
            <Button
              variant="ghost"
              disabled={checking}
              onClick={() => void checkUpdates(id)}
              icon={<RefreshCw size={15} className={cx(checking && "animate-spin")} />}
            >
              Check for updates
            </Button>
            <OpenFolderButton id={id} folder={kind} />
            {addFromFileButton}
            {addButton}
          </div>
          {kind === "resourcepacks" && (
            <p className="shrink-0 text-small text-faint">
              Packs that are on load in the game, the most recently turned on taking priority.
            </p>
          )}
          {kind === "shaderpacks" && (
            <p className="shrink-0 text-small text-faint">
              One shader pack is on at a time. You can also switch packs in the game, under Video
              Settings, Shader Packs.
            </p>
          )}
          {shown.length === 0 && (
            <p className="shrink-0 rounded-lg border border-border bg-surface px-4 py-3 text-muted">
              {query
                ? `No ${showing === "all" ? "installed" : showing} ${copy.plural} match "${query}".`
                : `No ${copy.plural} are ${showing} in this instance.`}
            </p>
          )}
          <ul className="flex min-h-0 flex-1 flex-col gap-2 overflow-y-auto pr-1">
            {shown.map((item) => (
              <ItemRow
                key={item.filename}
                kind={kind}
                instanceId={id}
                item={item}
                update={updates.find((u) => u.filename === item.filename)}
                noBuildFor={noBuild.includes(item.filename) ? instance.mc_version : null}
                locked={running}
                onRemove={requestRemove}
              />
            ))}
          </ul>
        </>
      )}

      {removing && (
        <Dialog
          title={`Remove ${removing.title}?`}
          onClose={() => setRemoving(null)}
          footer={
            <>
              <Button variant="ghost" onClick={() => setRemoving(null)}>
                Keep it
              </Button>
              <Button
                className="bg-danger font-semibold text-on-accent hover:bg-danger/85"
                onClick={() => {
                  void remove(id, removing);
                  setRemoving(null);
                }}
              >
                Delete file
              </Button>
            </>
          }
        >
          <p className="text-muted">
            Glint didn't install this file and doesn't know where it came from, so it can't
            reinstall it for you. This deletes{" "}
            <span className="selectable text-text">{removing.filename}</span>.
          </p>
        </Dialog>
      )}
    </div>
  );
}

