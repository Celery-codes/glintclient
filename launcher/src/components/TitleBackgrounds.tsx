import { open as openFileDialog } from "@tauri-apps/plugin-dialog";
import { Check, ImagePlus, Trash2 } from "lucide-react";
import { useCallback, useEffect, useState } from "react";
import defaultPicture from "../assets/title-default.jpg";
import { cx } from "../lib/format";
import { ipc, toAppError, type Backgrounds } from "../lib/ipc";
import { toast } from "../stores/toasts";
import { useImageUrl } from "./InstanceScreenshots";

const DEFAULT = "default";

/** A picture's name as the player would say it: the file name without its ending. */
const titleOf = (name: string) => name.replace(/\.png$/i, "");

function Picture({
  name,
  selected,
  onSelect,
  onRemove,
}: {
  name: string;
  selected: boolean;
  onSelect: () => void;
  onRemove: (() => void) | null;
}) {
  const load = useCallback(() => ipc.backgroundThumbnail(name), [name]);
  const loaded = useImageUrl(name === DEFAULT ? null : load, "image/jpeg");
  const url = name === DEFAULT ? defaultPicture : loaded;
  const title = name === DEFAULT ? "Glint's own" : titleOf(name);
  return (
    <div
      className={cx(
        "group relative overflow-hidden rounded-md border transition-colors",
        selected ? "border-accent" : "border-border hover:border-faint",
      )}
    >
      <button
        type="button"
        role="radio"
        aria-checked={selected}
        aria-label={title}
        onClick={onSelect}
        className="block w-full text-left"
      >
        <span className="block aspect-video bg-surface">
          {url && (
            <img src={url} alt="" draggable={false} className="h-full w-full object-cover" />
          )}
        </span>
        <span className="flex items-center gap-2 px-3 py-2">
          <span className="min-w-0 flex-1 truncate font-medium">{title}</span>
          {selected && <Check size={15} className="shrink-0 text-accent" />}
        </span>
      </button>
      {onRemove && (
        <button
          type="button"
          title="Remove"
          aria-label={`Remove ${title}`}
          onClick={onRemove}
          className="absolute top-1.5 right-1.5 flex h-7 w-7 items-center justify-center rounded-md bg-black/60 text-white/85 opacity-0 transition-opacity group-focus-within:opacity-100 group-hover:opacity-100 hover:bg-black/80 hover:text-white"
        >
          <Trash2 size={14} />
        </button>
      )}
    </div>
  );
}

/**
 * The picture behind the Glint title screen in the game: the one Glint comes with, or
 * any the player adds. The game can switch between them too, so the list is read again
 * whenever the launcher's window is come back to.
 */
export function TitleBackgrounds() {
  const [backgrounds, setBackgrounds] = useState<Backgrounds | null>(null);
  const [adding, setAdding] = useState(false);

  const refresh = useCallback(() => {
    ipc
      .listBackgrounds()
      .then(setBackgrounds)
      .catch((e) => toast.error(toAppError(e).message));
  }, []);
  useEffect(() => {
    refresh();
    window.addEventListener("focus", refresh);
    return () => window.removeEventListener("focus", refresh);
  }, [refresh]);

  const run = (change: Promise<Backgrounds>) =>
    change.then(setBackgrounds).catch((e) => toast.error(toAppError(e).message));

  const add = async () => {
    const picked = await openFileDialog({
      title: "Choose a picture",
      multiple: false,
      filters: [{ name: "Pictures", extensions: ["png", "jpg", "jpeg"] }],
    });
    if (typeof picked !== "string") return;
    setAdding(true);
    await run(ipc.addBackground(picked));
    setAdding(false);
  };

  if (!backgrounds) return null;
  return (
    <>
      <div
        role="radiogroup"
        aria-label="Title screen background"
        className="grid grid-cols-3 gap-3"
      >
        {[DEFAULT, ...backgrounds.pictures].map((name) => (
          <Picture
            key={name}
            name={name}
            selected={backgrounds.selected === name}
            onSelect={() => void run(ipc.selectBackground(name))}
            onRemove={name === DEFAULT ? null : () => void run(ipc.removeBackground(name))}
          />
        ))}
        <button
          type="button"
          disabled={adding}
          onClick={() => void add()}
          className="flex min-h-28 flex-col items-center justify-center gap-2 rounded-md border border-dashed border-border text-muted transition-colors hover:border-faint hover:text-text disabled:opacity-50"
        >
          <ImagePlus size={20} />
          <span className="font-medium">{adding ? "Adding…" : "Add a picture"}</span>
        </button>
      </div>
      <p className="text-small leading-snug text-muted">
        Shown behind Glint's title screen in the game. PNG and JPEG files work; a screenshot at
        your screen's size looks best. The button in the corner of the title screen switches
        between them too.
      </p>
    </>
  );
}
