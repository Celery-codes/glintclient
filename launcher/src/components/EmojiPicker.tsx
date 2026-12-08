import { Search } from "lucide-react";
import { useEffect, useMemo, useRef, useState } from "react";
import { cx } from "../lib/format";

interface Emoji {
  unicode: string;
  label: string;
  group?: number;
  order?: number;
  tags?: string[];
}

/** The sections, by the data's group numbers. Skin-tone parts (2) are not emoji to
 *  pick, and Windows draws flags (9) as two letters, so both are left out. */
const GROUPS: { group: number; name: string; icon: string }[] = [
  { group: 0, name: "Smileys", icon: "😀" },
  { group: 1, name: "People", icon: "👋" },
  { group: 3, name: "Animals and nature", icon: "🐻" },
  { group: 4, name: "Food and drink", icon: "🍔" },
  { group: 6, name: "Activities", icon: "⚽" },
  { group: 5, name: "Travel and places", icon: "🚀" },
  { group: 7, name: "Objects", icon: "💡" },
  { group: 8, name: "Symbols", icon: "❤️" },
];

const RECENT_KEY = "glint-emoji-recent";
const RECENT_MAX = 24;

function recent(): string[] {
  try {
    const saved = JSON.parse(localStorage.getItem(RECENT_KEY) ?? "[]");
    return Array.isArray(saved) ? saved.filter((e) => typeof e === "string") : [];
  } catch {
    return [];
  }
}

/** Remember an emoji as just used, for the picker's first row. */
export function noteEmojiUsed(emoji: string) {
  try {
    const next = [emoji, ...recent().filter((e) => e !== emoji)].slice(0, RECENT_MAX);
    localStorage.setItem(RECENT_KEY, JSON.stringify(next));
  } catch {
    // No storage, no memory of it.
  }
}

// The list is a few hundred kilobytes: fetched the first time a picker opens, once.
let loading: Promise<Emoji[]> | null = null;
function loadEmoji(): Promise<Emoji[]> {
  loading ??= import("emojibase-data/en/compact.json").then((module) =>
    (module.default as Emoji[])
      .filter((e) => e.group !== undefined && GROUPS.some((g) => g.group === e.group))
      .sort((a, b) => (a.order ?? 0) - (b.order ?? 0)),
  );
  return loading;
}

/**
 * A panel of emoji to pick from, with a search box. It closes itself on a click
 * outside or Escape; where it sits is the caller's business.
 */
export function EmojiPicker({
  onPick,
  onClose,
  className,
}: {
  onPick: (emoji: string) => void;
  onClose: () => void;
  className?: string;
}) {
  const [all, setAll] = useState<Emoji[] | null>(null);
  const [query, setQuery] = useState("");
  const panel = useRef<HTMLDivElement>(null);
  const sections = useRef<Record<number, HTMLDivElement | null>>({});
  const used = useMemo(recent, []);

  useEffect(() => {
    let live = true;
    void loadEmoji().then((list) => live && setAll(list));
    return () => {
      live = false;
    };
  }, []);

  useEffect(() => {
    const outside = (e: MouseEvent) => {
      if (!panel.current?.contains(e.target as Node)) onClose();
    };
    const key = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        e.stopPropagation();
        onClose();
      }
    };
    window.addEventListener("mousedown", outside);
    window.addEventListener("keydown", key, true);
    return () => {
      window.removeEventListener("mousedown", outside);
      window.removeEventListener("keydown", key, true);
    };
  }, [onClose]);

  const found = useMemo(() => {
    const words = query.toLowerCase().split(/\s+/).filter(Boolean);
    if (!all || words.length === 0) return null;
    return all.filter((e) =>
      words.every((w) => e.label.includes(w) || e.tags?.some((t) => t.startsWith(w))),
    );
  }, [all, query]);

  const pick = (emoji: string) => {
    noteEmojiUsed(emoji);
    onPick(emoji);
  };

  const grid = (list: Emoji[] | string[]) => (
    <div className="grid grid-cols-8 gap-0.5">
      {list.map((item) => {
        const emoji = typeof item === "string" ? item : item.unicode;
        return (
          <button
            key={emoji}
            type="button"
            title={typeof item === "string" ? undefined : item.label}
            onClick={() => pick(emoji)}
            className="flex h-8 w-8 items-center justify-center rounded-sm text-[20px] leading-none hover:bg-border"
          >
            {emoji}
          </button>
        );
      })}
    </div>
  );

  return (
    <div
      ref={panel}
      role="dialog"
      aria-label="Emoji"
      className={cx(
        "z-30 flex h-80 w-[292px] flex-col rounded-lg border border-border bg-raised",
        className,
      )}
    >
      <div className="relative p-2">
        <Search size={14} className="pointer-events-none absolute top-1/2 left-4.5 -translate-y-1/2 text-faint" />
        <input
          autoFocus
          value={query}
          onChange={(e) => setQuery(e.target.value)}
          placeholder="Search emoji"
          aria-label="Search emoji"
          className="h-8 w-full rounded-md border border-border bg-bg pr-2 pl-8 text-[13px] text-text placeholder:text-faint focus:border-accent focus:outline-none"
        />
      </div>
      <div className="min-h-0 flex-1 overflow-y-auto px-2 pb-2">
        {!all ? (
          <p className="px-1 py-2 text-small text-muted">Loading…</p>
        ) : found ? (
          found.length === 0 ? (
            <p className="px-1 py-2 text-small text-muted">No emoji match "{query}".</p>
          ) : (
            grid(found.slice(0, 160))
          )
        ) : (
          <>
            {used.length > 0 && (
              <div className="mb-2">
                <div className="px-1 pb-1 text-small text-muted">Recently used</div>
                {grid(used)}
              </div>
            )}
            {GROUPS.map(({ group, name }) => (
              <div
                key={group}
                ref={(el) => {
                  sections.current[group] = el;
                }}
                className="mb-2"
              >
                <div className="px-1 pb-1 text-small text-muted">{name}</div>
                {grid(all.filter((e) => e.group === group))}
              </div>
            ))}
          </>
        )}
      </div>
      {!found && (
        <div className="flex justify-between border-t border-border px-2 py-1">
          {GROUPS.map(({ group, name, icon }) => (
            <button
              key={group}
              type="button"
              title={name}
              aria-label={name}
              onClick={() => sections.current[group]?.scrollIntoView({ block: "start" })}
              className="flex h-7 w-7 items-center justify-center rounded-sm text-[15px] leading-none hover:bg-border"
            >
              {icon}
            </button>
          ))}
        </div>
      )}
    </div>
  );
}
