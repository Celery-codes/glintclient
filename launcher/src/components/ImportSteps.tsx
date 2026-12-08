// The import screens of the new-instance dialog: what can be brought in (a pack
// file, or an instance of another launcher), and the screen that brings it in.
import { open as openFileDialog } from "@tauri-apps/plugin-dialog";
import { ChevronRight, FileArchive, FolderSearch, Loader2 } from "lucide-react";
import { useEffect, useRef, useState, type ReactNode } from "react";
import { plural } from "../lib/content";
import { cx } from "../lib/format";
import { useGlintModMissing } from "../lib/glintMod";
import {
  ipc,
  toAppError,
  type FoundInstance,
  type OtherLauncher,
  type PackFile,
  type PackProgress,
} from "../lib/ipc";
import { GlintModOption, InstallProgress, SITE } from "./ModpackSteps";
import { Field, Input } from "./ui";

export const LAUNCHER: Record<OtherLauncher, string> = {
  prism: "Prism Launcher",
  multimc: "MultiMC",
  modrinth: "Modrinth App",
  curseforge: "CurseForge",
  minecraft: "Minecraft Launcher",
};

/** What the user chose to import. */
export type ImportPick =
  { kind: "file"; path: string; info: PackFile } | { kind: "launcher"; found: FoundInstance };

const keyOf = (found: FoundInstance) => `${found.path}\n${found.profile ?? ""}`;

const fileName = (path: string) => path.split(/[\\/]/).pop() ?? path;

/**
 * The instances other launchers have on this machine, looked for when the screen is
 * first opened, plus any in folders the user points at. Held by the dialog, so the
 * list is still there after looking at one and coming back.
 */
export function useImportSources(active: boolean) {
  const [found, setFound] = useState<FoundInstance[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const started = useRef(false);

  useEffect(() => {
    if (!active || started.current) return;
    started.current = true;
    ipc
      .detectLauncherInstances()
      .then((list) => setFound((previous) => merge(previous ?? [], list)))
      .catch(() => setFound((previous) => previous ?? []));
  }, [active]);

  /** Ask for a pack file and look inside it. Null if none was chosen or it's no pack. */
  const pickFile = async (): Promise<ImportPick | null> => {
    setError(null);
    const path = await openFileDialog({
      title: "Choose a modpack file",
      filters: [{ name: "Modpacks", extensions: ["mrpack", "zip"] }],
    });
    if (typeof path !== "string") return null;
    setBusy(true);
    try {
      return { kind: "file", path, info: await ipc.inspectPackFile(path) };
    } catch (e) {
      setError(toAppError(e).message);
      return null;
    } finally {
      setBusy(false);
    }
  };

  /** Ask for a folder and list the instances in it. One alone is returned, to open. */
  const pickFolder = async (): Promise<ImportPick | null> => {
    setError(null);
    const path = await openFileDialog({
      title: "Choose an instance or launcher folder",
      directory: true,
    });
    if (typeof path !== "string") return null;
    setBusy(true);
    try {
      const list = await ipc.inspectImportFolder(path);
      setFound((previous) => merge(previous ?? [], list));
      const usable = list.filter((f) => !f.blocked);
      return list.length === 1 && usable[0] ? { kind: "launcher", found: usable[0] } : null;
    } catch (e) {
      setError(toAppError(e).message);
      return null;
    } finally {
      setBusy(false);
    }
  };

  return { found, error, busy, pickFile, pickFolder };
}

export type ImportSources = ReturnType<typeof useImportSources>;

function merge(have: FoundInstance[], more: FoundInstance[]): FoundInstance[] {
  const keys = new Set(have.map(keyOf));
  return [...have, ...more.filter((f) => !keys.has(keyOf(f)))];
}

/** "Minecraft 1.21.11 · Fabric 0.17.3 · 12 mods · 3 worlds" */
function describe(found: FoundInstance): string {
  return [
    found.mc_version ? `Minecraft ${found.mc_version}` : null,
    found.loader === "fabric"
      ? `Fabric${found.loader_version ? ` ${found.loader_version}` : ""}`
      : found.loader === "vanilla"
        ? "Vanilla"
        : found.loader,
    found.mods > 0 ? plural(found.mods, "mod") : null,
    found.worlds > 0 ? plural(found.worlds, "world") : null,
  ]
    .filter(Boolean)
    .join(" · ");
}

function Source({
  icon,
  title,
  children,
  disabled,
  onClick,
}: {
  icon: ReactNode;
  title: string;
  children: ReactNode;
  disabled: boolean;
  onClick: () => void;
}) {
  return (
    <button
      type="button"
      disabled={disabled}
      onClick={onClick}
      className={cx(
        "group flex items-center gap-3 rounded-lg border border-border px-4 py-3 text-left",
        "transition-[border-color,background-color] duration-150 hover:border-faint hover:bg-raised",
        "disabled:opacity-60",
      )}
    >
      <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-md bg-raised text-muted transition-colors duration-150 group-hover:bg-border group-hover:text-text">
        {icon}
      </span>
      <span className="flex min-w-0 flex-col">
        <span className="font-display text-[15px]">{title}</span>
        <span className="text-small leading-snug text-muted">{children}</span>
      </span>
    </button>
  );
}

function FoundRow({ found, onPick }: { found: FoundInstance; onPick: () => void }) {
  const blocked = found.blocked;
  return (
    <li>
      <button
        type="button"
        disabled={!!blocked}
        onClick={onPick}
        className={cx(
          "group flex w-full items-center gap-3 rounded-md border border-transparent px-3 py-2 text-left",
          "transition-colors duration-150",
          blocked ? "opacity-55" : "hover:border-border hover:bg-raised",
        )}
      >
        <span className="flex min-w-0 flex-1 flex-col">
          <span className="truncate font-semibold">{found.name}</span>
          <span className="text-small truncate text-muted">{describe(found)}</span>
        </span>
        {blocked ? (
          <span className="text-small shrink-0 whitespace-nowrap text-faint">{blocked}</span>
        ) : (
          <ChevronRight
            size={16}
            className="shrink-0 text-faint transition-[color,translate] duration-150 group-hover:translate-x-0.5 group-hover:text-accent"
          />
        )}
      </button>
    </li>
  );
}

const ORDER: OtherLauncher[] = ["prism", "multimc", "modrinth", "curseforge", "minecraft"];

/** Choose what to import: a pack file, a folder, or an instance that was found. */
export function ImportBrowser({
  sources,
  onPick,
}: {
  sources: ImportSources;
  onPick: (pick: ImportPick) => void;
}) {
  const { found, error, busy } = sources;
  const pick = (ask: () => Promise<ImportPick | null>) => async () => {
    const picked = await ask();
    if (picked) onPick(picked);
  };
  return (
    <div className="flex h-full flex-col gap-3">
      <div className="grid grid-cols-2 gap-3">
        <Source
          icon={<FileArchive size={18} />}
          title="Pack file"
          disabled={busy}
          onClick={() => void pick(sources.pickFile)()}
        >
          A .mrpack or a CurseForge .zip.
        </Source>
        <Source
          icon={<FolderSearch size={18} />}
          title="Choose a folder"
          disabled={busy}
          onClick={() => void pick(sources.pickFolder)()}
        >
          An instance or launcher that isn't listed.
        </Source>
      </div>
      {error && <p className="selectable text-small leading-snug text-danger">{error}</p>}

      <div className="-mx-2 min-h-0 flex-1 overflow-y-auto px-2">
        {!found ? (
          <p className="text-small flex items-center gap-2 px-1 py-2 text-muted">
            <Loader2 size={14} className="animate-spin" />
            Looking for other launchers
          </p>
        ) : found.length === 0 ? (
          <p className="text-small px-1 py-2 leading-snug text-muted">
            No instances from Prism Launcher, MultiMC, the Modrinth App, CurseForge or the Minecraft
            Launcher were found on this computer. If one is somewhere unusual, choose its folder.
          </p>
        ) : (
          ORDER.filter((launcher) => found.some((f) => f.launcher === launcher)).map((launcher) => (
            <section key={launcher} className="pb-2">
              <h3 className="text-small sticky top-0 z-10 bg-surface px-3 py-1.5 text-faint uppercase">
                {LAUNCHER[launcher]}
              </h3>
              <ul className="flex flex-col">
                {found
                  .filter((f) => f.launcher === launcher)
                  .map((f) => (
                    <FoundRow
                      key={keyOf(f)}
                      found={f}
                      onPick={() => onPick({ kind: "launcher", found: f })}
                    />
                  ))}
              </ul>
            </section>
          ))
        )}
      </div>
    </div>
  );
}

function Check({
  checked,
  onChange,
  title,
  children,
}: {
  checked: boolean;
  onChange: (on: boolean) => void;
  title: string;
  children: ReactNode;
}) {
  return (
    <label className="flex items-start gap-3 rounded-md border border-border px-3 py-2.5">
      <input
        type="checkbox"
        checked={checked}
        onChange={(e) => onChange(e.target.checked)}
        className="mt-1 accent-accent"
      />
      <span className="flex min-w-0 flex-col">
        <span className="font-medium">{title}</span>
        <span className="text-small leading-snug text-muted">{children}</span>
      </span>
    </label>
  );
}

/** One thing to import: what it is, what to call it, and what comes along. */
export function ImportStep({
  pick,
  name,
  onName,
  glintMod,
  onGlintMod,
  worlds,
  onWorlds,
  installing,
  progress,
}: {
  pick: ImportPick;
  name: string;
  onName: (name: string) => void;
  glintMod: boolean;
  onGlintMod: (on: boolean) => void;
  worlds: boolean;
  onWorlds: (on: boolean) => void;
  installing: boolean;
  progress: PackProgress | null;
}) {
  const found = pick.kind === "launcher" ? pick.found : null;
  const mcVersion = pick.kind === "file" ? pick.info.mc_version : pick.found.mc_version;
  const glintModMissing = useGlintModMissing(mcVersion);
  return (
    <div className="flex h-full flex-col gap-5">
      <div className="flex items-start gap-4">
        <span className="flex h-14 w-14 shrink-0 items-center justify-center rounded-md bg-raised text-muted">
          {found ? <FolderSearch size={24} /> : <FileArchive size={24} />}
        </span>
        <div className="flex min-w-0 flex-1 flex-col gap-1">
          <span className="font-display truncate text-[19px]">
            {found ? found.name : pick.kind === "file" && (pick.info.name || fileName(pick.path))}
          </span>
          <p className="leading-snug text-muted">
            {found
              ? `${LAUNCHER[found.launcher]} · ${describe(found)}`
              : pick.kind === "file" &&
                [
                  `${SITE[pick.info.format]} pack`,
                  pick.info.version && `version ${pick.info.version}`,
                  `Minecraft ${pick.info.mc_version}`,
                  plural(pick.info.files, "file"),
                ]
                  .filter(Boolean)
                  .join(" · ")}
          </p>
          <p className="selectable text-small truncate text-faint">
            {found ? found.path : pick.kind === "file" && pick.path}
          </p>
        </div>
      </div>

      {installing ? (
        <div className="mt-auto mb-auto">
          <InstallProgress progress={progress} />
        </div>
      ) : (
        <>
          <Field label="Name">
            {(id) => (
              <Input
                id={id}
                autoFocus
                value={name}
                maxLength={60}
                onChange={(e) => onName(e.target.value)}
              />
            )}
          </Field>

          <GlintModOption
            checked={glintMod}
            onChange={onGlintMod}
            title={found ? "Add the Glint client mod" : "Add the Glint client mod to this pack"}
          >
            {!glintMod
              ? found
                ? "The instance is brought over exactly as it is."
                : "The pack is installed exactly as its author made it."
              : glintModMissing
                ? `${glintModMissing} This instance plays without it.`
                : "Glint's HUD, menu and capes on top of its own mods. Added when you first play."}
          </GlintModOption>

          {found && found.worlds > 0 && (
            <Check checked={worlds} onChange={onWorlds} title="Copy its worlds">
              {plural(found.worlds, "world")}. The originals stay where they are.
            </Check>
          )}

          {found && (
            <p className="text-small mt-auto leading-snug text-faint">
              {found.launcher === "minecraft"
                ? "Mods, mod settings, resource packs, shader packs, game options and the server list are copied."
                : "Mods, settings, resource packs, shader packs and the server list are copied. Screenshots and logs stay behind."}{" "}
              {found.loader === "vanilla" &&
                "This is a vanilla instance: Glint adds Fabric, which runs the same worlds and settings. "}
              Nothing changes in {LAUNCHER[found.launcher]}.
            </p>
          )}
        </>
      )}
    </div>
  );
}
