// Small shared primitives. Everything takes its colors from the theme tokens.
import { ArrowLeft, X } from "lucide-react";
import {
  useEffect,
  useId,
  type ButtonHTMLAttributes,
  type InputHTMLAttributes,
  type ReactNode,
  type SelectHTMLAttributes,
} from "react";
import { cx } from "../lib/format";

type ButtonVariant = "primary" | "secondary" | "ghost" | "danger";

const BUTTON_VARIANTS: Record<ButtonVariant, string> = {
  primary: "bg-accent text-on-accent hover:bg-accent-hover font-semibold",
  secondary: "bg-raised text-text hover:bg-border",
  ghost: "text-muted hover:bg-raised hover:text-text",
  danger: "text-danger hover:bg-danger/10",
};

interface ButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: ButtonVariant;
  size?: "sm" | "md";
  icon?: ReactNode;
}

export function Button({
  variant = "secondary",
  size = "md",
  icon,
  className,
  children,
  ...props
}: ButtonProps) {
  return (
    <button
      type="button"
      {...props}
      className={cx(
        "inline-flex shrink-0 items-center justify-center gap-2 rounded-md",
        "transition-[color,background-color,scale] duration-150 active:scale-[0.97]",
        "disabled:pointer-events-none disabled:opacity-45",
        "[&>svg]:shrink-0",
        size === "sm" ? "h-8 text-[13px]" : "h-9",
        // Icon-only buttons are square; padding would squeeze the icon out.
        children ? (size === "sm" ? "px-3" : "px-4") : size === "sm" ? "w-8" : "w-9",
        BUTTON_VARIANTS[variant],
        className,
      )}
    >
      {icon}
      {children}
    </button>
  );
}

const FIELD =
  "h-9 rounded-md border border-border bg-bg px-3 text-text placeholder:text-faint " +
  "transition-colors hover:border-faint focus:border-accent focus:outline-none " +
  "disabled:opacity-50 disabled:hover:border-border";

/** Fields fill their container unless the caller sets a width. Two width classes on
 *  one element would leave the winner up to stylesheet order. */
function fieldWidth(className?: string): string | false {
  return !/(^|s)w-/.test(className ?? "") && "w-full";
}

export function Input({ className, ...props }: InputHTMLAttributes<HTMLInputElement>) {
  return (
    <input
      spellCheck={false}
      autoComplete="off"
      {...props}
      className={cx(FIELD, fieldWidth(className), className)}
    />
  );
}

export function Select({ className, ...props }: SelectHTMLAttributes<HTMLSelectElement>) {
  return <select {...props} className={cx(FIELD, fieldWidth(className), "pr-2", className)} />;
}

interface FieldProps {
  label: string;
  hint?: ReactNode;
  children: (id: string) => ReactNode;
}

/** A labeled form row. The render prop receives the id to put on the control. */
export function Field({ label, hint, children }: FieldProps) {
  const id = useId();
  return (
    <div className="flex flex-col gap-1.5">
      <label htmlFor={id} className="text-small font-medium text-text">
        {label}
      </label>
      {children(id)}
      {hint && <p className="text-small leading-snug text-muted">{hint}</p>}
    </div>
  );
}

/** A titled group of settings, ruled off from the next. */
export function SettingsSection({ title, children }: { title: string; children: ReactNode }) {
  return (
    <section className="flex flex-col gap-4 border-b border-border py-6 first:pt-1 last:border-0">
      <h2 className="font-display text-[15px]">{title}</h2>
      {children}
    </section>
  );
}

interface SwitchProps {
  checked: boolean;
  onChange: (checked: boolean) => void;
  disabled?: boolean;
  id?: string;
  /** For a switch with no visible label of its own. */
  label?: string;
}

export function Switch({ checked, onChange, disabled, id, label }: SwitchProps) {
  return (
    <button
      type="button"
      role="switch"
      id={id}
      aria-checked={checked}
      aria-label={label}
      disabled={disabled}
      onClick={() => onChange(!checked)}
      className={cx(
        "relative h-5 w-9 shrink-0 rounded-full transition-colors disabled:opacity-45",
        checked ? "bg-accent" : "bg-border",
      )}
    >
      <span
        className={cx(
          "absolute top-0.5 left-0.5 h-4 w-4 rounded-full transition-transform",
          checked ? "translate-x-4 bg-on-accent" : "bg-muted",
        )}
      />
    </button>
  );
}

interface SwitchRowProps {
  label: string;
  hint?: ReactNode;
  checked: boolean;
  onChange: (checked: boolean) => void;
  disabled?: boolean;
}

/** A setting that is on or off: its name and what it does, with the switch across. */
export function SwitchRow({ label, hint, checked, onChange, disabled }: SwitchRowProps) {
  const id = useId();
  return (
    <div className="flex items-start justify-between gap-6">
      <div className={cx("flex min-w-0 flex-col gap-1", disabled && "opacity-55")}>
        <label htmlFor={id} className="text-small font-medium text-text">
          {label}
        </label>
        {hint && <p className="text-small leading-snug text-muted">{hint}</p>}
      </div>
      <Switch id={id} checked={checked} onChange={onChange} disabled={disabled} />
    </div>
  );
}

interface DialogProps {
  title: string;
  onClose: () => void;
  children: ReactNode;
  footer?: ReactNode;
  /** A line at the footer's left, across from the buttons. */
  footerNote?: ReactNode;
  width?: string;
  /** Shows a back arrow before the title, for a dialog with more than one screen. */
  onBack?: () => void;
  /** Classes for the scrolling body, such as a fixed height shared by every screen. */
  bodyClassName?: string;
}

export function Dialog({
  title,
  onClose,
  children,
  footer,
  footerNote,
  width = "max-w-md",
  onBack,
  bodyClassName,
}: DialogProps) {
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [onClose]);

  return (
    <div
      className="dialog-backdrop fixed inset-0 z-40 flex items-center justify-center bg-black/60 p-6"
      onMouseDown={(e) => {
        if (e.target === e.currentTarget) onClose();
      }}
    >
      <div
        role="dialog"
        aria-modal="true"
        aria-label={title}
        className={cx(
          "dialog-panel flex max-h-full w-full flex-col rounded-lg border border-border bg-surface",
          width,
        )}
      >
        <header className="flex items-center gap-2 px-5 pt-4 pb-1">
          {onBack && (
            <Button
              variant="ghost"
              size="sm"
              aria-label="Back"
              className="-ml-2"
              onClick={onBack}
              icon={<ArrowLeft size={16} />}
            />
          )}
          <h2 className="font-display min-w-0 flex-1 truncate text-[17px]">{title}</h2>
          <Button
            variant="ghost"
            size="sm"
            aria-label="Close"
            onClick={onClose}
            icon={<X size={16} />}
          />
        </header>
        <div className={cx("overflow-y-auto px-5 py-3", bodyClassName)}>{children}</div>
        {footer && (
          <footer className="flex items-center justify-end gap-2 px-5 pt-2 pb-4">
            {footerNote && (
              <div className="text-small mr-auto min-w-0 truncate pr-2 text-muted">
                {footerNote}
              </div>
            )}
            {footer}
          </footer>
        )}
      </div>
    </div>
  );
}

interface EmptyStateProps {
  icon: ReactNode;
  title: string;
  children?: ReactNode;
  action?: ReactNode;
}

export function EmptyState({ icon, title, children, action }: EmptyStateProps) {
  return (
    <div className="flex h-full flex-col items-center justify-center gap-3 px-8 text-center">
      <div className="text-faint">{icon}</div>
      <h2 className="font-display text-[17px]">{title}</h2>
      {children && <p className="max-w-sm text-muted">{children}</p>}
      {action && <div className="mt-2">{action}</div>}
    </div>
  );
}

interface PageProps {
  title: string;
  actions?: ReactNode;
  children: ReactNode;
}

/** Standard page frame: a title row and a scrolling body. */
export function Page({ title, actions, children }: PageProps) {
  return (
    <div className="flex h-full flex-col">
      <header className="flex h-16 shrink-0 items-center justify-between px-8">
        <h1 className="font-display text-[22px]">{title}</h1>
        <div className="flex items-center gap-2">{actions}</div>
      </header>
      <div className="min-h-0 flex-1 overflow-y-auto px-8 pb-8">{children}</div>
    </div>
  );
}

export function Sparkle({ size = 20, className }: { size?: number; className?: string }) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="currentColor"
      className={className}
      aria-hidden
    >
      <path d="M12 1.5c.7 6.2 4.3 9.8 10.5 10.5-6.2.7-9.8 4.3-10.5 10.5C11.3 16.3 7.7 12.7 1.5 12 7.7 11.3 11.3 7.7 12 1.5Z" />
    </svg>
  );
}
