import { create } from "zustand";
import { applyAppearance, cachedAppearance } from "../lib/appearance";
import {
  DEFAULT_PREFERENCES,
  ipc,
  toAppError,
  type Appearance,
  type Preferences,
  type Sound,
} from "../lib/ipc";
import { applySound } from "../lib/sound";
import { toast } from "./toasts";

interface PreferencesStore {
  preferences: Preferences;
  load: () => Promise<void>;
  /** Change some preferences. They are saved and take effect at once. */
  change: (patch: Partial<Preferences>) => void;
  changeAppearance: (patch: Partial<Appearance>) => void;
  changeSound: (patch: Partial<Sound>) => void;
}

/** What is on disk, to go back to if a save fails. */
let saved: Preferences | null = null;
let saveTimer: ReturnType<typeof setTimeout> | undefined;

export const usePreferences = create<PreferencesStore>((set, get) => ({
  // Until the saved preferences arrive, the look is the one from the last run.
  preferences: { ...DEFAULT_PREFERENCES, appearance: cachedAppearance() },

  load: async () => {
    const preferences = await ipc.getPreferences();
    saved = preferences;
    set({ preferences });
    applyAppearance(preferences.appearance);
    applySound(preferences.sound);
  },

  change: (patch) => {
    const next = { ...get().preferences, ...patch };
    // Shown now and saved a moment later, so dragging through a color picker is one
    // write to disk rather than hundreds.
    set({ preferences: next });
    applyAppearance(next.appearance);
    applySound(next.sound);
    clearTimeout(saveTimer);
    saveTimer = setTimeout(() => {
      ipc
        .savePreferences(next)
        .then(() => {
          saved = next;
        })
        .catch((error) => {
          if (saved) {
            set({ preferences: saved });
            applyAppearance(saved.appearance);
            applySound(saved.sound);
          }
          toast.error(toAppError(error).message);
        });
    }, 200);
  },

  changeAppearance: (patch) =>
    get().change({ appearance: { ...get().preferences.appearance, ...patch } }),

  changeSound: (patch) => get().change({ sound: { ...get().preferences.sound, ...patch } }),
}));
