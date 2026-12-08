import { useState } from "react";
import { CONTENT, type ContentKind } from "../lib/content";

/** A project's icon, with a neutral placeholder when it has none or it fails to load. */
export function ModIcon({
  url,
  kind = "mods",
  size = 44,
}: {
  url: string | null;
  kind?: ContentKind;
  size?: number;
}) {
  const [failed, setFailed] = useState(false);
  const Placeholder = CONTENT[kind].icon;
  return (
    <div
      className="flex shrink-0 items-center justify-center overflow-hidden rounded-md bg-raised text-faint"
      style={{ width: size, height: size }}
    >
      {url && !failed ? (
        <img
          src={url}
          alt=""
          loading="lazy"
          draggable={false}
          onError={() => setFailed(true)}
          className="h-full w-full object-cover"
        />
      ) : (
        <Placeholder size={size * 0.45} strokeWidth={1.6} />
      )}
    </div>
  );
}
