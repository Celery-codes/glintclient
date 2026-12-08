// Adds play sessions up into what the Statistics page shows. Done here rather than in
// the backend because days, hours and weekdays are the viewer's local ones, and the
// browser knows the time zone and its daylight-saving changes.
import type { PlaySession } from "./ipc";

export interface DayTotal {
  /** Local midnight, in milliseconds. */
  day: number;
  secs: number;
}

export interface MonthTotal {
  /** The first of the month, local midnight, in milliseconds. */
  month: number;
  secs: number;
}

export interface InstanceTotal {
  id: string;
  name: string;
  mcVersion: string;
  secs: number;
  sessions: number;
  lastPlayed: number;
  running: boolean;
}

export interface PlaceTotal {
  key: string;
  kind: "singleplayer" | "server";
  /** What to call it: the address, or "Direct IP" for a bare address. */
  label: string;
  /** The address itself, when the label hides it. */
  address: string | null;
  secs: number;
  joins: number;
}

export interface Stats {
  totalSecs: number;
  sessions: number;
  avgSessionSecs: number;
  longestSessionSecs: number;
  daysPlayed: number;
  /** Days in a row up to today, or up to yesterday if today has no play yet. */
  streak: number;
  bestStreak: number;
  /** Whether a game is running right now. */
  playing: boolean;
  /** Every day from the first one played to today, played or not. */
  daily: DayTotal[];
  /** Midnight to 11pm. */
  perHour: number[];
  /** Monday to Sunday. */
  perWeekday: number[];
  /** Every month from the first one played to this one. */
  monthly: MonthTotal[];
  /** How many sessions fall in each of `LENGTH_BUCKETS`. */
  lengths: number[];
  instances: InstanceTotal[];
  places: PlaceTotal[];
}

export const LENGTH_BUCKETS = ["<15m", "15-30m", "30-60m", "1-2h", "2-4h", "4h+"];
const LENGTH_LIMITS = [15 * 60, 30 * 60, 3600, 2 * 3600, 4 * 3600];

export const WEEKDAYS = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"];

function startOfDay(ms: number): number {
  const date = new Date(ms);
  date.setHours(0, 0, 0, 0);
  return date.getTime();
}

function previousDay(day: number): number {
  const date = new Date(day);
  date.setDate(date.getDate() - 1);
  return date.getTime();
}

function nextDay(day: number): number {
  const date = new Date(day);
  date.setDate(date.getDate() + 1);
  return date.getTime();
}

function startOfMonth(ms: number): number {
  const date = new Date(ms);
  date.setDate(1);
  date.setHours(0, 0, 0, 0);
  return date.getTime();
}

/** An address that is numbers rather than a name: IPv4, IPv6, or this machine. */
function isBareAddress(host: string): boolean {
  return /^\d{1,3}(\.\d{1,3}){3}$/.test(host) || host.includes(":") || host === "localhost";
}

/**
 * Sessions added up. `now` is in Unix seconds and ends any session still running.
 * `names` maps instance ids to their current names, so a renamed instance is listed
 * under the name it has today.
 */
export function summarize(
  sessions: PlaySession[],
  now: number,
  names: Record<string, string> = {},
): Stats {
  const perHour = new Array<number>(24).fill(0);
  const perWeekday = new Array<number>(7).fill(0);
  const lengths = new Array<number>(LENGTH_BUCKETS.length).fill(0);
  const days = new Map<number, number>();
  const months = new Map<number, number>();
  const instances = new Map<string, InstanceTotal>();
  const places = new Map<string, PlaceTotal>();
  let totalSecs = 0;
  let longestSessionSecs = 0;
  let playing = false;

  for (const session of sessions) {
    const end = Math.max(session.started, session.ended ?? now);
    const secs = end - session.started;
    const running = session.ended === null;
    playing ||= running;
    totalSecs += secs;
    longestSessionSecs = Math.max(longestSessionSecs, secs);
    const bucket = LENGTH_LIMITS.findIndex((limit) => secs < limit);
    lengths[bucket < 0 ? LENGTH_LIMITS.length : bucket] += 1;

    // Hour by hour, so a session across midnight or the top of an hour is shared
    // out between the days and hours it ran through.
    let at = session.started * 1000;
    const endMs = end * 1000;
    while (at < endMs) {
      const date = new Date(at);
      const hourEnd = new Date(at);
      hourEnd.setMinutes(60, 0, 0);
      const until = Math.min(endMs, hourEnd.getTime());
      const piece = (until - at) / 1000;
      perHour[date.getHours()] += piece;
      perWeekday[(date.getDay() + 6) % 7] += piece;
      const day = startOfDay(at);
      days.set(day, (days.get(day) ?? 0) + piece);
      const month = startOfMonth(at);
      months.set(month, (months.get(month) ?? 0) + piece);
      at = until;
    }

    const instance = instances.get(session.instance_id);
    if (instance) {
      instance.secs += secs;
      instance.sessions += 1;
      instance.running ||= running;
      if (session.started >= instance.lastPlayed) {
        instance.lastPlayed = session.started;
        instance.mcVersion = session.mc_version;
        instance.name = names[session.instance_id] ?? session.instance_name;
      }
    } else {
      instances.set(session.instance_id, {
        id: session.instance_id,
        name: names[session.instance_id] ?? session.instance_name,
        mcVersion: session.mc_version,
        secs,
        sessions: 1,
        lastPlayed: session.started,
        running,
      });
    }

    for (const place of session.places) {
      const stay = Math.max(0, Math.min(place.left ?? end, end) - place.joined);
      const host = place.host ?? "";
      const bare = place.kind === "server" && isBareAddress(host);
      // A port other than the usual one is a different server on the same machine.
      const address =
        place.port && place.port !== 25565 && !host.includes(":") ? `${host}:${place.port}` : host;
      const key = place.kind === "singleplayer" ? "singleplayer" : `server:${address}`;
      const total = places.get(key);
      if (total) {
        total.secs += stay;
        total.joins += 1;
      } else {
        places.set(key, {
          key,
          kind: place.kind,
          label: place.kind === "singleplayer" ? "Singleplayer" : bare ? "Direct IP" : address,
          address: bare ? address : null,
          secs: stay,
          joins: 1,
        });
      }
    }
  }

  // Every day from the first played to today, so quiet days show as gaps.
  const today = startOfDay(now * 1000);
  const daily: DayTotal[] = [];
  const firstDay = days.size ? Math.min(...days.keys()) : today;
  for (let day = firstDay; day <= today; day = nextDay(day))
    daily.push({ day, secs: days.get(day) ?? 0 });

  const monthly: MonthTotal[] = [];
  const thisMonth = startOfMonth(now * 1000);
  for (let month = startOfMonth(firstDay); month <= thisMonth; ) {
    monthly.push({ month, secs: months.get(month) ?? 0 });
    const next = new Date(month);
    next.setMonth(next.getMonth() + 1);
    month = next.getTime();
  }

  // Under a minute in a day is a launch that went nowhere, not a day played.
  const played = (day: number) => (days.get(day) ?? 0) >= 60;
  let bestStreak = 0;
  let run = 0;
  for (const { day } of daily) {
    run = played(day) ? run + 1 : 0;
    bestStreak = Math.max(bestStreak, run);
  }
  let streak = 0;
  for (let day = played(today) ? today : previousDay(today); played(day); day = previousDay(day))
    streak += 1;

  return {
    totalSecs,
    sessions: sessions.length,
    avgSessionSecs: sessions.length ? totalSecs / sessions.length : 0,
    longestSessionSecs,
    daysPlayed: daily.filter(({ day }) => played(day)).length,
    streak,
    bestStreak,
    playing,
    daily,
    perHour,
    perWeekday,
    monthly,
    lengths,
    instances: [...instances.values()].sort((a, b) => b.secs - a.secs),
    places: [...places.values()].sort((a, b) => b.secs - a.secs),
  };
}

/** "12h 30m", "45m", "20s". */
export function formatDuration(secs: number): string {
  const total = Math.round(secs);
  if (total < 60) return `${total}s`;
  const minutes = Math.floor(total / 60);
  if (minutes < 60) return `${minutes}m`;
  const hours = Math.floor(minutes / 60);
  const rest = minutes % 60;
  return rest ? `${hours}h ${rest}m` : `${hours}h`;
}

/** "12am", "1pm". */
export function formatHour(hour: number): string {
  return `${hour % 12 || 12}${hour < 12 ? "am" : "pm"}`;
}
