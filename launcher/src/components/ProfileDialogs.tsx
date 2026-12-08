import { useEffect, useState, type ReactNode } from "react";
import { toAppError, type CopyParts, type Profile } from "../lib/ipc";
import { useInstances } from "../stores/instances";
import { useProfiles } from "../stores/profiles";
import { toast } from "../stores/toasts";
import { PROFILE_PARTS, PartsChooser } from "./CopySettings";
import { Button, Dialog, Field, Input, Select } from "./ui";

const DANGER = "bg-danger font-semibold text-on-accent hover:bg-danger/85";

/** The kinds of settings chosen, as part of a sentence. */
function partsInWords(parts: CopyParts): string {
  const words = [
    parts.keybinds && "keybinds",
    parts.game && "game and video settings",
    parts.glint && "Glint mod config",
  ].filter(Boolean) as string[];
  if (words.length < 2) return words.join("");
  return `${words.slice(0, -1).join(", ")} and ${words[words.length - 1]}`;
}

/** Asks before something that can't be undone. */
export function ConfirmDialog({
  title,
  confirm,
  cancel = "Keep it",
  busy,
  onConfirm,
  onClose,
  children,
}: {
  title: string;
  /** The label of the button that goes ahead. */
  confirm: string;
  cancel?: string;
  busy?: boolean;
  onConfirm: () => void;
  onClose: () => void;
  children: ReactNode;
}) {
  return (
    <Dialog
      title={title}
      onClose={onClose}
      footer={
        <>
          <Button variant="ghost" onClick={onClose}>
            {cancel}
          </Button>
          <Button className={DANGER} disabled={busy} onClick={onConfirm}>
            {confirm}
          </Button>
        </>
      }
    >
      <div className="text-muted">{children}</div>
    </Dialog>
  );
}

/**
 * Save an instance's settings as a profile: a new one, or over an existing one, which
 * is confirmed first. Opened from an instance (`instanceId` fixed), from a profile's
 * "Update" (`profileId` fixed), or from the Profiles page with neither.
 */
export function SaveProfileDialog({
  instanceId,
  profileId,
  onClose,
}: {
  instanceId?: string;
  profileId?: string;
  onClose: () => void;
}) {
  const instances = useInstances((s) => s.instances);
  const runs = useInstances((s) => s.runs);
  const profiles = useProfiles((s) => s.profiles);
  const { load, create, update } = useProfiles.getState();
  useEffect(() => {
    void load().catch(() => {});
  }, [load]);

  const [fromId, setFromId] = useState(instanceId ?? instances[0]?.id ?? "");
  // The profile to overwrite; empty for a new one.
  const [saveTo, setSaveTo] = useState(profileId ?? "");
  const [name, setName] = useState("");
  const [parts, setParts] = useState<CopyParts>(PROFILE_PARTS);
  const [confirming, setConfirming] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const from = instances.find((i) => i.id === fromId) ?? null;
  const existing = profiles.find((p) => p.id === saveTo) ?? null;
  const running = fromId in runs;
  const anyPart = parts.keybinds || parts.game || parts.glint;
  const ready =
    from !== null &&
    !running &&
    anyPart &&
    !busy &&
    (saveTo ? existing !== null : name.trim() !== "");

  const save = async () => {
    if (!from) return;
    setBusy(true);
    setError(null);
    try {
      const saved = existing
        ? await update(existing.id, from.id, parts)
        : await create(name.trim(), from.id, parts);
      toast.success(existing ? `Updated ${saved.name} from ${from.name}` : `Saved ${saved.name}`);
      onClose();
    } catch (e) {
      setError(toAppError(e).message);
      setConfirming(false);
      setBusy(false);
    }
  };

  if (confirming && existing && from) {
    return (
      <ConfirmDialog
        title={`Replace ${existing.name}?`}
        confirm={busy ? "Replacing…" : "Replace profile"}
        busy={busy}
        onConfirm={() => void save()}
        onClose={() => setConfirming(false)}
      >
        <p>
          Everything saved in {existing.name} is replaced with the {partsInWords(parts)} of{" "}
          {from.name}. Kinds of settings you haven't ticked are removed from the profile. This can't
          be undone.
        </p>
      </ConfirmDialog>
    );
  }

  return (
    <Dialog
      title={profileId ? `Update ${existing?.name ?? "profile"}` : "Save settings as a profile"}
      onClose={onClose}
      footer={
        <>
          <Button variant="ghost" onClick={onClose}>
            Cancel
          </Button>
          <Button
            variant="primary"
            disabled={!ready}
            onClick={() => (existing ? setConfirming(true) : void save())}
          >
            {busy ? "Saving…" : existing ? "Replace…" : "Save profile"}
          </Button>
        </>
      }
    >
      <form
        className="flex flex-col gap-4"
        onSubmit={(e) => {
          e.preventDefault();
          if (!ready) return;
          if (existing) setConfirming(true);
          else void save();
        }}
      >
        {!instanceId && (
          <Field
            label="Settings from"
            hint={running ? "Stop the game first: it saves its settings when it exits." : undefined}
          >
            {(id) => (
              <Select id={id} value={fromId} onChange={(e) => setFromId(e.target.value)}>
                {instances.map((i) => (
                  <option key={i.id} value={i.id}>
                    {i.name} ({i.mc_version})
                  </option>
                ))}
              </Select>
            )}
          </Field>
        )}
        {instanceId && running && (
          <p className="text-small text-muted">
            Stop the game first: it saves its settings when it exits.
          </p>
        )}

        {!profileId && profiles.length > 0 && (
          <Field label="Save to">
            {(id) => (
              <Select id={id} value={saveTo} onChange={(e) => setSaveTo(e.target.value)}>
                <option value="">A new profile</option>
                <optgroup label="Replace an existing profile">
                  {profiles.map((p) => (
                    <option key={p.id} value={p.id}>
                      {p.name}
                    </option>
                  ))}
                </optgroup>
              </Select>
            )}
          </Field>
        )}
        {!saveTo && (
          <Field label="Name">
            {(id) => (
              <Input
                id={id}
                autoFocus
                placeholder="PvP, Building…"
                value={name}
                maxLength={60}
                onChange={(e) => setName(e.target.value)}
              />
            )}
          </Field>
        )}

        <div className="flex flex-col gap-1.5">
          <span className="text-small font-medium">Include</span>
          <PartsChooser
            parts={parts}
            onChange={setParts}
            disabled={busy}
            available={PROFILE_PARTS}
          />
          <span className="text-small leading-snug text-muted">
            Profiles hold settings, not files: resource packs, shaders, worlds, servers and mods
            stay with the instance.
          </span>
        </div>

        {error && <p className="selectable text-small text-danger">{error}</p>}
        <button type="submit" hidden />
      </form>
    </Dialog>
  );
}

export function RenameProfileDialog({
  profile,
  onClose,
}: {
  profile: Profile;
  onClose: () => void;
}) {
  const [name, setName] = useState(profile.name);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const ready = name.trim() !== "" && name.trim() !== profile.name && !busy;

  const rename = async () => {
    setBusy(true);
    try {
      await useProfiles.getState().rename(profile.id, name.trim());
      onClose();
    } catch (e) {
      setError(toAppError(e).message);
      setBusy(false);
    }
  };

  return (
    <Dialog
      title={`Rename ${profile.name}`}
      onClose={onClose}
      footer={
        <>
          <Button variant="ghost" onClick={onClose}>
            Cancel
          </Button>
          <Button variant="primary" disabled={!ready} onClick={() => void rename()}>
            Rename
          </Button>
        </>
      }
    >
      <form
        className="flex flex-col gap-3"
        onSubmit={(e) => {
          e.preventDefault();
          if (ready) void rename();
        }}
      >
        <Field label="Name">
          {(id) => (
            <Input
              id={id}
              autoFocus
              value={name}
              maxLength={60}
              onChange={(e) => setName(e.target.value)}
            />
          )}
        </Field>
        {error && <p className="selectable text-small text-danger">{error}</p>}
        <button type="submit" hidden />
      </form>
    </Dialog>
  );
}
