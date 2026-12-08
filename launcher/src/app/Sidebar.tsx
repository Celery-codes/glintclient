import {
  Blocks,
  Boxes,
  ChartNoAxesColumn,
  Home,
  LogOut,
  MessageCircle,
  Settings,
  Shirt,
  SlidersHorizontal,
  UserPlus,
  Users,
} from "lucide-react";
import { motion } from "motion/react";
import { useEffect, useRef, useState, type CSSProperties, type ReactNode } from "react";
import { NavLink, useLocation, useNavigate } from "react-router-dom";
import { SkinHead } from "../components/SkinHead";
import { Sparkle } from "../components/ui";
import { cx } from "../lib/format";
import { useAccounts } from "../stores/accounts";
import { unreadTotal, useChat } from "../stores/chat";
import { incomingCount, useFriends } from "../stores/friends";

const NAV = [
  { to: "/", label: "Home", icon: Home, end: true },
  { to: "/instances", label: "Instances", icon: Boxes, end: false },
  // Mods, resource packs and shaders, as tabs on one page.
  { to: "/content", label: "Content", icon: Blocks, end: false },
  { to: "/profiles", label: "Profiles", icon: SlidersHorizontal, end: false },
  { to: "/cosmetics", label: "Cosmetics", icon: Shirt, end: false },
] as const;

/**
 * Text that is only there while the bar is open. `order` is the row's place from the
 * top: the labels arrive one just after another, which the stylesheet times from it.
 */
function Label({
  order,
  className,
  children,
}: {
  order: number;
  className?: string;
  children: ReactNode;
}) {
  return (
    // The wrapper clips the text to whatever width the bar has reached.
    <span className="min-w-0 flex-1 overflow-hidden">
      <span
        className={cx("sidebar-label block truncate pr-3", className)}
        style={{ "--order": order } as CSSProperties}
      >
        {children}
      </span>
    </span>
  );
}

function NavItem({
  to,
  label,
  icon: Icon,
  end,
  order,
  badge = 0,
}: {
  to: string;
  label: string;
  icon: typeof Home;
  end: boolean;
  order: number;
  /** A count on the icon, for something waiting on the player. */
  badge?: number;
}) {
  return (
    <NavLink
      to={to}
      end={end}
      aria-label={label}
      className={({ isActive }) =>
        cx(
          "relative flex h-11 w-full items-center rounded-md transition-colors",
          isActive ? "text-accent" : "text-muted hover:bg-raised hover:text-text",
        )
      }
    >
      {({ isActive }) => (
        <>
          {isActive && (
            <motion.span
              layoutId="nav-active"
              className="absolute inset-0 rounded-md bg-accent/12"
              transition={{ type: "spring", stiffness: 520, damping: 40 }}
            >
              <span className="absolute top-1/2 -left-2.5 h-5 w-1 -translate-y-1/2 rounded-r-full bg-accent" />
            </motion.span>
          )}
          <span className="relative flex h-11 w-11 shrink-0 items-center justify-center">
            <Icon size={20} strokeWidth={isActive ? 2.2 : 1.9} />
            {badge > 0 && (
              <span
                aria-label={`${badge} waiting`}
                className="absolute top-1 right-1 flex h-4 min-w-4 items-center justify-center rounded-full bg-accent px-1 text-[10px] leading-none font-semibold text-on-accent"
              >
                {badge > 9 ? "9+" : badge}
              </span>
            )}
          </span>
          <Label order={order} className="relative font-medium">
            {label}
          </Label>
        </>
      )}
    </NavLink>
  );
}

/** One line of the account panel. */
function MenuRow({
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
      role="menuitem"
      onClick={onClick}
      className={cx(
        "flex h-9 w-full items-center gap-2.5 rounded-sm px-2 text-left hover:bg-border",
        danger && "hover:text-danger",
      )}
    >
      <span className="flex w-5 shrink-0 justify-center text-muted">{icon}</span>
      <span className="truncate">{children}</span>
    </button>
  );
}

/**
 * The player's head at the foot of the bar. It opens a small panel for switching
 * accounts, Statistics, Settings and signing out; the cog on its corner says Settings is in there.
 */
function AccountMenu({ order }: { order: number }) {
  const accounts = useAccounts((s) => s.accounts);
  const active = accounts.accounts.find((a) => a.uuid === accounts.active) ?? null;
  const others = accounts.accounts.filter((a) => a.uuid !== active?.uuid);
  const { beginLogin, setActive, remove } = useAccounts.getState();
  const navigate = useNavigate();
  // Settings and Statistics have no rows of their own in the bar, so the cog lights
  // up while either is open.
  const inSettings = /^\/(settings|stats)/.test(useLocation().pathname);
  const [open, setOpen] = useState(false);
  const ref = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!open) return;
    const outside = (e: MouseEvent) => {
      if (!ref.current?.contains(e.target as Node)) setOpen(false);
    };
    const escape = (e: KeyboardEvent) => {
      if (e.key === "Escape") setOpen(false);
    };
    window.addEventListener("mousedown", outside);
    window.addEventListener("keydown", escape);
    return () => {
      window.removeEventListener("mousedown", outside);
      window.removeEventListener("keydown", escape);
    };
  }, [open]);

  return (
    // While the menu is open the bar stays open too (the stylesheet looks for this).
    <div ref={ref} className="relative w-full" data-menu-open={open || undefined}>
      <button
        type="button"
        aria-label="Account and settings"
        aria-haspopup="menu"
        aria-expanded={open}
        onClick={() => setOpen(!open)}
        className="group flex h-11 w-full items-center rounded-md text-left transition-colors hover:bg-raised"
      >
        <span className="relative flex h-11 w-11 shrink-0 items-center justify-center">
          <span
            className={cx(
              "flex h-9 w-9 items-center justify-center overflow-hidden text-[15px] transition-[color,box-shadow]",
              // A face is square, like the game's; the sign-in button stays round.
              active
                ? "rounded-md bg-accent/14 text-accent ring-accent group-hover:ring-2"
                : "rounded-full bg-raised text-muted group-hover:text-text",
              active && open && "ring-2",
            )}
          >
            {active ? (
              <SkinHead uuid={active.uuid} name={active.username} size={36} />
            ) : (
              <UserPlus size={17} />
            )}
          </span>
          <span
            className={cx(
              "absolute right-0 bottom-0 flex h-[18px] w-[18px] items-center justify-center rounded-full border border-border bg-surface transition-colors",
              inSettings ? "text-accent" : "text-muted group-hover:text-text",
            )}
          >
            <Settings size={11} strokeWidth={2.2} />
          </span>
        </span>
        <Label order={order} className={cx("font-medium", active ? "text-text" : "text-muted")}>
          {active ? active.username : "Sign in"}
        </Label>
      </button>

      {open && (
        <motion.div
          role="menu"
          aria-label="Account and settings"
          initial={{ opacity: 0, x: -6, scale: 0.98 }}
          animate={{ opacity: 1, x: 0, scale: 1 }}
          transition={{ duration: 0.14, ease: "easeOut" }}
          style={{ transformOrigin: "bottom left" }}
          className="absolute bottom-0 left-full z-30 ml-4 w-64 rounded-lg border border-border bg-raised p-1.5 shadow-[0_12px_32px_rgb(0_0_0/0.35)]"
        >
          {active && (
            <div className="flex items-center gap-3 px-2 pt-1.5 pb-2.5">
              <span className="flex shrink-0 overflow-hidden rounded-md bg-border">
                <SkinHead uuid={active.uuid} name={active.username} size={36} />
              </span>
              <span className="min-w-0">
                <span className="block truncate font-semibold">{active.username}</span>
                <span className="block text-small text-faint">Signed in</span>
              </span>
            </div>
          )}

          {others.length > 0 && (
            <>
              <div className="mx-1 mb-1 h-px bg-border" />
              <p className="px-2 pt-1 pb-0.5 text-small text-faint">Switch account</p>
            </>
          )}
          {others.map((account) => (
            <div key={account.uuid} className="group flex items-center">
              <button
                type="button"
                role="menuitem"
                onClick={() => {
                  void setActive(account.uuid);
                  setOpen(false);
                }}
                className="flex h-9 min-w-0 flex-1 items-center gap-2.5 rounded-sm px-2 text-left hover:bg-border"
              >
                <span className="flex w-5 shrink-0 justify-center">
                  <span className="flex overflow-hidden rounded-sm bg-border text-[11px] text-muted">
                    <SkinHead uuid={account.uuid} name={account.username} size={20} />
                  </span>
                </span>
                <span className="truncate">{account.username}</span>
              </button>
              <button
                type="button"
                title={`Sign out ${account.username}`}
                aria-label={`Sign out ${account.username}`}
                onClick={() => void remove(account.uuid)}
                className="flex h-9 w-9 shrink-0 items-center justify-center rounded-sm text-faint opacity-0 group-hover:opacity-100 hover:bg-border hover:text-danger focus-visible:opacity-100"
              >
                <LogOut size={15} />
              </button>
            </div>
          ))}
          <MenuRow
            icon={<UserPlus size={15} />}
            onClick={() => {
              setOpen(false);
              void beginLogin();
            }}
          >
            {active ? "Add another account" : "Sign in with Microsoft"}
          </MenuRow>

          <div className="mx-1 my-1.5 h-px bg-border" />
          <MenuRow
            icon={<ChartNoAxesColumn size={15} />}
            onClick={() => {
              setOpen(false);
              navigate("/stats");
            }}
          >
            Statistics
          </MenuRow>
          <MenuRow
            icon={<Settings size={15} />}
            onClick={() => {
              setOpen(false);
              navigate("/settings");
            }}
          >
            Settings
          </MenuRow>
          {active && (
            <MenuRow
              danger
              icon={<LogOut size={15} />}
              onClick={() => {
                setOpen(false);
                void remove(active.uuid);
              }}
            >
              Sign out
            </MenuRow>
          )}
        </motion.div>
      )}
    </div>
  );
}

export function Sidebar() {
  // A build without a friends service has no Friends page to open.
  const friends = useFriends((s) => s.phase !== "unavailable");
  const requests = useFriends(incomingCount);
  const chatting = useFriends((s) => s.phase === "on");
  const unread = useChat(unreadTotal);
  return (
    // The bar's place in the layout never changes width. The bar itself opens over
    // the page when pointed at, so the page underneath doesn't shift or reflow.
    <div className="relative z-30 w-16 shrink-0">
      <nav className="sidebar absolute inset-y-0 left-0 flex flex-col items-stretch gap-1.5 border-r border-border bg-surface px-2.5 py-3">
        {/* The window can be dragged by the logo too. Its contents let the pointer
            through, so the press lands on the row itself. */}
        <div data-tauri-drag-region className="mb-3 flex h-11 items-center text-accent">
          <span className="pointer-events-none flex h-11 w-11 shrink-0 items-center justify-center">
            <Sparkle size={26} />
          </span>
          <span className="pointer-events-none flex min-w-0 flex-1">
            <Label order={0} className="font-display text-[19px] text-text">
              Glint
            </Label>
          </span>
        </div>
        {NAV.map((item, index) => (
          <NavItem key={item.to} {...item} order={index + 1} />
        ))}
        {friends && (
          <NavItem
            to="/friends"
            label="Friends"
            icon={Users}
            end={false}
            order={NAV.length + 1}
            badge={requests}
          />
        )}
        {chatting && (
          <NavItem
            to="/chat"
            label="Chat"
            icon={MessageCircle}
            end={false}
            order={NAV.length + 2}
            badge={unread}
          />
        )}
        <div className="flex-1" />
        <div className="mt-2">
          <AccountMenu order={NAV.length + 3} />
        </div>
      </nav>
    </div>
  );
}
