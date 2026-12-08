import { Loader2 } from "lucide-react";
import { useEffect, useState, type ReactNode } from "react";
import { plural } from "../lib/content";
import {
  ipc,
  toAppError,
  type CopyParts,
  type CopyPlan,
  type Instance,
  type Profile,
} from "../lib/ipc";
import { useInstances } from "../stores/instances";
import { parseSource, sourceValue, useProfiles } from "../stores/profiles";
import { toast } from "../stores/toasts";
import { Button, Dialog, Field, Select } from "./ui";

/** Every kind of setting: what a copy takes unless some are unticked. */
export const ALL_PARTS: CopyParts = {
  keybinds: true,
  game: true,
  glint: true,
  packs: true,
};
/** What a profile can hold: settings, never packs. */
export const PROFILE_PARTS: CopyParts = { ...ALL_PARTS, packs: false };

/** The kinds of settings, in the order they are offered. */
const PARTS: {
  key: keyof CopyParts;
  label: string;
  short: string;
  detail: string;
}[] = [
  {
    key: "keybinds",
    label: "Keybinds",
    short: "Keybinds",
    detail: "The game's and Glint's",
  },
  {
    key: "game",
    label: "Game and video settings",
    short: "Game and video",
    detail: "Video, sound, controls, chat",
  },
  {
    key: "glint",
    label: "Glint mod config",
    short: "Glint config",
    detail: "Features, their settings and HUD layout",
  },
  {
    key: "packs",
    label: "Resource packs and shaders",
    short: "Packs and shaders",
    detail: "The packs, and which are on",
  },
];

/** The parts in both. */
export function partsIn(parts: CopyParts, available: CopyParts): CopyParts {
  return {
    keybinds: parts.keybinds && available.keybinds,
    game: parts.game && available.game,
    glint: parts.glint && available.glint,
    packs: parts.packs && available.packs,
  };
}

/** Whether a finished copy has anything the user should read before moving on. */
export function needsReview(plan: CopyPlan): boolean {
  return plan.skipped.length > 0 || plan.skipped_options.length > 0 || plan.notes.length > 0;
}

/** Whether a plan copies anything at all. */
function isEmpty(plan: CopyPlan): boolean {
  return (
    plan.files.length === 0 && plan.resource_packs.length === 0 && plan.shader_packs.length === 0
  );
}

function Section({ title, children }: { title: string; children: ReactNode }) {
  return (
    <section className="flex flex-col gap-1">
      <h3 className="text-small font-medium text-text">{title}</h3>
      {children}
    </section>
  );
}

function NameList({ names }: { names: string[] }) {
  return (
    <ul className="flex flex-col gap-0.5 text-small text-muted">
      {names.map((name) => (
        <li key={name} className="selectable truncate">
          {name}
        </li>
      ))}
    </ul>
  );
}

/**
 * A checkbox for each kind of setting a copy can take. `available` is what the source
 * has to give: a profile never has packs, so that box isn't shown, and a kind it
 * wasn't saved with is shown but can't be ticked.
 */
export function PartsChooser({
  parts,
  onChange,
  disabled,
  available = ALL_PARTS,
  missing = "Not in this profile",
  compact = false,
}: {
  parts: CopyParts;
  onChange: (parts: CopyParts) => void;
  disabled?: boolean;
  available?: CopyParts;
  /** Said under a kind that can't be chosen. */
  missing?: string;
  /** One row of short names, the details left to tooltips: for a busy screen. */
  compact?: boolean;
}) {
  if (compact) {
    return (
      <div
        className="text-small flex flex-wrap gap-x-5 gap-y-1"
        role="group"
        aria-label="Settings to copy"
      >
        {PARTS.filter(({ key }) => key !== "packs" || available.packs).map(
          ({ key, short, detail }) => (
            <label
              key={key}
              title={available[key] ? detail : missing}
              className={
                available[key] ? "flex items-center gap-2" : "flex items-center gap-2 text-faint"
              }
            >
              <input
                type="checkbox"
                checked={parts[key] && available[key]}
                disabled={disabled || !available[key]}
                onChange={(e) => onChange({ ...parts, [key]: e.target.checked })}
                className="accent-accent"
              />
              {short}
            </label>
          ),
        )}
      </div>
    );
  }
  return (
    <div className="grid grid-cols-2 gap-x-4 gap-y-2" role="group" aria-label="Settings to copy">
      {PARTS.filter(({ key }) => key !== "packs" || available.packs).map(
        ({ key, label, detail }) => (
          <label key={key} className="flex items-start gap-2">
            <input
              type="checkbox"
              checked={parts[key] && available[key]}
              disabled={disabled || !available[key]}
              onChange={(e) => onChange({ ...parts, [key]: e.target.checked })}
              className="mt-1 accent-accent"
            />
            <span className="flex min-w-0 flex-col">
              <span className={available[key] ? "text-small" : "text-small text-faint"}>
                {label}
              </span>
              <span className="text-small leading-snug text-faint">
                {available[key] ? detail : missing}
              </span>
            </span>
          </label>
        ),
      )}
    </div>
  );
}

/** The instances and profiles settings can be copied from, as options of a `<Select>`. */
export function SourceOptions({
  instances,
  profiles,
}: {
  instances: Instance[];
  profiles: Profile[];
}) {
  const options = (
    <>
      {instances.map((i) => (
        <option key={i.id} value={sourceValue({ kind: "instance", id: i.id })}>
          {i.name} ({i.mc_version})
        </option>
      ))}
    </>
  );
  // Headings only when there are both kinds to tell apart.
  if (profiles.length === 0) return options;
  return (
    <>
      <optgroup label="Profiles">
        {profiles.map((p) => (
          <option key={p.id} value={sourceValue({ kind: "profile", id: p.id })}>
            {p.name}
          </option>
        ))}
      </optgroup>
      {instances.length > 0 && <optgroup label="Instances">{options}</optgroup>}
    </>
  );
}

/** What a source has to give: an instance anything, a profile what was saved in it. */
export function availableFrom(value: string, profiles: Profile[]): CopyParts {
  const source = parseSource(value);
  if (source?.kind !== "profile") return ALL_PARTS;
  return profiles.find((p) => p.id === source.id)?.parts ?? PROFILE_PARTS;
}

/**
 * What a copy does or did: the settings, the packs, what gets replaced, and what was
 * left out. `done` switches the wording to the past tense.
 */
export function CopySummary({ plan, done }: { plan: CopyPlan; done: boolean }) {
  const packs = [
    plan.resource_packs.length > 0 && plural(plan.resource_packs.length, "resource pack"),
    plan.shader_packs.length > 0 && plural(plan.shader_packs.length, "shader pack"),
  ].filter(Boolean);

  return (
    <div className="flex flex-col gap-4">
      {!isEmpty(plan) && (
        <Section title={done ? "Copied" : "Will be copied"}>
          <ul className="flex flex-col gap-0.5 text-small text-muted">
            {plan.items.map((item) => (
              <li key={item}>{item}</li>
            ))}
            {packs.length > 0 && <li>{packs.join(" and ")}, with which ones are on</li>}
          </ul>
        </Section>
      )}

      {/* Only before the copy: afterwards it's done and can't be acted on. */}
      {!done && plan.overwrites.length > 0 && (
        <Section title="Will be changed in this instance">
          <NameList names={plan.overwrites} />
        </Section>
      )}

      {plan.skipped_options.length > 0 && (
        <Section
          title={`${plural(plan.skipped_options.length, "setting")} ${done ? "skipped" : "will be skipped"}`}
        >
          <p className="text-small leading-snug text-muted">
            Minecraft {plan.target_version} doesn't have{" "}
            {plan.skipped_options.length === 1 ? "this one" : "these"} from Minecraft{" "}
            {plan.source_version}, so {plan.skipped_options.length === 1 ? "it is" : "they are"}{" "}
            left out:
          </p>
          <ul className="selectable flex max-h-32 flex-col gap-0.5 overflow-y-auto font-mono text-[12px] text-muted">
            {plan.skipped_options.map((name) => (
              <li key={name}>{name}</li>
            ))}
          </ul>
        </Section>
      )}

      {plan.skipped.length > 0 && (
        <Section
          title={`${plural(plan.skipped.length, "resource pack")} ${done ? "skipped" : "will be skipped"}`}
        >
          <ul className="flex flex-col gap-1.5 text-small">
            {plan.skipped.map((pack) => (
              <li key={pack.name}>
                <div className="selectable truncate text-text">{pack.name}</div>
                <div className="text-muted">{pack.reason}</div>
              </li>
            ))}
          </ul>
        </Section>
      )}

      {plan.notes.map((note) => (
        <p key={note} className="text-small leading-snug text-muted">
          {note}
        </p>
      ))}
    </div>
  );
}

/**
 * Apply settings to an instance, from another instance or a saved profile, choosing
 * which kinds. Opened from an instance (`instance`), or from a profile
 * (`profileId`), where the instance to apply it to is chosen here.
 */
export function CopySettingsDialog({
  instance,
  profileId,
  onClose,
}: {
  instance?: Instance;
  profileId?: string;
  onClose: () => void;
}) {
  const instances = useInstances((s) => s.instances);
  const runs = useInstances((s) => s.runs);
  const profiles = useProfiles((s) => s.profiles);
  const loadProfiles = useProfiles((s) => s.load);
  useEffect(() => {
    void loadProfiles().catch(() => {});
  }, [loadProfiles]);

  // The instance being changed: fixed when opened from one, chosen otherwise.
  const [targetId, setTargetId] = useState(instance?.id ?? instances[0]?.id ?? "");
  const others = instances.filter((i) => i.id !== targetId);
  const fixedSource = profileId ? sourceValue({ kind: "profile", id: profileId }) : null;
  const [chosen, setChosen] = useState("");
  // Until one is chosen: the first profile if there is one, else another instance.
  const fallback = profiles[0]
    ? sourceValue({ kind: "profile", id: profiles[0].id })
    : others[0]
      ? sourceValue({ kind: "instance", id: others[0].id })
      : "";
  const from = fixedSource ?? (chosen || fallback);
  const profile = profileId ? (profiles.find((p) => p.id === profileId) ?? null) : null;

  const [parts, setParts] = useState<CopyParts>(ALL_PARTS);
  const available = availableFrom(from, profiles);
  // What the chosen source and parts would do, once worked out.
  const [plan, setPlan] = useState<CopyPlan | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [copying, setCopying] = useState(false);
  // Set once the copy is done and there is something to read about it.
  const [result, setResult] = useState<CopyPlan | null>(null);

  const taken = partsIn(parts, available);
  const { keybinds, game, glint, packs } = taken;
  useEffect(() => {
    const source = parseSource(from);
    if (!source || !targetId) return;
    let current = true;
    setPlan(null);
    setError(null);
    ipc
      .previewSettingsCopy(source, targetId, { keybinds, game, glint, packs })
      .then((next) => current && setPlan(next))
      .catch((e) => current && setError(toAppError(e).message));
    return () => {
      current = false;
    };
  }, [from, targetId, keybinds, game, glint, packs]);

  const copy = async () => {
    const source = parseSource(from);
    if (!source) return;
    setCopying(true);
    try {
      const done = await ipc.copyInstanceSettings(source, targetId, taken);
      toast.success(`Applied settings from ${done.source_name}`);
      if (needsReview(done)) setResult(done);
      else onClose();
    } catch (e) {
      setError(toAppError(e).message);
    } finally {
      setCopying(false);
    }
  };

  if (result) {
    return (
      <Dialog
        title={`Settings applied from ${result.source_name}`}
        onClose={onClose}
        footer={
          <Button variant="primary" onClick={onClose}>
            Done
          </Button>
        }
      >
        <CopySummary plan={result} done />
      </Dialog>
    );
  }

  const empty = plan !== null && isEmpty(plan);
  const replaces = (plan?.overwrites.length ?? 0) > 0;
  const running = targetId in runs;

  return (
    <Dialog
      title={
        instance
          ? `Apply settings to ${instance.name}`
          : `Apply ${profile?.name ?? "profile"} to an instance`
      }
      onClose={onClose}
      footer={
        <>
          <Button variant="ghost" onClick={onClose}>
            Cancel
          </Button>
          <Button
            variant={replaces ? "secondary" : "primary"}
            className={
              replaces ? "bg-danger font-semibold text-on-accent hover:bg-danger/85" : undefined
            }
            disabled={!plan || empty || copying || running}
            onClick={() => void copy()}
          >
            {copying ? "Applying…" : replaces ? "Replace and apply" : "Apply settings"}
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-4">
        {instance ? (
          <Field
            label="Settings from"
            hint="The server list, worlds and mods of this instance are left as they are."
          >
            {(id) => (
              <Select
                id={id}
                value={from}
                disabled={copying}
                onChange={(e) => setChosen(e.target.value)}
              >
                <SourceOptions instances={others} profiles={profiles} />
              </Select>
            )}
          </Field>
        ) : (
          <Field
            label="Apply to"
            hint={
              running
                ? "Stop the game before applying settings to this instance."
                : "Its server list, worlds and mods are left as they are."
            }
          >
            {(id) => (
              <Select
                id={id}
                value={targetId}
                disabled={copying}
                onChange={(e) => setTargetId(e.target.value)}
              >
                {instances.map((i) => (
                  <option key={i.id} value={i.id}>
                    {i.name} ({i.mc_version})
                  </option>
                ))}
              </Select>
            )}
          </Field>
        )}
        <PartsChooser parts={parts} onChange={setParts} disabled={copying} available={available} />
        {error ? (
          <p className="selectable text-small text-danger">{error}</p>
        ) : plan ? (
          <CopySummary plan={plan} done={false} />
        ) : (
          <p className="flex items-center gap-2 text-small text-muted">
            <Loader2 size={14} className="animate-spin" />
            Checking what would be applied
          </p>
        )}
      </div>
    </Dialog>
  );
}
