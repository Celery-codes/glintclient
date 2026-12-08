import { Play, Square } from "lucide-react";
import { AnimatePresence, motion } from "motion/react";
import { cx, stageLabel } from "../lib/format";
import { useInstances } from "../stores/instances";

/**
 * Home's launch button. It is one control that changes with what the instance is
 * doing: Launch, then a progress bar that fills while the game installs, then Stop
 * while it runs. Its width animates between those states.
 */
export function LaunchButton({ id }: { id: string }) {
  const run = useInstances((s) => s.runs[id]);
  const { play, stop } = useInstances.getState();

  const preparing = run?.state === "preparing";
  const running = run?.state === "running";
  const progress = preparing ? run.progress : null;
  const fraction = progress && progress.total > 0 ? progress.done / progress.total : null;

  let label: string;
  let detail: string | null = null;
  if (running) {
    label = "Stop";
  } else if (preparing) {
    label = progress ? stageLabel(progress.stage) : "Getting ready";
    detail = progress && progress.total > 1 ? `${progress.done} / ${progress.total}` : null;
  } else {
    label = "Launch";
  }
  const state = running ? "running" : preparing ? "preparing" : "idle";

  return (
    <motion.button
      type="button"
      layout
      onClick={() => (run ? stop(id) : play(id))}
      data-sound={run ? undefined : "launch"}
      title={preparing ? "Cancel" : undefined}
      whileTap={{ scale: 0.97 }}
      transition={{ layout: { type: "spring", stiffness: 420, damping: 34 } }}
      className={cx(
        "relative flex h-[60px] min-w-[210px] items-center justify-center gap-3 overflow-hidden rounded-md px-9",
        "font-display text-[21px] transition-colors duration-200",
        state === "idle" && "bg-accent text-on-accent hover:bg-accent-hover",
        state === "preparing" && "bg-raised text-text",
        state === "running" && "bg-bg/80 text-text ring-1 ring-border backdrop-blur hover:bg-raised",
      )}
    >
      {preparing && (
        <span className="absolute inset-0" aria-hidden>
          {fraction === null ? (
            <span className="launch-sheen absolute inset-y-0 w-2/5 bg-accent/25" />
          ) : (
            <span
              className="absolute inset-y-0 left-0 bg-accent/30 transition-[width] duration-200"
              style={{ width: `${Math.round(fraction * 100)}%` }}
            />
          )}
        </span>
      )}
      {/* The label swaps with a short cross-slide so the change of state is seen. */}
      <AnimatePresence mode="popLayout" initial={false}>
        <motion.span
          key={state === "preparing" ? `preparing-${label}` : state}
          layout="position"
          initial={{ opacity: 0, y: 10 }}
          animate={{ opacity: 1, y: 0 }}
          exit={{ opacity: 0, y: -10 }}
          transition={{ duration: 0.16 }}
          className="relative flex items-center gap-3 whitespace-nowrap"
        >
          {state === "idle" && <Play size={20} fill="currentColor" strokeWidth={0} />}
          {state === "running" && <Square size={15} fill="currentColor" strokeWidth={0} />}
          {label}
          {detail && <span className="text-small font-normal tabular-nums text-muted">{detail}</span>}
        </motion.span>
      </AnimatePresence>
    </motion.button>
  );
}
