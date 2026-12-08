import { FolderOpen } from "lucide-react";
import { ipc, toAppError, type InstanceFolder } from "../lib/ipc";
import { toast } from "../stores/toasts";
import { Button } from "./ui";

/** Opens one of an instance's folders in the file manager. */
export function OpenFolderButton({ id, folder }: { id: string; folder: InstanceFolder }) {
  return (
    <Button
      variant="ghost"
      title="Open this folder in the file manager"
      onClick={() =>
        void ipc.openInstanceFolder(id, folder).catch((e) => toast.error(toAppError(e).message))
      }
      icon={<FolderOpen size={15} />}
    >
      Open folder
    </Button>
  );
}
