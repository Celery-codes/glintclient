import {
  Ban,
  Bell,
  BellOff,
  Check,
  EllipsisVertical,
  LogIn,
  MessageCircle,
  RefreshCw,
  Shield,
  UserMinus,
  UserPlus,
  Users,
  X,
} from "lucide-react";
import { useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { useNavigate } from "react-router-dom";
import { InstanceGlyph } from "../components/InstanceIcon";
import { ConfirmDialog } from "../components/ProfileDialogs";
import { SkinHead } from "../components/SkinHead";
import { Button, Dialog, EmptyState, Input, Page, SwitchRow } from "../components/ui";
import { joinable, statusLine, type Blocked, type Person } from "../lib/friends";
import { cx, formatRelative } from "../lib/format";
import { useAccounts } from "../stores/accounts";
import { useChat } from "../stores/chat";
import { useNotify } from "../stores/notify";
import { useFriends } from "../stores/friends";
import { useInstances } from "../stores/instances";

/** A friend's face, with a dot for where they are. */
function Face({ person, size = 40 }: { person: Pick<Person, "mc_uuid" | "username">; size?: number }) {
  return (
    <span
      className="flex shrink-0 items-center justify-center overflow-hidden rounded-md bg-raised text-muted"
      style={{ width: size, height: size }}
    >
      <SkinHead uuid={person.mc_uuid} name={person.username} size={size} />
    </span>
  );
}

function StatusDot({ status }: { status: Person["status"] }) {
  return (
    <span
      aria-hidden
      className={cx(
        "h-2 w-2 shrink-0 rounded-full",
        status === "ingame" ? "bg-success" : status === "launcher" ? "bg-accent" : "bg-faint",
      )}
    />
  );
}

/** The small menu behind a friend's "more" button. */
function MoreMenu({ children }: { children: (close: () => void) => ReactNode }) {
  const [open, setOpen] = useState(false);
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (!open) return;
    const close = (e: MouseEvent) => {
      if (!ref.current?.contains(e.target as Node)) setOpen(false);
    };
    window.addEventListener("mousedown", close);
    return () => window.removeEventListener("mousedown", close);
  }, [open]);
  return (
    <div ref={ref} className="relative">
      <Button
        variant="ghost"
        size="sm"
        aria-label="More"
        aria-expanded={open}
        onClick={() => setOpen(!open)}
        icon={<EllipsisVertical size={16} />}
      />
      {open && (
        <div className="absolute top-full right-0 z-20 mt-1 w-44 rounded-md border border-border bg-raised p-1.5">
          {children(() => setOpen(false))}
        </div>
      )}
    </div>
  );
}

function MenuItem({
  icon,
  danger,
  onClick,
  children,
}: {
  icon: ReactNode;
  danger?: boolean;
  onClick: () => void;
  children: ReactNode;
}) {
  return (
    <button
      type="button"
      onClick={onClick}
      className={cx(
        "flex h-9 w-full items-center gap-2 rounded-sm px-2 text-left hover:bg-border",
        danger && "text-danger",
      )}
    >
      <span className="flex w-4 shrink-0 justify-center">{icon}</span>
      {children}
    </button>
  );
}

type Ask =
  | { kind: "remove" | "block"; person: Person }
  | { kind: "join"; person: Person; server: string };

function FriendRow({ person, onAsk }: { person: Person; onAsk: (ask: Ask) => void }) {
  const navigate = useNavigate();
  const message = () =>
    void useChat
      .getState()
      .openDm(person.user_id)
      .then((chat) => {
        if (!chat) return;
        void useChat.getState().show(chat);
        navigate("/chat");
      });
  const online = person.status !== "offline";
  const lastOnline = person.last_online ? Date.parse(person.last_online) / 1000 : null;
  return (
    <li className="flex items-center gap-3 rounded-lg border border-border bg-surface px-3 py-2.5">
      <span className={cx(!online && "opacity-60")}>
        <Face person={person} />
      </span>
      <div className="min-w-0 flex-1">
        <div className="truncate font-medium">{person.username}</div>
        <div className="flex items-center gap-1.5 text-small text-muted">
          <StatusDot status={person.status} />
          <span className="truncate">
            {online
              ? statusLine(person)
              : lastOnline
                ? `Last online ${formatRelative(lastOnline).toLowerCase()}`
                : "Offline"}
          </span>
          {person.status === "ingame" && person.mc_version && (
            <span className="shrink-0 text-faint">· {person.mc_version}</span>
          )}
        </div>
      </div>
      {person.status === "ingame" && joinable(person.server) && (
        <Button
          variant="primary"
          size="sm"
          icon={<LogIn size={15} />}
          onClick={() => onAsk({ kind: "join", person, server: person.server! })}
        >
          Join
        </Button>
      )}
      <Button
        variant="ghost"
        size="sm"
        aria-label={`Message ${person.username}`}
        title="Message"
        icon={<MessageCircle size={16} />}
        onClick={message}
      />
      <MoreMenu>
        {(close) => (
          <>
            <MenuItem
              icon={<UserMinus size={15} />}
              onClick={() => {
                close();
                onAsk({ kind: "remove", person });
              }}
            >
              Remove friend
            </MenuItem>
            <MenuItem
              danger
              icon={<Ban size={15} />}
              onClick={() => {
                close();
                onAsk({ kind: "block", person });
              }}
            >
              Block
            </MenuItem>
          </>
        )}
      </MoreMenu>
    </li>
  );
}

function RequestRow({ person, onAsk }: { person: Person; onAsk: (ask: Ask) => void }) {
  const { respond, remove } = useFriends.getState();
  const [busy, setBusy] = useState(false);
  const run = (work: Promise<void>) => {
    setBusy(true);
    void work.finally(() => setBusy(false));
  };
  const incoming = person.relation === "incoming";
  return (
    <li className="flex items-center gap-3 rounded-lg border border-border bg-surface px-3 py-2.5">
      <Face person={person} />
      <div className="min-w-0 flex-1">
        <div className="truncate font-medium">{person.username}</div>
        <div className="text-small text-muted">
          {incoming ? "Wants to be friends" : "Request sent"}
        </div>
      </div>
      {incoming ? (
        <>
          <Button
            variant="primary"
            size="sm"
            disabled={busy}
            icon={<Check size={15} />}
            onClick={() => run(respond(person, true))}
          >
            Accept
          </Button>
          <Button size="sm" disabled={busy} onClick={() => run(respond(person, false))}>
            Decline
          </Button>
          <MoreMenu>
            {(close) => (
              <MenuItem
                danger
                icon={<Ban size={15} />}
                onClick={() => {
                  close();
                  onAsk({ kind: "block", person });
                }}
              >
                Block
              </MenuItem>
            )}
          </MoreMenu>
        </>
      ) : (
        <Button size="sm" disabled={busy} icon={<X size={15} />} onClick={() => run(remove(person))}>
          Cancel
        </Button>
      )}
    </li>
  );
}

function Section({ title, count, children }: { title: string; count: number; children: ReactNode }) {
  if (count === 0) return null;
  return (
    <section className="flex flex-col gap-2">
      <h2 className="text-small font-semibold tracking-wide text-muted uppercase">
        {title} <span className="text-faint">{count}</span>
      </h2>
      <ul className="flex flex-col gap-2">{children}</ul>
    </section>
  );
}

function AddFriend() {
  const [name, setName] = useState("");
  const [busy, setBusy] = useState(false);
  const send = () => {
    if (!name.trim() || busy) return;
    setBusy(true);
    void useFriends
      .getState()
      .sendRequest(name)
      .then((sent) => sent && setName(""))
      .finally(() => setBusy(false));
  };
  return (
    <form
      className="flex items-center gap-2"
      onSubmit={(e) => {
        e.preventDefault();
        send();
      }}
    >
      <Input
        value={name}
        onChange={(e) => setName(e.target.value)}
        placeholder="Minecraft username"
        aria-label="Add a friend by Minecraft username"
        maxLength={16}
        spellCheck={false}
        className="w-56"
      />
      <Button
        variant="primary"
        disabled={busy || !name.trim()}
        icon={<UserPlus size={16} />}
        onClick={send}
      >
        Add friend
      </Button>
    </form>
  );
}

/** Pick which instance to join a friend's server with. */
function JoinDialog({
  person,
  server,
  onClose,
}: {
  person: Person;
  server: string;
  onClose: () => void;
}) {
  const instances = useInstances((s) => s.instances);
  const runs = useInstances((s) => s.runs);
  // Instances on the friend's version first, then the most recently played.
  const sorted = useMemo(() => {
    const matches = (version: string) => Number(version === person.mc_version);
    return [...instances].sort(
      (a, b) =>
        matches(b.mc_version) - matches(a.mc_version) ||
        (b.last_played ?? 0) - (a.last_played ?? 0),
    );
  }, [instances, person.mc_version]);
  const anyMatch = sorted.some((i) => i.mc_version === person.mc_version);

  return (
    <Dialog
      title={`Join ${person.username}`}
      onClose={onClose}
      footerNote={server}
      footer={<Button onClick={onClose}>Cancel</Button>}
    >
      <p className="mb-3 text-muted">
        Pick an instance. It starts and connects to the server on its own.
        {person.mc_version && sorted.length > 0 && !anyMatch && (
          <>
            {" "}
            None of yours is on Minecraft {person.mc_version}, which {person.username} is
            playing; the server may not let another version in.
          </>
        )}
      </p>
      {sorted.length === 0 ? (
        <p className="text-muted">You have no instances yet. Make one on the Instances page.</p>
      ) : (
        <ul className="flex max-h-80 flex-col gap-1.5 overflow-y-auto">
          {sorted.map((instance) => {
            const match = instance.mc_version === person.mc_version;
            const busy = Boolean(runs[instance.id]);
            return (
              <li key={instance.id}>
                <button
                  type="button"
                  disabled={busy}
                  onClick={() => {
                    useInstances.getState().play(instance.id, false, server);
                    onClose();
                  }}
                  className="flex w-full items-center gap-3 rounded-md border border-border bg-bg px-3 py-2 text-left transition-colors hover:border-accent disabled:opacity-50 disabled:hover:border-border"
                >
                  <InstanceGlyph instance={instance} size={32} />
                  <span className="min-w-0 flex-1">
                    <span className="block truncate font-medium">{instance.name}</span>
                    <span className="block text-small text-muted">
                      Minecraft {instance.mc_version}
                      {busy && " · already running"}
                    </span>
                  </span>
                  {match && (
                    <span className="shrink-0 rounded-md bg-accent/14 px-2 py-0.5 text-small text-accent">
                      Same version
                    </span>
                  )}
                </button>
              </li>
            );
          })}
        </ul>
      )}
    </Dialog>
  );
}

function PrivacyDialog({ onClose }: { onClose: () => void }) {
  const privacy = useFriends((s) => s.privacy);
  const blocked = useFriends((s) => s.blocked);
  const { changePrivacy, unblock, disable } = useFriends.getState();
  const [leaving, setLeaving] = useState(false);
  return (
    <Dialog title="Privacy" onClose={onClose} width="max-w-lg">
      <div className="flex flex-col gap-5 pb-2">
        <SwitchRow
          label="Hide my server"
          hint="Friends see that you're playing, but not where, and can't join you."
          checked={privacy.hide_server}
          onChange={(hide_server) => void changePrivacy({ hide_server })}
        />
        <SwitchRow
          label="Appear offline"
          hint="You still see your friends. They see you as offline."
          checked={privacy.appear_offline}
          onChange={(appear_offline) => void changePrivacy({ appear_offline })}
        />
        <SwitchRow
          label="Allow friend requests"
          hint="Off, nobody can send you one. You can still send them."
          checked={privacy.allow_requests}
          onChange={(allow_requests) => void changePrivacy({ allow_requests })}
        />

        <div className="flex flex-col gap-2">
          <h3 className="font-medium">Blocked players</h3>
          {blocked.length === 0 ? (
            <p className="text-small text-muted">
              Nobody. A blocked player can't send you requests or see your status, and isn't told.
            </p>
          ) : (
            <ul className="flex flex-col gap-1.5">
              {blocked.map((entry: Blocked) => (
                <li key={entry.user_id} className="flex items-center gap-3">
                  <Face person={entry} size={28} />
                  <span className="min-w-0 flex-1 truncate">{entry.username}</span>
                  <Button size="sm" onClick={() => void unblock(entry)}>
                    Unblock
                  </Button>
                </li>
              ))}
            </ul>
          )}
        </div>

        <div className="flex items-start justify-between gap-6 border-t border-border pt-4">
          <div className="flex min-w-0 flex-col gap-1">
            <span className="font-medium">Turn off friends</span>
            <span className="text-small text-muted">
              Signs this account out of friends on this computer. Your friends list is kept.
            </span>
          </div>
          <Button
            variant="danger"
            disabled={leaving}
            onClick={() => {
              setLeaving(true);
              void disable().then(onClose);
            }}
          >
            Turn off
          </Button>
        </div>
      </div>
    </Dialog>
  );
}

function NotificationsDialog({ onClose }: { onClose: () => void }) {
  const prefs = useNotify((s) => s.prefs);
  const { change } = useNotify.getState();
  const quiet = prefs.dnd;
  return (
    <Dialog title="Notifications" onClose={onClose} width="max-w-lg">
      <div className="flex flex-col gap-5 pb-2">
        <SwitchRow
          label="Do not disturb"
          hint="Nothing pops up anywhere. Unread counts still add up."
          checked={prefs.dnd}
          onChange={(dnd) => change({ dnd })}
        />
        <div className="flex flex-col gap-5 border-t border-border pt-5">
          <h3 className="font-medium">Tell me about</h3>
          <SwitchRow
            label="Messages"
            checked={prefs.message}
            disabled={quiet}
            onChange={(message) => change({ message })}
          />
          <SwitchRow
            label="Friend requests"
            checked={prefs.request}
            disabled={quiet}
            onChange={(request) => change({ request })}
          />
          <SwitchRow
            label="A friend coming online"
            checked={prefs.online}
            disabled={quiet}
            onChange={(online) => change({ online })}
          />
        </div>
        <div className="flex flex-col gap-5 border-t border-border pt-5">
          <h3 className="font-medium">Where</h3>
          <SwitchRow
            label="In game"
            hint="A small notice in the corner while you play. Needs the Glint mod; replying is done here in the launcher."
            checked={prefs.in_game}
            disabled={quiet}
            onChange={(in_game) => change({ in_game })}
          />
          <SwitchRow
            label="Windows notifications"
            hint="When Glint isn't the window in front and no game is showing it."
            checked={prefs.desktop}
            disabled={quiet}
            onChange={(desktop) => change({ desktop })}
          />
        </div>
      </div>
    </Dialog>
  );
}

/** Shown before friends is on: what turning it on shares, and the button. */
function Welcome() {
  const phase = useFriends((s) => s.phase);
  const error = useFriends((s) => s.error);
  const { enable, retry } = useFriends.getState();
  const { beginLogin } = useAccounts.getState();
  const [busy, setBusy] = useState(false);

  if (phase === "loading" || phase === "connecting") {
    return (
      <EmptyState icon={<Users size={40} />} title="Connecting to friends…">
        Checking your Minecraft account.
      </EmptyState>
    );
  }
  if (phase === "unavailable") {
    return (
      <EmptyState icon={<Users size={40} />} title="Friends isn't set up in this build">
        This copy of Glint was built without a friends service.
      </EmptyState>
    );
  }
  if (phase === "signed_out") {
    return (
      <EmptyState
        icon={<Users size={40} />}
        title="Sign in to use friends"
        action={
          <Button variant="primary" onClick={() => void beginLogin()}>
            Sign in with Microsoft
          </Button>
        }
      >
        Friends go by your Minecraft account.
      </EmptyState>
    );
  }
  if (phase === "error") {
    return (
      <EmptyState
        icon={<Users size={40} />}
        title="Couldn't connect to friends"
        action={
          <Button variant="primary" icon={<RefreshCw size={16} />} onClick={retry}>
            Try again
          </Button>
        }
      >
        {error} Glint keeps trying every minute.
      </EmptyState>
    );
  }
  return (
    <EmptyState
      icon={<Users size={40} />}
      title="Play with friends"
      action={
        <Button
          variant="primary"
          disabled={busy}
          onClick={() => {
            setBusy(true);
            void enable().finally(() => setBusy(false));
          }}
        >
          Turn on friends
        </Button>
      }
    >
      Add friends by Minecraft username, see when they're playing and join their server. Friends
      see your name, your skin and whether you're in the launcher or in a game. You choose whether
      they see which server.
    </EmptyState>
  );
}

const ONLINE_ORDER: Record<Person["status"], number> = { ingame: 0, launcher: 1, offline: 2 };

export function Friends() {
  const phase = useFriends((s) => s.phase);
  const people = useFriends((s) => s.people);
  const [ask, setAsk] = useState<Ask | null>(null);
  const [privacyOpen, setPrivacyOpen] = useState(false);
  const [notifyOpen, setNotifyOpen] = useState(false);
  const quiet = useNotify((s) => s.prefs.dnd);
  const [busy, setBusy] = useState(false);

  // The list is kept current by the service; opening the page asks once more anyway.
  useEffect(() => {
    void useFriends.getState().refresh();
  }, []);

  const { requests, online, offline } = useMemo(() => {
    const byName = (a: Person, b: Person) => a.username.localeCompare(b.username);
    const friends = people.filter((p) => p.relation === "friend");
    return {
      requests: people
        .filter((p) => p.relation !== "friend")
        // Requests waiting on you come before the ones waiting on someone else.
        .sort((a, b) => Number(b.relation === "incoming") - Number(a.relation === "incoming") || byName(a, b)),
      online: friends
        .filter((p) => p.status !== "offline")
        .sort((a, b) => ONLINE_ORDER[a.status] - ONLINE_ORDER[b.status] || byName(a, b)),
      offline: friends
        .filter((p) => p.status === "offline")
        .sort((a, b) => (b.last_online ?? "").localeCompare(a.last_online ?? "") || byName(a, b)),
    };
  }, [people]);

  if (phase !== "on") {
    return (
      <Page title="Friends">
        <Welcome />
      </Page>
    );
  }

  const confirm = (work: Promise<void>) => {
    setBusy(true);
    void work.finally(() => {
      setBusy(false);
      setAsk(null);
    });
  };

  return (
    <Page
      title="Friends"
      actions={
        <>
          <AddFriend />
          <Button
            aria-label="Notifications"
            title={quiet ? "Notifications (do not disturb is on)" : "Notifications"}
            icon={quiet ? <BellOff size={16} /> : <Bell size={16} />}
            onClick={() => setNotifyOpen(true)}
          />
          <Button icon={<Shield size={16} />} onClick={() => setPrivacyOpen(true)}>
            Privacy
          </Button>
        </>
      }
    >
      {people.length === 0 ? (
        <EmptyState icon={<Users size={40} />} title="No friends yet">
          Type a friend's Minecraft username above to send a request. They need Glint with friends
          turned on.
        </EmptyState>
      ) : (
        <div className="flex max-w-3xl flex-col gap-6">
          <Section title="Requests" count={requests.length}>
            {requests.map((person) => (
              <RequestRow key={person.friendship_id} person={person} onAsk={setAsk} />
            ))}
          </Section>
          <Section title="Online" count={online.length}>
            {online.map((person) => (
              <FriendRow key={person.friendship_id} person={person} onAsk={setAsk} />
            ))}
          </Section>
          <Section title="Offline" count={offline.length}>
            {offline.map((person) => (
              <FriendRow key={person.friendship_id} person={person} onAsk={setAsk} />
            ))}
          </Section>
        </div>
      )}

      {ask?.kind === "join" && (
        <JoinDialog person={ask.person} server={ask.server} onClose={() => setAsk(null)} />
      )}
      {ask?.kind === "remove" && (
        <ConfirmDialog
          title={`Remove ${ask.person.username}?`}
          confirm="Remove"
          cancel="Keep"
          busy={busy}
          onConfirm={() => confirm(useFriends.getState().remove(ask.person))}
          onClose={() => setAsk(null)}
        >
          You'll stop seeing each other's status. Either of you can send a new request later.
        </ConfirmDialog>
      )}
      {ask?.kind === "block" && (
        <ConfirmDialog
          title={`Block ${ask.person.username}?`}
          confirm="Block"
          cancel="Cancel"
          busy={busy}
          onConfirm={() => confirm(useFriends.getState().block(ask.person))}
          onClose={() => setAsk(null)}
        >
          They're removed from your friends, can't send you requests and can't see your status.
          They aren't told. You can unblock them under Privacy.
        </ConfirmDialog>
      )}
      {privacyOpen && <PrivacyDialog onClose={() => setPrivacyOpen(false)} />}
      {notifyOpen && <NotificationsDialog onClose={() => setNotifyOpen(false)} />}
    </Page>
  );
}
