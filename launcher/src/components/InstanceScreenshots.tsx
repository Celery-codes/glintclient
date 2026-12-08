import { ChevronLeft, ChevronRight, Copy, Image as ImageIcon, Trash2, X } from "lucide-react";
import { useCallback, useEffect, useRef, useState } from "react";
import { cx, formatBytes } from "../lib/format";
import { ipc, toAppError, type Instance, type Screenshot } from "../lib/ipc";
import { toast } from "../stores/toasts";
import { OpenFolderButton } from "./OpenFolderButton";
import { Button, EmptyState } from "./ui";

function formatTaken(unixSeconds: number): string {
  return new Date(unixSeconds * 1000).toLocaleString(undefined, {
    year: "numeric",
    month: "short",
    day: "numeric",
    hour: "numeric",
    minute: "2-digit",
  });
}

/** An object URL for image bytes that arrive later. Freed when no longer shown. */
export function useImageUrl(load: (() => Promise<ArrayBuffer>) | null, type: string): string | null {
  const [url, setUrl] = useState<string | null>(null);
  useEffect(() => {
    if (!load) return;
    let live = true;
    let created: string | null = null;
    load()
      .then((bytes) => {
        if (!live) return;
        created = URL.createObjectURL(new Blob([bytes], { type }));
        setUrl(created);
      })
      .catch(() => {});
    return () => {
      live = false;
      setUrl(null);
      if (created) URL.revokeObjectURL(created);
    };
  }, [load, type]);
  return url;
}

function mimeOf(name: string): string {
  return /\.jpe?g$/i.test(name) ? "image/jpeg" : "image/png";
}

function Tile({
  id,
  shot,
  onOpen,
  onCopy,
  onDelete,
}: {
  id: string;
  shot: Screenshot;
  onOpen: () => void;
  onCopy: () => void;
  onDelete: () => void;
}) {
  const ref = useRef<HTMLLIElement>(null);
  // Thumbnails are only asked for once their tile scrolls near the view.
  const [near, setNear] = useState(false);
  useEffect(() => {
    const element = ref.current;
    if (!element) return;
    const observer = new IntersectionObserver(
      (entries) => {
        if (entries.some((e) => e.isIntersecting)) {
          setNear(true);
          observer.disconnect();
        }
      },
      { rootMargin: "300px" },
    );
    observer.observe(element);
    return () => observer.disconnect();
  }, []);
  const load = useCallback(() => ipc.screenshotThumbnail(id, shot.name), [id, shot.name]);
  const url = useImageUrl(near ? load : null, "image/jpeg");

  return (
    <li
      ref={ref}
      className="group relative aspect-video overflow-hidden rounded-lg border border-border bg-surface transition-colors hover:border-faint"
    >
      <button
        type="button"
        onClick={onOpen}
        aria-label={`View screenshot from ${formatTaken(shot.taken)}`}
        className="block h-full w-full"
      >
        {url && (
          <img src={url} alt="" draggable={false} className="thumb-in h-full w-full object-cover" />
        )}
      </button>
      <div className="pointer-events-none absolute inset-x-0 bottom-0 flex items-end justify-between gap-2 bg-gradient-to-t from-black/75 to-transparent px-2.5 pt-8 pb-2 opacity-0 transition-opacity group-focus-within:opacity-100 group-hover:opacity-100">
        <span className="truncate text-small text-white/90">{formatTaken(shot.taken)}</span>
        <span className="pointer-events-auto flex shrink-0 gap-1">
          <TileAction label="Copy to clipboard" onClick={onCopy} icon={<Copy size={14} />} />
          <TileAction label="Delete" onClick={onDelete} icon={<Trash2 size={14} />} />
        </span>
      </div>
    </li>
  );
}

function TileAction({
  label,
  onClick,
  icon,
}: {
  label: string;
  onClick: () => void;
  icon: React.ReactNode;
}) {
  return (
    <button
      type="button"
      title={label}
      aria-label={label}
      onClick={onClick}
      className="flex h-7 w-7 items-center justify-center rounded-md bg-black/55 text-white/90 transition-colors hover:bg-accent hover:text-on-accent"
    >
      {icon}
    </button>
  );
}

function Preview({
  id,
  shot,
  position,
  onClose,
  onStep,
  onCopy,
  onDelete,
}: {
  id: string;
  shot: Screenshot;
  /** "3 of 12" */
  position: string;
  onClose: () => void;
  /** Move to the previous (-1) or next (1) screenshot; null at either end. */
  onStep: ((by: -1 | 1) => void) | null;
  onCopy: () => void;
  onDelete: () => void;
}) {
  const loadFull = useCallback(() => ipc.screenshotImage(id, shot.name), [id, shot.name]);
  const loadThumb = useCallback(() => ipc.screenshotThumbnail(id, shot.name), [id, shot.name]);
  const full = useImageUrl(loadFull, mimeOf(shot.name));
  // The thumbnail is already cached, so it fills in while the original loads.
  const thumb = useImageUrl(loadThumb, "image/jpeg");

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") onClose();
      else if (e.key === "ArrowLeft") onStep?.(-1);
      else if (e.key === "ArrowRight") onStep?.(1);
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [onClose, onStep]);

  const arrow = "absolute top-1/2 flex h-11 w-11 -translate-y-1/2 items-center justify-center rounded-full bg-black/50 text-white/85 transition-colors hover:bg-black/75 hover:text-white";

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-label={`Screenshot ${shot.name}`}
      // The top padding keeps the header clear of the window's own buttons.
      className="dialog-backdrop fixed inset-0 z-40 flex flex-col bg-black/90 pt-6"
    >
      <header className="flex shrink-0 items-center gap-2 px-5 py-3 text-white">
        <div className="min-w-0 flex-1">
          <div className="selectable truncate font-medium">{shot.name}</div>
          <div className="text-small text-white/60">
            {formatTaken(shot.taken)}, {formatBytes(shot.size)}, {position}
          </div>
        </div>
        <Button className="bg-white/10 text-white hover:bg-white/20" onClick={onCopy} icon={<Copy size={15} />}>
          Copy
        </Button>
        <Button className="bg-white/10 text-white hover:bg-white/20" onClick={onDelete} icon={<Trash2 size={15} />}>
          Delete
        </Button>
        <Button
          className="bg-transparent text-white/80 hover:bg-white/15 hover:text-white"
          aria-label="Close"
          onClick={onClose}
          icon={<X size={18} />}
        />
      </header>
      {/* Clicking the empty space around the picture closes the preview. */}
      <div
        className="relative flex min-h-0 flex-1 items-center justify-center px-16 pb-6"
        onMouseDown={(e) => {
          if (e.target === e.currentTarget) onClose();
        }}
      >
        {(full ?? thumb) && (
          <img
            src={full ?? thumb ?? undefined}
            alt=""
            draggable={false}
            className={cx(
              "max-h-full max-w-full rounded-md object-contain",
              // The small version is stretched to the same box until the original is in.
              !full && "h-full w-full",
            )}
          />
        )}
        {onStep && (
          <>
            <button type="button" aria-label="Previous screenshot" onClick={() => onStep(-1)} className={cx(arrow, "left-3")}>
              <ChevronLeft size={22} />
            </button>
            <button type="button" aria-label="Next screenshot" onClick={() => onStep(1)} className={cx(arrow, "right-3")}>
              <ChevronRight size={22} />
            </button>
          </>
        )}
      </div>
    </div>
  );
}

/** A grid of the instance's screenshots, with a large preview. */
export function InstanceScreenshots({ instance }: { instance: Instance }) {
  const id = instance.id;
  const [shots, setShots] = useState<Screenshot[] | null>(null);
  // The previewed screenshot. Its place in the list is kept too, so that when it is
  // deleted the preview moves on to its neighbor instead of closing.
  const [opened, setOpened] = useState<{ name: string; index: number } | null>(null);

  const load = useCallback(
    () =>
      ipc
        .listScreenshots(id)
        .then(setShots)
        .catch((e) => toast.error(toAppError(e).message)),
    [id],
  );
  useEffect(() => {
    void load();
    // The game can add screenshots while this tab is open; pick them up on return.
    const onFocus = () => void load();
    window.addEventListener("focus", onFocus);
    return () => window.removeEventListener("focus", onFocus);
  }, [load]);

  const copy = (shot: Screenshot) =>
    void ipc
      .copyScreenshot(id, shot.name)
      .then(() => toast.success("Screenshot copied"))
      .catch((e) => toast.error(toAppError(e).message));

  const remove = (shot: Screenshot) =>
    void ipc
      .deleteScreenshot(id, shot.name)
      .then(() => {
        setShots((current) => current?.filter((s) => s.name !== shot.name) ?? null);
        toast.success("Screenshot moved to the Recycle Bin");
      })
      .catch((e) => toast.error(toAppError(e).message));

  // Nothing left to preview once the last one is gone.
  const empty = shots?.length === 0;
  useEffect(() => {
    if (empty) setOpened(null);
  }, [empty]);

  if (!shots) return null;

  if (empty) {
    return (
      <EmptyState
        icon={<ImageIcon size={32} strokeWidth={1.5} />}
        title="No screenshots yet"
        action={<OpenFolderButton id={id} folder="screenshots" />}
      >
        Press F2 in the game to take one. They're kept per instance and show up here.
      </EmptyState>
    );
  }

  const found = opened ? shots.findIndex((s) => s.name === opened.name) : -1;
  const openIndex = !opened ? -1 : found >= 0 ? found : Math.min(opened.index, shots.length - 1);
  const open = openIndex >= 0 ? shots[openIndex] : null;
  const show = (index: number) => setOpened({ name: shots[index].name, index });

  return (
    <div className="flex h-full flex-col gap-3">
      <div className="flex shrink-0 items-center gap-2">
        <span className="flex-1 text-small text-muted">
          {shots.length === 1 ? "1 screenshot" : `${shots.length} screenshots`},{" "}
          {formatBytes(shots.reduce((sum, s) => sum + s.size, 0))}
        </span>
        <OpenFolderButton id={id} folder="screenshots" />
      </div>
      <ul className="grid min-h-0 flex-1 auto-rows-min grid-cols-[repeat(auto-fill,minmax(220px,1fr))] gap-3 overflow-y-auto pr-1">
        {shots.map((shot, index) => (
          <Tile
            key={shot.name}
            id={id}
            shot={shot}
            onOpen={() => show(index)}
            onCopy={() => copy(shot)}
            onDelete={() => remove(shot)}
          />
        ))}
      </ul>

      {open && (
        <Preview
          id={id}
          shot={open}
          position={`${openIndex + 1} of ${shots.length}`}
          onClose={() => setOpened(null)}
          onStep={
            shots.length > 1 ? (by) => show((openIndex + by + shots.length) % shots.length) : null
          }
          onCopy={() => copy(open)}
          onDelete={() => remove(open)}
        />
      )}
    </div>
  );
}
