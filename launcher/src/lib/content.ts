// The kinds of content the browser and instance tabs handle. The Rust side
// decides folders and file types; this is only the words and icons for each.
import { Palette, Puzzle, SunMedium } from "lucide-react";

export type ContentKind = "mods" | "resourcepacks" | "shaderpacks";

export interface ContentCopy {
  kind: ContentKind;
  /** Page and tab title. */
  title: string;
  noun: string;
  plural: string;
  /** Route of the browser page. */
  route: string;
  /** Folder inside the instance's game directory. */
  folder: string;
  icon: typeof Puzzle;
  /** What "enabled" means for this kind, for toggles and status text. */
  onWord: string;
  offWord: string;
  toggleLabel: (title: string, enabled: boolean) => string;
  /** Hint for the Minecraft version and loader filters on the browser. */
  noResultsHint: (mcVersion: string) => string;
}

export const CONTENT: Record<ContentKind, ContentCopy> = {
  mods: {
    kind: "mods",
    title: "Mods",
    noun: "mod",
    plural: "mods",
    route: "/content/mods",
    folder: "mods",
    icon: Puzzle,
    onWord: "Enabled",
    offWord: "Disabled",
    toggleLabel: (title, enabled) => (enabled ? `Disable ${title}` : `Enable ${title}`),
    noResultsHint: (mcVersion) =>
      `Nothing matches for Minecraft ${mcVersion} on Fabric. Try different words or loosen the filters.`,
  },
  resourcepacks: {
    kind: "resourcepacks",
    title: "Resource packs",
    noun: "resource pack",
    plural: "resource packs",
    route: "/content/resourcepacks",
    folder: "resourcepacks",
    icon: Palette,
    onWord: "On",
    offWord: "Off",
    toggleLabel: (title, enabled) =>
      enabled ? `Turn off ${title} in the game` : `Turn on ${title} in the game`,
    noResultsHint: (mcVersion) =>
      `Nothing is marked for Minecraft ${mcVersion}. Try different words or choose "Any version".`,
  },
  shaderpacks: {
    kind: "shaderpacks",
    title: "Shaders",
    noun: "shader pack",
    plural: "shader packs",
    route: "/content/shaders",
    folder: "shaderpacks",
    icon: SunMedium,
    onWord: "On",
    offWord: "Off",
    toggleLabel: (title, enabled) =>
      enabled ? `Turn off ${title}` : `Use ${title} in the game`,
    noResultsHint: (mcVersion) =>
      `Nothing is marked for Minecraft ${mcVersion}. Try different words or choose "Any version".`,
  },
};

export function plural(n: number, word: string): string {
  return `${n} ${word}${n === 1 ? "" : "s"}`;
}
