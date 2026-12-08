import { ipc } from "./ipc";

export interface Skin {
  /** The 64x64 skin texture as a data URL. */
  data_url: string;
  slim: boolean;
}

/** How long a fetched skin is reused before asking again. */
const FRESH_MS = 5 * 60 * 1000;
const cache = new Map<string, { at: number; skin: Promise<Skin | null> }>();

/**
 * An account's skin, or null if it uses a default one. Shared by everything that
 * draws the player (the figure on Home, the head in the sidebar), so they ask once.
 */
/** Drop a cached skin, after the account's skin was changed. */
export function forgetSkin(uuid: string): void {
  cache.delete(uuid);
}

export function loadSkin(uuid: string): Promise<Skin | null> {
  const cached = cache.get(uuid);
  if (cached && Date.now() - cached.at < FRESH_MS) {
    return cached.skin;
  }
  const skin = ipc.accountSkin(uuid);
  cache.set(uuid, { at: Date.now(), skin });
  // A failed lookup shouldn't be remembered as the answer.
  skin.catch(() => cache.delete(uuid));
  return skin;
}
