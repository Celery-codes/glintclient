import {
  ChevronDown,
  ChevronUp,
  Loader2,
  Pencil,
  Plus,
  RefreshCw,
  Server as ServerIcon,
  Trash2,
} from "lucide-react";
import { useCallback, useEffect, useRef, useState } from "react";
import { isFront } from "../lib/awake";
import { cx } from "../lib/format";
import {
  ipc,
  toAppError,
  type Instance,
  type Server,
  type ServerEntry,
  type ServerStatus,
} from "../lib/ipc";
import { toast } from "../stores/toasts";
import { OpenFolderButton } from "./OpenFolderButton";
import { Button, Dialog, EmptyState, Field, Input } from "./ui";

/** How often the servers are asked again while the tab is open. */
const REFRESH_MS = 30_000;

/** What is known about a server right now. A new answer replaces the old one in place. */
interface Ping {
  loading: boolean;
  status: ServerStatus | null;
  /** Why the last attempt failed, if it did. */
  error: string | null;
}

function latencyColor(ms: number): string {
  return ms < 120 ? "text-success" : ms < 300 ? "text-warning" : "text-danger";
}

function StatusCell({ ping }: { ping: Ping | undefined }) {
  if (!ping || (ping.loading && !ping.status && !ping.error)) {
    return (
      <span className="flex items-center gap-2 text-small text-faint">
        <Loader2 size={14} className="animate-spin" />
        Pinging
      </span>
    );
  }
  if (!ping.status) {
    return <span className="text-small text-danger">{ping.error ?? "Can't reach the server."}</span>;
  }
  const { players_online, players_max, latency_ms, version } = ping.status;
  return (
    <div className={cx("flex flex-col items-end text-small", ping.loading && "opacity-60")}>
      <span className="tabular-nums">
        <span className="font-medium text-text">{players_online.toLocaleString()}</span>
        <span className="text-faint"> / {players_max.toLocaleString()} players</span>
      </span>
      <span className="flex max-w-80 items-center gap-2 text-faint">
        <span className={cx("shrink-0 tabular-nums", latencyColor(latency_ms))}>{latency_ms} ms</span>
        {version && <span className="truncate">{version}</span>}
      </span>
    </div>
  );
}

function ServerDialog({
  server,
  busy,
  onClose,
  onSave,
}: {
  /** The server being edited; null to add one. */
  server: Server | null;
  busy: boolean;
  onClose: () => void;
  onSave: (name: string, address: string) => void;
}) {
  const [name, setName] = useState(server?.name ?? "");
  const [address, setAddress] = useState(server?.address ?? "");
  const valid = address.trim() !== "" && !/\s/.test(address.trim());

  return (
    <Dialog
      title={server ? "Edit server" : "Add a server"}
      onClose={onClose}
      footer={
        <>
          <Button variant="ghost" onClick={onClose}>
            Cancel
          </Button>
          <Button variant="primary" disabled={!valid || busy} onClick={() => onSave(name, address)}>
            {server ? "Save" : "Add server"}
          </Button>
        </>
      }
    >
      <form
        className="flex flex-col gap-4"
        onSubmit={(e) => {
          e.preventDefault();
          if (valid && !busy) onSave(name, address);
        }}
      >
        <Field label="Name">
          {(id) => (
            <Input
              id={id}
              autoFocus
              maxLength={64}
              placeholder="Minecraft Server"
              value={name}
              onChange={(e) => setName(e.target.value)}
            />
          )}
        </Field>
        <Field label="Address" hint="Add a port after a colon if the server doesn't use the usual one.">
          {(id) => (
            <Input
              id={id}
              className="font-mono text-[13px]"
              maxLength={255}
              placeholder="play.example.com"
              value={address}
              onChange={(e) => setAddress(e.target.value)}
            />
          )}
        </Field>
        {/* Lets Enter submit from either field. */}
        <button type="submit" hidden />
      </form>
    </Dialog>
  );
}

/** The instance's multiplayer server list, with each server's live status. */
export function InstanceServers({ instance, running }: { instance: Instance; running: boolean }) {
  const id = instance.id;
  const [servers, setServers] = useState<Server[] | null>(null);
  const [pings, setPings] = useState<Record<string, Ping>>({});
  // "add", or the server being edited.
  const [editing, setEditing] = useState<Server | "add" | null>(null);
  const [removing, setRemoving] = useState<Server | null>(null);
  const [saving, setSaving] = useState(false);
  const mounted = useRef(true);
  useEffect(() => {
    // Set here as well: in development React runs effects twice, cleanup in between.
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);

  const load = useCallback(
    () =>
      ipc
        .listServers(id)
        .then(setServers)
        .catch((e) => toast.error(toAppError(e).message)),
    [id],
  );
  // Reloads when the game stops, since the list can be changed in the game too.
  useEffect(() => {
    void load();
  }, [load, running]);

  const ping = useCallback((address: string) => {
    setPings((all) => {
      const previous = all[address] as Ping | undefined;
      // The last answer stays on screen while the new one is on its way.
      return {
        ...all,
        [address]: { status: previous?.status ?? null, error: previous?.error ?? null, loading: true },
      };
    });
    const settle = (next: Partial<Ping>) => {
      if (!mounted.current) return;
      setPings((all) => ({ ...all, [address]: { ...all[address], ...next, loading: false } }));
    };
    ipc
      .pingServer(address)
      .then((status) => settle({ status, error: null }))
      .catch((e) => settle({ status: null, error: toAppError(e).message }));
  }, []);

  // One entry per distinct address, so the effect below only restarts when one changes.
  const addresses = [...new Set((servers ?? []).map((s) => s.address))].join("\n");
  const pingAll = useCallback(() => {
    if (addresses) addresses.split("\n").forEach(ping);
  }, [addresses, ping]);
  useEffect(() => {
    pingAll();
    const timer = setInterval(() => {
      // No point asking while the launcher is in the background.
      if (isFront()) pingAll();
    }, REFRESH_MS);
    return () => clearInterval(timer);
  }, [pingAll]);

  const save = async (entries: ServerEntry[]): Promise<boolean> => {
    setSaving(true);
    try {
      setServers(await ipc.saveServers(id, entries));
      return true;
    } catch (e) {
      toast.error(toAppError(e).message);
      // What's on screen may no longer match the file.
      void load();
      return false;
    } finally {
      setSaving(false);
    }
  };

  if (!servers) return null;

  const asEntry = (server: Server): ServerEntry => ({
    name: server.name,
    address: server.address,
    from: server.index,
  });
  const entries = servers.map(asEntry);

  const move = (position: number, by: -1 | 1) => {
    const next = [...entries];
    [next[position], next[position + by]] = [next[position + by], next[position]];
    void save(next);
  };

  const submit = async (name: string, address: string) => {
    const next =
      editing === "add" || !editing
        ? [...entries, { name, address, from: null }]
        : entries.map((entry) => (entry.from === editing.index ? { ...entry, name, address } : entry));
    if (await save(next)) setEditing(null);
  };

  const confirmRemove = async () => {
    if (!removing) return;
    if (await save(entries.filter((entry) => entry.from !== removing.index))) {
      toast.info(`Removed ${removing.name}`);
      setRemoving(null);
    }
  };

  const locked = running || saving;
  const addButton = (
    <Button variant="primary" disabled={locked} onClick={() => setEditing("add")} icon={<Plus size={16} />}>
      Add server
    </Button>
  );
  const anyLoading = Object.values(pings).some((p) => p.loading);

  return (
    <div className="flex h-full flex-col gap-3">
      {servers.length === 0 ? (
        <div className="min-h-0 flex-1">
          <EmptyState
            icon={<ServerIcon size={32} strokeWidth={1.5} />}
            title="No servers yet"
            action={
              <div className="flex items-center gap-2">
                <OpenFolderButton id={id} folder="root" />
                {addButton}
              </div>
            }
          >
            {running
              ? "Stop the game to add servers here. Servers you add in the game show up once it closes."
              : "Servers you add here are in the game's multiplayer list the next time it starts."}
          </EmptyState>
        </div>
      ) : (
        <>
          <div className="flex shrink-0 items-center gap-2">
            <span className="flex-1 text-small text-muted">
              {servers.length === 1 ? "1 server" : `${servers.length} servers`}
              {running && ". Stop the game to change them."}
            </span>
            <Button
              variant="ghost"
              disabled={anyLoading}
              onClick={pingAll}
              icon={<RefreshCw size={15} className={cx(anyLoading && "animate-spin")} />}
            >
              Refresh
            </Button>
            <OpenFolderButton id={id} folder="root" />
            {addButton}
          </div>
          <ul className="flex min-h-0 flex-1 flex-col gap-2 overflow-y-auto pr-1">
            {servers.map((server, position) => {
              const state = pings[server.address];
              const icon = state?.status?.icon ?? server.icon;
              const motd = state?.status?.motd.split("\n")[0];
              return (
                <li
                  key={server.index}
                  className="flex items-center gap-3 rounded-lg border border-border bg-surface px-3 py-2.5"
                >
                  <div className="flex shrink-0 flex-col">
                    <button
                      type="button"
                      disabled={locked || position === 0}
                      aria-label={`Move ${server.name} up`}
                      title="Move up"
                      onClick={() => move(position, -1)}
                      className="flex h-5 w-6 items-center justify-center rounded-sm text-faint transition-colors hover:bg-raised hover:text-text disabled:pointer-events-none disabled:opacity-30"
                    >
                      <ChevronUp size={15} />
                    </button>
                    <button
                      type="button"
                      disabled={locked || position === servers.length - 1}
                      aria-label={`Move ${server.name} down`}
                      title="Move down"
                      onClick={() => move(position, 1)}
                      className="flex h-5 w-6 items-center justify-center rounded-sm text-faint transition-colors hover:bg-raised hover:text-text disabled:pointer-events-none disabled:opacity-30"
                    >
                      <ChevronDown size={15} />
                    </button>
                  </div>
                  {icon ? (
                    <img
                      src={icon}
                      alt=""
                      className="h-10 w-10 shrink-0 rounded-md"
                      style={{ imageRendering: "pixelated" }}
                    />
                  ) : (
                    <div className="flex h-10 w-10 shrink-0 items-center justify-center rounded-md bg-raised text-faint">
                      <ServerIcon size={18} />
                    </div>
                  )}
                  <div className="min-w-0 flex-1">
                    <div className="flex items-baseline gap-2">
                      <span className="truncate font-medium">{server.name}</span>
                      <span className="selectable shrink-0 font-mono text-[12px] text-faint">
                        {server.address}
                      </span>
                    </div>
                    {/* Keeps its line when there is no message, so rows stay the same height. */}
                    <div className="h-[1lh] truncate text-small text-faint">{motd}</div>
                  </div>
                  <div className="flex shrink-0 justify-end">
                    <StatusCell ping={state} />
                  </div>
                  <div className="flex shrink-0">
                    <Button
                      size="sm"
                      variant="ghost"
                      disabled={locked}
                      aria-label={`Edit ${server.name}`}
                      title="Edit"
                      onClick={() => setEditing(server)}
                      icon={<Pencil size={15} />}
                    />
                    <Button
                      size="sm"
                      variant="ghost"
                      disabled={locked}
                      aria-label={`Remove ${server.name}`}
                      title="Remove"
                      onClick={() => setRemoving(server)}
                      icon={<Trash2 size={15} />}
                    />
                  </div>
                </li>
              );
            })}
          </ul>
        </>
      )}

      {editing && (
        <ServerDialog
          server={editing === "add" ? null : editing}
          busy={saving}
          onClose={() => setEditing(null)}
          onSave={(name, address) => void submit(name, address)}
        />
      )}

      {removing && (
        <Dialog
          title={`Remove ${removing.name}?`}
          onClose={() => setRemoving(null)}
          footer={
            <>
              <Button variant="ghost" onClick={() => setRemoving(null)}>
                Keep it
              </Button>
              <Button
                className="bg-danger font-semibold text-on-accent hover:bg-danger/85"
                disabled={saving}
                onClick={() => void confirmRemove()}
              >
                Remove server
              </Button>
            </>
          }
        >
          <p className="text-muted">
            This takes <span className="selectable text-text">{removing.address}</span> off this
            instance's server list. Nothing on the server itself changes.
          </p>
        </Dialog>
      )}
    </div>
  );
}
