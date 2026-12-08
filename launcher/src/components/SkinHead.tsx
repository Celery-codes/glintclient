import { useEffect, useRef, useState } from "react";
import { loadSkin } from "../lib/skin";

/**
 * Whether the skin's hat layer holds a hat. Skins from before layers could be
 * see-through have that area filled with one solid color, which drawn over the face
 * would hide it; the game ignores such a layer too.
 */
function hasHat(image: HTMLImageElement): boolean {
  const scratch = document.createElement("canvas");
  scratch.width = scratch.height = 8;
  const context = scratch.getContext("2d");
  if (!context) return true;
  context.drawImage(image, 40, 8, 8, 8, 0, 0, 8, 8);
  const { data } = context.getImageData(0, 0, 8, 8);
  for (let i = 0; i < data.length; i += 4) {
    const differs =
      data[i] !== data[0] || data[i + 1] !== data[1] || data[i + 2] !== data[2];
    if (data[i + 3] !== 255 || differs) return true;
  }
  return false;
}

interface SkinHeadProps {
  uuid: string;
  /** Shown as an initial until the skin arrives, or if the account has no skin. */
  name: string;
  size: number;
}

/**
 * The face from a player's skin, as the game draws it on a player list: the 8x8 face
 * with the hat layer over it, scaled up with hard pixel edges.
 */
export function SkinHead({ uuid, name, size }: SkinHeadProps) {
  const canvas = useRef<HTMLCanvasElement>(null);
  const [drawn, setDrawn] = useState(false);

  useEffect(() => {
    let canceled = false;
    setDrawn(false);
    loadSkin(uuid)
      .then((skin) => {
        if (!skin || canceled) return;
        const image = new Image();
        image.onload = () => {
          const context = canvas.current?.getContext("2d");
          if (canceled || !context) return;
          context.imageSmoothingEnabled = false;
          context.clearRect(0, 0, 8, 8);
          // Face, then the hat layer (hair, glasses, hoods), which sits on top of it.
          context.drawImage(image, 8, 8, 8, 8, 0, 0, 8, 8);
          if (hasHat(image)) context.drawImage(image, 40, 8, 8, 8, 0, 0, 8, 8);
          setDrawn(true);
        };
        image.src = skin.data_url;
      })
      .catch(() => {});
    return () => {
      canceled = true;
    };
  }, [uuid]);

  return (
    <span className="relative flex items-center justify-center" style={{ width: size, height: size }}>
      {!drawn && <span className="font-semibold">{name[0]?.toUpperCase()}</span>}
      {/* Drawn at the texture's own 8x8 and enlarged by CSS, so every pixel stays square. */}
      <canvas
        ref={canvas}
        width={8}
        height={8}
        aria-hidden
        className="absolute inset-0 h-full w-full"
        style={{ imageRendering: "pixelated", opacity: drawn ? 1 : 0 }}
      />
    </span>
  );
}
