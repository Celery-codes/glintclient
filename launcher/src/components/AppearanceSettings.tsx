import { Check, CloudRain, RotateCcw, Snowflake, Sun } from "lucide-react";
import { useId, useState, type CSSProperties, type ReactNode } from "react";
import {
  ACCENT_PRESETS,
  HEADING_FONTS,
  MAX_SCALE,
  MIN_SCALE,
  SMALL_FONTS,
  accentFor,
  resolveTheme,
} from "../lib/appearance";
import { cx } from "../lib/format";
import { DEFAULT_APPEARANCE, type Theme, type Weather, type WeatherKind } from "../lib/ipc";
import { usePreferences } from "../stores/preferences";
import { BACKDROPS, BackdropSketch, backdrop } from "./Scene";
import { TitleBackgrounds } from "./TitleBackgrounds";
import { Button, SettingsSection, SwitchRow } from "./ui";

/** One of a few options shown side by side, each as a picture of itself. */
function Choice({
  selected,
  onClick,
  label,
  className,
  style,
  children,
}: {
  selected: boolean;
  onClick: () => void;
  label: string;
  className?: string;
  style?: CSSProperties;
  children: ReactNode;
}) {
  return (
    <button
      type="button"
      role="radio"
      aria-checked={selected}
      aria-label={label}
      onClick={onClick}
      style={style}
      className={cx(
        "rounded-md border text-left transition-colors",
        selected ? "border-accent bg-accent/8" : "border-border hover:border-faint",
        className,
      )}
    >
      {children}
    </button>
  );
}

/** The launcher in miniature, in one theme's real colors. */
function ThemeSketch({ theme, className }: { theme: "dark" | "light"; className?: string }) {
  return (
    <span data-theme={theme} className={cx("flex bg-bg", className)} aria-hidden>
      <span className="flex w-3.5 flex-col items-center gap-1 bg-surface pt-1.5">
        <span className="h-1.5 w-1.5 bg-accent" />
        <span className="h-1 w-1.5 bg-faint" />
        <span className="h-1 w-1.5 bg-faint" />
      </span>
      <span className="flex flex-1 flex-col gap-1 p-2">
        <span className="h-1.5 w-10 bg-text" />
        <span className="h-1 w-14 bg-muted" />
        <span className="mt-auto h-2.5 w-8 rounded-[2px] bg-accent" />
      </span>
    </span>
  );
}

/** A slider with its name on one side and what it is set to, in words, on the other. */
export function SliderRow({
  label,
  value,
  min = 0,
  max = 100,
  step = 1,
  onRelease = false,
  describe,
  onChange,
}: {
  label: string;
  value: number;
  min?: number;
  max?: number;
  step?: number;
  /** Apply the value when the slider is let go, not while it is dragged. */
  onRelease?: boolean;
  describe: (value: number) => string;
  onChange: (value: number) => void;
}) {
  const id = useId();
  const [dragging, setDragging] = useState<number | null>(null);
  const shown = dragging ?? value;
  const commit = () => {
    if (dragging !== null && dragging !== value) onChange(dragging);
    setDragging(null);
  };
  return (
    <div className="grid grid-cols-[8rem_1fr_7rem] items-center gap-4">
      <label htmlFor={id} className="text-small font-medium text-text">
        {label}
      </label>
      <input
        id={id}
        type="range"
        min={min}
        max={max}
        step={step}
        value={shown}
        onChange={(e) =>
          onRelease ? setDragging(Number(e.target.value)) : onChange(Number(e.target.value))
        }
        onPointerUp={commit}
        onKeyUp={commit}
        onBlur={commit}
      />
      <span className="text-small text-muted">{describe(shown)}</span>
    </div>
  );
}

const WEATHER: { id: WeatherKind; name: string; icon: typeof Sun }[] = [
  { id: "clear", name: "Clear", icon: Sun },
  { id: "rain", name: "Rain", icon: CloudRain },
  { id: "snow", name: "Snow", icon: Snowflake },
];

const amountWords = (v: number) =>
  v < 25 ? "A few" : v < 60 ? "Steady" : v < 85 ? "Heavy" : "Storm";
const speedWords = (v: number) => (v < 30 ? "Slow" : v < 70 ? "Normal" : "Fast");
const windWords = (v: number) =>
  Math.abs(v) < 8
    ? "Still"
    : `${Math.abs(v) < 50 ? "Breeze" : "Gale"} to the ${v < 0 ? "left" : "right"}`;

const THEMES: { id: Theme; name: string }[] = [
  { id: "dark", name: "Dark" },
  { id: "light", name: "Light" },
  { id: "system", name: "Match Windows" },
];

export function AppearanceSettings() {
  const appearance = usePreferences((s) => s.preferences.appearance);
  const change = usePreferences((s) => s.changeAppearance);
  const shown = accentFor(resolveTheme(appearance.theme), appearance.accent);
  const isPreset = ACCENT_PRESETS.some((p) => p.color === appearance.accent.toUpperCase());
  const isDefault = JSON.stringify(appearance) === JSON.stringify(DEFAULT_APPEARANCE);
  const weather = appearance.weather;
  const changeWeather = (patch: Partial<Weather>) => change({ weather: { ...weather, ...patch } });
  const scene = backdrop(appearance.background);
  const falling = weather.kind !== "clear";

  return (
    <div className="max-w-2xl">
      <SettingsSection title="Theme">
        <div role="radiogroup" aria-label="Theme" className="grid grid-cols-3 gap-3">
          {THEMES.map((theme) => (
            <Choice
              key={theme.id}
              label={theme.name}
              selected={appearance.theme === theme.id}
              onClick={() => change({ theme: theme.id })}
              className="overflow-hidden"
            >
              <span className="flex h-[72px] border-b border-border">
                {theme.id === "system" ? (
                  <>
                    <ThemeSketch theme="dark" className="w-1/2 overflow-hidden" />
                    <ThemeSketch theme="light" className="w-1/2 overflow-hidden" />
                  </>
                ) : (
                  <ThemeSketch theme={theme.id} className="w-full" />
                )}
              </span>
              <span className="block px-3 py-2 font-medium">{theme.name}</span>
            </Choice>
          ))}
        </div>
      </SettingsSection>

      <SettingsSection title="Size">
        {/* Applied on release: resizing everything mid-drag would move the slider out
            from under the pointer. */}
        <SliderRow
          label="Interface size"
          min={MIN_SCALE}
          max={MAX_SCALE}
          step={5}
          onRelease
          value={appearance.scale}
          describe={(v) => (v === 100 ? "100% (normal)" : `${v}%`)}
          onChange={(scale) => change({ scale })}
        />
        <p className="text-small leading-snug text-muted">
          Makes text, buttons and everything else in Glint larger or smaller.
        </p>
      </SettingsSection>

      <SettingsSection title="Accent color">
        <div className="flex flex-wrap items-center gap-2.5">
          {ACCENT_PRESETS.map((preset) => {
            const selected = appearance.accent.toUpperCase() === preset.color;
            return (
              <button
                key={preset.color}
                type="button"
                title={preset.name}
                aria-label={preset.name}
                aria-pressed={selected}
                onClick={() => change({ accent: preset.color })}
                style={{ background: preset.color }}
                className={cx(
                  "flex h-8 w-8 items-center justify-center rounded-sm text-black/75 transition-[scale] hover:scale-110",
                  selected && "ring-2 ring-text ring-offset-2 ring-offset-bg",
                )}
              >
                {selected && <Check size={16} strokeWidth={3} />}
              </button>
            );
          })}
          <span className="mx-1 h-6 w-px bg-border" aria-hidden />
          {/* The system's color picker, wearing the same shape as the swatches. */}
          <label
            title="Pick any color"
            className={cx(
              "relative flex h-8 items-center gap-2 rounded-sm border border-border pr-3 pl-1 text-small text-muted hover:border-faint",
              !isPreset && "border-accent text-text",
            )}
          >
            <span className="h-6 w-6 rounded-[2px]" style={{ background: appearance.accent }} />
            Custom
            <input
              type="color"
              aria-label="Custom accent color"
              value={appearance.accent}
              onChange={(e) => change({ accent: e.target.value.toUpperCase() })}
              className="absolute inset-0 cursor-pointer opacity-0"
            />
          </label>
        </div>
        {shown.adjusted && (
          <p className="text-small leading-snug text-muted">
            Shown a little {resolveTheme(appearance.theme) === "light" ? "darker" : "lighter"} in
            this theme, so it stands out from the page.
          </p>
        )}
      </SettingsSection>

      <SettingsSection title="Fonts">
        <div className="flex flex-col gap-2">
          <span className="text-small font-medium text-text">Headings</span>
          <div role="radiogroup" aria-label="Heading font" className="grid grid-cols-2 gap-3">
            {HEADING_FONTS.map((font) => (
              <Choice
                key={font.id}
                label={font.name}
                selected={appearance.heading_font === font.id}
                onClick={() => change({ heading_font: font.id })}
                className="px-4 py-3"
              >
                <span
                  className="block truncate text-[21px] leading-tight"
                  style={{
                    fontFamily: font.family,
                    fontStretch: font.stretch,
                    fontWeight: font.weight,
                    letterSpacing: font.tracking,
                  }}
                >
                  {font.name}
                </span>
              </Choice>
            ))}
          </div>
        </div>
        <div className="flex flex-col gap-2">
          <span className="text-small font-medium text-text">Small text</span>
          <div role="radiogroup" aria-label="Small text font" className="grid grid-cols-2 gap-3">
            {SMALL_FONTS.map((font) => (
              <Choice
                key={font.id}
                label={font.name}
                selected={appearance.small_font === font.id}
                onClick={() => change({ small_font: font.id })}
                className="px-4 py-3"
              >
                <span
                  className="block truncate leading-snug"
                  style={{ fontFamily: font.family, fontSize: font.size }}
                >
                  {font.name}
                </span>
                <span
                  className="block truncate leading-snug text-muted"
                  style={{ fontFamily: font.family, fontSize: font.size }}
                >
                  Minecraft 26.3, 14 mods
                </span>
              </Choice>
            ))}
          </div>
        </div>
      </SettingsSection>

      <SettingsSection title="Home background">
        <div role="radiogroup" aria-label="Home background" className="grid grid-cols-4 gap-3">
          {BACKDROPS.map((b) => (
            <Choice
              key={b.id}
              label={b.name}
              selected={scene.id === b.id}
              onClick={() => change({ background: b.id })}
              className="overflow-hidden"
            >
              <BackdropSketch id={b.id} className="h-[76px] border-b border-border" />
              <span className="block truncate px-3 py-2 font-medium">{b.name}</span>
            </Choice>
          ))}
        </div>
      </SettingsSection>

      <SettingsSection title="Game title screen">
        <TitleBackgrounds />
      </SettingsSection>

      <SettingsSection title="Weather">
        <div role="radiogroup" aria-label="Weather" className="grid grid-cols-3 gap-3">
          {WEATHER.map(({ id, name, icon: Icon }) => (
            <Choice
              key={id}
              label={name}
              selected={weather.kind === id}
              onClick={() => changeWeather({ kind: id })}
              className="flex items-center gap-2.5 px-4 py-3 font-medium"
            >
              <Icon size={17} className={weather.kind === id ? "text-accent" : "text-muted"} />
              {name}
            </Choice>
          ))}
        </div>
        {falling && !scene.weather && !weather.everywhere && (
          <p className="text-small leading-snug text-muted">
            Nothing falls in the {scene.name}. Pick another background, or turn on weather for every
            page.
          </p>
        )}
        {falling && !appearance.animations && (
          <p className="text-small leading-snug text-muted">
            Nothing falls while animations are off.
          </p>
        )}
        {falling && (
          <>
            <SliderRow
              label="Amount"
              value={weather.amount}
              describe={amountWords}
              onChange={(amount) => changeWeather({ amount })}
            />
            <SliderRow
              label="Speed"
              value={weather.speed}
              describe={speedWords}
              onChange={(speed) => changeWeather({ speed })}
            />
            <SliderRow
              label="Wind"
              min={-100}
              value={weather.wind}
              describe={windWords}
              onChange={(wind) => changeWeather({ wind })}
            />
            {weather.kind === "snow" && (
              <SwitchRow
                label="Snow piles up"
                hint="Snow settles where it lands and builds into drifts. They melt when it stops."
                checked={weather.pile_up}
                onChange={(pile_up) => changeWeather({ pile_up })}
              />
            )}
            <SwitchRow
              label="Overcast sky"
              hint="Home's sky turns grey and the sun or moon dims while it falls."
              checked={weather.overcast}
              onChange={(overcast) => changeWeather({ overcast })}
            />
            <SwitchRow
              label="On every page"
              hint="Falls across the whole launcher, not only over Home's scene."
              checked={weather.everywhere}
              onChange={(everywhere) => changeWeather({ everywhere })}
            />
          </>
        )}
      </SettingsSection>

      <SettingsSection title="Motion">
        <SwitchRow
          label="Animations"
          hint="Pages, dialogs and buttons move as they change, and your skin watches the pointer."
          checked={appearance.animations}
          onChange={(animations) => change({ animations })}
        />
        <SwitchRow
          label="Parallax background"
          hint={
            appearance.animations
              ? "Home's scene shifts in layers as the pointer moves."
              : "Needs animations to be on."
          }
          checked={appearance.parallax && appearance.animations}
          disabled={!appearance.animations}
          onChange={(parallax) => change({ parallax })}
        />
      </SettingsSection>

      <div className="pt-5">
        <Button
          size="sm"
          variant="ghost"
          disabled={isDefault}
          icon={<RotateCcw size={14} />}
          onClick={() => change(DEFAULT_APPEARANCE)}
        >
          Reset appearance
        </Button>
      </div>
    </div>
  );
}
