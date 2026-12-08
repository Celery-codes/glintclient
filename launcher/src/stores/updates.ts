// Launcher updates from GitHub Releases: an automatic check on start and a manual one
// from Settings. The prompt itself is the UpdatePrompt component.
import { relaunch } from "@tauri-apps/plugin-process";
import { check, type Update } from "@tauri-apps/plugin-updater";
import { create } from "zustand";
import { toAppError } from "../lib/ipc";
import { toast } from "./toasts";

interface UpdateStore {
  /** A newer release the user hasn't dismissed. */
  update: Update | null;
  checking: boolean;
  /** 0..1 while downloading and installing; null otherwise. */
  progress: number | null;
  /** `manual` is a click in Settings, which deserves an answer either way. */
  check: (manual: boolean) => Promise<void>;
  install: () => Promise<void>;
  dismiss: () => void;
}

export const useUpdates = create<UpdateStore>((set, get) => ({
  update: null,
  checking: false,
  progress: null,

  check: async (manual) => {
    if (get().checking) return;
    set({ checking: true });
    try {
      const found = await check();
      set({ update: found });
      if (manual && !found) toast.success("Glint is up to date");
    } catch (e) {
      // On start this is nobody's problem (offline, or no release yet), so stay quiet.
      if (manual) toast.error(`Couldn't check for updates. ${toAppError(e).message}`);
    } finally {
      set({ checking: false });
    }
  },

  install: async () => {
    const update = get().update;
    if (!update || get().progress !== null) return;
    let total = 0;
    let received = 0;
    set({ progress: 0 });
    try {
      await update.downloadAndInstall((event) => {
        if (event.event === "Started") {
          total = event.data.contentLength ?? 0;
        } else if (event.event === "Progress") {
          received += event.data.chunkLength;
          if (total > 0) set({ progress: Math.min(1, received / total) });
        } else {
          set({ progress: 1 });
        }
      });
      // On Windows the installer closes the app itself; this covers the other platforms.
      await relaunch();
    } catch (e) {
      set({ progress: null });
      toast.error(`Couldn't install the update. ${toAppError(e).message}`);
    }
  },

  dismiss: () => {
    if (get().progress === null) set({ update: null });
  },
}));
