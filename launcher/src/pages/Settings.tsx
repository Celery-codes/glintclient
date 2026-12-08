import { openUrl } from "@tauri-apps/plugin-opener";
import { ExternalLink, FolderOpen, RefreshCw } from "lucide-react";
import { useEffect, useState, type ReactNode } from "react";
import { useSearchParams } from "react-router-dom";
import { AppearanceSettings } from "../components/AppearanceSettings";
import { SoundSettings } from "../components/SoundSettings";
import {
  Button,
  Field,
  Input,
  Page,
  Select,
  SettingsSection as Section,
  SwitchRow,
} from "../components/ui";
import {
  ipc,
  toAppError,
  type SettingSource,
  type Settings as SettingsData,
  type WhilePlaying,
} from "../lib/ipc";
import { usePreferences } from "../stores/preferences";
import { useSystem } from "../stores/system";
import { toast } from "../stores/toasts";
import { useUpdates } from "../stores/updates";
import { cx } from "../lib/format";

const REVIEW_FORM = "https://aka.ms/mce-reviewappid";
const AZURE_PORTAL =
  "https://portal.azure.com/#view/Microsoft_AAD_RegisteredApps/ApplicationsListBlade";

function ExternalLinkButton({ href, children }: { href: string; children: ReactNode }) {
  return (
    <button
      type="button"
      onClick={() => void openUrl(href)}
      className="inline-flex items-center gap-1 text-accent hover:text-accent-hover hover:underline"
    >
      {children}
      <ExternalLink size={12} />
    </button>
  );
}

/** Explains a value that is in effect but doesn't come from this form. */
function sourceNote(source: SettingSource | null, envVar: string): string | null {
  if (source === "env") return `Currently overridden by the ${envVar} environment variable.`;
  if (source === "builtin") return "Leave empty to use the ID built into this copy of Glint.";
  return null;
}

const WHILE_PLAYING: { value: WhilePlaying; label: string; hint: string }[] = [
  {
    value: "keep_visible",
    label: "Keep visible",
    hint: "Glint stays where it is while you play.",
  },
  {
    value: "hide",
    label: "Hide while playing",
    hint: "Glint's window goes away when the game starts and comes back when it exits.",
  },
  {
    value: "close",
    label: "Close completely",
    hint: "Glint quits once the game has started. It can't show the game's log or tell you about a crash.",
  },
];

/** How Glint behaves around the game. These take effect as they are changed. */
function Behavior() {
  const preferences = usePreferences((s) => s.preferences);
  const change = usePreferences((s) => s.change);
  const closes = preferences.while_playing === "close";
  const discord = useSystem((s) => s.info?.discord_available ?? false);
  // Kept in a file the game shares, since the setup's first page has this switch too.
  const [setup, setSetup] = useState<boolean | null>(null);
  useEffect(() => {
    ipc
      .setupNewInstances()
      .then(setSetup)
      .catch(() => setSetup(true));
  }, []);
  const changeSetup = (wanted: boolean) => {
    setSetup(wanted);
    ipc.setSetupNewInstances(wanted).catch((e) => {
      setSetup(!wanted);
      toast.error(toAppError(e).message);
    });
  };
  return (
    <>
      <Section title="Game">
        <Field
          label="While playing"
          hint={WHILE_PLAYING.find((o) => o.value === preferences.while_playing)?.hint}
        >
          {(id) => (
            <Select
              id={id}
              className="max-w-60"
              value={preferences.while_playing}
              onChange={(e) => change({ while_playing: e.target.value as WhilePlaying })}
            >
              {WHILE_PLAYING.map((o) => (
                <option key={o.value} value={o.value}>
                  {o.label}
                </option>
              ))}
            </Select>
          )}
        </Field>
        <SwitchRow
          label="Open game log on launch"
          hint={
            closes
              ? "Not available while Glint closes when the game starts."
              : "Goes to the instance's log when you launch it."
          }
          checked={preferences.open_log_on_launch && !closes}
          disabled={closes}
          onChange={(open_log_on_launch) => change({ open_log_on_launch })}
        />
        <SwitchRow
          label="Set up new instances in game"
          hint="The first time a new instance starts, it opens on Glint's setup: a quick pick of how you play, or every mod with a preview and its settings. Needs the Glint mod in the instance."
          checked={setup ?? true}
          disabled={setup === null}
          onChange={changeSetup}
        />
      </Section>

      <Section title="Discord">
        <SwitchRow
          label="Show Glint on Discord"
          hint={
            !discord
              ? "This copy of Glint was built without a Discord application, so there is nothing to show."
              : closes
                ? "Shows that Glint is open. What you are playing can't be shown while Glint closes when the game starts."
                : "Shows that Glint is open, and while you play, the instance and Minecraft version. Never the server or world."
          }
          checked={preferences.discord_presence && discord}
          disabled={!discord}
          onChange={(discord_presence) => change({ discord_presence })}
        />
      </Section>

      <Section title="Window">
        <SwitchRow
          label="Run in background"
          hint={
            preferences.run_in_background && !preferences.show_tray_icon
              ? "Closing the window keeps Glint running. With no tray icon, start Glint again to bring the window back."
              : "Closing the window keeps Glint running instead of quitting it."
          }
          checked={preferences.run_in_background}
          onChange={(run_in_background) => change({ run_in_background })}
        />
        <SwitchRow
          label="Show tray icon"
          hint="An icon by the clock that opens Glint, with a menu to quit it."
          checked={preferences.show_tray_icon}
          onChange={(show_tray_icon) => change({ show_tray_icon })}
        />
      </Section>
    </>
  );
}

const TABS = [
  { id: "general", label: "General" },
  { id: "appearance", label: "Appearance" },
  { id: "sound", label: "Sound" },
] as const;

export function Settings() {
  // The tab lives in the URL so other pages can link straight to one.
  const [params, setParams] = useSearchParams();
  const tab = TABS.find((t) => t.id === params.get("tab"))?.id ?? "general";
  const info = useSystem((s) => s.info);
  const checkingUpdates = useUpdates((s) => s.checking);
  const checkUpdates = useUpdates((s) => s.check);
  const [saved, setSaved] = useState<SettingsData | null>(null);
  const [clientId, setClientId] = useState("");
  const [curseforgeKey, setCurseforgeKey] = useState("");
  const [downloads, setDownloads] = useState(16);
  const [saving, setSaving] = useState(false);

  const apply = (settings: SettingsData) => {
    setSaved(settings);
    setClientId(settings.azure_client_id ?? "");
    setCurseforgeKey(settings.curseforge_api_key ?? "");
    setDownloads(settings.max_concurrent_downloads);
  };

  useEffect(() => {
    ipc
      .getSettings()
      .then(apply)
      .catch((e) => toast.error(toAppError(e).message));
  }, []);

  if (!saved) return <Page title="Settings">{null}</Page>;

  const dirty =
    clientId.trim() !== (saved.azure_client_id ?? "") ||
    curseforgeKey.trim() !== (saved.curseforge_api_key ?? "") ||
    downloads !== saved.max_concurrent_downloads;

  const save = async () => {
    setSaving(true);
    try {
      apply(
        await ipc.saveSettings({
          azure_client_id: clientId.trim() || null,
          curseforge_api_key: curseforgeKey.trim() || null,
          max_concurrent_downloads: downloads,
        }),
      );
      toast.success("Settings saved");
    } catch (e) {
      toast.error(toAppError(e).message);
    } finally {
      setSaving(false);
    }
  };

  return (
    <Page
      title="Settings"
      actions={
        // Appearance and Sound have nothing to save: their changes apply as they are made.
        tab === "general" && (
          <Button variant="primary" disabled={!dirty || saving} onClick={() => void save()}>
            {saving ? "Saving…" : "Save changes"}
          </Button>
        )
      }
    >
      <div className="mb-6 flex gap-1 border-b border-border" role="tablist">
        {TABS.map((t) => (
          <button
            key={t.id}
            type="button"
            role="tab"
            aria-selected={tab === t.id}
            onClick={() => setParams(t.id === "general" ? {} : { tab: t.id }, { replace: true })}
            className={cx(
              "-mb-px border-b-2 px-3 pb-2.5 font-medium transition-colors",
              tab === t.id
                ? "border-accent text-text"
                : "border-transparent text-muted hover:text-text",
            )}
          >
            {t.label}
          </button>
        ))}
      </div>
      {tab === "appearance" ? (
        <AppearanceSettings />
      ) : tab === "sound" ? (
        <SoundSettings />
      ) : (
        <div className="max-w-xl">
          <Behavior />

          {!saved.azure_client_id_builtin && (
            <Section title="Microsoft sign-in">
              <Field
                label="Azure application (client) ID"
                hint={
                  sourceNote(saved.azure_client_id_source, "GLINT_AZURE_CLIENT_ID") ??
                  "Identifies Glint to Microsoft when you sign in. It isn't a secret."
                }
              >
                {(id) => (
                  <Input
                    id={id}
                    className="font-mono text-[13px]"
                    placeholder="00000000-0000-0000-0000-000000000000"
                    value={clientId}
                    onChange={(e) => setClientId(e.target.value)}
                  />
                )}
              </Field>
              <ol className="flex list-decimal flex-col gap-1.5 pl-5 text-small leading-snug text-muted">
                <li>
                  Register an app in the{" "}
                  <ExternalLinkButton href={AZURE_PORTAL}>Azure portal</ExternalLinkButton> for{" "}
                  <span className="text-text">personal Microsoft accounts only</span>, with no
                  redirect URI.
                </li>
                <li>
                  Under Authentication, turn on{" "}
                  <span className="text-text">Allow public client flows</span>.
                </li>
                <li>Paste its Application (client) ID above.</li>
                <li>
                  Ask Mojang to approve the app with the{" "}
                  <ExternalLinkButton href={REVIEW_FORM}>review form</ExternalLinkButton>. Until
                  they do, sign-in stops at the last step.
                </li>
              </ol>
            </Section>
          )}

          {!saved.curseforge_api_key_builtin && (
            <Section title="CurseForge">
              <Field
                label="API key"
                hint={
                  sourceNote(saved.curseforge_api_key_source, "GLINT_CURSEFORGE_API_KEY") ??
                  "Needed to search and install mods from CurseForge. Modrinth needs no key."
                }
              >
                {(id) => (
                  <Input
                    id={id}
                    type="password"
                    className="font-mono text-[13px]"
                    value={curseforgeKey}
                    onChange={(e) => setCurseforgeKey(e.target.value)}
                  />
                )}
              </Field>
            </Section>
          )}

          <Section title="Downloads">
            <Field
              label="Simultaneous downloads"
              hint="Lower this if installs fail or stall on a slow or unreliable connection."
            >
              {(id) => (
                <Input
                  id={id}
                  type="number"
                  min={1}
                  max={64}
                  className="max-w-28"
                  value={downloads}
                  onChange={(e) => {
                    const n = Number.parseInt(e.target.value, 10);
                    setDownloads(Number.isNaN(n) ? 1 : Math.min(64, Math.max(1, n)));
                  }}
                />
              )}
            </Field>
          </Section>

          {info && (
            <Section title="About">
              <dl className="grid grid-cols-[auto_1fr] gap-x-6 gap-y-2 text-small">
                <dt className="text-muted">Version</dt>
                <dd className="selectable">Glint {info.launcher_version}</dd>
                <dt className="text-muted">Data folder</dt>
                <dd className="selectable min-w-0 break-all">{info.data_dir}</dd>
              </dl>
              <div className="flex gap-2">
                <Button
                  size="sm"
                  icon={<FolderOpen size={14} />}
                  onClick={() =>
                    void ipc.openDataFolder().catch((e) => toast.error(toAppError(e).message))
                  }
                >
                  Open data folder
                </Button>
                <Button
                  size="sm"
                  disabled={checkingUpdates}
                  icon={<RefreshCw size={14} className={cx(checkingUpdates && "animate-spin")} />}
                  onClick={() => void checkUpdates(true)}
                >
                  Check for updates
                </Button>
              </div>
            </Section>
          )}
        </div>
      )}
    </Page>
  );
}
