// Sharing in chat: the shapes of what is shared, and the Rust commands that pack,
// fetch, check and apply it. The window never handles a path, only tokens naming
// files in the launcher's scratch folder.
import { invoke } from "@tauri-apps/api/core";
import type { GlintEquip, PackReport } from "./ipc";

/** The file behind a share, in the `chat-files` bucket. */
export interface ShareFile {
  path: string;
  size: number;
  sha256: string;
}

/** What the sender chose to send along with an instance's mod list. */
export interface InstanceParts {
  /** Mod configs, keybinds and video settings. */
  settings: boolean;
  /** Resource packs and shader packs. */
  packs: boolean;
  /** Glint's own settings and HUD layout. */
  glint: boolean;
}

export interface CurseforgeRef {
  title: string;
  project_id: string;
  version_id: string | null;
  slug: string | null;
}

/** What a shared instance holds, as its sender's launcher described it. */
export interface InstanceSummary {
  name: string;
  mc_version: string;
  loader_version: string;
  mods: string[];
  curseforge: CurseforgeRef[];
  left_out: string[];
  resource_packs: string[];
  shaders: string[];
  packs_left_out: string[];
  parts: InstanceParts;
}

/** What a shared instance really holds, read from the file by this launcher. */
export interface InstanceContents {
  name: string;
  mc_version: string;
  loader_version: string;
  mods: string[];
  curseforge: CurseforgeRef[];
  left_out: string[];
  resource_packs: string[];
  shaders: string[];
  config_files: number;
  options: boolean;
  glint: boolean;
  download_size: number;
}

export type Share =
  | { type: "instance"; file: ShareFile; summary: InstanceSummary }
  | { type: "cape"; file: ShareFile; name: string; frames: number; frame_ms: number }
  | {
      type: "settings";
      file: ShareFile;
      /** The instance they came from, by name. */
      from: string;
      /** Feature ids. */
      features: string[];
      hud: boolean;
      /** Names of the settings profiles sent along. */
      profiles: string[];
    };

/** A share before its file has been uploaded. */
export type ShareDraft = Share extends infer S ? (S extends Share ? Omit<S, "file"> : never) : never;

export interface FeatureChange {
  feature: string;
  /** [now, after] when it would be switched. */
  enabled: [boolean, boolean] | null;
  /** Names of the settings that would change. */
  settings: string[];
  hud: boolean;
}

export interface SettingsPreview {
  changes: FeatureChange[];
  unchanged: number;
  profiles: string[];
}

export interface SettingsApplied {
  backup: string;
  changed: number;
  profiles: string[];
}

interface Packed {
  token: string;
  size: number;
  sha256: string;
  summary: InstanceSummary;
}

export const shareIpc = {
  packInstance: (id: string, parts: InstanceParts) =>
    invoke<Packed>("share_pack_instance", { id, parts }),
  read: (token: string) => invoke<ArrayBuffer>("share_read", { token }),
  discard: (token: string) => invoke<void>("share_discard", { token }).catch(() => {}),
  /** Download a shared file and check it is the one the message names. */
  fetch: (url: string, sha256: string, extension: "zip" | "json" | "png") =>
    invoke<string>("share_fetch", { url, sha256Hex: sha256, extension }),
  inspectInstance: (token: string) =>
    invoke<InstanceContents>("share_inspect_instance", { token }),
  installInstance: (token: string, name: string | null) =>
    invoke<PackReport>("share_install_instance", { token, name }),
  glintFeatures: (id: string) => invoke<string[]>("share_glint_features", { id }),
  /** [token, sha256, size] of the settings file to upload. */
  glintBuild: (id: string, only: string[] | null, hud: boolean, profiles: string[]) =>
    invoke<[string, string, number]>("share_glint_build", { id, only, hud, profiles }),
  glintPreview: (id: string, token: string) =>
    invoke<SettingsPreview>("share_glint_preview", { id, token }),
  glintApply: (id: string, token: string) =>
    invoke<SettingsApplied>("share_glint_apply", { id, token }),
  glintUndo: (id: string, backup: string) => invoke<void>("share_glint_undo", { id, backup }),
  /** [token, sha256, size] of one of the player's own capes. */
  capeFile: (url: string) => invoke<[string, string, number]>("share_cape_file", { url }),
  addCape: (token: string, name: string, frameMs: number) =>
    invoke<GlintEquip>("share_add_cape", { token, name, frameMs }),
  /** Returns where the picture was saved. */
  saveImage: (url: string, dest: string) => invoke<string>("share_save_image", { url, dest }),
  copyImage: (url: string) => invoke<void>("share_copy_image", { url }),
};

/** "tnt-timer" as "Tnt timer": a feature's id made readable. */
export function featureName(id: string): string {
  const words = id.replace(/[-_]+/g, " ").trim();
  return words.charAt(0).toUpperCase() + words.slice(1);
}

function count(n: number, one: string, many = `${one}s`): string {
  return `${n} ${n === 1 ? one : many}`;
}

/** The parts of an instance share, in words: "81 mods, settings, 2 resource packs". */
export function instanceParts(summary: InstanceSummary): string {
  const mods = summary.mods.length + summary.curseforge.length;
  return [
    count(mods, "mod"),
    summary.parts.settings && "settings and keybinds",
    summary.resource_packs.length > 0 && count(summary.resource_packs.length, "resource pack"),
    summary.shaders.length > 0 && count(summary.shaders.length, "shader pack"),
    summary.parts.glint && "Glint settings",
  ]
    .filter(Boolean)
    .join(" · ");
}

/** The line older launchers show in place of a card, and the chat list's preview. */
export function shareLine(share: ShareDraft): string {
  switch (share.type) {
    case "instance":
      return `Shared an instance: ${share.summary.name} (Minecraft ${share.summary.mc_version})`;
    case "cape":
      return `Shared a cape: ${share.name}`;
    case "settings":
      return `Shared Glint settings from ${share.from}`;
  }
}

/** One change to a feature, in words. */
export function changeLine(change: FeatureChange): string {
  const parts = [
    change.enabled && (change.enabled[1] ? "switched on" : "switched off"),
    change.settings.length > 0 && count(change.settings.length, "setting"),
    change.hud && "HUD position",
  ].filter(Boolean);
  return parts.join(", ");
}
