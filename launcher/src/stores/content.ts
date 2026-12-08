// One store per content kind (mods, resource packs, shader packs), made from the same recipe so
// the browser and instance tabs work the same way for both.
import { openUrl } from "@tauri-apps/plugin-opener";
import { create, type UseBoundStore, type StoreApi } from "zustand";
import { CONTENT, plural, type ContentKind } from "../lib/content";
import {
  ipc,
  toAppError,
  type InstallOutcome,
  type InstalledMod,
  type Instance,
  type ModSource,
  type ModUpdate,
} from "../lib/ipc";
import { toast } from "./toasts";

export interface ContentStore {
  kind: ContentKind;
  /** Installed items per instance; absent until first loaded. */
  installed: Record<string, InstalledMod[]>;
  updates: Record<string, ModUpdate[]>;
  /** File names of items with no build for the instance's Minecraft version, as last checked. */
  noBuild: Record<string, string[]>;
  /** Instances whose preset mods are being installed (mods only). */
  installingPreset: Record<string, boolean>;
  checkingUpdates: Record<string, boolean>;
  /** Keys of operations in flight, for per-row spinners. */
  busy: Record<string, boolean>;

  load: (id: string) => Promise<void>;
  /** As `load`, unless the list was read within the last `maxAgeMs` (30 s if not given). */
  loadIfStale: (id: string, maxAgeMs?: number) => Promise<void>;
  install: (id: string, source: ModSource, project: string, title: string) => Promise<void>;
  installPreset: (id: string) => Promise<void>;
  setEnabled: (id: string, filename: string, enabled: boolean) => Promise<void>;
  remove: (id: string, item: InstalledMod) => Promise<void>;
  /** Copy files chosen on disk into the instance. */
  addFiles: (id: string, paths: string[]) => Promise<void>;
  checkUpdates: (id: string, quiet?: boolean) => Promise<void>;
  /** Check again the next time a tab asks, however recently it was done: the instance changed. */
  forgetCheck: (id: string) => void;
  update: (id: string, filename: string) => Promise<void>;
  updateAll: (id: string) => Promise<void>;
}

export const busyKey = (id: string, what: string) => `${id}:${what}`;

/** Whether an installed item is this project on this site (by id or slug). */
export function isProject(item: InstalledMod, source: string, project: string): boolean {
  return (
    item.source === source &&
    (item.project_id === project || item.slug?.toLowerCase() === project.toLowerCase())
  );
}

/**
 * A name boiled down for comparing across sites: "Sodium (Fabric)" and "sodium" give the
 * same key. Bracketed notes go first, then everything that isn't a letter or a digit.
 * Kept in step with `title_key` in glint-core's mods/index.rs.
 */
export function titleKey(title: string): string {
  return title
    .replace(/\([^)]*\)|\[[^\]]*\]/g, "")
    .toLowerCase()
    .replace(/[^\p{L}\p{N}]/gu, "");
}

interface Listing {
  source: ModSource | null;
  slug: string | null;
  title: string;
}

/**
 * Whether two listings are the same mod on different sites. The sites share no ids, so
 * this goes by the slug or the name.
 */
export function sameModElsewhere(a: Listing, b: Listing): boolean {
  if (!a.source || !b.source || a.source === b.source) return false;
  if (a.slug && b.slug && a.slug.toLowerCase() === b.slug.toLowerCase()) return true;
  const key = titleKey(a.title);
  return key !== "" && key === titleKey(b.title);
}

/** Preset mods that aren't in the instance yet. The same mod from the other site counts. */
export function missingPresetMods(instance: Instance, installed: InstalledMod[]) {
  return instance.mods.filter(
    (ref) =>
      !installed.some(
        (m) =>
          isProject(m, ref.source, ref.project) ||
          (m.source !== null && m.slug?.toLowerCase() === ref.project.toLowerCase()),
      ),
  );
}

function createContentStore(kind: ContentKind) {
  const copy = CONTENT[kind];

  /** Tell the user what an install did, and open pages for items needing a manual download. */
  const report = (outcome: InstallOutcome, requested: string) => {
    const { installed, already_installed, manual, failed } = outcome;
    if (installed.length === 1) {
      toast.success(`Installed ${installed[0].title}`, "complete");
    } else if (installed.length > 1) {
      const main = installed.find((m) => m.title === requested) ?? installed[0];
      toast.success(
        `Installed ${main.title} and ${plural(installed.length - 1, `other ${copy.noun}`)}`,
        "complete",
      );
    } else if (already_installed.length > 0 && manual.length === 0 && failed.length === 0) {
      toast.info(`${already_installed[0]} is already installed`);
    }
    for (const item of manual) {
      toast.info(
        `${item.title} only allows downloads from its own page, which is now open in your browser. Save the file into this instance's ${copy.folder} folder.`,
      );
      void openUrl(item.page_url);
    }
    for (const failure of failed) {
      toast.error(`Couldn't install ${failure.project}. ${failure.message}`);
    }
  };

  // When each instance's list was last read and last checked for updates. Coming back
  // to a page within moments shows what is already known instead of asking again.
  const listedAt = new Map<string, number>();
  const checkedAt = new Map<string, number>();

  return create<ContentStore>((set, get) => {
    const setBusy = (key: string, value: boolean) => {
      const { [key]: _old, ...rest } = get().busy;
      set({ busy: value ? { ...rest, [key]: true } : rest });
    };
    const withBusy = async (key: string, action: () => Promise<void>) => {
      if (get().busy[key]) return;
      setBusy(key, true);
      try {
        await action();
      } catch (error) {
        toast.error(toAppError(error).message);
      } finally {
        setBusy(key, false);
      }
    };
    const dropUpdate = (id: string, filename: string) =>
      set({
        updates: {
          ...get().updates,
          [id]: (get().updates[id] ?? []).filter((u) => u.filename !== filename),
        },
        noBuild: {
          ...get().noBuild,
          [id]: (get().noBuild[id] ?? []).filter((name) => name !== filename),
        },
      });

    return {
      kind,
      installed: {},
      updates: {},
      noBuild: {},
      installingPreset: {},
      checkingUpdates: {},
      busy: {},

      load: async (id) => {
        const items = await ipc.listInstanceMods(id, kind);
        listedAt.set(id, Date.now());
        set({ installed: { ...get().installed, [id]: items } });
      },

      loadIfStale: async (id, maxAgeMs = 30_000) => {
        const at = listedAt.get(id);
        if (get().installed[id] && at !== undefined && Date.now() - at < maxAgeMs) return;
        await get().load(id);
      },

      install: (id, source, project, title) =>
        withBusy(busyKey(id, `${source}/${project}`), async () => {
          const outcome = await ipc.installMod(id, kind, source, project);
          report(outcome, title);
          await get().load(id);
        }),

      installPreset: async (id) => {
        if (kind !== "mods" || get().installingPreset[id]) return;
        set({ installingPreset: { ...get().installingPreset, [id]: true } });
        try {
          const outcome = await ipc.installPresetMods(id);
          if (outcome.installed.length > 0) {
            toast.success(`Installed ${plural(outcome.installed.length, "mod")}`, "complete");
          }
          report({ ...outcome, installed: [], already_installed: [] }, "");
          await get().load(id);
        } catch (error) {
          toast.error(`Couldn't install the preset's mods. ${toAppError(error).message}`);
        } finally {
          set({ installingPreset: { ...get().installingPreset, [id]: false } });
        }
      },

      setEnabled: (id, filename, enabled) =>
        withBusy(busyKey(id, filename), async () => {
          const updated = await ipc.setModEnabled(id, kind, filename, enabled);
          set({
            installed: {
              ...get().installed,
              [id]: (get().installed[id] ?? []).map((m) =>
                m.filename === filename
                  ? updated
                  : // Only one shader pack is on at a time: this one took over.
                    kind === "shaderpacks" && enabled
                    ? { ...m, enabled: false }
                    : m,
              ),
            },
          });
        }),

      addFiles: async (id, paths) => {
        try {
          const outcome = await ipc.addContentFiles(id, kind, paths);
          if (outcome.added.length > 0) {
            toast.success(`Added ${plural(outcome.added.length, copy.noun)}`, "complete");
          }
          for (const failure of outcome.failed) {
            toast.error(`Couldn't add ${failure.project}. ${failure.message}`);
          }
          await get().load(id);
        } catch (error) {
          toast.error(toAppError(error).message);
        }
      },

      remove: (id, item) =>
        withBusy(busyKey(id, item.filename), async () => {
          await ipc.removeMod(id, kind, item.filename);
          dropUpdate(id, item.filename);
          toast.info(`Removed ${item.title}`);
          await get().load(id);
        }),

      checkUpdates: async (id, quiet = false) => {
        if (get().checkingUpdates[id]) return;
        // The quiet check a tab makes when it opens asks two websites about every
        // file. Once every ten minutes is plenty; the button always asks.
        const last = checkedAt.get(id);
        if (quiet && last !== undefined && Date.now() - last < 10 * 60_000) return;
        set({ checkingUpdates: { ...get().checkingUpdates, [id]: true } });
        try {
          const { updates, no_build } = await ipc.checkModUpdates(id, kind);
          checkedAt.set(id, Date.now());
          set({
            updates: { ...get().updates, [id]: updates },
            noBuild: { ...get().noBuild, [id]: no_build },
          });
          // Checking can also recognize hand-copied files, which changes the list.
          await get().load(id);
          if (!quiet) {
            const switching = updates.length > 0 && updates.every((u) => u.for_version);
            toast.info(
              switching
                ? `${plural(updates.length, copy.noun)} to switch to this instance's Minecraft version`
                : updates.length > 0
                  ? `${plural(updates.length, "update")} available`
                  : `All ${copy.plural} are up to date`,
            );
          }
        } catch (error) {
          if (!quiet) toast.error(`Couldn't check for updates. ${toAppError(error).message}`);
        } finally {
          set({ checkingUpdates: { ...get().checkingUpdates, [id]: false } });
        }
      },

      update: (id, filename) =>
        withBusy(busyKey(id, filename), async () => {
          // After a change of Minecraft version the right build can be an older one.
          const switching = get().updates[id]?.find((u) => u.filename === filename)?.for_version;
          const updated = await ipc.updateMod(id, kind, filename);
          dropUpdate(id, filename);
          toast.success(
            `${switching ? "Switched" : "Updated"} ${updated.title} to ${updated.version_name}`,
            "complete",
          );
          await get().load(id);
        }),

      forgetCheck: (id) => {
        checkedAt.delete(id);
      },

      updateAll: async (id) => {
        for (const update of get().updates[id] ?? []) {
          await get().update(id, update.filename);
        }
      },
    };
  });
}

export const useMods = createContentStore("mods");
export const useResourcePacks = createContentStore("resourcepacks");
export const useShaders = createContentStore("shaderpacks");

export type ContentStoreHook = UseBoundStore<StoreApi<ContentStore>>;

export function contentStore(kind: ContentKind): ContentStoreHook {
  return kind === "mods" ? useMods : kind === "resourcepacks" ? useResourcePacks : useShaders;
}
