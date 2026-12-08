import { useNavigate } from "react-router-dom";
import { formatRelative } from "../lib/format";
import type { Instance } from "../lib/ipc";
import { useInstances } from "../stores/instances";
import { InstanceIconPicker } from "./InstanceIcon";
import { PlayButton, RunStatus } from "./PlayButton";

function useOpen(instance: Instance) {
  const navigate = useNavigate();
  const open = () => navigate(`/instances/${instance.id}`);
  return {
    role: "link",
    tabIndex: 0,
    onClick: open,
    onKeyDown: (e: React.KeyboardEvent) => {
      if (e.key === "Enter" && e.target === e.currentTarget) open();
    },
  } as const;
}

function Status({ instance }: { instance: Instance }) {
  const run = useInstances((s) => s.runs[instance.id]);
  if (run) return <RunStatus run={run} />;
  return (
    <span className="text-small text-faint">
      {instance.last_played ? `Played ${formatRelative(instance.last_played).toLowerCase()}` : "Never played"}
    </span>
  );
}

export function InstanceCard({ instance }: { instance: Instance }) {
  return (
    <div
      {...useOpen(instance)}
      className="flex cursor-pointer flex-col gap-4 rounded-lg border border-border bg-surface p-4 transition-colors hover:border-faint"
    >
      <div className="flex items-start gap-3">
        <InstanceIconPicker instance={instance} />
        <div className="min-w-0 flex-1">
          <div className="font-display truncate text-[15px]">{instance.name}</div>
          <div className="truncate text-small text-muted">
            Minecraft {instance.mc_version}, Fabric {instance.loader_version}
          </div>
        </div>
      </div>

      <div className="flex h-9 items-center justify-between gap-4">
        <div className="min-w-0 flex-1">
          <Status instance={instance} />
        </div>
        <PlayButton id={instance.id} size="sm" />
      </div>
    </div>
  );
}

/** The same instance as one line, for the list view. */
export function InstanceRow({ instance }: { instance: Instance }) {
  return (
    <div
      {...useOpen(instance)}
      className="flex cursor-pointer items-center gap-3 rounded-lg border border-border bg-surface px-3 py-2.5 transition-colors hover:border-faint"
    >
      <InstanceIconPicker instance={instance} size={34} />
      <div className="min-w-0 flex-[2]">
        <div className="font-display truncate text-[15px]">{instance.name}</div>
      </div>
      <div className="hidden min-w-0 flex-[2] truncate text-small text-muted md:block">
        Minecraft {instance.mc_version}, Fabric {instance.loader_version}
      </div>
      <div className="min-w-0 flex-[2] truncate">
        <Status instance={instance} />
      </div>
      <PlayButton id={instance.id} size="sm" />
    </div>
  );
}
