import { getCurrentWindow } from "@tauri-apps/api/window";
import { Maximize2, Minimize2, Minus, Volume2, VolumeX, X, type LucideIcon } from "lucide-react";
import { useEffect, useState } from "react";
import { useLocation } from "react-router-dom";
import { cx } from "../lib/format";
import { playEffect } from "../lib/sound";
import { usePreferences } from "../stores/preferences";

function Control({
  label,
  icon: Icon,
  size = 16,
  strokeWidth = 3,
  danger,
  onClick,
}: {
  label: string;
  icon: LucideIcon;
  size?: number;
  strokeWidth?: number;
  danger?: boolean;
  onClick: () => void;
}) {
  return (
    <button
      type="button"
      // Like the system's own buttons, these stay out of the Tab order.
      tabIndex={-1}
      aria-label={label}
      title={label}
      onClick={onClick}
      className={cx(
        "flex h-8 w-[46px] items-center justify-center text-text/85 transition-colors duration-100",
        danger ? "hover:bg-danger hover:text-white" : "hover:bg-text/12 hover:text-text",
      )}
    >
      {/* The same icon family as the sidebar, drawn heavy to sit with the headings. */}
      <Icon size={size} strokeWidth={strokeWidth} aria-hidden />
    </button>
  );
}

/**
 * The window has no system frame. This strip across the top of the page area is what
 * the window is dragged by (double-click to maximize), and it holds the minimize,
 * maximize and close buttons. It has no background of its own, so the page shows
 * through it.
 */
export function TitleBar() {
  const [maximized, setMaximized] = useState(false);
  const muted = usePreferences((s) => s.preferences.sound.muted);
  const changeSound = usePreferences((s) => s.changeSound);

  useEffect(() => {
    const win = getCurrentWindow();
    let alive = true;
    const sync = () => {
      win
        .isMaximized()
        .then((value) => {
          if (alive) setMaximized(value);
        })
        .catch(() => {});
    };
    sync();
    const stop = win.onResized(sync);
    return () => {
      alive = false;
      void stop.then((off) => off());
    };
  }, []);

  const win = getCurrentWindow();
  // Over Home the buttons sit on the scene, which is a picture, not a themed surface:
  // they keep the dark theme's light icons there whatever the launcher's theme.
  const overScene = useLocation().pathname === "/";

  return (
    <div
      data-theme={overScene ? "dark" : undefined}
      className="fixed top-0 right-0 left-16 z-[60] flex h-8"
    >
      <div data-tauri-drag-region className="min-w-0 flex-1" />
      {/* Sound off and on again without a trip to Settings. Turning it back on answers
          with a sound, which the click itself can't: it is still muted when it lands. */}
      <Control
        label={muted ? "Turn sound on" : "Mute sound"}
        icon={muted ? VolumeX : Volume2}
        size={15}
        strokeWidth={2.6}
        onClick={() => {
          changeSound({ muted: !muted });
          if (muted) playEffect("toggle_on");
        }}
      />
      <Control label="Minimize" icon={Minus} size={17} onClick={() => void win.minimize()} />
      {/* Arrows pointing apart to grow the window, and together to bring it back. */}
      <Control
        label={maximized ? "Restore" : "Maximize"}
        icon={maximized ? Minimize2 : Maximize2}
        size={15}
        onClick={() => void win.toggleMaximize()}
      />
      <Control label="Close" icon={X} size={17} danger onClick={() => void win.close()} />
    </div>
  );
}
