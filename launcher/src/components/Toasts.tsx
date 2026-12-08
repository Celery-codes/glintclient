import { AlertCircle, CheckCircle2, Info, X } from "lucide-react";
import { AnimatePresence, motion } from "motion/react";
import { useToasts, type ToastKind } from "../stores/toasts";

const ICONS: Record<ToastKind, React.ReactNode> = {
  error: <AlertCircle size={18} className="text-danger" />,
  info: <Info size={18} className="text-muted" />,
  success: <CheckCircle2 size={18} className="text-success" />,
};

export function Toasts() {
  const { toasts, dismiss } = useToasts();
  return (
    <div className="pointer-events-none fixed right-5 bottom-5 z-50 flex w-[360px] flex-col gap-2">
      {/* Messages slide in from the edge, and the stack closes up when one leaves. */}
      <AnimatePresence initial={false}>
        {toasts.map((t) => (
          <motion.div
            key={t.id}
            layout
            initial={{ opacity: 0, x: 24 }}
            animate={{ opacity: 1, x: 0 }}
            exit={{ opacity: 0, x: 24, transition: { duration: 0.12 } }}
            transition={{ type: "spring", stiffness: 500, damping: 38 }}
            role={t.kind === "error" ? "alert" : "status"}
            className="pointer-events-auto flex items-start gap-3 rounded-md border border-border bg-raised px-3.5 py-3"
          >
            <div className="mt-px shrink-0">{ICONS[t.kind]}</div>
            {t.action ? (
              <button
                type="button"
                onClick={() => {
                  t.action?.();
                  dismiss(t.id);
                }}
                className="min-w-0 flex-1 text-left text-[13px] leading-snug"
              >
                {t.title && <span className="block truncate font-semibold">{t.title}</span>}
                <span className="line-clamp-2 break-words text-muted">{t.message}</span>
              </button>
            ) : (
              <p className="selectable min-w-0 flex-1 text-[13px] leading-snug break-words">
                {t.title && <span className="block truncate font-semibold">{t.title}</span>}
                {t.message}
              </p>
            )}
            <button
              type="button"
              aria-label="Dismiss"
              onClick={() => dismiss(t.id)}
              className="shrink-0 rounded-sm text-faint hover:text-text"
            >
              <X size={16} />
            </button>
          </motion.div>
        ))}
      </AnimatePresence>
    </div>
  );
}
