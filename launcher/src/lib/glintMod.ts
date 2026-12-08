import { useEffect, useState } from "react";
import { ipc } from "./ipc";

/** "~26.3" reads as "26.3"; anything less simple is shown as the mod states it. */
function readable(requirement: string): string {
  return /^[~^=]?\d+(\.\d+)*$/.test(requirement) ? requirement.replace(/^[~^=]/, "") : requirement;
}

/**
 * A sentence saying the Glint mod has no build for this Minecraft version, or null
 * when it has one, when the version isn't known yet, or when that couldn't be checked.
 */
export function useGlintModMissing(mcVersion: string | null): string | null {
  const [message, setMessage] = useState<string | null>(null);
  useEffect(() => {
    setMessage(null);
    if (!mcVersion) return;
    let current = true;
    ipc
      .glintModSupport(mcVersion)
      .then((support) => {
        if (!current || support.available) return;
        const versions = support.made_for.map(readable);
        setMessage(
          versions.length > 0
            ? `The Glint mod is made for Minecraft ${versions.join(" and ")}.`
            : "The Glint mod has no build for this Minecraft version.",
        );
      })
      // Offline, say: nothing useful to tell, and the launch sorts it out anyway.
      .catch(() => {});
    return () => {
      current = false;
    };
  }, [mcVersion]);
  return message;
}
