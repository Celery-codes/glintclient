// Typed wrappers around the Rust commands. Field names match the Rust structs
// (snake_case); command arguments are camelCase, which Tauri maps to snake_case.
import { invoke } from "@tauri-apps/api/core";
import type { ContentKind } from "./content";

export type GcPreset = "g1" | "zgc";

export interface ModRef {
  source: string;
  project: string;
}

export interface Instance {
  id: string;
  name: string;
  /** A built-in icon id (see InstanceIcon); null shows the name's first letter. */
  icon: string | null;
  preset: string | null;
  mc_version: string;
  loader_version: string;
  memory_mb: number;
  gc: GcPreset;
  jvm_args: string;
  java_path: string | null;
  width: number | null;
  height: number | null;
  mods: ModRef[];
  /** Whether the launcher keeps the Glint mod in this instance. */
  glint_mod: boolean;
  /** The modpack this instance was made from, if it was. */
  modpack: PackOrigin | null;
  created_at: number;
  last_played: number | null;
}

/** Where a modpack instance came from. `source` is null for a pack imported from a file. */
export interface PackOrigin {
  source: ModSource | null;
  project_id: string | null;
  version_id: string | null;
  title: string;
  version_name: string;
}

export interface NewInstance {
  name: string;
  /** null for a clean Fabric instance with no mods but, if wanted, Glint's. */
  preset: string | null;
  mc_version: string;
  loader_version: string;
  /** Whether to include the Glint mod. A preset always does. */
  glint_mod: boolean;
}

/** A ready-made setup Glint offers when making an instance. */
export interface ProjectBrief {
  slug: string;
  title: string;
  icon_url: string | null;
}

export interface Preset {
  id: string;
  name: string;
  /** A few words under the name. */
  tagline: string;
  description: string;
  /** What sets it apart, as short lines. */
  highlights: string[];
  memory_mb: number;
  gc: GcPreset;
  mods: ModRef[];
  shaders: ModRef[];
  /** Glint features it starts with switched on or off. */
  glint: { feature: string; enabled: boolean }[];
}

export interface GameVersion {
  id: string;
  kind: string;
  release_time: string;
}

export interface GameVersions {
  latest_release: string;
  versions: GameVersion[];
}

export interface LoaderVersion {
  version: string;
  stable: boolean;
}

export interface MemoryLimits {
  total_mb: number;
  min_mb: number;
  max_recommended_mb: number;
  diminishing_mb: number;
  slider_max_mb: number;
}

export interface SystemInfo {
  launcher_version: string;
  memory: MemoryLimits;
  data_dir: string;
  offline_launch: boolean;
  /** This build has a Discord application to show a presence as. */
  discord_available: boolean;
}

/** A stretch of a play session spent in one world or on one server. */
export interface SessionPlace {
  kind: "singleplayer" | "server";
  host: string | null;
  port: number | null;
  joined: number;
  /** Null while still there. */
  left: number | null;
}

/** One run of the game. Times are Unix seconds. */
export interface PlaySession {
  instance_id: string;
  /** As it was named when played; the instance may be gone since. */
  instance_name: string;
  mc_version: string;
  account: string | null;
  started: number;
  /** Null while the game is running. */
  ended: number | null;
  last_seen: number;
  places: SessionPlace[];
}

export interface PlaySessions {
  sessions: PlaySession[];
  /** The launcher's clock, to measure a running session against. */
  now: number;
}

export type SettingSource = "env" | "file" | "builtin";

export interface Settings {
  azure_client_id: string | null;
  azure_client_id_source: SettingSource | null;
  /** A value is compiled into this build, so the field is hidden. */
  azure_client_id_builtin: boolean;
  curseforge_api_key: string | null;
  curseforge_api_key_source: SettingSource | null;
  curseforge_api_key_builtin: boolean;
  max_concurrent_downloads: number;
}

export interface SettingsInput {
  azure_client_id: string | null;
  curseforge_api_key: string | null;
  max_concurrent_downloads: number;
}

/** What the launcher's window does once the game has started. */
export type WhilePlaying = "keep_visible" | "hide" | "close";

/** How the launcher behaves. Saved the moment they change, unlike `Settings`. */
export interface Preferences {
  while_playing: WhilePlaying;
  /** Show the instance's log when it is launched. */
  open_log_on_launch: boolean;
  /** Closing the window leaves the launcher running. */
  run_in_background: boolean;
  show_tray_icon: boolean;
  /** Show on Discord that Glint is open and what is being played. */
  discord_presence: boolean;
  appearance: Appearance;
  sound: Sound;
}

/** The launcher's own sounds. Volumes are sliders, 0 to 100. */
export interface Sound {
  /** Silences everything without losing the volumes. */
  muted: boolean;
  master: number;
  ambient: boolean;
  ambient_volume: number;
  effects: boolean;
  effects_volume: number;
}

export const DEFAULT_SOUND: Sound = {
  muted: false,
  master: 70,
  ambient: true,
  ambient_volume: 35,
  effects: true,
  effects_volume: 50,
};

export type Theme = "dark" | "light" | "system";

/** How the launcher looks. */
export interface Appearance {
  theme: Theme;
  /** `#RRGGBB`. */
  accent: string;
  /** Ids from `lib/appearance.ts`; an unknown one means the default. */
  heading_font: string;
  small_font: string;
  /** Home's scene shifts with the pointer. */
  parallax: boolean;
  animations: boolean;
  /** Which scene Home shows: an id from `components/Scene.tsx`. */
  background: string;
  weather: Weather;
  /** The size of everything in the window, as a percentage. */
  scale: number;
}

/** The pictures the game's Glint title screen can show. */
export interface Backgrounds {
  /** The player's own, by file name. */
  pictures: string[];
  /** A file name, or `default` for the one Glint comes with. */
  selected: string;
}

export type WeatherKind = "clear" | "rain" | "snow";

/** The weather in the launcher. Numbers are sliders: 0 to 100, wind -100 to 100. */
export interface Weather {
  kind: WeatherKind;
  amount: number;
  /** Negative blows to the left. */
  wind: number;
  speed: number;
  /** Snow settles on the ground and builds up. */
  pile_up: boolean;
  /** Rain and snow bring a grey sky with them. */
  overcast: boolean;
  /** On every page, not only over Home's scene. */
  everywhere: boolean;
}

export const DEFAULT_WEATHER: Weather = {
  kind: "clear",
  amount: 50,
  wind: 15,
  speed: 50,
  pile_up: true,
  overcast: true,
  everywhere: false,
};

export const DEFAULT_APPEARANCE: Appearance = {
  theme: "dark",
  accent: "#F2C14E",
  heading_font: "archivo",
  small_font: "monocraft",
  parallax: true,
  animations: true,
  background: "hills",
  weather: DEFAULT_WEATHER,
  scale: 100,
};

export const DEFAULT_PREFERENCES: Preferences = {
  while_playing: "keep_visible",
  open_log_on_launch: false,
  run_in_background: false,
  show_tray_icon: true,
  discord_presence: true,
  appearance: DEFAULT_APPEARANCE,
  sound: DEFAULT_SOUND,
};

export interface Account {
  uuid: string;
  username: string;
  added_at: number;
}

export interface Accounts {
  active: string | null;
  accounts: Account[];
}

export interface LoginPrompt {
  user_code: string;
  verification_uri: string;
  expires_in: number;
}

export interface LogLine {
  text: string;
  err: boolean;
}

/** Every command rejects with this shape. `kind` is stable; `message` is for people. */
export interface AppError {
  kind: string;
  message: string;
}

export function toAppError(error: unknown): AppError {
  if (typeof error === "object" && error !== null && "message" in error) {
    const e = error as Partial<AppError>;
    return { kind: e.kind ?? "other", message: String(e.message) };
  }
  return { kind: "other", message: String(error) };
}

export type RunState = "preparing" | "running";

export interface InstanceStateEvent {
  id: string;
  state: RunState | "stopped";
  exit_code: number | null;
  killed: boolean;
  error: AppError | null;
}

export interface InstanceProgressEvent {
  id: string;
  stage: string;
  done: number;
  total: number;
}

export interface InstanceLogEvent {
  id: string;
  lines: LogLine[];
}

export interface AuthFinishedEvent {
  account: Account | null;
  error: AppError | null;
}

export type ModSource = "modrinth" | "curseforge";

export interface ModCategory {
  id: string;
  label: string;
}

export interface SearchHit {
  source: ModSource;
  project_id: string;
  slug: string;
  title: string;
  description: string;
  author: string;
  icon_url: string | null;
  downloads: number;
  page_url: string;
  /** False when the author only allows downloads from the project's own page. */
  downloadable: boolean;
}

export interface SearchRequest {
  kind: ContentKind;
  text: string;
  source: "all" | ModSource;
  category: string | null;
  mc_version: string | null;
  fabric_only: boolean;
  page: number;
}

export interface SearchResponse {
  hits: SearchHit[];
  has_more: boolean;
  curseforge_enabled: boolean;
  warnings: string[];
}

export interface PackSearchRequest {
  text: string;
  source: "all" | ModSource;
  page: number;
}

/** One version of a modpack. */
export interface PackVersion {
  id: string;
  name: string;
  /** The Minecraft versions it is made for; nearly always one. */
  mc_versions: string[];
  release_type: "release" | "beta" | "alpha";
  published: string;
  size: number;
}

export interface InstallPackRequest {
  source: ModSource;
  project: string;
  version_id: string;
  /** The pack's name on its site. */
  title: string;
  /** The instance's name; the pack's own when empty. */
  name: string | null;
  glint_mod: boolean;
}

/** What installing a pack made, and what it couldn't get. */
export interface PackReport {
  instance: Instance;
  installed: number;
  manual: { title: string; page_url: string }[];
  failed: { project: string; message: string }[];
}

/** How far a pack's installation has got, from the `modpack-progress` event. */
export interface PackProgress {
  /** `pack` (fetching the pack), `overrides` (its settings), `files` (its mods). */
  stage: string;
  done: number;
  total: number;
}

export type OtherLauncher = "prism" | "multimc" | "modrinth" | "curseforge" | "minecraft";

/** An instance found in another launcher. */
export interface FoundInstance {
  launcher: OtherLauncher;
  name: string;
  /** Handed back to import it. */
  path: string;
  /** Which profile, for the official launcher, which keeps several in one folder. */
  profile: string | null;
  mc_version: string | null;
  /** `fabric`, `vanilla`, or the name of a loader Glint doesn't run. */
  loader: string;
  loader_version: string | null;
  mods: number;
  worlds: number;
  /** Why it can't be imported, when it can't. */
  blocked: string | null;
}

export interface ImportRequest {
  path: string;
  profile: string | null;
  /** The instance's name; the one it has in its launcher when empty. */
  name: string | null;
  glint_mod: boolean;
  worlds: boolean;
}

/** A pack file on disk, looked into before it is installed. */
export interface PackFile {
  name: string;
  version: string;
  mc_version: string;
  loader_version: string;
  files: number;
  format: ModSource;
}

/** What goes into an exported pack besides mods, packs and mod settings. */
export interface ExportOptions {
  options: boolean;
  servers: boolean;
  worlds: boolean;
}

export interface ExportReport {
  /** Files listed by their Modrinth link. */
  linked: number;
  /** Mods and packs put in the file itself. */
  bundled: number;
  size: number;
}

export interface InstalledMod {
  filename: string;
  enabled: boolean;
  title: string;
  version_name: string;
  source: ModSource | null;
  project_id: string | null;
  slug: string | null;
  version_id: string | null;
  icon_url: string | null;
  page_url: string | null;
  size: number;
}

export interface InstallOutcome {
  installed: InstalledMod[];
  already_installed: string[];
  manual: { title: string; page_url: string }[];
  failed: { project: string; message: string }[];
}

export interface ModUpdate {
  filename: string;
  title: string;
  current_version: string;
  new_version: string;
  /** The installed build is for another Minecraft version; this one (maybe older) is for the instance's. */
  for_version: boolean;
}

export interface UpdateCheck {
  updates: ModUpdate[];
  /** File names of mods with no build for the instance's Minecraft version. */
  no_build: string[];
}

/** A folder of an instance that the file manager can be opened on. */
export type InstanceFolder =
  "root" | "mods" | "resourcepacks" | "shaderpacks" | "saves" | "screenshots";

/** A server in an instance's multiplayer list. */
export interface Server {
  /** Its position in the file; an edit names the entry it came from by this. */
  index: number;
  name: string;
  address: string;
  /** The icon the game last saw, as a data URL. */
  icon: string | null;
}

/** An entry of the list to save. `from` is the `index` of the server it is an edit of. */
export interface ServerEntry {
  name: string;
  address: string;
  from: number | null;
}

export interface ServerStatus {
  players_online: number;
  players_max: number;
  version: string;
  motd: string;
  latency_ms: number;
  icon: string | null;
}

/** Which kinds of settings a copy takes. */
export interface CopyParts {
  /** The game's keybinds and Glint's. */
  keybinds: boolean;
  /** The game's other settings, video included, and Sodium's. */
  game: boolean;
  /** Glint's features, their settings and the HUD layout. */
  glint: boolean;
  /** Resource packs and shader packs, and which are on. */
  packs: boolean;
}

/** Where a copy's settings come from: another instance, or a saved profile. */
export interface CopySource {
  kind: "instance" | "profile";
  id: string;
}

/** A saved settings profile, as lists show it. */
export interface Profile {
  id: string;
  name: string;
  /** The Minecraft version of the instance it was saved from. */
  mc_version: string;
  /** The instance it was last saved from, by name. */
  source_name: string | null;
  created_at: number;
  updated_at: number;
  /** The parts it holds. Never packs. */
  parts: CopyParts;
  keybind_count: number;
}

/** What copying settings into an instance does, or did. */
export interface CopyPlan {
  source_name: string;
  source_version: string;
  target_version: string;
  parts: CopyParts;
  /** What is copied, in words. */
  items: string[];
  /** Settings files written, as paths inside the game folder. */
  files: string[];
  resource_packs: string[];
  shader_packs: string[];
  /** Resource packs left out because they don't fit the target's Minecraft version. */
  skipped: { name: string; reason: string }[];
  /** Settings and keybinds left out because the target's Minecraft version doesn't have them. */
  skipped_options: string[];
  /** Things the target already has that get changed or replaced. */
  overwrites: string[];
  notes: string[];
}

/** Whether the Glint mod has a build for a Minecraft version. */
export interface GlintModSupport {
  available: boolean;
  /** The Minecraft versions its builds are made for, as they state them (e.g. "~26.3"). */
  made_for: string[];
}

export interface AddOutcome {
  added: string[];
  failed: { project: string; message: string }[];
}

export type GameMode = "survival" | "creative" | "adventure" | "spectator";

export interface World {
  /** Folder name inside `saves`; this identifies the world. */
  folder: string;
  name: string;
  /** Unix seconds. Null when the world's data can't be read. */
  last_played: number | null;
  game_mode: GameMode | null;
  hardcore: boolean;
  /** The Minecraft version that last saved it. */
  version: string | null;
  /** Bytes on disk. */
  size: number;
  /** Data URL of the world's icon. */
  icon: string | null;
}

export interface Screenshot {
  name: string;
  /** Bytes. */
  size: number;
  /** Unix seconds. */
  taken: number;
}

export interface SkinInfo {
  url: string;
  data_url: string;
  slim: boolean;
}

export interface CapeInfo {
  id: string;
  alias: string;
  data_url: string;
  active: boolean;
}

export interface CosmeticsProfile {
  uuid: string;
  name: string;
  /** Null when the account uses a default skin. */
  skin: SkinInfo | null;
  capes: CapeInfo[];
}

export interface SavedSkin {
  id: string;
  name: string;
  slim: boolean;
  added_at: number;
  data_url: string;
}

export type CapeStyle = "wavy" | "rigid";

export interface GlintCape {
  id: string;
  name: string;
  /** Frames stacked vertically in the texture; 1 for a still cape. */
  frames: number;
  frame_ms: number;
  url: string;
}

/** A cape the player uploaded themselves. */
export interface CustomCape {
  id: string;
  name: string;
  /** Names the image by its content: a changed image always has a new address. */
  url: string;
  frames: number;
  frame_ms: number;
  /** When the image last changed, unix milliseconds. */
  updated: number;
}

export interface GlintEquip {
  /** A catalog cape id, "custom" for one of the player's uploads, or null. */
  cape: string | null;
  /** Which upload, when `cape` is "custom". */
  id: string | null;
  style: CapeStyle;
  /** The player's uploads, worn or not. */
  capes: CustomCape[];
}

export interface GlintCapes {
  capes: GlintCape[];
  equipped: GlintEquip;
}

/**
 * How Glint capes are drawn on this computer: the player's own choices, kept in a file
 * the launcher and the game both read and write.
 */
export interface CapeSettings {
  /** Glint capes move like cloth instead of the game's stiff cape. */
  wavy: boolean;
  /** 0 to 100: stiff and quick to settle, to loose and trailing. */
  flow: number;
  /** 0 to 100: a breeze that stirs the cape when standing still. */
  wind: number;
  /** 0 to 100: ripples that run down the cape when moving. */
  wave: number;
  /** Show other players' Glint capes, not only your own. */
  others: boolean;
  /** Blocks: players further away keep the game's stiff cape. */
  wavy_distance: number;
}

export const DEFAULT_CAPE_SETTINGS: CapeSettings = {
  wavy: false,
  flow: 60,
  wind: 30,
  wave: 40,
  others: true,
  wavy_distance: 32,
};

export const ipc = {
  systemInfo: () => invoke<SystemInfo>("system_info"),
  getSettings: () => invoke<Settings>("get_settings"),
  saveSettings: (settings: SettingsInput) => invoke<Settings>("save_settings", { settings }),
  playSessions: () => invoke<PlaySessions>("play_sessions"),
  getPreferences: () => invoke<Preferences>("get_preferences"),
  savePreferences: (preferences: Preferences) =>
    invoke<Preferences>("save_preferences", { preferences }),
  /** Whether new instances start with the Glint mod's in-game setup. The game can change it too. */
  setupNewInstances: () => invoke<boolean>("setup_new_instances"),
  setSetupNewInstances: (wanted: boolean) => invoke<void>("set_setup_new_instances", { wanted }),
  openDataFolder: () => invoke<void>("open_data_folder"),

  listBackgrounds: () => invoke<Backgrounds>("list_backgrounds"),
  /** Adds a picture from a file on disk and chooses it. */
  addBackground: (path: string) => invoke<Backgrounds>("add_background", { path }),
  selectBackground: (name: string) => invoke<Backgrounds>("select_background", { name }),
  /** Moves the picture to the Recycle Bin. */
  removeBackground: (name: string) => invoke<Backgrounds>("remove_background", { name }),
  /** JPEG bytes of a small version, for the picker. */
  backgroundThumbnail: (name: string) =>
    invoke<ArrayBuffer>("background_thumbnail", { name }),

  listGameVersions: (includeSnapshots: boolean) =>
    invoke<GameVersions>("list_game_versions", { includeSnapshots }),
  listLoaderVersions: (mcVersion: string) =>
    invoke<LoaderVersion[]>("list_loader_versions", { mcVersion }),

  listPresets: () => invoke<Preset[]>("list_presets"),
  listInstances: () => invoke<Instance[]>("list_instances"),
  createInstance: (instance: NewInstance) => invoke<Instance>("create_instance", { new: instance }),
  updateInstance: (instance: Instance) => invoke<Instance>("update_instance", { instance }),
  deleteInstance: (id: string) => invoke<void>("delete_instance", { id }),
  duplicateInstance: (id: string) => invoke<Instance>("duplicate_instance", { id }),
  openInstanceFolder: (id: string, folder: InstanceFolder = "root") =>
    invoke<void>("open_instance_folder", { id, folder }),

  glintModSupport: (mcVersion: string) =>
    invoke<GlintModSupport>("glint_mod_support", { mcVersion }),
  /** Copies files chosen on disk into the instance's folder for this kind. */
  addContentFiles: (id: string, kind: ContentKind, paths: string[]) =>
    invoke<AddOutcome>("add_content_files", { id, kind, paths }),

  listServers: (id: string) => invoke<Server[]>("list_servers", { id }),
  /** Saves the whole list in the order given and returns it as stored. */
  saveServers: (id: string, entries: ServerEntry[]) =>
    invoke<Server[]>("save_servers", { id, entries }),
  pingServer: (address: string) => invoke<ServerStatus>("ping_server", { address }),

  /** What copying `from`'s settings into `to` would do. Changes nothing. */
  previewSettingsCopy: (from: CopySource, to: string, parts: CopyParts) =>
    invoke<CopyPlan>("preview_settings_copy", { from, to, parts }),
  copyInstanceSettings: (from: CopySource, to: string, parts: CopyParts) =>
    invoke<CopyPlan>("copy_instance_settings", { from, to, parts }),

  listProfiles: () => invoke<Profile[]>("list_profiles"),
  /** Saves the chosen parts of an instance's settings as a new profile. */
  createProfile: (name: string, instance: string, parts: CopyParts) =>
    invoke<Profile>("create_profile", { name, instance, parts }),
  /** Replaces what a profile holds with the chosen parts of an instance's settings. */
  updateProfile: (id: string, instance: string, parts: CopyParts) =>
    invoke<Profile>("update_profile", { id, instance, parts }),
  renameProfile: (id: string, name: string) => invoke<Profile>("rename_profile", { id, name }),
  duplicateProfile: (id: string) => invoke<Profile>("duplicate_profile", { id }),
  deleteProfile: (id: string) => invoke<void>("delete_profile", { id }),
  exportProfile: (id: string, path: string) => invoke<void>("export_profile", { id, path }),
  importProfile: (path: string) => invoke<Profile>("import_profile", { path }),

  listWorlds: (id: string) => invoke<World[]>("list_worlds", { id }),
  /** Moves the world to the Recycle Bin. */
  deleteWorld: (id: string, folder: string) => invoke<void>("delete_world", { id, folder }),

  listScreenshots: (id: string) => invoke<Screenshot[]>("list_screenshots", { id }),
  /** JPEG bytes of a small version, for the grid. */
  screenshotThumbnail: (id: string, name: string) =>
    invoke<ArrayBuffer>("screenshot_thumbnail", { id, name }),
  /** The original file's bytes. */
  screenshotImage: (id: string, name: string) =>
    invoke<ArrayBuffer>("screenshot_image", { id, name }),
  copyScreenshot: (id: string, name: string) => invoke<void>("copy_screenshot", { id, name }),
  /** Moves the screenshot to the Recycle Bin. */
  deleteScreenshot: (id: string, name: string) => invoke<void>("delete_screenshot", { id, name }),

  // These handle mods and resource packs alike; `kind` says which.
  modCategories: (kind: ContentKind) => invoke<ModCategory[]>("mod_categories", { kind }),
  searchMods: (request: SearchRequest) => invoke<SearchResponse>("search_mods", { request }),
  listInstanceMods: (id: string, kind: ContentKind) =>
    invoke<InstalledMod[]>("list_instance_mods", { id, kind }),
  installMod: (id: string, kind: ContentKind, source: ModSource, project: string) =>
    invoke<InstallOutcome>("install_mod", { id, kind, source, project }),
  installPresetMods: (id: string) => invoke<InstallOutcome>("install_preset_mods", { id }),
  /** The shader packs of the preset the instance was made from; run once, on creation. */
  installPresetShaders: (id: string) => invoke<InstallOutcome>("install_preset_shaders", { id }),
  /** Names and icons of Modrinth projects, by slug; unknown slugs are left out. */
  projectBriefs: (slugs: string[]) => invoke<ProjectBrief[]>("project_briefs", { slugs }),
  searchModpacks: (request: PackSearchRequest) =>
    invoke<SearchResponse>("search_modpacks", { request }),
  modpackVersions: (source: ModSource, project: string) =>
    invoke<PackVersion[]>("modpack_versions", { source, project }),
  /** Resolves when the pack's instance is made; progress comes as `modpack-progress`. */
  installModpack: (request: InstallPackRequest) =>
    invoke<PackReport>("install_modpack", { request }),
  detectLauncherInstances: () => invoke<FoundInstance[]>("detect_launcher_instances"),
  inspectImportFolder: (path: string) => invoke<FoundInstance[]>("inspect_import_folder", { path }),
  /** Like `installModpack`: progress comes as `modpack-progress`. */
  importLauncherInstance: (request: ImportRequest) =>
    invoke<PackReport>("import_launcher_instance", { request }),
  inspectPackFile: (path: string) => invoke<PackFile>("inspect_pack_file", { path }),
  installPackFile: (path: string, name: string | null, glintMod: boolean) =>
    invoke<PackReport>("install_pack_file", { path, name, glintMod }),
  exportInstance: (id: string, dest: string, options: ExportOptions) =>
    invoke<ExportReport>("export_instance", { id, dest, options }),
  setModEnabled: (id: string, kind: ContentKind, filename: string, enabled: boolean) =>
    invoke<InstalledMod>("set_mod_enabled", { id, kind, filename, enabled }),
  removeMod: (id: string, kind: ContentKind, filename: string) =>
    invoke<void>("remove_mod", { id, kind, filename }),
  checkModUpdates: (id: string, kind: ContentKind) =>
    invoke<UpdateCheck>("check_mod_updates", { id, kind }),
  updateMod: (id: string, kind: ContentKind, filename: string) =>
    invoke<InstalledMod>("update_mod", { id, kind, filename }),

  /** `join` is a server (`host` or `host:port`) to go straight into. */
  launchInstance: (id: string, offline: boolean, join: string | null = null) =>
    invoke<void>("launch_instance", { id, offline, join }),
  stopInstance: (id: string) => invoke<void>("stop_instance", { id }),
  instanceStates: () => invoke<Record<string, RunState>>("instance_states"),
  instanceLog: (id: string) => invoke<LogLine[]>("instance_log", { id }),

  authBegin: () => invoke<LoginPrompt>("auth_begin"),
  authCancel: () => invoke<void>("auth_cancel"),
  listAccounts: () => invoke<Accounts>("list_accounts"),
  setActiveAccount: (uuid: string) => invoke<Accounts>("set_active_account", { uuid }),
  removeAccount: (uuid: string) => invoke<Accounts>("remove_account", { uuid }),
  /** The account's skin as a data URL, or null if it uses a default skin. */
  accountSkin: (uuid: string) =>
    invoke<{ data_url: string; slim: boolean } | null>("account_skin", { uuid }),

  cosmeticsProfile: () => invoke<CosmeticsProfile>("cosmetics_profile"),
  uploadSkin: (path: string, slim: boolean) =>
    invoke<CosmeticsProfile>("upload_skin", { path, slim }),
  setSkinModel: (slim: boolean) => invoke<CosmeticsProfile>("set_skin_model", { slim }),
  resetSkin: () => invoke<CosmeticsProfile>("reset_skin"),
  setCape: (capeId: string | null) => invoke<CosmeticsProfile>("set_cape", { capeId }),
  skinLibrary: () => invoke<SavedSkin[]>("skin_library"),
  skinLibraryAdd: (name: string, path: string | null, slim: boolean | null) =>
    invoke<SavedSkin[]>("skin_library_add", { name, path, slim }),
  skinLibraryRemove: (id: string) => invoke<SavedSkin[]>("skin_library_remove", { id }),
  skinLibraryApply: (id: string) => invoke<CosmeticsProfile>("skin_library_apply", { id }),
  glintCapes: () => invoke<GlintCapes>("glint_capes"),
  /** `capeId` is a catalog id, or "custom" with `customId` naming one of the uploads. */
  equipGlintCape: (capeId: string | null, customId: string | null, style: CapeStyle) =>
    invoke<GlintEquip>("equip_glint_cape", { capeId, customId, style }),
  /** Adds a cape and wears it, or with `replace` gives that cape a new image. */
  uploadCustomCape: (path: string, replace: string | null, style: CapeStyle) =>
    invoke<GlintEquip>("upload_custom_cape", { path, name: null, replace, style, frameMs: null }),
  renameCustomCape: (id: string, name: string) =>
    invoke<GlintEquip>("rename_custom_cape", { id, name }),
  deleteCustomCape: (id: string) => invoke<GlintEquip>("delete_custom_cape", { id }),
  /** As last saved by the launcher or by the game's own menu. */
  capeSettings: () => invoke<CapeSettings>("cape_settings"),
  saveCapeSettings: (settings: CapeSettings) =>
    invoke<CapeSettings>("save_cape_settings", { settings }),
};
