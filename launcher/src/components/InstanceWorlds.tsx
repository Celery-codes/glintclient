import { Globe, Trash2 } from "lucide-react";
import { useCallback, useEffect, useState } from "react";
import { formatBytes, formatRelative } from "../lib/format";
import { ipc, toAppError, type GameMode, type Instance, type World } from "../lib/ipc";
import { toast } from "../stores/toasts";
import { OpenFolderButton } from "./OpenFolderButton";
import { Button, Dialog, EmptyState } from "./ui";

const MODE_LABEL: Record<GameMode, string> = {
  survival: "Survival",
  creative: "Creative",
  adventure: "Adventure",
  spectator: "Spectator",
};

function describe(world: World): string {
  const mode = world.hardcore ? "Hardcore" : world.game_mode && MODE_LABEL[world.game_mode];
  return [
    mode,
    world.last_played ? `played ${formatRelative(world.last_played).toLowerCase()}` : null,
    formatBytes(world.size),
    world.version && `Minecraft ${world.version}`,
  ]
    .filter(Boolean)
    .join(", ");
}

/** The singleplayer worlds saved in an instance. */
export function InstanceWorlds({ instance, running }: { instance: Instance; running: boolean }) {
  const id = instance.id;
  const [worlds, setWorlds] = useState<World[] | null>(null);
  const [deleting, setDeleting] = useState<World | null>(null);
  const [busy, setBusy] = useState(false);

  const load = useCallback(
    () =>
      ipc
        .listWorlds(id)
        .then(setWorlds)
        .catch((e) => toast.error(toAppError(e).message)),
    [id],
  );
  // Reloads when the game stops, since it may have made or changed worlds.
  useEffect(() => {
    void load();
  }, [load, running]);

  const confirmDelete = async () => {
    if (!deleting) return;
    setBusy(true);
    try {
      await ipc.deleteWorld(id, deleting.folder);
      toast.success(`${deleting.name} moved to the Recycle Bin`);
      setDeleting(null);
      await load();
    } catch (e) {
      toast.error(toAppError(e).message);
    } finally {
      setBusy(false);
    }
  };

  if (!worlds) return null;

  if (worlds.length === 0) {
    return (
      <EmptyState
        icon={<Globe size={32} strokeWidth={1.5} />}
        title="No worlds yet"
        action={<OpenFolderButton id={id} folder="saves" />}
      >
        Worlds you create in singleplayer show up here. To bring one in from elsewhere, put its
        folder in this instance's saves folder.
      </EmptyState>
    );
  }

  return (
    <div className="flex h-full flex-col gap-3">
      <div className="flex shrink-0 items-center gap-2">
        <span className="flex-1 text-small text-muted">
          {worlds.length === 1 ? "1 world" : `${worlds.length} worlds`},{" "}
          {formatBytes(worlds.reduce((sum, w) => sum + w.size, 0))}
          {running && ". Stop the game to delete one."}
        </span>
        <OpenFolderButton id={id} folder="saves" />
      </div>
      <ul className="flex min-h-0 flex-1 flex-col gap-2 overflow-y-auto pr-1">
        {worlds.map((world) => (
          <li
            key={world.folder}
            className="flex items-center gap-3 rounded-lg border border-border bg-surface px-3 py-2.5"
          >
            {world.icon ? (
              <img
                src={world.icon}
                alt=""
                className="h-10 w-10 shrink-0 rounded-md"
                style={{ imageRendering: "pixelated" }}
              />
            ) : (
              <div className="flex h-10 w-10 shrink-0 items-center justify-center rounded-md bg-raised text-faint">
                <Globe size={18} />
              </div>
            )}
            <div className="min-w-0 flex-1">
              <div className="truncate font-medium">{world.name}</div>
              <div className="truncate text-small text-faint">
                {describe(world)}
                {/* The folder is what to look for on disk when it differs from the name. */}
                {world.folder !== world.name && `, in folder "${world.folder}"`}
              </div>
            </div>
            <Button
              size="sm"
              variant="ghost"
              disabled={running}
              aria-label={`Delete ${world.name}`}
              title={running ? "Stop the game to delete this world" : `Delete ${world.name}`}
              onClick={() => setDeleting(world)}
              icon={<Trash2 size={15} />}
            />
          </li>
        ))}
      </ul>

      {deleting && (
        <Dialog
          title={`Delete ${deleting.name}?`}
          onClose={() => setDeleting(null)}
          footer={
            <>
              <Button variant="ghost" onClick={() => setDeleting(null)}>
                Keep it
              </Button>
              <Button
                className="bg-danger font-semibold text-on-accent hover:bg-danger/85"
                disabled={busy}
                onClick={() => void confirmDelete()}
              >
                {busy ? "Deleting…" : "Delete world"}
              </Button>
            </>
          }
        >
          <p className="text-muted">
            This moves the whole world ({formatBytes(deleting.size)}) to the Recycle Bin. You can
            restore it from there until the bin is emptied.
          </p>
        </Dialog>
      )}
    </div>
  );
}
