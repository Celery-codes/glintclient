import { Clock, Moon, Plus, SlidersHorizontal, Sun } from "lucide-react";
import { AnimatePresence, motion } from "motion/react";
import { Suspense, lazy, useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { LaunchButton } from "../components/LaunchButton";
import { NewInstanceDialog } from "../components/NewInstanceDialog";
import { Scene, type Phase, type SkyMode } from "../components/Scene";
import { cx, formatRelative } from "../lib/format";
import type { Instance } from "../lib/ipc";
import { useAccounts } from "../stores/accounts";
import { useInstances } from "../stores/instances";
import { useMods, useResourcePacks } from "../stores/content";

// The 3D figure brings a large library with it. Fetched apart from the page, the
// scene, the instance and the Launch button are on screen before it arrives.
const SkinViewer = lazy(() =>
  import("../components/SkinViewer").then((m) => ({ default: m.SkinViewer })),
);

const SELECTED_KEY = "glint.home.instance";
const SKY_KEY = "glint.home.sky";
/** The sky switch steps through these in order. */
const SKY_MODES: { mode: SkyMode; label: string; icon: typeof Sun }[] = [
  { mode: "auto", label: "Sky follows the time of day", icon: Clock },
  { mode: "day", label: "Always day", icon: Sun },
  { mode: "night", label: "Always night", icon: Moon },
];

function savedSky(): SkyMode {
  const saved = localStorage.getItem(SKY_KEY);
  return saved === "day" || saved === "night" ? saved : "auto";
}
/** How brightly the player is lit at each time of day. */
const PLAYER_LIGHT: Record<Phase, number> = {
  day: 1,
  dawn: 0.9,
  dusk: 0.85,
  night: 0.7,
};

function describe(
  instance: Instance,
  modCount: number | undefined,
  packCount: number | undefined,
): string {
  const parts = [];
  if (modCount !== undefined)
    parts.push(modCount === 1 ? "1 mod" : `${modCount} mods`);
  if (packCount)
    parts.push(
      packCount === 1 ? "1 resource pack" : `${packCount} resource packs`,
    );
  parts.push(
    instance.last_played
      ? `played ${formatRelative(instance.last_played).toLowerCase()}`
      : "not played yet",
  );
  const text = parts.join(", ");
  return text[0].toUpperCase() + text.slice(1);
}

export function Home() {
  const instances = useInstances((s) => s.instances);
  const loaded = useInstances((s) => s.loaded);
  const accounts = useAccounts((s) => s.accounts);
  const beginLogin = useAccounts((s) => s.beginLogin);
  const account =
    accounts.accounts.find((a) => a.uuid === accounts.active) ?? null;

  const [selectedId, setSelectedId] = useState(() =>
    localStorage.getItem(SELECTED_KEY),
  );
  const [creating, setCreating] = useState(false);
  const [phase, setPhase] = useState<Phase>("night");
  const [sky, setSky] = useState<SkyMode>(savedSky);
  const skyIndex = SKY_MODES.findIndex((s) => s.mode === sky);
  const SkyIcon = SKY_MODES[skyIndex].icon;
  const nextSky = SKY_MODES[(skyIndex + 1) % SKY_MODES.length];
  const cycleSky = () => {
    setSky(nextSky.mode);
    localStorage.setItem(SKY_KEY, nextSky.mode);
  };

  // The remembered instance, or the most recently played one.
  const instance =
    instances.find((i) => i.id === selectedId) ?? instances[0] ?? null;
  const modCount = useMods((s) =>
    instance ? s.installed[instance.id]?.length : undefined,
  );
  const loadMods = useMods((s) => s.loadIfStale);
  const packCount = useResourcePacks((s) =>
    instance ? s.installed[instance.id]?.length : undefined,
  );
  const loadPacks = useResourcePacks((s) => s.loadIfStale);
  const instanceId = instance?.id;
  useEffect(() => {
    if (!instanceId) return;
    void loadMods(instanceId).catch(() => {});
    void loadPacks(instanceId).catch(() => {});
  }, [instanceId, loadMods, loadPacks]);

  const select = (id: string) => {
    setSelectedId(id);
    localStorage.setItem(SELECTED_KEY, id);
  };

  return (
    <>
      {/* Everything here sits on the scene, a picture that doesn't change with the
        launcher's theme, so it always wears the dark one. */}
      <div data-theme="dark" className="relative h-full overflow-hidden">
        <Scene mode={sky} onPhase={setPhase}>
          {/* The player stands on the ledge of the nearest hill. Sizes are in scene
            units, scaled the same way the artwork is. */}
          <div
            className="absolute flex flex-col items-center"
            style={{
              right: "calc(var(--scene-scale) * 150px)",
              bottom: "calc(var(--scene-scale) * 186px)",
              width: "calc(var(--scene-scale) * 330px)",
              height: "calc(var(--scene-scale) * 470px)",
            }}
          >
            {account ? (
              <span className="pointer-events-none bg-black/45 px-2.5 py-0.5 text-small text-white">
                {account.username}
              </span>
            ) : (
              <button
                type="button"
                onClick={() => void beginLogin()}
                className="pointer-events-auto bg-black/55 px-2.5 py-0.5 text-small text-white transition-colors hover:bg-accent hover:text-on-accent"
              >
                Sign in to see your skin
              </button>
            )}
            <Suspense fallback={null}>
              <SkinViewer
                uuid={account?.uuid ?? null}
                light={PLAYER_LIGHT[phase]}
                className="min-h-0 w-full flex-1"
              />
            </Suspense>
          </div>
        </Scene>

        {/* Darkens the corner the text sits in, whatever the sky is doing. */}
        <div
          className="pointer-events-none absolute inset-0"
          style={{
            background:
              "radial-gradient(120% 90% at 0% 100%, rgb(6 9 16 / 0.82) 0%, rgb(6 9 16 / 0.45) 38%, transparent 68%)",
          }}
        />

        <button
          type="button"
          onClick={cycleSky}
          title={`${SKY_MODES[skyIndex].label}. Click for: ${nextSky.label.toLowerCase()}.`}
          aria-label={`${SKY_MODES[skyIndex].label}. Switch to: ${nextSky.label.toLowerCase()}`}
          className="absolute top-12 right-7 flex h-10 w-10 items-center justify-center overflow-hidden rounded-md bg-bg/60 text-text/85 backdrop-blur-md transition-colors hover:bg-bg/80 hover:text-accent"
        >
          {/* The new icon swings in as the old one swings out. */}
          <AnimatePresence mode="popLayout" initial={false}>
            <motion.span
              key={sky}
              initial={{ opacity: 0, rotate: -70, scale: 0.6 }}
              animate={{ opacity: 1, rotate: 0, scale: 1 }}
              exit={{ opacity: 0, rotate: 70, scale: 0.6 }}
              transition={{ duration: 0.22, ease: [0.22, 1, 0.36, 1] }}
              className="flex"
            >
              <SkyIcon size={18} />
            </motion.span>
          </AnimatePresence>
        </button>

        {instances.length > 0 && (
          <nav
            aria-label="Instances"
            className="absolute top-5 left-7 flex max-w-[70%] items-center gap-1 rounded-md bg-bg/60 p-1 backdrop-blur-md"
          >
            {instances.slice(0, 6).map((item) => {
              const active = item.id === instance?.id;
              return (
                <button
                  key={item.id}
                  type="button"
                  onClick={() => select(item.id)}
                  className={cx(
                    "relative h-8 truncate rounded-sm px-3 text-small transition-colors",
                    active ? "text-on-accent" : "text-text/75 hover:text-text",
                  )}
                >
                  {active && (
                    <motion.span
                      layoutId="home-instance"
                      className="absolute inset-0 rounded-sm bg-accent"
                      transition={{
                        type: "spring",
                        stiffness: 480,
                        damping: 38,
                      }}
                    />
                  )}
                  <span className="relative font-medium">{item.name}</span>
                </button>
              );
            })}
            <button
              type="button"
              title="New instance"
              aria-label="New instance"
              onClick={() => setCreating(true)}
              className="flex h-8 w-8 items-center justify-center rounded-sm text-text/75 transition-colors hover:bg-raised hover:text-text"
            >
              <Plus size={16} />
            </button>
          </nav>
        )}

        <div className="absolute bottom-10 left-10 max-w-[58%]">
          {instance ? (
            // Keyed so the text re-enters when another instance is picked.
            <motion.div
              key={instance.id}
              initial={{ opacity: 0, y: 14 }}
              animate={{ opacity: 1, y: 0 }}
              transition={{ duration: 0.32, ease: [0.22, 1, 0.36, 1] }}
            >
              <h1
                className="font-display text-[clamp(40px,6.2vw,84px)] leading-[0.95] font-extrabold text-white"
                style={{
                  textShadow: "0 2px 28px rgb(0 0 0 / 0.5)",
                  overflowWrap: "anywhere",
                }}
              >
                {instance.name}
              </h1>
              <p className="mt-4 text-small text-white/85">
                Minecraft {instance.mc_version} with Fabric Loader{" "}
                {instance.loader_version}
              </p>
              <p className="text-small text-white/60">
                {describe(instance, modCount, packCount)}
              </p>
              <div className="mt-7 flex items-center gap-3">
                <LaunchButton id={instance.id} />
                <Link
                  to={`/instances/${instance.id}?tab=log`}
                  className="flex h-11 items-center gap-2.5 rounded-md bg-white/10 px-5 font-medium text-white backdrop-blur-md transition-colors hover:bg-white/20"
                >
                  <SlidersHorizontal size={16} />
                  Edit instance
                </Link>
              </div>
            </motion.div>
          ) : (
            loaded && (
              <motion.div
                initial={{ opacity: 0, y: 14 }}
                animate={{ opacity: 1, y: 0 }}
                transition={{ duration: 0.32 }}
              >
                <h1
                  className="font-display text-[clamp(36px,5vw,64px)] leading-[0.98] font-extrabold text-white"
                  style={{ textShadow: "0 2px 28px rgb(0 0 0 / 0.5)" }}
                >
                  Make your first instance
                </h1>
                <p className="mt-4 max-w-md text-[15px] text-white/80">
                  An instance is its own copy of the game: a Minecraft version,
                  mods and settings that don't touch your other instances.
                </p>
                <button
                  type="button"
                  onClick={() => setCreating(true)}
                  className="font-display mt-7 flex h-[60px] items-center gap-3 rounded-md bg-accent px-9 text-[21px] text-on-accent transition-colors hover:bg-accent-hover"
                >
                  <Plus size={22} strokeWidth={2.6} />
                  New instance
                </button>
              </motion.div>
            )
          )}
        </div>
      </div>
      {creating && <NewInstanceDialog onClose={() => setCreating(false)} />}
    </>
  );
}
