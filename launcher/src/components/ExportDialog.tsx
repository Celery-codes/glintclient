import { save as saveFileDialog } from "@tauri-apps/plugin-dialog";
import { useState } from "react";
import { plural } from "../lib/content";
import { formatBytes } from "../lib/format";
import { ipc, toAppError, type ExportOptions, type Instance } from "../lib/ipc";
import { toast } from "../stores/toasts";
import { Button, Dialog } from "./ui";

const CHOICES: { key: keyof ExportOptions; title: string; detail: string }[] = [
  {
    key: "options",
    title: "Game options and keybinds",
    detail: "Video settings, controls and which resource packs are on.",
  },
  { key: "servers", title: "Server list", detail: "The servers saved in Multiplayer." },
  { key: "worlds", title: "Worlds", detail: "Every world of this instance. Can be large." },
];

/** Save an instance as a pack file that Glint and other launchers can import. */
export function ExportDialog({
  instance,
  running,
  onClose,
}: {
  instance: Instance;
  running: boolean;
  onClose: () => void;
}) {
  const [options, setOptions] = useState<ExportOptions>({
    options: true,
    servers: false,
    worlds: false,
  });
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const run = async () => {
    setError(null);
    const dest = await saveFileDialog({
      title: `Export ${instance.name}`,
      defaultPath: `${instance.name.replace(/[\\/:*?"<>|]/g, "_")}.mrpack`,
      filters: [{ name: "Modrinth pack", extensions: ["mrpack"] }],
    });
    if (!dest) return;
    setBusy(true);
    try {
      const done = await ipc.exportInstance(instance.id, dest, options);
      toast.success(
        `Exported ${instance.name} (${formatBytes(done.size)}${
          done.bundled > 0 ? `, ${plural(done.bundled, "file")} packed inside` : ""
        })`,
      );
      onClose();
    } catch (e) {
      setError(toAppError(e).message);
      setBusy(false);
    }
  };

  return (
    <Dialog
      title={`Export ${instance.name}`}
      onClose={busy ? () => {} : onClose}
      width="max-w-lg"
      footerNote={error ? <span className="selectable text-danger">{error}</span> : undefined}
      footer={
        <>
          <Button variant="ghost" disabled={busy} onClick={onClose}>
            Cancel
          </Button>
          <Button variant="primary" disabled={busy} onClick={() => void run()}>
            {busy ? "Exporting…" : "Export…"}
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-4">
        <p className="leading-snug text-muted">
          Makes a .mrpack file that Glint, Prism Launcher and the Modrinth App can import. It always
          holds the mods, resource packs, shader packs and mod settings, Glint's among them. Mods
          that Modrinth has are listed by link, the rest are packed inside.
        </p>
        <div className="flex flex-col gap-1.5">
          <h3 className="text-small text-faint uppercase">Also include</h3>
          {CHOICES.map(({ key, title, detail }) => {
            // A world the game is writing to can come out corrupt.
            const locked = key === "worlds" && running;
            return (
              <label
                key={key}
                className="flex items-start gap-3 rounded-md border border-border px-3 py-2"
              >
                <input
                  type="checkbox"
                  checked={options[key] && !locked}
                  disabled={busy || locked}
                  onChange={(e) => setOptions({ ...options, [key]: e.target.checked })}
                  className="mt-1 accent-accent"
                />
                <span className="flex min-w-0 flex-col">
                  <span className="font-medium">{title}</span>
                  <span className="text-small leading-snug text-muted">
                    {locked ? "Stop the game to export its worlds." : detail}
                  </span>
                </span>
              </label>
            );
          })}
        </div>
      </div>
    </Dialog>
  );
}
