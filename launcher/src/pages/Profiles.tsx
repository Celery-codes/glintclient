import { open as openFileDialog, save as saveFileDialog } from "@tauri-apps/plugin-dialog";
import {
  Copy,
  Download,
  Gamepad2,
  Keyboard,
  Pencil,
  Plus,
  RefreshCw,
  SlidersHorizontal,
  Sparkles,
  Trash2,
  Upload,
} from "lucide-react";
import { useEffect, useState, type ReactNode } from "react";
import { CopySettingsDialog } from "../components/CopySettings";
import {
  ConfirmDialog,
  RenameProfileDialog,
  SaveProfileDialog,
} from "../components/ProfileDialogs";
import { Button, EmptyState, Page } from "../components/ui";
import { formatRelative } from "../lib/format";
import { ipc, toAppError, type Profile } from "../lib/ipc";
import { useInstances } from "../stores/instances";
import { useProfiles } from "../stores/profiles";
import { toast } from "../stores/toasts";

/** The file type profiles are exported as. It is JSON inside. */
const FILE_FILTER = [{ name: "Glint settings profile", extensions: ["glintprofile"] }];

type Action =
  { kind: "new" } | { kind: "apply" | "update" | "rename" | "delete"; profile: Profile };

function Holds({ icon, children }: { icon: ReactNode; children: ReactNode }) {
  return (
    <span className="flex items-center gap-1.5 rounded-md bg-raised px-2 py-1 text-small text-muted">
      {icon}
      {children}
    </span>
  );
}

function ProfileRow({
  profile,
  canApply,
  onAction,
}: {
  profile: Profile;
  canApply: boolean;
  onAction: (action: Action) => void;
}) {
  const report = (e: unknown) => toast.error(toAppError(e).message);

  const duplicate = () =>
    void useProfiles
      .getState()
      .duplicate(profile.id)
      .then((copy) => toast.success(`Made ${copy.name}`))
      .catch(report);

  const exportFile = async () => {
    try {
      const path = await saveFileDialog({
        title: `Export ${profile.name}`,
        defaultPath: `${profile.name.replace(/[\\/:*?"<>|]/g, "_")}.glintprofile`,
        filters: FILE_FILTER,
      });
      if (!path) return;
      await ipc.exportProfile(profile.id, path);
      toast.success(`Exported ${profile.name}`);
    } catch (e) {
      report(e);
    }
  };

  return (
    <li className="flex flex-col gap-3 rounded-lg border border-border bg-surface p-4">
      <div className="flex items-start justify-between gap-4">
        <div className="min-w-0">
          <div className="font-display truncate text-[15px]">{profile.name}</div>
          <div className="truncate text-small text-muted">
            {profile.source_name
              ? `Saved from ${profile.source_name} on Minecraft ${profile.mc_version}`
              : `Made on Minecraft ${profile.mc_version}`}
            {`, ${formatRelative(profile.updated_at).toLowerCase()}`}
          </div>
        </div>
        <Button
          variant="primary"
          size="sm"
          disabled={!canApply}
          title={canApply ? undefined : "Make an instance first"}
          onClick={() => onAction({ kind: "apply", profile })}
        >
          Apply to instance…
        </Button>
      </div>

      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex flex-wrap gap-1.5">
          {profile.parts.keybinds && (
            <Holds icon={<Keyboard size={14} />}>{profile.keybind_count} keybinds</Holds>
          )}
          {profile.parts.game && (
            <Holds icon={<Gamepad2 size={14} />}>Game and video settings</Holds>
          )}
          {profile.parts.glint && <Holds icon={<Sparkles size={14} />}>Glint mod config</Holds>}
        </div>
        <div className="flex items-center gap-1">
          <Button
            variant="ghost"
            size="sm"
            disabled={!canApply}
            icon={<RefreshCw size={14} />}
            title="Overwrite this profile with an instance's current settings"
            onClick={() => onAction({ kind: "update", profile })}
          >
            Update
          </Button>
          <Button
            variant="ghost"
            size="sm"
            icon={<Pencil size={14} />}
            onClick={() => onAction({ kind: "rename", profile })}
          >
            Rename
          </Button>
          <Button variant="ghost" size="sm" icon={<Copy size={14} />} onClick={duplicate}>
            Duplicate
          </Button>
          <Button
            variant="ghost"
            size="sm"
            icon={<Upload size={14} />}
            onClick={() => void exportFile()}
          >
            Export
          </Button>
          <Button
            variant="ghost"
            size="sm"
            icon={<Trash2 size={14} />}
            onClick={() => onAction({ kind: "delete", profile })}
          >
            Delete
          </Button>
        </div>
      </div>
    </li>
  );
}

export function Profiles() {
  const profiles = useProfiles((s) => s.profiles);
  const loaded = useProfiles((s) => s.loaded);
  const hasInstances = useInstances((s) => s.instances.length > 0);
  const [action, setAction] = useState<Action | null>(null);
  const [deleting, setDeleting] = useState(false);
  const close = () => setAction(null);

  useEffect(() => {
    useProfiles
      .getState()
      .load()
      .catch((e) => toast.error(toAppError(e).message));
  }, []);

  const importFile = async () => {
    try {
      const picked = await openFileDialog({
        title: "Import a settings profile",
        multiple: false,
        filters: [{ name: "Glint settings profile", extensions: ["glintprofile", "json"] }],
      });
      if (typeof picked !== "string") return;
      const added = await useProfiles.getState().importFile(picked);
      toast.success(`Imported ${added.name}`);
    } catch (e) {
      toast.error(toAppError(e).message);
    }
  };

  const remove = async (profile: Profile) => {
    setDeleting(true);
    try {
      await useProfiles.getState().remove(profile.id);
      toast.success(`Deleted ${profile.name}`);
      close();
    } catch (e) {
      toast.error(toAppError(e).message);
    } finally {
      setDeleting(false);
    }
  };

  const importButton = (
    <Button icon={<Download size={16} />} onClick={() => void importFile()}>
      Import
    </Button>
  );
  const newButton = (
    <Button
      variant="primary"
      icon={<Plus size={16} />}
      disabled={!hasInstances}
      title={hasInstances ? undefined : "Make an instance first: a profile is saved from one"}
      onClick={() => setAction({ kind: "new" })}
    >
      New profile
    </Button>
  );

  return (
    <Page
      title="Profiles"
      actions={
        profiles.length > 0 && (
          <>
            {importButton}
            {newButton}
          </>
        )
      }
    >
      {loaded && profiles.length === 0 ? (
        <EmptyState
          icon={<SlidersHorizontal size={36} strokeWidth={1.5} />}
          title="No profiles yet"
          action={
            <div className="flex items-center gap-2">
              {importButton}
              {newButton}
            </div>
          }
        >
          A profile is a saved set of keybinds, game settings and Glint config that any instance can
          use. Save one from an instance you have set up the way you like.
        </EmptyState>
      ) : (
        <ul className="flex max-w-4xl flex-col gap-2">
          {profiles.map((profile) => (
            <ProfileRow
              key={profile.id}
              profile={profile}
              canApply={hasInstances}
              onAction={setAction}
            />
          ))}
        </ul>
      )}

      {action?.kind === "new" && <SaveProfileDialog onClose={close} />}
      {action?.kind === "update" && (
        <SaveProfileDialog profileId={action.profile.id} onClose={close} />
      )}
      {action?.kind === "apply" && (
        <CopySettingsDialog profileId={action.profile.id} onClose={close} />
      )}
      {action?.kind === "rename" && (
        <RenameProfileDialog profile={action.profile} onClose={close} />
      )}
      {action?.kind === "delete" && (
        <ConfirmDialog
          title={`Delete ${action.profile.name}?`}
          confirm={deleting ? "Deleting…" : "Delete profile"}
          busy={deleting}
          onConfirm={() => void remove(action.profile)}
          onClose={close}
        >
          <p>
            This deletes the saved profile. Instances it was applied to keep their settings. It
            can't be undone.
          </p>
        </ConfirmDialog>
      )}
    </Page>
  );
}
