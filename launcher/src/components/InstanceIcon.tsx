import { useEffect, useRef, useState } from "react";
import type { Instance } from "../lib/ipc";
import { useInstances } from "../stores/instances";
import { toast } from "../stores/toasts";

// Glint's own 8 by 8 pixel drawings of Minecraft things, not the game's textures.
// Each row is 8 characters; "." is empty and every other character is a palette key.
interface PixelIcon {
  id: string;
  label: string;
  rows: string[];
  palette: Record<string, string>;
}

export const INSTANCE_ICONS: PixelIcon[] = [
  {
    id: "grass",
    label: "Grass block",
    rows: ["GGGGGGGG", "GgGGgGGg", "gDgGDgGD", "DDgDDDgD", "DDDDdDDD", "DdDDDDdD", "DDDDDdDD", "DdDDDDDD"],
    palette: { G: "#62B63C", g: "#4A8F2C", D: "#8B5A2B", d: "#6A4320" },
  },
  {
    id: "creeper",
    label: "Creeper",
    rows: ["CCcCCCCC", "CcCCCCcC", "CKKCCKKC", "CKKCCKKC", "CCcKKCCC", "CCKKKKCc", "CCKKKKCC", "CcKCCKCC"],
    palette: { C: "#5DBB47", c: "#4A9E37", K: "#1B1F1B" },
  },
  {
    id: "diamond",
    label: "Diamond",
    rows: ["........", "..LLLL..", ".LWLLLL.", "LWLLLLDL", ".LLLLDL.", "..LLDL..", "...LL...", "........"],
    palette: { L: "#4FE0D8", W: "#DFFFFB", D: "#1F9C93" },
  },
  {
    id: "sword",
    label: "Sword",
    rows: ["......WW", ".....WLW", "....WLW.", ".H.WLW..", "..HLW...", "..BH....", ".B..H...", "B......."],
    palette: { W: "#F0F0F0", L: "#B4BCC2", H: "#8A5A2B", B: "#5A3A1E" },
  },
  {
    id: "pickaxe",
    label: "Pickaxe",
    rows: [".CCCCCC.", "C..HH..C", "...HH...", "...HH...", "...HH...", "...HH...", "...hH...", "...hH..."],
    palette: { C: "#9FA7AD", H: "#8A5A2B", h: "#6A4320" },
  },
  {
    id: "tnt",
    label: "TNT",
    rows: ["RRRRRRRR", "RrRrRrRr", "WWWWWWWW", "KWKWKWKW", "WWWWWWWW", "rRrRrRrR", "RRRRRRRR", "RrRRRrRR"],
    palette: { R: "#D3392E", r: "#A82A22", W: "#EFEFEF", K: "#2A2A2A" },
  },
  {
    id: "heart",
    label: "Heart",
    rows: ["........", ".RR..RR.", "RWRRRRRR", "RRRRRRRR", ".RRRRRR.", "..RRRR..", "...RR...", "........"],
    palette: { R: "#E0303A", W: "#FFB3B3" },
  },
  {
    id: "apple",
    label: "Apple",
    rows: ["....S...", "...SLL..", ".RRRRRR.", "RWRRRRRR", "RRRRRRRR", "RRRRRRrR", ".RRRRrR.", "..RR.RR."],
    palette: { S: "#5A3A1E", L: "#4CAF50", R: "#D9312B", r: "#A82420", W: "#FF9C8F" },
  },
  {
    id: "pearl",
    label: "Ender pearl",
    rows: ["..TTTT..", ".TttTTT.", "TtTTTTTT", "TTTPPTTT", "TTTPPTTT", "TTTTTTtT", ".TTTTTT.", "..TTTT.."],
    palette: { T: "#1F7A6A", t: "#5FD0B8", P: "#0B2E28" },
  },
  {
    id: "pumpkin",
    label: "Jack o'lantern",
    rows: ["...SS...", ".OOOOOO.", "OOOOOOOO", "OYYOOYYO", "OOOOOOOO", "OYOYYOYO", "OOYYYYOO", ".OOOOOO."],
    palette: { O: "#E38A1D", S: "#5A7A2A", Y: "#FFD34D" },
  },
];

function Pixels({ icon, size }: { icon: PixelIcon; size: number }) {
  const cells = [];
  for (let y = 0; y < 8; y++) {
    for (let x = 0; x < 8; x++) {
      const key = icon.rows[y][x];
      if (key !== ".") cells.push(<rect key={`${x}-${y}`} x={x} y={y} width={1} height={1} fill={icon.palette[key]} />);
    }
  }
  return (
    <svg width={size} height={size} viewBox="0 0 8 8" shapeRendering="crispEdges" aria-hidden>
      {cells}
    </svg>
  );
}

/** The picture for an instance: its chosen icon, or the first letter of its name. */
export function InstanceGlyph({ instance, size = 40 }: { instance: Pick<Instance, "name" | "icon">; size?: number }) {
  const icon = INSTANCE_ICONS.find((i) => i.id === instance.icon);
  return (
    <div
      style={{ width: size, height: size }}
      className="flex shrink-0 items-center justify-center rounded-md bg-accent/14 text-[16px] font-semibold text-accent"
    >
      {icon ? <Pixels icon={icon} size={Math.round(size * 0.65)} /> : instance.name[0]?.toUpperCase()}
    </div>
  );
}

/**
 * The instance's picture as a button that opens a picker of icons. Clicks and keys
 * stay inside it, so the card or row around it doesn't open the instance.
 */
export function InstanceIconPicker({ instance, size = 40 }: { instance: Instance; size?: number }) {
  const update = useInstances((s) => s.update);
  const [open, setOpen] = useState(false);
  const ref = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!open) return;
    const away = (e: MouseEvent) => {
      if (!ref.current?.contains(e.target as Node)) setOpen(false);
    };
    const escape = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        e.stopPropagation();
        setOpen(false);
      }
    };
    document.addEventListener("mousedown", away);
    document.addEventListener("keydown", escape, true);
    return () => {
      document.removeEventListener("mousedown", away);
      document.removeEventListener("keydown", escape, true);
    };
  }, [open]);

  const choose = (icon: string | null) => {
    setOpen(false);
    if (icon === instance.icon) return;
    update({ ...instance, icon }).catch((e) => toast.error(`Couldn't change the icon: ${String(e?.message ?? e)}`));
  };

  return (
    <div
      ref={ref}
      className="relative"
      onClick={(e) => e.stopPropagation()}
      onKeyDown={(e) => e.stopPropagation()}
    >
      <button
        type="button"
        title="Change icon"
        aria-label="Change icon"
        aria-expanded={open}
        onClick={() => setOpen((o) => !o)}
        className="block rounded-md outline-offset-2 transition-[filter] hover:brightness-125"
      >
        <InstanceGlyph instance={instance} size={size} />
      </button>
      {open && (
        <div className="absolute top-full left-0 z-30 mt-2 w-[228px] rounded-md border border-border bg-raised p-2 shadow-lg">
          <div className="mb-1.5 px-1 text-small text-muted">Icon</div>
          <div className="grid grid-cols-5 gap-1">
            {INSTANCE_ICONS.map((icon) => (
              <button
                key={icon.id}
                type="button"
                title={icon.label}
                aria-label={icon.label}
                onClick={() => choose(icon.id)}
                className={`flex h-10 w-10 items-center justify-center rounded-md transition-colors hover:bg-border ${
                  instance.icon === icon.id ? "bg-accent/15 ring-1 ring-accent" : ""
                }`}
              >
                <Pixels icon={icon} size={26} />
              </button>
            ))}
          </div>
          <button
            type="button"
            onClick={() => choose(null)}
            className={`mt-1.5 w-full rounded-md px-2 py-1.5 text-left text-small transition-colors hover:bg-border ${
              instance.icon == null ? "text-accent" : "text-muted"
            }`}
          >
            Use the first letter
          </button>
        </div>
      )}
    </div>
  );
}
