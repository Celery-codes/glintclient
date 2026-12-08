// The signed-in account's skin and capes, and the local library of saved skins.
import { create } from "zustand";
import {
  ipc,
  toAppError,
  type CapeSettings,
  type CapeStyle,
  type CosmeticsProfile,
  type GlintCapes,
  type GlintEquip,
  type SavedSkin,
} from "../lib/ipc";
import { forgetSkin } from "../lib/skin";
import { toast } from "./toasts";

interface CosmeticsStore {
  /** Absent until loaded; null when loading failed or nobody is signed in. */
  profile: CosmeticsProfile | null | undefined;
  library: SavedSkin[];
  /** Glint capes and what the account wears; null when the cape service is unreachable. */
  glint: GlintCapes | null | undefined;
  glintError: string | null;
  loading: boolean;
  /** Something is being changed on the account; buttons wait for it. */
  busy: boolean;
  error: string | null;
  /** The error's kind, so the page can offer to sign in again when that's the cure. */
  errorKind: string | null;

  load: () => Promise<void>;
  uploadSkin: (path: string, slim: boolean) => Promise<void>;
  setModel: (slim: boolean) => Promise<void>;
  resetSkin: () => Promise<void>;
  setCape: (capeId: string | null) => Promise<void>;
  saveToLibrary: (name: string, path?: string, slim?: boolean) => Promise<void>;
  removeFromLibrary: (id: string) => Promise<void>;
  wearFromLibrary: (id: string) => Promise<void>;
  /** Wear a catalog cape, one of the uploads (`capeId` "custom" plus its id), or none. */
  equipGlint: (capeId: string | null, style: CapeStyle, customId?: string | null) => Promise<void>;
  /** Add a cape from a file and wear it, or give the cape `replace` a new image. */
  uploadCustomCape: (path: string, style: CapeStyle, replace?: string | null) => Promise<void>;
  renameCustomCape: (id: string, name: string) => Promise<void>;
  /** How capes are drawn here; shared with the game. Null until first read. */
  capeSettings: CapeSettings | null;
  /** Read the settings again: the game's menu may have changed them. */
  loadCapeSettings: () => Promise<void>;
  /** Change some settings: shown at once, saved a moment later. */
  setCapeSettings: (change: Partial<CapeSettings>) => void;
  /** Look at the cape service again without a spinner: the game may have changed the cape. */
  refreshGlint: () => Promise<void>;
  deleteCustomCape: (id: string) => Promise<void>;
  loadGlint: () => Promise<void>;
  /** Forget everything, for when the account changes. */
  reset: () => void;
}

export const useCosmetics = create<CosmeticsStore>((set, get) => {
  /** Apply a profile change: show the result and let the rest of the app see it. */
  const applied = (profile: CosmeticsProfile, message: string) => {
    forgetSkin(profile.uuid);
    set({ profile });
    toast.success(message);
  };
  /** Every cape change answers with the whole record; show it. */
  const equipped = (equipped: GlintEquip) => {
    const glint = get().glint;
    if (glint) set({ glint: { ...glint, equipped } });
  };
  const change = async (action: () => Promise<void>) => {
    if (get().busy) return;
    set({ busy: true });
    try {
      await action();
    } catch (e) {
      toast.error(toAppError(e).message);
    } finally {
      set({ busy: false });
    }
  };

  // Dragging a slider changes a setting many times a second; the file is written once
  // the dragging pauses. While a write is owed, what is on screen is newer than the file.
  let saveTimer: number | undefined;
  let lastLocalChange = 0;
  const saveSoon = () => {
    lastLocalChange = Date.now();
    if (saveTimer !== undefined) window.clearTimeout(saveTimer);
    saveTimer = window.setTimeout(() => {
      saveTimer = undefined;
      const settings = get().capeSettings;
      if (settings) ipc.saveCapeSettings(settings).catch((e) => toast.error(toAppError(e).message));
    }, 120);
  };

  return {
    capeSettings: null,

    loadCapeSettings: async () => {
      // Not while the player is mid-change here: their value is the newer one.
      if (saveTimer !== undefined || Date.now() - lastLocalChange < 800) return;
      try {
        const read = await ipc.capeSettings();
        if (saveTimer !== undefined) return;
        const current = get().capeSettings;
        if (!current || JSON.stringify(current) !== JSON.stringify(read)) set({ capeSettings: read });
      } catch {
        // The page works on what it has; the next look may succeed.
      }
    },

    setCapeSettings: (change) => {
      const current = get().capeSettings;
      if (!current) return;
      set({ capeSettings: { ...current, ...change } });
      saveSoon();
    },

    refreshGlint: async () => {
      if (get().busy || !get().glint) return;
      try {
        const glint = await ipc.glintCapes();
        // A change made here while the answer was on its way wins.
        if (!get().busy) set({ glint, glintError: null });
      } catch {
        // Keep showing what we have.
      }
    },

    profile: undefined,
    library: [],
    glint: undefined,
    glintError: null,
    loading: false,
    busy: false,
    error: null,
    errorKind: null,

    load: async () => {
      set({ loading: true, error: null, errorKind: null });
      // The cape service is separate from Mojang; one being down shouldn't hide the other.
      void get().loadGlint();
      void get().loadCapeSettings();
      try {
        const [profile, library] = await Promise.all([ipc.cosmeticsProfile(), ipc.skinLibrary()]);
        set({ profile, library });
      } catch (e) {
        const error = toAppError(e);
        set({ profile: null, error: error.message, errorKind: error.kind });
      } finally {
        set({ loading: false });
      }
    },

    loadGlint: async () => {
      try {
        set({ glint: await ipc.glintCapes(), glintError: null });
      } catch (e) {
        set({ glint: null, glintError: toAppError(e).message });
      }
    },

    equipGlint: (capeId, style, customId = null) =>
      change(async () => {
        equipped(await ipc.equipGlintCape(capeId, customId, style));
        toast.success(capeId ? "Glint cape changed" : "Glint cape removed");
      }),

    uploadCustomCape: (path, style, replace = null) =>
      change(async () => {
        equipped(await ipc.uploadCustomCape(path, replace, style));
        toast.success(replace ? "Cape image replaced" : "Your cape is on");
      }),

    renameCustomCape: (id, name) =>
      change(async () => {
        equipped(await ipc.renameCustomCape(id, name));
      }),

    deleteCustomCape: (id) =>
      change(async () => {
        equipped(await ipc.deleteCustomCape(id));
        toast.success("Cape deleted");
      }),

    uploadSkin: (path, slim) =>
      change(async () => applied(await ipc.uploadSkin(path, slim), "Skin changed")),

    setModel: (slim) =>
      change(async () =>
        applied(await ipc.setSkinModel(slim), slim ? "Switched to the slim model" : "Switched to the classic model"),
      ),

    resetSkin: () => change(async () => applied(await ipc.resetSkin(), "Back to the default skin")),

    setCape: (capeId) =>
      change(async () => applied(await ipc.setCape(capeId), capeId ? "Cape changed" : "Cape removed")),

    saveToLibrary: (name, path, slim) =>
      change(async () => {
        set({ library: await ipc.skinLibraryAdd(name, path ?? null, slim ?? null) });
        toast.success(`Saved ${name.trim() || "skin"}`);
      }),

    removeFromLibrary: (id) =>
      change(async () => {
        set({ library: await ipc.skinLibraryRemove(id) });
      }),

    wearFromLibrary: (id) =>
      change(async () => applied(await ipc.skinLibraryApply(id), "Skin changed")),

    reset: () =>
      set({ profile: undefined, library: [], glint: undefined, glintError: null, error: null, errorKind: null }),
  };
});
