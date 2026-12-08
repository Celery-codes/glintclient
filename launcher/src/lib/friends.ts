// The friends service: the Supabase client, the Rust commands beside it, and the small
// pure helpers the Friends page draws with.
import { createClient, type SupabaseClient } from "@supabase/supabase-js";
import { invoke } from "@tauri-apps/api/core";

export interface FriendsService {
  url: string;
  anon_key: string;
}

/** A one-time code from the service, after Mojang confirmed the account. */
export interface FriendsLogin {
  token_hash: string;
  user_id: string;
  mc_uuid: string;
  username: string;
}

export type Place = "server" | "singleplayer";

/** What this machine's player is doing, as the launcher's backend sees it. */
export interface Activity {
  status: "launcher" | "ingame";
  place: Place | null;
  server: string | null;
  mc_version: string | null;
  /** The account the game was started with. */
  account: string | null;
}

export const friendsIpc = {
  service: () => invoke<FriendsService | null>("friends_service"),
  handshake: () => invoke<FriendsLogin>("friends_handshake"),
  token: (uuid: string) => invoke<string | null>("friends_token", { uuid }),
  setToken: (uuid: string, token: string | null) =>
    invoke<void>("friends_set_token", { uuid, token }),
  activity: () => invoke<Activity>("friends_activity"),
  /** How many running games can show a notice. */
  gamesConnected: () => invoke<number>("friends_games_connected"),
  /** Show a notice in every running game; answers how many showed it. */
  notifyGame: (title: string, body: string) =>
    invoke<number>("friends_notify_game", { title, body }),
};

let client: SupabaseClient | null = null;

/** The one client for the window's lifetime. */
export function supabase(service: FriendsService): SupabaseClient {
  client ??= createClient(service.url, service.anon_key, {
    auth: {
      // The session lives in memory and its refresh token in the system keyring (see
      // the friends store), not in the window's storage, which is a plain file.
      persistSession: false,
      autoRefreshToken: true,
      detectSessionInUrl: false,
    },
  });
  return client;
}

/** The client, once the friends store has made it. For code that only runs connected. */
export function connected(): SupabaseClient {
  if (!client) throw new Error("Friends isn't connected.");
  return client;
}

export type Status = "offline" | "launcher" | "ingame";
export type Relation = "friend" | "incoming" | "outgoing";

/** A row of `friend_list()`. */
export interface Person {
  friendship_id: string;
  user_id: string;
  mc_uuid: string;
  username: string;
  relation: Relation;
  since: string;
  status: Status;
  place: Place | null;
  server: string | null;
  mc_version: string | null;
  last_online: string | null;
}

export interface Blocked {
  user_id: string;
  mc_uuid: string;
  username: string;
  since: string;
}

export interface PrivacySettings {
  hide_server: boolean;
  appear_offline: boolean;
  allow_requests: boolean;
}

export const DEFAULT_PRIVACY: PrivacySettings = {
  hide_server: false,
  appear_offline: false,
  allow_requests: true,
};

/** What friends are told, given what the player is doing and what they chose to hide. */
export function shownPresence(
  activity: Activity,
  privacy: PrivacySettings,
  myUuid: string,
): { status: Status; place: Place | null; server: string | null; mc_version: string | null } {
  if (privacy.appear_offline) {
    return { status: "offline", place: null, server: null, mc_version: null };
  }
  // A game started under another account is not this account's business.
  const mine = activity.account === null || activity.account.toLowerCase() === myUuid;
  if (activity.status !== "ingame" || !mine) {
    return { status: "launcher", place: null, server: null, mc_version: null };
  }
  return {
    status: "ingame",
    place: activity.place,
    server: privacy.hide_server ? null : activity.server,
    mc_version: activity.mc_version,
  };
}

/** The line under a friend's name. */
export function statusLine(person: Person): string {
  if (person.status === "launcher") return "In the launcher";
  if (person.status === "ingame") {
    if (person.place === "singleplayer") return "Playing · Singleplayer";
    if (person.place === "server") return `Playing · ${person.server ?? "Multiplayer"}`;
    return "Playing · In the menus";
  }
  return "Offline";
}

/**
 * Whether a friend's server is one this machine could reach. Their own machine, their
 * home network and names without a dot only mean something where they are.
 */
export function joinable(server: string | null): server is string {
  if (!server) return false;
  const host = server
    .replace(/:\d+$/, "")
    .replace(/^\[|\]$/g, "")
    .toLowerCase();
  if (host.includes(":")) {
    // IPv6: loopback, link-local and unique-local addresses stay home.
    return !/^(::1$|fe80:|f[cd])/.test(host);
  }
  if (!host.includes(".") || host.endsWith(".local") || host.endsWith(".lan")) return false;
  const ip = host.match(/^(\d+)\.(\d+)\.\d+\.\d+$/);
  if (!ip) return true;
  const [a, b] = [Number(ip[1]), Number(ip[2])];
  return !(
    a === 10 ||
    a === 127 ||
    a === 0 ||
    (a === 192 && b === 168) ||
    (a === 172 && b >= 16 && b <= 31) ||
    (a === 169 && b === 254)
  );
}

/** What `send_friend_request` answers, as something to tell the player. */
export function requestOutcome(code: string, name: string): { ok: boolean; message: string } {
  switch (code) {
    case "sent":
      return { ok: true, message: `Friend request sent to ${name}.` };
    case "accepted":
      return { ok: true, message: `${name} had already asked you. You're friends now.` };
    case "already_friends":
      return { ok: false, message: `You're already friends with ${name}.` };
    case "already_sent":
      return { ok: false, message: `You've already asked ${name}.` };
    case "self":
      return { ok: false, message: "That's you." };
    case "blocked_by_you":
      return { ok: false, message: `You've blocked ${name}. Unblock them first.` };
    case "closed":
      return { ok: false, message: `${name} isn't taking friend requests.` };
    default:
      return {
        ok: false,
        message: `${name} hasn't turned on friends in Glint yet. Check the spelling, or ask them to.`,
      };
  }
}
