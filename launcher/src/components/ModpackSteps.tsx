// The modpack screens of the new-instance dialog: a browser over Modrinth and
// CurseForge, and the screen that installs the chosen pack.
import { listen } from "@tauri-apps/api/event";
import { openUrl } from "@tauri-apps/plugin-opener";
import { ChevronRight, ExternalLink, Loader2, Search } from "lucide-react";
import { useEffect, useRef, useState, type ReactNode } from "react";
import { cx, formatBytes, formatCount } from "../lib/format";
import { useGlintModMissing } from "../lib/glintMod";
import {
  ipc,
  toAppError,
  type ModSource,
  type PackProgress,
  type PackReport,
  type PackSearchRequest,
  type PackVersion,
  type SearchHit,
} from "../lib/ipc";
import { ModIcon } from "./ModIcon";
import { Button, Field, Input, Select } from "./ui";

export const SITE: Record<ModSource, string> = { modrinth: "Modrinth", curseforge: "CurseForge" };

interface Results {
  hits: SearchHit[];
  hasMore: boolean;
  warnings: string[];
}

/**
 * The pack search, held by the dialog so the query and results are still there after
 * looking at a pack and coming back.
 */
export function usePackSearch(active: boolean) {
  const [text, setText] = useState("");
  const [debouncedText, setDebouncedText] = useState("");
  const [source, setSource] = useState<PackSearchRequest["source"]>("all");
  const [results, setResults] = useState<Results | null>(null);
  const [page, setPage] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  // Guards against a slow response for an old query overwriting a newer one.
  const requestId = useRef(0);

  useEffect(() => {
    const timer = setTimeout(() => setDebouncedText(text), 300);
    return () => clearTimeout(timer);
  }, [text]);

  const search = async (pageToLoad: number) => {
    const id = ++requestId.current;
    setLoading(true);
    setError(null);
    try {
      const response = await ipc.searchModpacks({
        text: debouncedText,
        source,
        page: pageToLoad,
      });
      if (id !== requestId.current) return;
      setPage(pageToLoad);
      setResults((previous) => ({
        hits: pageToLoad === 0 ? response.hits : [...(previous?.hits ?? []), ...response.hits],
        hasMore: response.has_more,
        warnings: response.warnings,
      }));
    } catch (e) {
      if (id !== requestId.current) return;
      setError(toAppError(e).message);
      if (pageToLoad === 0) setResults(null);
    } finally {
      if (id === requestId.current) setLoading(false);
    }
  };

  // Nothing is asked of the sites until the screen is first opened; after that any
  // change to the query starts again from the first page.
  const started = useRef(false);
  useEffect(() => {
    if (!active && !started.current) return;
    started.current = true;
    void search(0);
    // `search` reads the same values listed here.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [active, debouncedText, source]);

  return {
    text,
    setText,
    source,
    setSource,
    results,
    loading,
    error,
    more: () => void search(page + 1),
  };
}

export type PackSearch = ReturnType<typeof usePackSearch>;

function PackRow({ hit, onPick }: { hit: SearchHit; onPick: () => void }) {
  return (
    <li>
      <button
        type="button"
        // A pack whose author keeps downloads to its own page can only be opened there.
        onClick={hit.downloadable ? onPick : () => void openUrl(hit.page_url)}
        title={
          hit.downloadable
            ? undefined
            : "This pack's author only allows downloads from its CurseForge page"
        }
        className={cx(
          "group flex w-full items-center gap-3 rounded-md border border-transparent px-3 py-2.5 text-left",
          "transition-colors duration-150 hover:border-border hover:bg-raised",
        )}
      >
        <ModIcon url={hit.icon_url} size={40} />
        <span className="flex min-w-0 flex-1 flex-col">
          <span className="flex items-baseline gap-2">
            <span className="truncate font-semibold">{hit.title}</span>
            {hit.author && <span className="text-small shrink-0 text-faint">by {hit.author}</span>}
          </span>
          <span className="text-small truncate text-muted">{hit.description}</span>
        </span>
        <span className="text-small flex w-36 shrink-0 flex-col items-end whitespace-nowrap text-faint">
          <span>{SITE[hit.source]}</span>
          <span className="tabular-nums">{formatCount(hit.downloads)} downloads</span>
        </span>
        {hit.downloadable ? (
          <ChevronRight
            size={16}
            className="shrink-0 text-faint transition-[color,translate] duration-150 group-hover:translate-x-0.5 group-hover:text-accent"
          />
        ) : (
          <ExternalLink size={15} className="shrink-0 text-faint" />
        )}
      </button>
    </li>
  );
}

/** Search both sites for Fabric modpacks and pick one. */
export function PackBrowser({
  search,
  onPick,
}: {
  search: PackSearch;
  onPick: (hit: SearchHit) => void;
}) {
  const { results, loading, error } = search;
  return (
    <div className="flex h-full flex-col gap-3">
      <div className="flex gap-2">
        <div className="relative min-w-0 flex-1">
          <Search
            size={16}
            className="pointer-events-none absolute top-1/2 left-3 -translate-y-1/2 text-faint"
          />
          <Input
            autoFocus
            className="pl-9"
            placeholder="Search modpacks"
            aria-label="Search modpacks"
            value={search.text}
            onChange={(e) => search.setText(e.target.value)}
          />
        </div>
        <Select
          className="w-40"
          aria-label="Site"
          value={search.source}
          onChange={(e) => search.setSource(e.target.value as PackSearchRequest["source"])}
        >
          <option value="all">All sites</option>
          <option value="modrinth">Modrinth</option>
          <option value="curseforge">CurseForge</option>
        </Select>
      </div>

      <div className="-mx-2 min-h-0 flex-1 overflow-y-auto px-2">
        {error ? (
          <p className="selectable text-small px-1 py-2 text-danger">{error}</p>
        ) : !results ? (
          <p className="text-small flex items-center gap-2 px-1 py-2 text-muted">
            <Loader2 size={14} className="animate-spin" />
            Searching
          </p>
        ) : results.hits.length === 0 ? (
          <p className="text-small px-1 py-2 text-muted">
            No Fabric modpacks match. Glint runs Fabric packs only, so packs for Forge, NeoForge and
            Quilt aren't listed.
          </p>
        ) : (
          <>
            {results.warnings.map((warning) => (
              <p key={warning} className="selectable text-small px-1 pb-2 text-warning">
                {warning}
              </p>
            ))}
            <ul className={cx("flex flex-col", loading && "opacity-60")}>
              {results.hits.map((hit) => (
                <PackRow
                  key={`${hit.source}/${hit.project_id}`}
                  hit={hit}
                  onPick={() => onPick(hit)}
                />
              ))}
            </ul>
            {results.hasMore && (
              <div className="flex justify-center py-2">
                <Button size="sm" disabled={loading} onClick={search.more}>
                  {loading ? "Loading…" : "Show more"}
                </Button>
              </div>
            )}
          </>
        )}
      </div>
    </div>
  );
}

const STAGES: Record<string, string> = {
  pack: "Downloading the pack",
  overrides: "Copying the pack's settings",
  files: "Downloading its files",
  copy: "Copying the instance",
};

/** The pack being installed: what stage it is at, and how far through the files. */
export function InstallProgress({ progress }: { progress: PackProgress | null }) {
  const counted = progress?.stage === "files" && progress.total > 0;
  const fraction = counted && progress ? progress.done / progress.total : null;
  return (
    <div className="flex flex-col gap-2" role="status">
      <div className="flex items-baseline justify-between gap-3">
        <span className="font-medium">{STAGES[progress?.stage ?? "pack"] ?? "Installing"}</span>
        {counted && progress && (
          <span className="text-small text-muted tabular-nums">
            {progress.done} of {progress.total}
          </span>
        )}
      </div>
      <div className="h-1.5 overflow-hidden rounded-full bg-raised">
        <div
          className={cx(
            "h-full rounded-full bg-accent transition-[width] duration-200",
            fraction === null && "w-1/3 animate-pulse",
          )}
          style={fraction === null ? undefined : { width: `${Math.max(2, fraction * 100)}%` }}
        />
      </div>
      <p className="text-small leading-snug text-faint">
        You can close this window. The instance appears in your list when it is ready.
      </p>
    </div>
  );
}

/** What a finished install couldn't get, when there is anything to say. */
export function PackIssues({ report }: { report: PackReport }) {
  return (
    <div className="flex flex-col gap-4">
      <p className="text-muted">
        {report.installed} {report.installed === 1 ? "file was" : "files were"} installed. Some need
        your attention before the pack is complete.
      </p>
      {report.manual.length > 0 && (
        <section className="flex flex-col gap-1.5">
          <h3 className="font-medium">Download these yourself</h3>
          <p className="text-small leading-snug text-muted">
            Their authors only allow downloads from their own pages. Save each file into the
            instance's folder for it: mods, resourcepacks or shaderpacks.
          </p>
          <ul className="flex flex-col">
            {report.manual.map((item) => (
              <li key={item.page_url} className="flex items-center justify-between gap-3 py-1">
                <span className="selectable truncate">{item.title}</span>
                <Button
                  size="sm"
                  icon={<ExternalLink size={14} />}
                  onClick={() => void openUrl(item.page_url)}
                >
                  Open page
                </Button>
              </li>
            ))}
          </ul>
        </section>
      )}
      {report.failed.length > 0 && (
        <section className="flex flex-col gap-1.5">
          <h3 className="font-medium">Couldn't be installed</h3>
          <ul className="text-small flex flex-col gap-1.5">
            {report.failed.map((failure) => (
              <li key={failure.project} className="selectable">
                <div className="truncate text-text">{failure.project}</div>
                <div className="text-muted">{failure.message}</div>
              </li>
            ))}
          </ul>
        </section>
      )}
    </div>
  );
}

/** The choice of having the Glint mod in an instance that comes from elsewhere. */
export function GlintModOption({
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
    <label
      className={cx(
        "flex items-start gap-3 rounded-md border px-3 py-2.5 transition-colors",
        checked ? "border-accent/45 bg-accent/[0.06]" : "border-border",
      )}
    >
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

function versionLabel(version: PackVersion): string {
  const minecraft = version.mc_versions.join(", ");
  const kind = version.release_type === "release" ? "" : ` (${version.release_type})`;
  return `${version.name}${kind}${minecraft ? ` · Minecraft ${minecraft}` : ""}`;
}

/** The versions of a pack, and which one is chosen. */
export function usePackVersions(hit: SearchHit | null) {
  const [versions, setVersions] = useState<PackVersion[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [chosen, setChosen] = useState<string | null>(null);
  const key = hit ? `${hit.source}/${hit.project_id}` : null;
  useEffect(() => {
    setVersions(null);
    setError(null);
    setChosen(null);
    if (!hit) return;
    let current = true;
    ipc
      .modpackVersions(hit.source, hit.project_id)
      .then((list) => current && setVersions(list))
      .catch((e) => current && setError(toAppError(e).message));
    return () => {
      current = false;
    };
    // The pack is the same one for as long as its key is.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [key]);
  // Until one is picked: the newest release, else the newest of any kind.
  const version =
    versions?.find((v) => v.id === chosen) ??
    versions?.find((v) => v.release_type === "release") ??
    versions?.[0] ??
    null;
  return { versions, version, setChosen, error };
}

export type PackVersions = ReturnType<typeof usePackVersions>;

/** Listens for how far the install has got while one is running. */
export function usePackProgress(installing: boolean): PackProgress | null {
  const [progress, setProgress] = useState<PackProgress | null>(null);
  useEffect(() => {
    if (!installing) return;
    setProgress(null);
    const stop = listen<PackProgress>("modpack-progress", (e) => setProgress(e.payload));
    return () => {
      void stop.then((unlisten) => unlisten());
    };
  }, [installing]);
  return progress;
}

/** One pack: what it is, which version to install, and what to call the instance. */
export function PackStep({
  hit,
  packVersions,
  name,
  onName,
  glintMod,
  onGlintMod,
  installing,
  progress,
}: {
  hit: SearchHit;
  packVersions: PackVersions;
  name: string;
  onName: (name: string) => void;
  glintMod: boolean;
  onGlintMod: (on: boolean) => void;
  installing: boolean;
  progress: PackProgress | null;
}) {
  const { versions, version, error } = packVersions;
  const glintModMissing = useGlintModMissing(version?.mc_versions[0] ?? null);
  return (
    <div className="flex h-full flex-col gap-5">
      <div className="flex items-start gap-4">
        <ModIcon url={hit.icon_url} size={64} />
        <div className="flex min-w-0 flex-1 flex-col gap-1">
          <div className="flex items-baseline gap-2">
            <span className="font-display truncate text-[19px]">{hit.title}</span>
            {hit.author && <span className="text-small shrink-0 text-faint">by {hit.author}</span>}
          </div>
          <p className="line-clamp-3 leading-snug text-muted">{hit.description}</p>
          <div className="text-small mt-0.5 flex items-center gap-3 text-faint">
            <span>{SITE[hit.source]}</span>
            <span className="tabular-nums">{formatCount(hit.downloads)} downloads</span>
            <button
              type="button"
              onClick={() => void openUrl(hit.page_url)}
              className="flex items-center gap-1 text-muted hover:text-accent"
            >
              <ExternalLink size={13} />
              Open page
            </button>
          </div>
        </div>
      </div>

      {installing ? (
        <div className="mt-auto mb-auto">
          <InstallProgress progress={progress} />
        </div>
      ) : (
        <>
          <div className="grid grid-cols-2 gap-3">
            <Field label="Name">
              {(id) => (
                <Input
                  id={id}
                  value={name}
                  maxLength={60}
                  onChange={(e) => onName(e.target.value)}
                />
              )}
            </Field>
            <Field
              label="Version"
              hint={
                version && version.size > 0 ? `${formatBytes(version.size)} pack file` : undefined
              }
            >
              {(id) => (
                <Select
                  id={id}
                  value={version?.id ?? ""}
                  disabled={!versions || versions.length === 0}
                  onChange={(e) => packVersions.setChosen(e.target.value)}
                >
                  {!versions && <option value="">{error ? "Unavailable" : "Loading…"}</option>}
                  {versions?.length === 0 && <option value="">No Fabric versions</option>}
                  {versions?.map((v) => (
                    <option key={v.id} value={v.id}>
                      {versionLabel(v)}
                    </option>
                  ))}
                </Select>
              )}
            </Field>
          </div>

          <GlintModOption
            checked={glintMod}
            onChange={onGlintMod}
            title="Add the Glint client mod to this pack"
          >
            {!glintMod
              ? "The pack is installed exactly as its author made it."
              : glintModMissing
                ? `${glintModMissing} This pack plays without it.`
                : "Glint's HUD, menu and capes on top of the pack's own mods. Added when you first play."}
          </GlintModOption>

          {versions?.length === 0 && (
            <p className="text-small leading-snug text-warning">
              This pack has no version for Fabric, so Glint can't install it.
            </p>
          )}
        </>
      )}
    </div>
  );
}
