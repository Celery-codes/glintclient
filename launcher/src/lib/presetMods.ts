import { useEffect, useState } from "react";
import { ipc, type ModRef, type ProjectBrief } from "./ipc";

/**
 * What presets install, which they list by Modrinth slug: each mod's name, under the
 * section it is shown in. The order here is the order on screen.
 */
const SECTIONS: { title: string; mods: Record<string, string> }[] = [
  {
    title: "Performance",
    mods: {
      sodium: "Sodium",
      lithium: "Lithium",
      "c2me-fabric": "Concurrent Chunk Management Engine (Fabric)",
      "ferrite-core": "FerriteCore",
      immediatelyfast: "ImmediatelyFast",
      entityculling: "Entity Culling",
      "modernfix-mvus": "ModernFix-mVUS",
      badoptimizations: "BadOptimizations",
      scalablelux: "ScalableLux",
      obe: "Optimized Block Entities [OBE]",
      "fast-item-frames": "Fast Item Frames",
      "cull-fewer-leaves": "Cull Fewer Leaves",
      "vmp-fabric": "Very Many Players (Fabric)",
      servercore: "ServerCore",
      "structure-layout-optimizer": "Structure Layout Optimizer",
      zfastnoise: "Fast Noise",
      zfastsurface: "Fast Surface",
      "zmaterial-rule-compiler": "Material Rule Compiler",
      "quick-pack": "quick pack",
      forcecloseworldloadingscreen: "kennytvs-epic-force-close-loading-screen-mod-for-fabric",
      "fast-ip-ping": "Fast IP Ping",
      fastserverpings: "Fast Server Pings",
      "packet-fixer": "Packet Fixer",
      rsls: "Raise Sound Limit Simplified",
    },
  },
  {
    title: "Visuals",
    mods: {
      iris: "Iris Shaders",
      continuity: "Continuity",
      lambdynamiclights: "LambDynamicLights - Dynamic Lights",
      lambdabettergrass: "LambdaBetterGrass",
      "better-clouds": "Better Clouds",
      "blur-plus": "Blur+",
      skyboxify: "Skyboxify",
      "smooth-skies": "Smooth Skies",
      "sodium-shadowy-path-blocks": "Sodium Shadowy Path Blocks (SSPB)",
      optigui: "OptiGUI",
      "itemphysic-lite": "ItemPhysic Lite",
      itemphysicliteconfig: "ItemPhysic Lite Config",
      "black-bar-concealer": "Black Bar Concealer",
    },
  },
  {
    title: "PvP",
    mods: {
      overlaytweaks: "Overlay Tweaks",
      shaketweaks: "Shake Tweaks",
      droppeditemtweaks: "Dropped Item Tweaks",
      rendertweaks: "Render Tweaks",
      redaction: "Redaction",
      "simple-nick-hider": "Simple Nick Hider",
      mountopacity: "Mount Opacity",
    },
  },
  {
    title: "Quality of life",
    mods: {
      modmenu: "Mod Menu",
      jade: "Jade 🔍",
      appleskin: "AppleSkin",
      "mouse-tweaks": "Mouse Tweaks",
      shulkerboxtooltip: "Shulker Box Tooltip",
      betterf3: "BetterF3",
      controlling: "Controlling",
      "sodium-extra": "Sodium Extra",
      "reeses-sodium-options": "Reese's Sodium Options",
      resourcify: "Resourcify",
      "better-stats": "Better Statistics Screen",
      "better-screens": "Better Screens",
      "better-selection": "Better Selection",
      "better-mount-hud": "Better Mount HUD",
      "smooth-scrolling-refurbished": "Smooth Scrolling Refurbished",
      "screenshot-compression": "Screenshot Compression",
      screenshotmessageenhancer: "Screenshot Message Enhancer",
      "nbt-autocomplete": "NBT Autocomplete",
      notenoughcrashes: "Not Enough Crashes",
    },
  },
  {
    title: "Maps and multiplayer",
    mods: {
      "xaeros-minimap": "Xaero's Minimap",
      "xaeros-world-map": "Xaero's World Map",
      "simple-voice-chat": "Simple Voice Chat",
      noxesium: "Noxesium",
    },
  },
  {
    title: "Libraries",
    mods: {
      "fabric-api": "Fabric API",
      "fabric-language-kotlin": "Fabric Language Kotlin",
      "cloth-config": "Cloth Config API",
      yacl: "YetAnotherConfigLib (YACL)",
      balm: "Balm",
      collective: "Collective",
      creativecore: "CreativeCore",
      "forge-config-api-port": "Forge Config API Port",
      "placeholder-api": "Text Placeholder API",
      "puzzles-lib": "Puzzles Lib",
      "resourceful-config": "Resourceful Config",
      searchables: "Searchables",
      tcdcommons: "TCDCommons API",
      zconfig: "ZConfig",
    },
  },
];

export interface PresetSection {
  title: string;
  items: { slug: string; name: string }[];
}

/**
 * A preset's mods under their sections, empty sections left out. A mod no section
 * knows lands in "Other" under the name Modrinth gave, or its slug until that is known.
 */
export function sectioned(mods: ModRef[], briefs: Map<string, ProjectBrief>): PresetSection[] {
  const wanted = new Set(mods.map((m) => m.project));
  const placed = new Set<string>();
  const sections: PresetSection[] = SECTIONS.map(({ title, mods: names }) => ({
    title,
    items: Object.entries(names)
      .filter(([slug]) => wanted.has(slug))
      .map(([slug, name]) => {
        placed.add(slug);
        return { slug, name };
      }),
  }));
  const other = [...wanted]
    .filter((slug) => !placed.has(slug))
    .map((slug) => ({ slug, name: briefs.get(slug)?.title ?? slug }));
  if (other.length > 0) sections.push({ title: "Other", items: other });
  return sections.filter((s) => s.items.length > 0);
}

/** Kept for as long as the launcher runs: the same few presets are shown every time. */
const known = new Map<string, ProjectBrief>();

/**
 * The Modrinth names and icons of these projects, by slug. Starts with whatever was
 * already fetched and fills in when the rest arrives; offline, it just stays short.
 */
export function useProjectBriefs(slugs: string[]): Map<string, ProjectBrief> {
  const [, setFetched] = useState(0);
  const key = slugs.join(",");
  useEffect(() => {
    const missing = key.split(",").filter((slug) => slug && !known.has(slug));
    if (missing.length === 0) return;
    let live = true;
    ipc
      .projectBriefs(missing)
      .then((briefs) => {
        for (const brief of briefs) known.set(brief.slug, brief);
        if (live) setFetched((n) => n + 1);
      })
      .catch(() => {});
    return () => {
      live = false;
    };
  }, [key]);
  return known;
}
