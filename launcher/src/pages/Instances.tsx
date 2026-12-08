import { Boxes, LayoutGrid, List, Plus } from "lucide-react";
import { useState } from "react";
import { InstanceCard, InstanceRow } from "../components/InstanceCard";
import { NewInstanceDialog } from "../components/NewInstanceDialog";
import { Button, EmptyState, Page } from "../components/ui";
import { useInstances } from "../stores/instances";

type View = "cards" | "list";
const VIEW_KEY = "glint.instances.view";

function savedView(): View {
  try {
    return localStorage.getItem(VIEW_KEY) === "list" ? "list" : "cards";
  } catch {
    return "cards";
  }
}

export function Instances() {
  const instances = useInstances((s) => s.instances);
  const loaded = useInstances((s) => s.loaded);
  const [creating, setCreating] = useState(false);
  const [view, setView] = useState<View>(savedView);

  const toggleView = () => {
    const next = view === "cards" ? "list" : "cards";
    setView(next);
    try {
      localStorage.setItem(VIEW_KEY, next);
    } catch {
      // Remembering the view is a convenience only.
    }
  };

  const newButton = (
    <Button variant="primary" icon={<Plus size={16} />} onClick={() => setCreating(true)}>
      New instance
    </Button>
  );

  const actions = instances.length > 0 && (
    <div className="flex items-center gap-2">
      <Button
        variant="secondary"
        icon={view === "cards" ? <List size={16} /> : <LayoutGrid size={16} />}
        onClick={toggleView}
        title={view === "cards" ? "Show as a list" : "Show as cards"}
      >
        {view === "cards" ? "List" : "Cards"}
      </Button>
      {newButton}
    </div>
  );

  return (
    <Page title="Instances" actions={actions}>
      {loaded && instances.length === 0 ? (
        <EmptyState
          icon={<Boxes size={36} strokeWidth={1.5} />}
          title="No instances yet"
          action={newButton}
        >
          Each instance has its own Minecraft version, mods, memory and Java settings.
        </EmptyState>
      ) : view === "list" ? (
        <div className="flex flex-col gap-2">
          {instances.map((instance) => (
            <InstanceRow key={instance.id} instance={instance} />
          ))}
        </div>
      ) : (
        <div className="grid grid-cols-[repeat(auto-fill,minmax(280px,1fr))] gap-3">
          {instances.map((instance) => (
            <InstanceCard key={instance.id} instance={instance} />
          ))}
        </div>
      )}
      {creating && <NewInstanceDialog onClose={() => setCreating(false)} />}
    </Page>
  );
}
