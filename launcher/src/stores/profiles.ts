import { create } from "zustand";
import { ipc, type CopyParts, type CopySource, type Profile } from "../lib/ipc";

interface ProfileStore {
  profiles: Profile[];
  loaded: boolean;
  load: () => Promise<void>;
  /** Save the chosen parts of an instance's settings as a new profile. */
  create: (name: string, instanceId: string, parts: CopyParts) => Promise<Profile>;
  /** Overwrite a profile with the chosen parts of an instance's settings. */
  update: (id: string, instanceId: string, parts: CopyParts) => Promise<Profile>;
  rename: (id: string, name: string) => Promise<Profile>;
  duplicate: (id: string) => Promise<Profile>;
  remove: (id: string) => Promise<void>;
  /** Add a profile from an exported file. */
  importFile: (path: string) => Promise<Profile>;
}

export const useProfiles = create<ProfileStore>((set, get) => {
  // Every change is followed by a fresh list, so order and counts are the launcher's.
  const then = async <T>(change: Promise<T>): Promise<T> => {
    const result = await change;
    await get().load();
    return result;
  };
  return {
    profiles: [],
    loaded: false,
    load: async () => set({ profiles: await ipc.listProfiles(), loaded: true }),
    create: (name, instanceId, parts) => then(ipc.createProfile(name, instanceId, parts)),
    update: (id, instanceId, parts) => then(ipc.updateProfile(id, instanceId, parts)),
    rename: (id, name) => then(ipc.renameProfile(id, name)),
    duplicate: (id) => then(ipc.duplicateProfile(id)),
    remove: (id) => then(ipc.deleteProfile(id)),
    importFile: (path) => then(ipc.importProfile(path)),
  };
});

/** A copy source as the value of an `<option>`, and back. */
export function sourceValue(source: CopySource): string {
  return `${source.kind}:${source.id}`;
}

export function parseSource(value: string): CopySource | null {
  const [kind, id] = value.split(":");
  return (kind === "instance" || kind === "profile") && id ? { kind, id } : null;
}

/** What a profile holds, in words: "Keybinds, game and video settings". */
export function profileContents(profile: Profile): string {
  const words = [
    profile.parts.keybinds && "keybinds",
    profile.parts.game && "game and video settings",
    profile.parts.glint && "Glint mod config",
  ].filter(Boolean) as string[];
  const text = words.join(", ");
  return text.charAt(0).toUpperCase() + text.slice(1);
}
