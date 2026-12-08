import { create } from "zustand";
import { playEffect, type Effect } from "../lib/sound";

export type ToastKind = "error" | "info" | "success";

export interface Toast {
  id: number;
  kind: ToastKind;
  message: string;
  /** A bold first line, such as who a message is from. */
  title?: string;
  /** What clicking the toast does, such as opening the chat. */
  action?: () => void;
}

interface ToastStore {
  toasts: Toast[];
  /** `sound` replaces the one its kind would make, as "complete" does for an install. */
  push: (kind: ToastKind, message: string, sound?: Effect) => void;
  /** A notice about someone: who, what, and where a click leads. */
  notice: (title: string, message: string, action?: () => void) => void;
  dismiss: (id: number) => void;
}

let nextId = 1;

export const useToasts = create<ToastStore>((set, get) => ({
  toasts: [],
  push: (kind, message, sound) => {
    playEffect(sound ?? (kind === "error" ? "error" : "notify"));
    const id = nextId++;
    set({ toasts: [...get().toasts.slice(-3), { id, kind, message }] });
    // Errors stay until dismissed: they usually need reading, sometimes acting on.
    if (kind !== "error") {
      setTimeout(() => get().dismiss(id), 4000);
    }
  },
  notice: (title, message, action) => {
    playEffect("notify");
    const id = nextId++;
    set({ toasts: [...get().toasts.slice(-3), { id, kind: "info", message, title, action }] });
    setTimeout(() => get().dismiss(id), 6000);
  },
  dismiss: (id) => set({ toasts: get().toasts.filter((t) => t.id !== id) }),
}));

export const toast = {
  error: (message: string) => useToasts.getState().push("error", message),
  info: (message: string) => useToasts.getState().push("info", message),
  success: (message: string, sound?: Effect) =>
    useToasts.getState().push("success", message, sound),
};
