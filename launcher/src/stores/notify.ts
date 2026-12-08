// Notices about friends: where each one is shown, and the player's say over that.
import { getCurrentWindow } from "@tauri-apps/api/window";
import {
  isPermissionGranted,
  requestPermission,
  sendNotification,
} from "@tauri-apps/plugin-notification";
import { create } from "zustand";
import { friendsIpc } from "../lib/friends";
import { useToasts } from "./toasts";

export type NoticeKind = "message" | "request" | "online";

export interface NotifyPrefs {
  /** Nothing pops up anywhere. Unread counts still add up. */
  dnd: boolean;
  message: boolean;
  request: boolean;
  online: boolean;
  /** Small toasts inside a running game. */
  in_game: boolean;
  /** Windows notifications, when Glint isn't the window in front. */
  desktop: boolean;
}

const DEFAULTS: NotifyPrefs = {
  dnd: false,
  message: true,
  request: true,
  online: true,
  in_game: true,
  desktop: true,
};

const KEY = "glint-notify";

function load(): NotifyPrefs {
  try {
    return { ...DEFAULTS, ...JSON.parse(localStorage.getItem(KEY) ?? "{}") };
  } catch {
    return DEFAULTS;
  }
}

interface NotifyStore {
  prefs: NotifyPrefs;
  change: (patch: Partial<NotifyPrefs>) => void;
}

export const useNotify = create<NotifyStore>((set, get) => ({
  prefs: load(),
  change: (patch) => {
    const prefs = { ...get().prefs, ...patch };
    set({ prefs });
    try {
      localStorage.setItem(KEY, JSON.stringify(prefs));
    } catch {
      // The choice then lasts for this run only.
    }
  },
}));

async function desktop(title: string, body: string) {
  let allowed = await isPermissionGranted();
  if (!allowed) allowed = (await requestPermission()) === "granted";
  if (allowed) sendNotification({ title, body });
}

/**
 * Tell the player something happened. Where it shows depends on where they are
 * looking: a toast in the launcher if its window is in front, a toast in the game if
 * one is running, a Windows notification if neither would be seen.
 */
export async function notify(
  kind: NoticeKind,
  title: string,
  body: string,
  action?: () => void,
): Promise<void> {
  const prefs = useNotify.getState().prefs;
  if (prefs.dnd || !prefs[kind]) return;
  try {
    const inGame = prefs.in_game ? await friendsIpc.notifyGame(title, body) : 0;
    const window = getCurrentWindow();
    const [focused, visible] = await Promise.all([window.isFocused(), window.isVisible()]);
    if (focused && visible) {
      useToasts.getState().notice(title, body, action);
    } else if (inGame === 0 && prefs.desktop) {
      await desktop(title, body);
    }
  } catch {
    // A notice that can't be shown is not worth an error on top.
  }
}
