import { ChartNoAxesColumn } from "lucide-react";
import { useEffect, useMemo, useState, type ReactNode } from "react";
import { Link } from "react-router-dom";
import { EmptyState, Page } from "../components/ui";
import { cx, formatRelative } from "../lib/format";
import { ipc, toAppError, type PlaySessions } from "../lib/ipc";
import {
  LENGTH_BUCKETS,
  WEEKDAYS,
  formatDuration,
  formatHour,
  summarize,
  type Stats as Summary,
} from "../lib/stats";
import { useInstances } from "../stores/instances";
import { toast } from "../stores/toasts";

/** Round numbers of seconds a time axis can top out at. */
const NICE_SECS = [
  60, 120, 300, 600, 900, 1800, 2700, 3600, 5400, 7200, 10800, 14400, 21600, 28800, 43200,
  64800, 86400,
];

function niceDuration(secs: number): number {
  return (
    NICE_SECS.find((nice) => nice >= secs) ?? Math.ceil(secs / 43200) * 43200
  );
}

function niceCount(count: number): number {
  if (count <= 4) return 4;
  const step = 10 ** Math.floor(Math.log10(count));
  return Math.ceil(count / (step / 2)) * (step / 2);
}

function Segments<T extends string>({
  label,
  value,
  options,
  onChange,
}: {
  label: string;
  value: T;
  options: { value: T; label: string }[];
  onChange: (value: T) => void;
}) {
  return (
    <div role="radiogroup" aria-label={label} className="flex rounded-md bg-raised p-0.5">
      {options.map((option) => (
        <button
          key={option.value}
          type="button"
          role="radio"
          aria-checked={option.value === value}
          onClick={() => onChange(option.value)}
          className={cx(
            "text-small h-7 rounded-sm px-2.5 transition-colors",
            option.value === value ? "bg-bg text-text" : "text-muted hover:text-text",
          )}
        >
          {option.label}
        </button>
      ))}
    </div>
  );
}

interface BarsProps {
  values: number[];
  /** What each bar is, for its readout: "Tuesday", "Nov 19", "3pm". */
  names: string[];
  /** The label under a bar, or null for none. Long runs label only some. */
  tick: (index: number) => string | null;
  format: (value: number) => string;
  /** A shorter form for the scale at the side, if the readout's is too long. */
  scale?: (value: number) => string;
  nice: (max: number) => number;
  /** What the whole chart shows, for screen readers. */
  label: string;
}

/**
 * A bar chart of one measure. Two faint rules give the scale; pointing at a bar, or
 * moving to it with the arrow keys, reads out its exact value.
 */
function Bars({ values, names, tick, format, scale = format, nice, label }: BarsProps) {
  const [active, setActive] = useState<number | null>(null);
  const top = nice(Math.max(1, ...values));
  const count = values.length;
  const move = (by: number) =>
    setActive((index) => Math.min(count - 1, Math.max(0, (index ?? (by > 0 ? -1 : count)) + by)));
  return (
    <div
      role="img"
      aria-label={label}
      tabIndex={0}
      className="rounded-sm outline-none focus-visible:ring-1 focus-visible:ring-accent"
      onKeyDown={(e) => {
        if (e.key === "ArrowRight") move(1);
        else if (e.key === "ArrowLeft") move(-1);
        else if (e.key === "Escape") setActive(null);
        else return;
        e.preventDefault();
      }}
      onBlur={() => setActive(null)}
      onMouseLeave={() => setActive(null)}
    >
      <div className="relative h-40">
        {[1, 0.5].map((part) => (
          <div
            key={part}
            className="absolute inset-x-0 border-t border-border/70"
            style={{ top: `${(1 - part) * 100}%` }}
          >
            <span className="text-small absolute -top-2 right-0 w-9 text-right text-[11px] text-faint">
              {scale(top * part)}
            </span>
          </div>
        ))}
        {/* The scale's numbers have the strip at the right to themselves. */}
        <div className="absolute inset-y-0 right-11 left-0 flex items-end border-b border-border">
          {values.map((value, index) => (
            <div
              key={index}
              className="relative flex h-full min-w-0 flex-1 items-end justify-center"
              onMouseEnter={() => setActive(index)}
            >
              <div
                className={cx(
                  "w-full max-w-7 rounded-t-[3px] transition-[background-color] duration-100",
                  // The gap between neighbors, kept even when bars are a few pixels wide.
                  count > 40 ? "mx-px" : "mx-[3px]",
                  value <= 0
                    ? "bg-border"
                    : active === null || active === index
                      ? "bg-accent"
                      : "bg-accent/45",
                )}
                style={{ height: value > 0 ? `max(3px, ${(value / top) * 100}%)` : "2px" }}
              />
              {active === index && (
                <div
                  className={cx(
                    "pointer-events-none absolute bottom-full z-10 mb-1.5 rounded-md border border-border bg-raised px-2.5 py-1.5 whitespace-nowrap",
                    index < count / 4
                      ? "left-0"
                      : index >= (count * 3) / 4
                        ? "right-0"
                        : "left-1/2 -translate-x-1/2",
                  )}
                >
                  <div className="font-display text-[15px] leading-tight">{format(value)}</div>
                  <div className="text-small text-[12px] text-muted">{names[index]}</div>
                </div>
              )}
            </div>
          ))}
        </div>
      </div>
      <div className="mt-1.5 mr-11 flex" aria-hidden>
        {values.map((_, index) => (
          <div key={index} className="relative h-4 min-w-0 flex-1">
            <span className="text-small absolute left-1/2 -translate-x-1/2 text-[11px] whitespace-nowrap text-faint">
              {tick(index)}
            </span>
          </div>
        ))}
      </div>
    </div>
  );
}

/** A titled part of the page, ruled off from the one above. */
function Section({
  title,
  note,
  control,
  className,
  children,
}: {
  title: string;
  note?: ReactNode;
  control?: ReactNode;
  className?: string;
  children: ReactNode;
}) {
  return (
    <section className={cx("min-w-0 border-t border-border pt-5", className)}>
      <header className="mb-5 flex min-h-8 items-center justify-between gap-4">
        <div className="min-w-0">
          <h2 className="font-display text-[15px]">{title}</h2>
          {note && <p className="text-small truncate text-muted">{note}</p>}
        </div>
        {control}
      </header>
      {children}
    </section>
  );
}

function Figure({ label, value, unit }: { label: string; value: string; unit?: string }) {
  return (
    <div className="min-w-0 border-l border-border pl-4 first:border-0 first:pl-0">
      <div className="font-display truncate text-[22px] leading-tight">
        {value}
        {unit && <span className="ml-1 text-[13px] text-muted">{unit}</span>}
      </div>
      <div className="text-small truncate text-muted">{label}</div>
    </div>
  );
}

/** A ranked list where each row's bar is its share of the largest. */
function Ranked({
  rows,
}: {
  rows: {
    key: string;
    name: ReactNode;
    detail: string;
    value: number;
    title?: string;
  }[];
}) {
  const top = Math.max(1, ...rows.map((row) => row.value));
  return (
    <ol className="flex flex-col gap-3.5">
      {rows.map((row) => (
        <li key={row.key} title={row.title}>
          <div className="flex items-baseline justify-between gap-4">
            <span className="min-w-0 truncate font-medium">{row.name}</span>
            <span className="font-display shrink-0 text-[14px]">{formatDuration(row.value)}</span>
          </div>
          <div className="mt-1.5 h-1.5 rounded-full bg-raised">
            <div
              className="h-full rounded-full bg-accent"
              style={{ width: `max(3px, ${(row.value / top) * 100}%)` }}
            />
          </div>
          <div className="text-small mt-1 text-[12px] text-muted">{row.detail}</div>
        </li>
      ))}
    </ol>
  );
}

const dayName = new Intl.DateTimeFormat(undefined, {
  weekday: "short",
  month: "short",
  day: "numeric",
});
const dayTick = new Intl.DateTimeFormat(undefined, { month: "short", day: "numeric" });
const monthName = new Intl.DateTimeFormat(undefined, { month: "long", year: "numeric" });
const monthTick = new Intl.DateTimeFormat(undefined, { month: "short" });

type Range = "14" | "30" | "90";
type By = "hour" | "day" | "month";

function plural(count: number, word: string): string {
  return `${count} ${word}${count === 1 ? "" : "s"}`;
}

function Daily({ stats }: { stats: Summary }) {
  const [range, setRange] = useState<Range>("30");
  const days = useMemo(() => {
    const wanted = Number(range);
    const recent = stats.daily.slice(-wanted);
    // Before the first day played there is nothing, shown as empty days so the
    // chart keeps its width.
    const missing = wanted - recent.length;
    const first = recent[0].day;
    const padding = Array.from({ length: missing }, (_, index) => {
      const date = new Date(first);
      date.setDate(date.getDate() - (missing - index));
      return { day: date.getTime(), secs: 0 };
    });
    return [...padding, ...recent];
  }, [stats.daily, range]);
  const total = days.reduce((sum, day) => sum + day.secs, 0);
  const every = range === "14" ? 2 : range === "30" ? 5 : 14;
  return (
    <Section
      title="Daily playtime"
      note={`${formatDuration(total)} in the last ${range} days`}
      control={
        <Segments
          label="Range"
          value={range}
          onChange={setRange}
          options={[
            { value: "14", label: "2W" },
            { value: "30", label: "1M" },
            { value: "90", label: "3M" },
          ]}
        />
      }
    >
      <Bars
        label={`Playtime on each of the last ${range} days`}
        values={days.map((day) => day.secs)}
        names={days.map((day) => dayName.format(day.day))}
        // Counted back from today, so the newest label never shifts.
        tick={(index) =>
          (days.length - 1 - index) % every === 0 ? dayTick.format(days[index].day) : null
        }
        format={formatDuration}
        nice={niceDuration}
      />
    </Section>
  );
}

function PlaytimeBy({ stats }: { stats: Summary }) {
  const [by, setBy] = useState<By>("hour");
  const months = stats.monthly.slice(-12);
  const peak = (values: number[]) => values.indexOf(Math.max(...values));
  const chart =
    by === "hour"
      ? {
          note: `Most played around ${formatHour(peak(stats.perHour))}`,
          label: "Playtime in each hour of the day, all days added up",
          values: stats.perHour,
          names: stats.perHour.map((_, hour) => `${formatHour(hour)} to ${formatHour((hour + 1) % 24)}`),
          tick: (index: number) => (index % 3 === 0 ? formatHour(index) : null),
        }
      : by === "day"
        ? {
            note: `Most played on ${WEEKDAYS[peak(stats.perWeekday)]}s`,
            label: "Playtime on each day of the week, all weeks added up",
            values: stats.perWeekday,
            names: WEEKDAYS.map((day) => `All ${day}s`),
            tick: (index: number) => WEEKDAYS[index].slice(0, 3),
          }
        : {
            note: `Best month so far: ${monthName.format(months[peak(months.map((m) => m.secs))].month)}`,
            label: "Playtime in each month",
            values: months.map((month) => month.secs),
            names: months.map((month) => monthName.format(month.month)),
            tick: (index: number) => monthTick.format(months[index].month),
          };
  return (
    <Section
      title={`Playtime by ${by}`}
      note={chart.note}
      control={
        <Segments
          label="Group by"
          value={by}
          onChange={setBy}
          options={[
            { value: "hour", label: "Hour" },
            { value: "day", label: "Day" },
            { value: "month", label: "Month" },
          ]}
        />
      }
    >
      <Bars
        label={chart.label}
        values={chart.values}
        names={chart.names}
        tick={chart.tick}
        format={formatDuration}
        nice={niceDuration}
      />
    </Section>
  );
}

function Body({ stats, now }: { stats: Summary; now: number }) {
  const known = useInstances((s) => s.instances);
  const exists = useMemo(() => new Set(known.map((instance) => instance.id)), [known]);
  return (
    <div className="flex max-w-5xl flex-col gap-9">
      <div>
        <div className="flex flex-wrap items-end justify-between gap-x-10 gap-y-2">
          <div>
            <div className="text-small text-muted">Total playtime</div>
            <div className="font-display text-[64px] leading-none tracking-tight">
              {formatDuration(stats.totalSecs)}
            </div>
          </div>
          <div className="text-small pb-1.5 text-muted">
            {stats.playing && (
              <span className="mr-3 inline-flex items-center gap-1.5 text-success">
                <span className="h-1.5 w-1.5 rounded-full bg-success" />
                Playing now
              </span>
            )}
            over {plural(stats.sessions, "session")}
          </div>
        </div>
        <div className="mt-7 grid grid-cols-3 gap-y-5 lg:grid-cols-6">
          <Figure label="Sessions" value={String(stats.sessions)} />
          <Figure label="Avg / session" value={formatDuration(stats.avgSessionSecs)} />
          <Figure label="Longest session" value={formatDuration(stats.longestSessionSecs)} />
          <Figure label="Day streak" value={String(stats.streak)} unit={stats.streak === 1 ? "day" : "days"} />
          <Figure label="Best streak" value={String(stats.bestStreak)} unit={stats.bestStreak === 1 ? "day" : "days"} />
          <Figure label="Days played" value={String(stats.daysPlayed)} />
        </div>
      </div>

      <Daily stats={stats} />

      <div className="grid gap-x-10 gap-y-9 lg:grid-cols-2">
        <PlaytimeBy stats={stats} />
        <Section
          title="Session length"
          note={`${plural(stats.sessions, "session")} grouped by how long they ran`}
        >
          <Bars
            label="How many sessions ran for each length of time"
            values={stats.lengths}
            names={LENGTH_BUCKETS.map((bucket) => `lasting ${bucket}`)}
            tick={(index) => LENGTH_BUCKETS[index]}
            format={(count) => plural(Math.round(count), "session")}
            scale={(count) => String(Math.round(count))}
            nice={niceCount}
          />
        </Section>
      </div>

      <div className="grid gap-x-10 gap-y-9 lg:grid-cols-2">
        <Section title="Instances" note="Where the time went">
          <Ranked
            rows={stats.instances.map((instance) => ({
              key: instance.id,
              name: exists.has(instance.id) ? (
                <Link
                  to={`/instances/${encodeURIComponent(instance.id)}`}
                  className="hover:text-accent hover:underline"
                >
                  {instance.name}
                </Link>
              ) : (
                instance.name
              ),
              value: instance.secs,
              detail: [
                `Minecraft ${instance.mcVersion}`,
                plural(instance.sessions, "session"),
                instance.running
                  ? "playing now"
                  : `played ${formatRelative(instance.lastPlayed, now * 1000).toLowerCase()}`,
                !exists.has(instance.id) && "deleted",
              ]
                .filter(Boolean)
                .join(" · "),
            }))}
          />
        </Section>
        <Section
          title="Worlds and servers"
          note={
            stats.places.length
              ? "Time in singleplayer and on each server"
              : undefined
          }
        >
          {stats.places.length ? (
            <Ranked
              rows={stats.places.map((place) => ({
                key: place.key,
                name: place.label,
                // A bare address stays out of sight until pointed at.
                title: place.address ?? undefined,
                value: place.secs,
                detail:
                  place.kind === "singleplayer"
                    ? plural(place.joins, "world") + " opened"
                    : plural(place.joins, "join"),
              }))}
            />
          ) : (
            <p className="text-small text-muted">
              Nothing yet. Open a world or join a server and it shows up here.
            </p>
          )}
        </Section>
      </div>
    </div>
  );
}

export function Stats() {
  const [data, setData] = useState<PlaySessions | null>(null);
  const instances = useInstances((s) => s.instances);
  // A game starting or stopping changes the numbers.
  const running = useInstances((s) =>
    Object.keys(s.runs)
      .filter((id) => s.runs[id].state === "running")
      .sort()
      .join(","),
  );

  useEffect(() => {
    let canceled = false;
    const load = () =>
      ipc
        .playSessions()
        .then((sessions) => {
          if (!canceled) setData(sessions);
        })
        .catch((e) => toast.error(toAppError(e).message));
    void load();
    // While a game runs, its time is still adding up.
    const timer = running ? setInterval(load, 60_000) : undefined;
    return () => {
      canceled = true;
      clearInterval(timer);
    };
  }, [running]);

  const stats = useMemo(() => {
    if (!data) return null;
    const names = Object.fromEntries(instances.map((instance) => [instance.id, instance.name]));
    return summarize(data.sessions, data.now, names);
  }, [data, instances]);

  return (
    <Page title="Statistics">
      {stats && data ? (
        stats.sessions === 0 ? (
          <EmptyState icon={<ChartNoAxesColumn size={40} />} title="No playtime recorded yet">
            Launch a game and come back: how much you play, when, and where shows up here.
          </EmptyState>
        ) : (
          <Body stats={stats} now={data.now} />
        )
      ) : null}
    </Page>
  );
}
