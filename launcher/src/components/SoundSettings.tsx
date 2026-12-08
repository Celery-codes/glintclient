import { Play } from "lucide-react";
import { DEFAULT_SOUND } from "../lib/ipc";
import { playEffect } from "../lib/sound";
import { usePreferences } from "../stores/preferences";
import { SliderRow } from "./AppearanceSettings";
import { Button, SettingsSection, SwitchRow } from "./ui";

const percent = (v: number) => (v === 0 ? "Off" : `${v}%`);

/** The launcher's own sound: how loud, and which parts of it. Changes are heard at once. */
export function SoundSettings() {
  const sound = usePreferences((s) => s.preferences.sound);
  const change = usePreferences((s) => s.changeSound);
  const isDefault = JSON.stringify(sound) === JSON.stringify(DEFAULT_SOUND);

  return (
    <div className="max-w-2xl">
      <SettingsSection title="Volume">
        <SliderRow
          label="Master"
          value={sound.master}
          describe={(v) => (sound.muted ? "Muted" : percent(v))}
          onChange={(master) => change({ master })}
        />
        <SwitchRow
          label="Mute"
          hint="Silences the launcher and keeps the volumes as they are. The speaker button at the top of the window does the same."
          checked={sound.muted}
          onChange={(muted) => {
            change({ muted });
            // Coming back on is confirmed by ear; the click itself was still muted.
            if (!muted) playEffect("toggle_off");
          }}
        />
      </SettingsSection>

      <SettingsSection title="Ambient music">
        <SwitchRow
          label="Play music"
          hint="A quiet track behind the launcher. It fades out while a game is running and whenever the window is minimized or not in front, and comes back afterwards."
          checked={sound.ambient}
          onChange={(ambient) => change({ ambient })}
        />
        {sound.ambient && (
          <SliderRow
            label="Music volume"
            value={sound.ambient_volume}
            describe={percent}
            onChange={(ambient_volume) => change({ ambient_volume })}
          />
        )}
      </SettingsSection>

      <SettingsSection title="Sound effects">
        <SwitchRow
          label="Play sound effects"
          hint="Short sounds for buttons, switches, tabs, launching, finished installs and messages."
          checked={sound.effects}
          onChange={(effects) => {
            change({ effects });
            if (effects) playEffect("toggle_on");
          }}
        />
        {sound.effects && (
          <>
            <SliderRow
              label="Effects volume"
              value={sound.effects_volume}
              describe={percent}
              onChange={(effects_volume) => change({ effects_volume })}
            />
            <div>
              <Button
                size="sm"
                icon={<Play size={13} fill="currentColor" />}
                // Its own click would only get in the way of what is being tried out.
                data-sound="none"
                onClick={() => playEffect("complete")}
              >
                Try it
              </Button>
            </div>
          </>
        )}
      </SettingsSection>

      <div className="pt-6">
        <Button size="sm" variant="ghost" disabled={isDefault} onClick={() => change(DEFAULT_SOUND)}>
          Reset sound
        </Button>
      </div>
    </div>
  );
}
