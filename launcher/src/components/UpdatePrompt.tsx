import { Download, Loader2 } from "lucide-react";
import { useEffect } from "react";
import { useUpdates } from "../stores/updates";
import { Button, Dialog } from "./ui";

/**
 * Asks whether to install a newer release, like other Windows apps do: once on start,
 * and whenever Settings' "Check for updates" finds one.
 */
export function UpdatePrompt() {
  const update = useUpdates((s) => s.update);
  const progress = useUpdates((s) => s.progress);
  const { check, install, dismiss } = useUpdates.getState();

  useEffect(() => {
    // `tauri dev` runs the source, which no release describes.
    if (!import.meta.env.DEV) void check(false);
  }, [check]);

  if (!update) return null;
  const installing = progress !== null;

  return (
    <Dialog
      title={`Glint ${update.version} is available`}
      onClose={dismiss}
      footer={
        <>
          <Button variant="ghost" disabled={installing} onClick={dismiss}>
            Later
          </Button>
          <Button
            variant="primary"
            disabled={installing}
            onClick={() => void install()}
            icon={installing ? <Loader2 size={15} className="animate-spin" /> : <Download size={15} />}
          >
            {installing ? "Installing…" : "Update now"}
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-3">
        <p className="text-muted">
          You have {update.currentVersion}. The update downloads and installs in a moment, then
          Glint reopens.
        </p>
        {update.body && (
          <pre className="selectable max-h-48 overflow-y-auto rounded-md border border-border bg-bg px-3 py-2 font-sans text-small whitespace-pre-wrap text-muted">
            {update.body}
          </pre>
        )}
        {installing && (
          <div className="h-1.5 w-full overflow-hidden rounded-full bg-border">
            <div
              className="h-full rounded-full bg-accent transition-[width]"
              style={{ width: `${Math.round((progress ?? 0) * 100)}%` }}
            />
          </div>
        )}
      </div>
    </Dialog>
  );
}
