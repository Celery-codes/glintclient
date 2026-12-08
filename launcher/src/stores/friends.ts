import type { RealtimeChannel, Session } from "@supabase/supabase-js";
import { listen } from "@tauri-apps/api/event";
import { create } from "zustand";
import {
  DEFAULT_PRIVACY,
  friendsIpc,
  requestOutcome,
  shownPresence,
  supabase,
  type Activity,
  type Blocked,
  type FriendsService,
  type Person,
  type PrivacySettings,
} from "../lib/friends";
import { toAppError } from "../lib/ipc";
import { useAccounts } from "./accounts";
import { useChat } from "./chat";
import { notify } from "./notify";
import { toast } from "./toasts";

/**
 * - `unavailable`: this build has no friends service.
 * - `signed_out`: no Minecraft account to be someone with.
 * - `off`: the account has not turned friends on (or turned it off).
 */
export type FriendsPhase =
  | "loading"
  | "unavailable"
  | "signed_out"
  | "off"
  | "connecting"
  | "on"
  | "error";

interface FriendsStore {
  phase: FriendsPhase;
  error: string | null;
  people: Person[];
  blocked: Blocked[];
  privacy: PrivacySettings;
  /** Begin following the active account. Called once when the window opens. */
  start: () => void;
  /** Turn friends on for the active account and connect. */
  enable: () => Promise<void>;
  /** Go offline, sign out of the service and stay out until turned on again. */
  disable: () => Promise<void>;
  retry: () => void;
  refresh: () => Promise<void>;
  sendRequest: (name: string) => Promise<boolean>;
  respond: (person: Person, accept: boolean) => Promise<void>;
  remove: (person: Person) => Promise<void>;
  block: (person: Person) => Promise<void>;
  unblock: (blocked: Blocked) => Promise<void>;
  changePrivacy: (patch: Partial<PrivacySettings>) => Promise<void>;
  /** Tell friends we've gone, before the window closes. Never throws, never hangs. */
  goOffline: () => Promise<void>;
}

/** How often friends are told we are still here. The service treats five minutes of
 *  silence as gone, so a crash or a dropped connection clears itself. */
const HEARTBEAT_MS = 2 * 60 * 1000;
const RETRY_MS = 60 * 1000;

let service: FriendsService | null = null;
/** The account connected, or being connected. Lowercase, no dashes. */
let uuid: string | null = null;
/** That account's id at the friends service. */
let userId: string | null = null;
/** Raised whenever the account or the on/off choice changes, so a slow sign-in for the
 *  old one can tell it has been overtaken. */
let generation = 0;
let channel: RealtimeChannel | null = null;
let heartbeat: ReturnType<typeof setInterval> | undefined;
let retryTimer: ReturnType<typeof setTimeout> | undefined;
let refreshTimer: ReturnType<typeof setTimeout> | undefined;
let activity: Activity = {
  status: "launcher",
  place: null,
  server: null,
  mc_version: null,
  account: null,
};
/** The friend requests already seen, to tell a new one. Null until the first look. */
let knownRequests: Set<string> | null = null;
/** The last status sent, to skip repeating "offline" to friends every two minutes. */
let lastSent = "";

const optKey = (account: string) => `glint-friends-on:${account}`;
function optedIn(account: string): boolean {
  try {
    return localStorage.getItem(optKey(account)) === "1";
  } catch {
    return false;
  }
}
function setOptedIn(account: string, on: boolean) {
  try {
    if (on) localStorage.setItem(optKey(account), "1");
    else localStorage.removeItem(optKey(account));
  } catch {
    // Without storage the choice lasts for this run only.
  }
}

const db = () => supabase(service!);

function message(error: unknown): string {
  if (error && typeof error === "object" && "message" in error) {
    const text = String((error as { message: unknown }).message);
    if (/failed to fetch|networkerror|load failed/i.test(text)) {
      return "Couldn't reach the friends service. Check your connection.";
    }
    return text;
  }
  return toAppError(error).message;
}

/** Run a database function, throwing its error. */
async function rpc<T>(name: string, args?: Record<string, unknown>): Promise<T> {
  const { data, error } = await db().rpc(name, args);
  if (error) throw error;
  return data as T;
}

export const useFriends = create<FriendsStore>((set, get) => {
  async function pushPresence(force = false) {
    if (get().phase !== "on" || !uuid) return;
    const shown = shownPresence(activity, get().privacy, uuid);
    const key = JSON.stringify(shown);
    if (!force && shown.status === "offline" && key === lastSent) return;
    lastSent = key;
    try {
      await rpc("set_presence", {
        new_status: shown.status,
        new_place: shown.place,
        new_server: shown.server,
        new_mc_version: shown.mc_version,
      });
    } catch {
      // The next heartbeat tries again; friends see us offline in the meantime.
      lastSent = "";
    }
  }

  /** One refresh shortly after a burst of changes, not one per change. */
  function refreshSoon() {
    clearTimeout(refreshTimer);
    refreshTimer = setTimeout(() => void get().refresh(), 250);
  }

  function subscribe() {
    channel = db()
      .channel("friends")
      .on("postgres_changes", { event: "*", schema: "public", table: "friendships" }, refreshSoon)
      .on(
        "postgres_changes",
        { event: "UPDATE", schema: "public", table: "presence" },
        (change) => {
          const row = change.new as Partial<Person> & { user_id: string };
          const before = get().people.find(
            (person) => person.user_id === row.user_id && person.relation === "friend",
          );
          if (before?.status === "offline" && row.status && row.status !== "offline") {
            void notify(
              "online",
              before.username,
              row.status === "ingame" ? "Started playing" : "Came online",
              () => {
                location.hash = "#/friends";
              },
            );
          }
          set({
            people: get().people.map((person) =>
              person.user_id === row.user_id && person.relation === "friend"
                ? {
                    ...person,
                    status: row.status ?? "offline",
                    place: row.place ?? null,
                    server: row.server ?? null,
                    mc_version: row.mc_version ?? null,
                    last_online: row.last_online ?? person.last_online,
                  }
                : person,
            ),
          });
        },
      )
      .subscribe((status) => {
        // Changes made while the connection was down were never sent: catch up.
        if (status === "SUBSCRIBED") refreshSoon();
      });
  }

  async function teardown(sayGoodbye: boolean) {
    clearInterval(heartbeat);
    clearTimeout(retryTimer);
    clearTimeout(refreshTimer);
    const wasOn = get().phase === "on";
    if (wasOn && sayGoodbye) await get().goOffline();
    if (wasOn) useChat.getState().stop();
    knownRequests = null;
    if (channel) {
      void db().removeChannel(channel);
      channel = null;
    }
    if (service && uuid) {
      // This machine only: the saved token stays good for next time.
      await db()
        .auth.signOut({ scope: "local" })
        .catch(() => {});
    }
    uuid = null;
    userId = null;
    lastSent = "";
    set({ people: [], blocked: [], privacy: DEFAULT_PRIVACY, error: null });
  }

  /** A session for `account`: from the saved token if it still works, otherwise by
   *  proving the Minecraft account again. */
  async function signIn(account: string): Promise<Session> {
    const saved = await friendsIpc.token(account);
    if (saved) {
      const { data, error } = await db().auth.refreshSession({ refresh_token: saved });
      if (!error && data.session) return data.session;
    }
    const login = await friendsIpc.handshake();
    if (login.mc_uuid !== account) {
      throw new Error("The active account changed during sign-in. Try again.");
    }
    const { data, error } = await db().auth.verifyOtp({
      token_hash: login.token_hash,
      type: "email",
    });
    if (error || !data.session) throw error ?? new Error("The friends service gave no session.");
    return data.session;
  }

  async function connect(account: string, mine: number) {
    uuid = account;
    set({ phase: "connecting", error: null });
    try {
      const session = await signIn(account);
      if (mine !== generation) return;
      await friendsIpc.setToken(account, session.refresh_token);
      userId = session.user.id;

      const settings = await db()
        .from("user_settings")
        .select("hide_server, appear_offline, allow_requests")
        .maybeSingle();
      if (settings.error) throw settings.error;
      if (mine !== generation) return;
      activity = await friendsIpc.activity();
      set({ phase: "on", privacy: settings.data ?? DEFAULT_PRIVACY });
      subscribe();
      useChat.getState().start(session.user.id);
      void useChat.getState().refresh();
      await Promise.all([get().refresh(), pushPresence(true)]);
      heartbeat = setInterval(() => {
        void pushPresence(true);
        // Also how a friend whose launcher died turns grey here.
        void get().refresh();
      }, HEARTBEAT_MS);
    } catch (error) {
      if (mine !== generation) return;
      set({ phase: "error", error: message(error) });
      // A network that was down comes back; nobody should have to click for that.
      retryTimer = setTimeout(() => {
        if (mine === generation && get().phase === "error") void connect(account, mine);
      }, RETRY_MS);
    }
  }

  /** Match the connection to the active account and its on/off choice. */
  async function sync() {
    const account = useAccounts.getState().active()?.uuid.toLowerCase() ?? null;
    const phase = get().phase;
    if (account && account === uuid && (phase === "on" || phase === "connecting")) return;
    const mine = ++generation;
    await teardown(true);
    if (mine !== generation) return;
    if (!service) return set({ phase: "unavailable" });
    if (!account) return set({ phase: "signed_out" });
    if (!optedIn(account)) return set({ phase: "off" });
    await connect(account, mine);
  }

  /** Do something to the lists, then show the result; report what goes wrong. */
  async function act(work: () => Promise<unknown>): Promise<boolean> {
    try {
      await work();
      await get().refresh();
      return true;
    } catch (error) {
      toast.error(message(error));
      return false;
    }
  }

  let started = false;

  return {
    phase: "loading",
    error: null,
    people: [],
    blocked: [],
    privacy: DEFAULT_PRIVACY,

    start: () => {
      if (started) return;
      started = true;
      void (async () => {
        service = await friendsIpc.service().catch(() => null);
        if (service) {
          // Supabase hands out a new refresh token each time it renews the session;
          // the old one stops working, so the keyring must follow.
          db().auth.onAuthStateChange((event, session) => {
            if (event === "TOKEN_REFRESHED" && session && uuid) {
              void friendsIpc.setToken(uuid, session.refresh_token).catch(() => {});
            }
          });
          void listen<Activity>("friends-activity", (event) => {
            activity = event.payload;
            void pushPresence(true);
          });
        }
        let last = useAccounts.getState().accounts.active;
        useAccounts.subscribe((now) => {
          if (now.accounts.active === last) return;
          last = now.accounts.active;
          void sync();
        });
        await sync();
      })();
    },

    enable: async () => {
      const account = useAccounts.getState().active();
      if (!account) return;
      setOptedIn(account.uuid.toLowerCase(), true);
      await sync();
    },

    disable: async () => {
      const account = uuid;
      if (!account) return;
      setOptedIn(account, false);
      generation++;
      await teardown(true);
      await friendsIpc.setToken(account, null).catch(() => {});
      set({ phase: "off" });
    },

    retry: () => {
      clearTimeout(retryTimer);
      const account = uuid;
      if (account && get().phase === "error") void connect(account, ++generation);
    },

    refresh: async () => {
      if (get().phase !== "on") return;
      const mine = generation;
      try {
        const [people, blocked] = await Promise.all([
          rpc<Person[]>("friend_list"),
          rpc<Blocked[]>("blocked_list"),
        ]);
        if (mine !== generation) return;
        set({ people: people ?? [], blocked: blocked ?? [] });
        // Requests that were not there at the last look are news. The first look after
        // connecting only takes stock: the badge already says what is waiting.
        const incoming = (people ?? []).filter((person) => person.relation === "incoming");
        if (knownRequests) {
          for (const person of incoming) {
            if (knownRequests.has(person.friendship_id)) continue;
            void notify("request", person.username, "Sent you a friend request", () => {
              location.hash = "#/friends";
            });
          }
        }
        knownRequests = new Set(incoming.map((person) => person.friendship_id));
      } catch {
        // Keep showing what we have; the next heartbeat or change tries again.
      }
    },

    sendRequest: async (name) => {
      const wanted = name.trim();
      if (!/^[A-Za-z0-9_]{1,16}$/.test(wanted)) {
        toast.error("That isn't a Minecraft username.");
        return false;
      }
      try {
        const outcome = requestOutcome(
          await rpc<string>("send_friend_request", { target: wanted }),
          wanted,
        );
        if (outcome.ok) toast.success(outcome.message);
        else toast.info(outcome.message);
        await get().refresh();
        return outcome.ok;
      } catch (error) {
        toast.error(message(error));
        return false;
      }
    },

    respond: async (person, accept) => {
      await act(() =>
        rpc("respond_friend_request", { request: person.friendship_id, accept }),
      );
    },

    remove: async (person) => {
      await act(() => rpc("remove_friend", { other: person.user_id }));
    },

    block: async (person) => {
      if (await act(() => rpc("block_user", { other: person.user_id }))) {
        toast.info(`Blocked ${person.username}.`);
      }
    },

    unblock: async (blocked) => {
      await act(() => rpc("unblock_user", { other: blocked.user_id }));
    },

    changePrivacy: async (patch) => {
      const before = get().privacy;
      const next = { ...before, ...patch };
      set({ privacy: next });
      const { error } = await db()
        .from("user_settings")
        .update({ ...next, updated_at: new Date().toISOString() })
        .eq("user_id", userId ?? "");
      if (error) {
        set({ privacy: before });
        toast.error(message(error));
        return;
      }
      // Hiding takes effect now, not at the next heartbeat.
      await pushPresence(true);
    },

    goOffline: async () => {
      if (get().phase !== "on") return;
      lastSent = "";
      const gone = rpc("set_presence", { new_status: "offline" }).catch(() => {});
      await Promise.race([gone, new Promise((done) => setTimeout(done, 1500))]);
    },
  };
});

/** How many friend requests are waiting for an answer. */
export const incomingCount = (state: FriendsStore) =>
  state.people.filter((person) => person.relation === "incoming").length;
