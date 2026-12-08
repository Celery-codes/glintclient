import { getCurrentWindow } from "@tauri-apps/api/window";
import { MotionConfig, motion } from "motion/react";
import { Suspense, lazy, useEffect, useRef } from "react";
import {
  HashRouter,
  Navigate,
  Route,
  Routes,
  useLocation,
  useNavigate,
} from "react-router-dom";
import { SignInDialog } from "../components/SignInDialog";
import { Toasts } from "../components/Toasts";
import { UpdatePrompt } from "../components/UpdatePrompt";
import { Weather } from "../components/Weather";
import { resolveTheme } from "../lib/appearance";
import { setGameRunningForAwake } from "../lib/awake";
import { toAppError } from "../lib/ipc";
import { setGameRunning, startSound } from "../lib/sound";
import { Home } from "../pages/Home";
import { Instances } from "../pages/Instances";
import { useAccounts } from "../stores/accounts";
import { startEvents } from "../stores/events";
import { useFriends } from "../stores/friends";
import { useInstances } from "../stores/instances";
import { usePreferences } from "../stores/preferences";
import { useSystem } from "../stores/system";
import { toast } from "../stores/toasts";
import { Sidebar } from "./Sidebar";
import { TitleBar } from "./TitleBar";

// Home and the instance list open with the window. The rest are fetched as separate
// pieces of script, so starting up doesn't wait on pages nobody has opened yet.
const pages = {
  InstanceDetail: () => import("../pages/InstanceDetail"),
  Content: () => import("../pages/Content"),
  Profiles: () => import("../pages/Profiles"),
  Cosmetics: () => import("../pages/Cosmetics"),
  Settings: () => import("../pages/Settings"),
  Stats: () => import("../pages/Stats"),
  Friends: () => import("../pages/Friends"),
  Chat: () => import("../pages/Chat"),
};
const InstanceDetail = lazy(() =>
  pages.InstanceDetail().then((m) => ({ default: m.InstanceDetail })),
);
const Content = lazy(() =>
  pages.Content().then((m) => ({ default: m.Content })),
);
const Profiles = lazy(() =>
  pages.Profiles().then((m) => ({ default: m.Profiles })),
);
const Cosmetics = lazy(() =>
  pages.Cosmetics().then((m) => ({ default: m.Cosmetics })),
);
const Settings = lazy(() =>
  pages.Settings().then((m) => ({ default: m.Settings })),
);
const Stats = lazy(() => pages.Stats().then((m) => ({ default: m.Stats })));
const Chat = lazy(() => pages.Chat().then((m) => ({ default: m.Chat })));
const Friends = lazy(() =>
  pages.Friends().then((m) => ({ default: m.Friends })),
);

/** Fetch the other pages once the window is up and idle, so the first visit to each
 *  is as quick as the second. */
function warmPages() {
  const fetchAll = () => {
    for (const load of Object.values(pages)) void load().catch(() => {});
  };
  if ("requestIdleCallback" in window)
    window.requestIdleCallback(fetchAll, { timeout: 4000 });
  else setTimeout(fetchAll, 1500);
}

/** The routed page, fading and lifting in when the section changes. */
function Pages() {
  const location = useLocation();
  // Keyed by section, so switching tabs inside one instance does not replay it.
  // Content's tabs are one section too.
  const section = location.pathname.startsWith("/content")
    ? "/content"
    : location.pathname.split("/").slice(0, 3).join("/");
  // The page the window opens on is simply there; only later ones animate in.
  const first = useRef(true);
  useEffect(() => {
    first.current = false;
  }, []);
  return (
    // The new page comes in at once. It used to wait for the old one to fade out
    // first, which put a pause between every click and its page.
    <motion.div
      key={section}
      // Every page but Home starts below the window's title strip; Home's scene
      // runs under it to the top edge.
      className={section === "/" ? "h-full" : "h-full pt-6"}
      initial={first.current ? false : { opacity: 0, y: 6 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ duration: 0.14, ease: "easeOut" }}
    >
      <Suspense fallback={null}>
        <Routes location={location}>
          <Route path="/" element={<Home />} />
          <Route path="/instances" element={<Instances />} />
          <Route path="/instances/:id" element={<InstanceDetail />} />
          <Route path="/content/:tab?" element={<Content />} />
          <Route path="/profiles" element={<Profiles />} />
          <Route path="/cosmetics" element={<Cosmetics />} />
          <Route path="/skins" element={<Navigate to="/cosmetics" replace />} />
          <Route path="/friends" element={<Friends />} />
          <Route path="/chat" element={<Chat />} />
          <Route path="/stats" element={<Stats />} />
          <Route path="/settings" element={<Settings />} />
          <Route path="*" element={<Navigate to="/" replace />} />
        </Routes>
      </Suspense>
    </motion.div>
  );
}

/**
 * The weather over every page but Home, which has its own in its scene. It falls in
 * front of the page without getting in the pointer's way, and snow settles along the
 * bottom of the window.
 */
function WeatherEverywhere() {
  const { pathname } = useLocation();
  const appearance = usePreferences((s) => s.preferences.appearance);
  if (!appearance.weather.everywhere || pathname === "/") return null;
  // Light pages need darker weather to show at all.
  const light = resolveTheme(appearance.theme) === "light";
  return (
    <Weather
      name="pages"
      weather={appearance.weather}
      maxPile={22}
      snowColor={light ? "134 154 186" : "226 233 245"}
      rainColor={light ? "84 112 158" : "170 196 240"}
      moving={appearance.animations}
      className="pointer-events-none fixed inset-y-0 right-0 left-16 z-30 h-full w-[calc(100%-4rem)]"
    />
  );
}

/** Opens an instance's log as it is launched, for those who asked for that. */
function OpenLogOnLaunch() {
  const navigate = useNavigate();
  useEffect(
    () =>
      useInstances.subscribe((now, before) => {
        if (!usePreferences.getState().preferences.open_log_on_launch) return;
        // A run that wasn't there a moment ago is one that has just been started.
        const started = Object.keys(now.runs).find((id) => !before.runs[id]);
        // Not for what was already going when the launcher's window opened.
        if (started && before.loaded)
          navigate(`/instances/${encodeURIComponent(started)}`);
      }),
    [navigate],
  );
  return null;
}

export function App() {
  const animations = usePreferences((s) => s.preferences.appearance.animations);
  useEffect(() => {
    startEvents();
    const report = (e: unknown) => toast.error(toAppError(e).message);
    useSystem.getState().load().catch(report);
    // Friends follows the active account, so it starts once the accounts are known.
    void useAccounts
      .getState()
      .load()
      .catch(report)
      .finally(() => useFriends.getState().start());
    // Closing the window for good tells friends first, so they see "offline" now
    // rather than when the service notices the silence. A window that only hides
    // (the launcher stays running) is the backend's business: it keeps it open.
    const closing = getCurrentWindow().onCloseRequested(async (event) => {
      if (usePreferences.getState().preferences.run_in_background) {
        event.preventDefault();
        return;
      }
      await useFriends.getState().goOffline();
    });
    useInstances.getState().load().catch(report);
    // Sound starts once the saved settings are known, so a launcher set to silent
    // never makes a noise first.
    void usePreferences.getState().load().catch(report).finally(startSound);
    warmPages();
    // The music steps back for as long as a game is running, and the launcher stops
    // drawing its scene so the game has the machine to itself.
    const games = useInstances.subscribe((now) => {
      const running = Object.values(now.runs).some(
        (run) => run.state === "running",
      );
      setGameRunning(running);
      setGameRunningForAwake(running);
    });
    return () => {
      games();
      void closing.then((stop) => stop());
    };
  }, []);

  return (
    // Hash routing: the app is served from a custom protocol with no server to
    // answer deep links.
    <MotionConfig reducedMotion={animations ? "user" : "always"}>
      <HashRouter>
        <div className="flex h-full">
          <Sidebar />
          <main className="min-w-0 flex-1">
            <Pages />
          </main>
        </div>
        <OpenLogOnLaunch />
        <WeatherEverywhere />
        <TitleBar />
        <SignInDialog />
        <UpdatePrompt />
        <Toasts />
      </HashRouter>
    </MotionConfig>
  );
}
