import { Check, ChevronRight, FolderInput, Hammer, Package } from "lucide-react";
import { useEffect, useRef, useState, type ReactNode } from "react";
import { useNavigate } from "react-router-dom";
import { plural } from "../lib/content";
import { cx, formatMemory } from "../lib/format";
import {
  ipc,
  toAppError,
  type CopyParts,
  type CopyPlan,
  type Instance,
  type PackReport,
  type Preset,
  type SearchHit,
} from "../lib/ipc";
import { useGlintModMissing } from "../lib/glintMod";
import { sectioned, useProjectBriefs } from "../lib/presetMods";
import { recommendedLoader, useGameVersions, useLoaderVersions } from "../lib/useVersions";
import { useInstances } from "../stores/instances";
import { useMods, useShaders } from "../stores/content";
import { parseSource, useProfiles } from "../stores/profiles";
import { toast } from "../stores/toasts";
import {
  ALL_PARTS,
  CopySummary,
  PartsChooser,
  SourceOptions,
  availableFrom,
  needsReview,
  partsIn,
} from "./CopySettings";
import {
  ImportBrowser,
  ImportStep,
  LAUNCHER,
  useImportSources,
  type ImportPick,
} from "./ImportSteps";
import {
  PackBrowser,
  PackIssues,
  PackStep,
  SITE,
  usePackProgress,
  usePackSearch,
  usePackVersions,
} from "./ModpackSteps";
import { ModIcon } from "./ModIcon";
import { Button, Dialog, Field, Input, Select, Sparkle } from "./ui";

/** The screens of the dialog: the chooser, then one or two per way of starting.
 *  `pack` is the modpack picked on `modpacks`, `importing` what was picked on `import`. */
type Step = "choose" | "glint" | "scratch" | "modpacks" | "pack" | "import" | "importing";

const TITLES: Record<Step, string> = {
  choose: "New instance",
  glint: "Glint presets",
  scratch: "From scratch",
  modpacks: "Modpacks",
  pack: "Install modpack",
  import: "Import",
  importing: "Import instance",
};

/** Every screen's body is this tall, so the dialog doesn't change size between them. */
const BODY = "h-[26.5rem]";

/**
 * What every way of making an instance asks for: a name, the Minecraft version and
 * loader, and settings to bring along. Held by the dialog, so the choices survive
 * going back to the chooser.
 */
function useDetails() {
  const instances = useInstances((s) => s.instances);
  const profiles = useProfiles((s) => s.profiles);
  // Until the user types a name, each screen suggests its own.
  const [customName, setCustomName] = useState<string | null>(null);
  const [snapshots, setSnapshots] = useState(false);
  const [mcVersion, setMcVersion] = useState<string | null>(null);
  const [loaderChoice, setLoaderChoice] = useState<string | null>(null);
  // An instance or saved profile to take settings from; empty for none.
  const [copyFrom, setCopyFrom] = useState("");
  const [parts, setParts] = useState<CopyParts>(ALL_PARTS);

  const versions = useGameVersions(snapshots);
  const { loaders, error: loaderError } = useLoaderVersions(mcVersion);

  useEffect(() => {
    void useProfiles
      .getState()
      .load()
      .catch(() => {});
  }, []);

  // Default to the newest release once the list arrives, and again if the selected
  // version drops out of the list (a snapshot, after hiding snapshots).
  useEffect(() => {
    if (!versions.data) return;
    const list = versions.data.versions;
    if (mcVersion && list.some((v) => v.id === mcVersion)) return;
    const latest = list.find((v) => v.id === versions.data?.latest_release) ?? list[0];
    if (latest) setMcVersion(latest.id);
  }, [versions.data, mcVersion]);

  const loader =
    loaders && loaderChoice && loaders.some((l) => l.version === loaderChoice)
      ? loaderChoice
      : loaders
        ? recommendedLoader(loaders)
        : null;

  // What the settings come from, for its name and the Minecraft version that saved them.
  const source = parseSource(copyFrom);
  const copySource =
    (source?.kind === "profile"
      ? profiles.find((p) => p.id === source.id)
      : instances.find((i) => i.id === source?.id)) ?? null;
  // A profile only has the kinds of settings it was saved with, and never packs.
  const available = availableFrom(copyFrom, profiles);
  const taken = partsIn(parts, available);
  const copies = source !== null && copySource !== null && Object.values(taken).some(Boolean);

  return {
    instances,
    profiles,
    customName,
    setCustomName,
    snapshots,
    setSnapshots,
    versions,
    mcVersion,
    setMcVersion: (version: string) => {
      setMcVersion(version);
      setLoaderChoice(null);
    },
    loaders,
    loader,
    setLoaderChoice,
    copyFrom,
    setCopyFrom,
    parts,
    setParts,
    source,
    copySource,
    available,
    taken,
    copies,
    loadError: versions.error ?? loaderError,
    glintModMissing: useGlintModMissing(mcVersion),
  };
}

type Details = ReturnType<typeof useDetails>;

function VersionField({ details, hint }: { details: Details; hint?: ReactNode }) {
  const { versions, mcVersion } = details;
  return (
    <Field label="Minecraft version" hint={hint}>
      {(id) => (
        <Select
          id={id}
          value={mcVersion ?? ""}
          disabled={!versions.data}
          onChange={(e) => details.setMcVersion(e.target.value)}
        >
          {!versions.data && <option value="">Loading…</option>}
          {versions.data?.versions.map((v) => (
            <option key={v.id} value={v.id}>
              {v.id}
              {v.id === versions.data?.latest_release ? " (latest)" : ""}
            </option>
          ))}
        </Select>
      )}
    </Field>
  );
}

/** Where settings are brought from. Nothing when there is no instance or profile
 *  to take them from. */
function CopySourceField({ details }: { details: Details }) {
  const { instances, profiles, copyFrom } = details;
  if (instances.length === 0 && profiles.length === 0) return null;
  return (
    <Field label="Copy settings from">
      {(id) => (
        <Select id={id} value={copyFrom} onChange={(e) => details.setCopyFrom(e.target.value)}>
          <option value="">Nothing, start fresh</option>
          <SourceOptions instances={instances} profiles={profiles} />
        </Select>
      )}
    </Field>
  );
}

/** Which kinds of settings to bring, once a source is chosen. */
function CopyPartsFields({ details, busy }: { details: Details; busy: boolean }) {
  const { copySource, mcVersion } = details;
  if (!copySource) return null;
  return (
    <div className="flex flex-col gap-1.5">
      <PartsChooser
        compact
        parts={details.parts}
        onChange={details.setParts}
        disabled={busy}
        available={details.available}
      />
      <p className="text-small leading-snug text-faint">
        {copySource.mc_version !== mcVersion
          ? `Saved by Minecraft ${copySource.mc_version}: anything ${mcVersion ?? "this version"} doesn't have is skipped, and listed once the instance is made.`
          : "The server list, worlds and mods are never copied."}
      </p>
    </div>
  );
}

/** A small uppercase heading over a group of fields. */
function Heading({ children }: { children: ReactNode }) {
  return <h3 className="text-small text-faint uppercase">{children}</h3>;
}

/** One way of starting, on the chooser. */
function Way({
  icon,
  title,
  children,
  soon,
  onClick,
}: {
  icon: ReactNode;
  title: string;
  children: ReactNode;
  /** Not built yet: shown, so the choices are complete, but it can't be picked. */
  soon?: boolean;
  onClick?: () => void;
}) {
  return (
    <button
      type="button"
      disabled={soon}
      onClick={onClick}
      className={cx(
        "group flex flex-col gap-3 rounded-lg border border-border p-4 text-left",
        "transition-[border-color,background-color] duration-150",
        soon ? "opacity-55" : "hover:border-faint hover:bg-raised",
      )}
    >
      <span className="flex items-center justify-between">
        <span
          className={cx(
            "flex h-9 w-9 items-center justify-center rounded-md bg-raised text-muted",
            "transition-colors duration-150",
            !soon && "group-hover:bg-border group-hover:text-text",
          )}
        >
          {icon}
        </span>
        {soon && (
          <span className="text-small rounded-sm border border-border px-1.5 text-faint">Soon</span>
        )}
      </span>
      <span className="flex flex-col gap-1">
        <span className="font-display text-[15px]">{title}</span>
        <span className="text-small leading-snug text-muted">{children}</span>
      </span>
    </button>
  );
}

function Chooser({ presets, onPick }: { presets: Preset[]; onPick: (step: Step) => void }) {
  return (
    <div className="flex h-full flex-col gap-3">
      <p className="text-muted">How do you want to start?</p>

      {/* Glint's own setups lead: they are what a new player most likely wants. */}
      <button
        type="button"
        onClick={() => onPick("glint")}
        className={cx(
          "group flex flex-1 items-center gap-5 rounded-lg border border-accent/35 bg-accent/[0.07] px-6 text-left",
          "transition-[border-color,background-color] duration-150 hover:border-accent/70 hover:bg-accent/[0.11]",
        )}
      >
        <span className="flex h-14 w-14 shrink-0 items-center justify-center rounded-md bg-accent text-on-accent">
          <Sparkle size={26} />
        </span>
        <span className="flex min-w-0 flex-1 flex-col gap-1.5">
          <span className="font-display text-[19px]">Glint presets</span>
          <span className="max-w-md leading-snug text-muted">
            Ready-made setups built around the Glint mod. Pick one and play.
          </span>
          {presets.length > 0 && (
            <span className="text-small mt-1 flex flex-wrap gap-1.5 text-text">
              {presets.map((p) => (
                <span key={p.id} className="rounded-sm bg-accent/15 px-2 py-0.5">
                  {p.name}
                </span>
              ))}
            </span>
          )}
        </span>
        <ChevronRight
          size={20}
          className="shrink-0 text-accent transition-transform duration-150 group-hover:translate-x-1"
        />
      </button>

      <div className="grid grid-cols-3 gap-3">
        <Way icon={<Package size={18} />} title="Modpack" onClick={() => onPick("modpacks")}>
          Browse packs from Modrinth and CurseForge.
        </Way>
        <Way icon={<FolderInput size={18} />} title="Import" onClick={() => onPick("import")}>
          Bring in a pack file, or an instance from another launcher.
        </Way>
        <Way icon={<Hammer size={18} />} title="From scratch" onClick={() => onPick("scratch")}>
          A clean Fabric instance. Choose the version and add mods yourself.
        </Way>
      </div>
    </div>
  );
}

/** What the picked preset is, under the list of presets. */
function PresetAbout({ preset }: { preset: Preset }) {
  return (
    <div className="flex flex-col gap-2.5 px-1">
      <p className="text-[13px] leading-snug text-muted">{preset.description}</p>
      <ul className="flex flex-col gap-1.5 text-[13px] leading-snug">
        {preset.highlights.map((line) => (
          <li key={line} className="flex items-start gap-2">
            <Check size={14} className="mt-0.5 shrink-0 text-accent" />
            <span>{line}</span>
          </li>
        ))}
      </ul>
    </div>
  );
}

/** One thing a preset installs: its icon and full name. */
function PresetItem({ icon, name }: { icon: ReactNode; name: string }) {
  return (
    <li className="flex min-w-0 items-center gap-2.5">
      {icon}
      <span className="min-w-0 text-[13px] leading-tight [overflow-wrap:anywhere]">{name}</span>
    </li>
  );
}

function PresetGroup({
  title,
  count,
  children,
}: {
  title: string;
  count: number;
  children: ReactNode;
}) {
  return (
    <section className="flex flex-col gap-2">
      <h4 className="text-small flex items-center gap-2 text-faint uppercase">
        <span className="text-muted">{title}</span>
        <span>{count}</span>
        <span className="h-px flex-1 bg-border" />
      </h4>
      <ul className="grid grid-cols-2 gap-x-4 gap-y-2">{children}</ul>
    </section>
  );
}

/** Everything the preset installs, in sections, two to a row. */
function PresetContents({ preset }: { preset: Preset }) {
  const briefs = useProjectBriefs([...preset.mods, ...preset.shaders].map((m) => m.project));
  const sections = sectioned(preset.mods, briefs);
  return (
    <div className="flex min-h-0 min-w-0 flex-col rounded-lg border border-border bg-raised/50">
      <div className="flex items-baseline justify-between gap-3 border-b border-border px-4 py-2.5">
        <Heading>
          {plural(preset.mods.length, "mod")}
          {preset.shaders.length > 0 && ` and ${plural(preset.shaders.length, "shader pack")}`}
        </Heading>
        <span className="text-small text-faint">{formatMemory(preset.memory_mb)} memory</span>
      </div>
      <div className="flex min-h-0 flex-col gap-4 overflow-y-auto px-4 py-3">
        <ul>
          <PresetItem
            icon={
              <span className="flex h-6 w-6 shrink-0 items-center justify-center rounded-md bg-accent text-on-accent">
                <Sparkle size={14} />
              </span>
            }
            name="Glint"
          />
        </ul>
        {sections.map((section) => (
          <PresetGroup key={section.title} title={section.title} count={section.items.length}>
            {section.items.map(({ slug, name }) => (
              <PresetItem
                key={slug}
                icon={<ModIcon url={briefs.get(slug)?.icon_url ?? null} size={24} />}
                name={name}
              />
            ))}
          </PresetGroup>
        ))}
        {preset.shaders.length > 0 && (
          <PresetGroup title="Shader packs" count={preset.shaders.length}>
            {preset.shaders.map(({ project }) => (
              <PresetItem
                key={project}
                icon={
                  <ModIcon
                    url={briefs.get(project)?.icon_url ?? null}
                    kind="shaderpacks"
                    size={24}
                  />
                }
                name={briefs.get(project)?.title ?? project}
              />
            ))}
          </PresetGroup>
        )}
      </div>
    </div>
  );
}

function PresetStep({
  presets,
  presetId,
  onPreset,
  details,
  name,
  busy,
}: {
  presets: Preset[];
  presetId: string | null;
  onPreset: (id: string) => void;
  details: Details;
  name: string;
  busy: boolean;
}) {
  const preset = presets.find((p) => p.id === presetId) ?? presets[0];
  const { glintModMissing, mcVersion } = details;
  const hasSources = details.instances.length > 0 || details.profiles.length > 0;
  return (
    <div className="flex h-full flex-col gap-4">
      <div className="grid min-h-0 flex-1 grid-cols-[15rem_minmax(0,1fr)] gap-3">
        <div className="flex min-h-0 flex-col gap-3 overflow-y-auto">
          <div className="flex flex-col gap-1.5" role="radiogroup" aria-label="Preset">
            {presets.map((p) => {
              const selected = p.id === preset?.id;
              return (
                <button
                  key={p.id}
                  type="button"
                  role="radio"
                  aria-checked={selected}
                  onClick={() => onPreset(p.id)}
                  className={cx(
                    "relative flex flex-col gap-0.5 rounded-md border py-2.5 pr-3 pl-4 text-left transition-colors",
                    selected
                      ? "border-accent/60 bg-accent/[0.08]"
                      : "border-transparent hover:bg-raised",
                  )}
                >
                  {selected && (
                    <span className="absolute top-2.5 bottom-2.5 left-1.5 w-0.5 rounded-full bg-accent" />
                  )}
                  <span className="font-display text-[15px]">{p.name}</span>
                  <span className="text-small leading-snug text-muted">{p.tagline}</span>
                </button>
              );
            })}
          </div>
          {preset && <PresetAbout preset={preset} />}
        </div>
        {preset && <PresetContents preset={preset} />}
      </div>

      <div
        className={cx(
          "grid gap-3",
          hasSources
            ? "grid-cols-[minmax(0,1fr)_10rem_minmax(0,1fr)]"
            : "grid-cols-[minmax(0,1fr)_11rem]",
        )}
      >
        <Field label="Name">
          {(id) => (
            <Input
              id={id}
              value={name}
              maxLength={60}
              onChange={(e) => details.setCustomName(e.target.value)}
            />
          )}
        </Field>
        <VersionField details={details} />
        <CopySourceField details={details} />
      </div>
      <CopyPartsFields details={details} busy={busy} />
      {glintModMissing && (
        <p className="text-small leading-snug text-warning">
          {glintModMissing} An instance on {mcVersion} gets the preset's mods, but plays without
          Glint's HUD and capes.
        </p>
      )}
    </div>
  );
}

function ScratchStep({
  details,
  name,
  glintMod,
  onGlintMod,
  busy,
}: {
  details: Details;
  name: string;
  glintMod: boolean;
  onGlintMod: (on: boolean) => void;
  busy: boolean;
}) {
  const { loaders, loader, glintModMissing, mcVersion } = details;
  return (
    <div className="flex flex-col gap-4">
      <div className="grid grid-cols-[minmax(0,1fr)_11rem_10rem] gap-3">
        <Field label="Name">
          {(id) => (
            <Input
              id={id}
              autoFocus
              value={name}
              maxLength={60}
              onChange={(e) => details.setCustomName(e.target.value)}
            />
          )}
        </Field>
        <VersionField
          details={details}
          hint={
            <label className="flex w-fit items-center gap-2">
              <input
                type="checkbox"
                checked={details.snapshots}
                onChange={(e) => details.setSnapshots(e.target.checked)}
                className="accent-accent"
              />
              Show snapshots
            </label>
          }
        />
        <Field label="Fabric Loader">
          {(id) => (
            <Select
              id={id}
              value={loader ?? ""}
              disabled={!loaders}
              onChange={(e) => details.setLoaderChoice(e.target.value)}
            >
              {!loaders && <option value="">Loading…</option>}
              {loaders?.map((l) => (
                <option key={l.version} value={l.version}>
                  {l.version}
                  {l.stable ? "" : " (unstable)"}
                </option>
              ))}
            </Select>
          )}
        </Field>
      </div>

      <label
        className={cx(
          "flex items-start gap-3 rounded-md border px-3 py-2.5 transition-colors",
          glintMod ? "border-accent/45 bg-accent/[0.06]" : "border-border",
        )}
      >
        <input
          type="checkbox"
          checked={glintMod}
          onChange={(e) => onGlintMod(e.target.checked)}
          className="mt-1 accent-accent"
        />
        <span className="flex min-w-0 flex-col">
          <span className="font-medium">Include the Glint client mod</span>
          <span className="text-small leading-snug text-muted">
            {!glintMod
              ? "Plain Fabric: the game runs without Glint's HUD, menu and capes."
              : glintModMissing
                ? `${glintModMissing} An instance on ${mcVersion} plays without it.`
                : "The HUD, menu and capes, with Fabric API, which it needs. Added when you first play."}
          </span>
        </span>
      </label>

      <CopySourceField details={details} />
      <CopyPartsFields details={details} busy={busy} />
    </div>
  );
}

export function NewInstanceDialog({ onClose }: { onClose: () => void }) {
  const navigate = useNavigate();
  const create = useInstances((s) => s.create);

  const [step, setStep] = useState<Step>("choose");
  // Which way the last move went, for the direction the next screen slides in from.
  const [back, setBack] = useState(false);
  const [presets, setPresets] = useState<Preset[]>([]);
  const [presetId, setPresetId] = useState<string | null>(null);
  // Asked only from scratch; a preset is built around the mod.
  const [glintMod, setGlintMod] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  // Set when the instance is made and the settings copy left something to read.
  const [copied, setCopied] = useState<{
    instance: Instance;
    plan: CopyPlan;
  } | null>(null);
  const details = useDetails();

  // The modpack screens: the search, the pack picked from it, and its installation.
  const [pack, setPack] = useState<SearchHit | null>(null);
  const [packName, setPackName] = useState<string | null>(null);
  const [packGlint, setPackGlint] = useState(true);
  const [installing, setInstalling] = useState(false);
  // Set when a pack is installed but some of its files need the user's attention.
  const [report, setReport] = useState<PackReport | null>(null);
  const search = usePackSearch(step === "modpacks");
  const packVersions = usePackVersions(pack);
  const progress = usePackProgress(installing);
  // The import screens: what can be imported, and the one picked.
  const sources = useImportSources(step === "import");
  const [picked, setPicked] = useState<ImportPick | null>(null);
  const [importName, setImportName] = useState<string | null>(null);
  const [importWorlds, setImportWorlds] = useState(true);
  // An install outlives the dialog; what it does when it ends depends on whether
  // the dialog is still there.
  const alive = useRef(true);
  useEffect(() => {
    alive.current = true;
    return () => {
      alive.current = false;
    };
  }, []);

  useEffect(() => {
    void ipc.listPresets().then(setPresets);
  }, []);

  const { mcVersion, loader, copies, source, taken, copySource } = details;
  const preset = step === "glint" ? (presets.find((p) => p.id === presetId) ?? presets[0]) : null;
  const name = details.customName ?? preset?.name ?? (mcVersion ? `Fabric ${mcVersion}` : "Fabric");
  const includeGlint = preset != null || glintMod;
  const ready =
    name.trim() !== "" &&
    mcVersion !== null &&
    loader !== null &&
    !busy &&
    (step === "scratch" || preset != null);

  const go = (to: Step) => {
    setBack(
      to === "choose" ||
        (to === "modpacks" && step === "pack") ||
        (to === "import" && step === "importing"),
    );
    setError(null);
    // A typed name belongs to the screen it was typed on.
    details.setCustomName(null);
    setStep(to);
  };

  const open = (instance: Instance) => {
    onClose();
    navigate(`/instances/${instance.id}?tab=mods`);
  };

  /** The preset's mods, then its shader packs. They install in the background; the
   *  instance's tabs show them arriving. */
  const installPreset = async (instance: Instance, from: Preset) => {
    await useMods.getState().installPreset(instance.id);
    if (from.shaders.length === 0) return;
    try {
      const outcome = await ipc.installPresetShaders(instance.id);
      for (const pack of outcome.installed) toast.success(`Installed ${pack.title}`, "complete");
      for (const failure of outcome.failed) {
        toast.error(`Couldn't install ${failure.project}. ${failure.message}`);
      }
      await useShaders.getState().load(instance.id);
    } catch (e) {
      toast.error(`Couldn't install the preset's shader pack. ${toAppError(e).message}`);
    }
  };

  const submit = async () => {
    if (!ready || !mcVersion || !loader) return;
    setBusy(true);
    setError(null);
    try {
      const instance = await create({
        name: name.trim(),
        preset: preset?.id ?? null,
        mc_version: mcVersion,
        loader_version: loader,
        glint_mod: includeGlint,
      });
      // Settings are copied before the preset's mods start installing, so the copy
      // isn't left waiting behind the downloads.
      const install = () => {
        if (preset) void installPreset(instance, preset);
      };
      if (copies && source) {
        try {
          const plan = await ipc.copyInstanceSettings(source, instance.id, taken);
          toast.success(`Copied settings from ${plan.source_name}`);
          if (needsReview(plan)) {
            install();
            // Stay open to show what was skipped; "Done" moves on.
            setCopied({ instance, plan });
            return;
          }
        } catch (e) {
          // The instance exists either way; the copy can be run again from its settings.
          toast.error(
            `The instance was created, but its settings weren't copied. ${toAppError(e).message}`,
          );
        }
      }
      install();
      open(instance);
    } catch (e) {
      setError(toAppError(e).message);
      setBusy(false);
    }
  };

  /** Run an install that makes an instance (a pack, or an import), then show what
   *  came of it. `what` names it, for when it fails after the dialog is closed. */
  const install = async (what: string, run: () => Promise<PackReport>) => {
    if (installing) return;
    setInstalling(true);
    setError(null);
    try {
      const done = await run();
      await useInstances.getState().load();
      const issues = done.manual.length + done.failed.length;
      if (!alive.current) {
        // The dialog was closed meanwhile: say so, and leave the user where they are.
        if (issues > 0) {
          toast.info(
            `${done.instance.name} is ready, but ${plural(issues, "file")} couldn't be installed.`,
          );
        } else {
          toast.success(`${done.instance.name} is ready`, "complete");
        }
      } else if (issues > 0) {
        setReport(done);
      } else {
        toast.success(`${done.instance.name} is ready`, "complete");
        open(done.instance);
      }
    } catch (e) {
      if (alive.current) setError(toAppError(e).message);
      else toast.error(`Couldn't install ${what}. ${toAppError(e).message}`);
    } finally {
      if (alive.current) setInstalling(false);
    }
  };

  const installPack = async () => {
    const version = packVersions.version;
    if (!pack || !version) return;
    await install(pack.title, () =>
      ipc.installModpack({
        source: pack.source,
        project: pack.project_id,
        version_id: version.id,
        title: pack.title,
        name: (packName ?? pack.title).trim() || null,
        glint_mod: packGlint,
      }),
    );
  };

  const pickedName = picked
    ? picked.kind === "file"
      ? picked.info.name || "Modpack"
      : picked.found.name
    : "";
  const runImport = async () => {
    if (!picked) return;
    const name = (importName ?? pickedName).trim() || null;
    await install(pickedName, () =>
      picked.kind === "file"
        ? ipc.installPackFile(picked.path, name, packGlint)
        : ipc.importLauncherInstance({
            path: picked.found.path,
            profile: picked.found.profile,
            name,
            glint_mod: packGlint,
            worlds: importWorlds,
          }),
    );
  };

  if (report) {
    return (
      <Dialog
        title={`${report.instance.name} is ready`}
        onClose={() => open(report.instance)}
        width="max-w-lg"
        footer={
          <Button variant="primary" onClick={() => open(report.instance)}>
            Open instance
          </Button>
        }
      >
        <PackIssues report={report} />
      </Dialog>
    );
  }

  if (copied) {
    return (
      <Dialog
        title={`${copied.instance.name} is ready`}
        onClose={() => open(copied.instance)}
        width="max-w-lg"
        footer={
          <Button variant="primary" onClick={() => open(copied.instance)}>
            Done
          </Button>
        }
      >
        <CopySummary plan={copied.plan} done />
      </Dialog>
    );
  }

  const onPacks = step === "modpacks" || step === "pack";
  const onImport = step === "import" || step === "importing";
  const problem = error ?? (onPacks ? packVersions.error : onImport ? null : details.loadError);
  const packVersion = packVersions.version;
  const previous: Step = step === "pack" ? "modpacks" : step === "importing" ? "import" : "choose";
  const importVersion = picked?.kind === "file" ? picked.info.mc_version : picked?.found.mc_version;
  const working = busy || installing;
  // What Create will make, in a line beside the button.
  const summary = [
    `Minecraft ${mcVersion ?? "…"}`,
    `Fabric Loader ${loader ?? "…"}`,
    preset && plural(preset.mods.length, "mod"),
    includeGlint && !details.glintModMissing ? "Glint mod" : "no Glint mod",
    copies && copySource && `settings from ${copySource.name}`,
  ]
    .filter(Boolean)
    .join(" · ");
  const note =
    step === "choose" ? undefined : problem ? (
      <span className="selectable text-danger">{problem}</span>
    ) : step === "modpacks" ? (
      "Fabric packs from Modrinth and CurseForge"
    ) : step === "pack" ? (
      pack &&
      [
        packVersion?.mc_versions[0] && `Minecraft ${packVersion.mc_versions[0]}`,
        `from ${SITE[pack.source]}`,
        packGlint ? "with the Glint mod" : "no Glint mod",
      ]
        .filter(Boolean)
        .join(" · ")
    ) : step === "import" ? (
      "Nothing is changed in the launcher you import from"
    ) : step === "importing" ? (
      picked &&
      [
        importVersion && `Minecraft ${importVersion}`,
        picked.kind === "file" ? "from a pack file" : `from ${LAUNCHER[picked.found.launcher]}`,
        packGlint ? "with the Glint mod" : "no Glint mod",
      ]
        .filter(Boolean)
        .join(" · ")
    ) : (
      summary
    );

  return (
    <Dialog
      title={TITLES[step]}
      onClose={onClose}
      onBack={step === "choose" || working ? undefined : () => go(previous)}
      width="max-w-3xl"
      bodyClassName={BODY}
      footerNote={note}
      footer={
        step === "choose" ? (
          <Button variant="ghost" onClick={onClose}>
            Cancel
          </Button>
        ) : (
          <>
            <Button variant="ghost" disabled={working} onClick={() => go(previous)}>
              Back
            </Button>
            {step === "pack" ? (
              <Button
                variant="primary"
                disabled={!packVersion || installing}
                onClick={() => void installPack()}
              >
                {installing ? "Installing…" : "Install"}
              </Button>
            ) : step === "importing" ? (
              <Button
                variant="primary"
                disabled={!picked || installing}
                onClick={() => void runImport()}
              >
                {installing ? "Importing…" : "Import"}
              </Button>
            ) : (
              step !== "modpacks" &&
              step !== "import" && (
                <Button variant="primary" disabled={!ready} onClick={() => void submit()}>
                  {busy ? "Creating…" : "Create"}
                </Button>
              )
            )}
          </>
        )
      }
    >
      <form
        key={step}
        className={cx("step-in h-full", back && "step-back")}
        onSubmit={(e) => {
          e.preventDefault();
          if (step === "pack") void installPack();
          else if (step === "importing") void runImport();
          else if (!onPacks && !onImport) void submit();
        }}
      >
        {step === "choose" ? (
          <Chooser presets={presets} onPick={go} />
        ) : step === "modpacks" ? (
          <PackBrowser
            search={search}
            onPick={(hit) => {
              setPack(hit);
              setPackName(null);
              go("pack");
            }}
          />
        ) : step === "pack" ? (
          pack && (
            <PackStep
              hit={pack}
              packVersions={packVersions}
              name={packName ?? pack.title}
              onName={setPackName}
              glintMod={packGlint}
              onGlintMod={setPackGlint}
              installing={installing}
              progress={progress}
            />
          )
        ) : step === "import" ? (
          <ImportBrowser
            sources={sources}
            onPick={(pick) => {
              setPicked(pick);
              setImportName(null);
              go("importing");
            }}
          />
        ) : step === "importing" ? (
          picked && (
            <ImportStep
              pick={picked}
              name={importName ?? pickedName}
              onName={setImportName}
              glintMod={packGlint}
              onGlintMod={setPackGlint}
              worlds={importWorlds}
              onWorlds={setImportWorlds}
              installing={installing}
              progress={progress}
            />
          )
        ) : step === "glint" ? (
          <PresetStep
            presets={presets}
            presetId={presetId}
            onPreset={(id) => {
              setPresetId(id);
              details.setCustomName(null);
            }}
            details={details}
            name={name}
            busy={busy}
          />
        ) : (
          <ScratchStep
            details={details}
            name={name}
            glintMod={glintMod}
            onGlintMod={setGlintMod}
            busy={busy}
          />
        )}
        {/* Lets Enter submit from a text field. */}
        <button type="submit" hidden />
      </form>
    </Dialog>
  );
}
