package dev.glintclient.features;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ChoiceSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.KeySetting;
import dev.glintclient.config.Setting;
import dev.glintclient.config.TextSetting;
import dev.glintclient.feature.Category;
import dev.glintclient.hud.HudPosition;
import dev.glintclient.hud.HudPosition.AnchorX;
import dev.glintclient.hud.HudPosition.AnchorY;
import dev.glintclient.hud.TextHudElement;
import dev.glintclient.ui.Icon;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;

/**
 * Toggle sprint and toggle sneak, a line on the HUD saying which is on, and a faster
 * creative flight while sprinting.
 *
 * <p>The game already has a toggle or hold choice for both keys (Controls), so the modes
 * here are those same options, shown on Glint's page: a change in either place is a
 * change in both. What Glint adds is a key for each that switches it between toggle and
 * hold while playing (real key bindings, unbound until chosen, also listed in Controls),
 * the HUD line, a sprint toggle that is always kept (or always dropped) through a
 * respawn, and the flight boost. Sprinting and sneaking stay on the game's own keys.
 */
public final class SprintSneak extends TextHudElement {
	public enum Mode {
		TOGGLE("Toggle"),
		HOLD("Hold");

		private final String label;

		Mode(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	/** What the HUD line can say, most important first. */
	public enum State {
		FLY_BOOST("fly-boost", "Flying with the boost", "[Flying (Boost)]"),
		FLYING("flying", "Flying", "[Flying]"),
		SNEAK_TOGGLED("sneak-toggled", "Sneak toggled on", "[Sneaking (Toggled)]"),
		SNEAK_HELD("sneak-held", "Sneak key held", "[Sneaking (Key Held)]"),
		SPRINT_TOGGLED("sprint-toggled", "Sprint toggled on", "[Sprinting (Toggled)]"),
		SPRINT_HELD("sprint-held", "Sprint key held", "[Sprinting (Key Held)]"),
		SPRINT_VANILLA("sprint-vanilla", "Sprinting without the key", "[Sprinting (Vanilla)]"),
		NONE("", "", "");

		final String id;
		final String label;
		final String text;

		State(String id, String label, String text) {
			this.id = id;
			this.label = label;
			this.text = text;
		}
	}

	private static final State[] STATES = State.values();
	private static SprintSneak instance;

	private final ChoiceSetting<Mode> sprintMode;
	private final KeySetting sprintKey;
	private final BoolSetting keepSprint;
	private final ChoiceSetting<Mode> sneakMode;
	private final KeySetting sneakKey;
	private final BoolSetting flyBoost;
	private final FloatSetting flyMultiplier;
	private final BoolSetting indicator;
	private final TextSetting[] texts = new TextSetting[STATES.length - 1];

	private final RespawnKeep respawn = new RespawnKeep();
	/** The game's options, once the game has them; null in unit tests and before the first tick. */
	private Options options;
	private KeyMapping sprintSwitch;
	private KeyMapping sneakSwitch;
	private boolean showing;
	private String shown = "";

	public SprintSneak() {
		super("sprint", "Sprint & sneak", "Toggle sprint and sneak, with a line on the HUD saying which is on.",
				Category.QOL, false, new HudPosition(AnchorX.RIGHT, AnchorY.BOTTOM, 4, 4, 1f), 1);
		group("Sprint");
		sprintMode = setting(new ChoiceSetting<>("sprint-mode", "Sprint key", "Press once to keep sprinting, or hold. The game's own option.", Mode.HOLD));
		sprintKey = setting(new KeySetting("sprint-key", "Switch key", "Switches the sprint key between toggle and hold.", KeySetting.NONE));
		keepSprint = setting(new BoolSetting("keep-sprint", "Keep after respawn", "A toggled sprint stays on when you die and respawn. Off, it is dropped.", true));
		group("Sneak");
		sneakMode = setting(new ChoiceSetting<>("sneak-mode", "Sneak key", "Press once to keep sneaking, or hold. The game's own option.", Mode.HOLD));
		sneakKey = setting(new KeySetting("sneak-key", "Switch key", "Switches the sneak key between toggle and hold.", KeySetting.NONE));
		group("Creative flight");
		flyBoost = setting(new BoolSetting("fly-boost", "Fly faster while sprinting", "In creative and spectator. A server may pull you back.", false));
		flyMultiplier = setting(new FloatSetting("fly-multiplier", "Boost", "Times the usual sprint-flying speed.", 2f, 1.25f, 5f, 0.25f, "x"));
		group("HUD line");
		indicator = setting(new BoolSetting("indicator", "Show on the HUD", "Move it in the HUD editor.", true));
		for (int i = 0; i < texts.length; i++) {
			State state = STATES[i];
			texts[i] = setting(new TextSetting(state.id + "-text", state.label, i == 0 ? "Leave a text empty to show nothing for it." : "", state.text));
		}
		sprintMode.notPersisted();
		sneakMode.notPersisted();
		instance = this;
	}

	/** The feature, for the hooks. Null before the mod is initialized. */
	public static SprintSneak get() {
		return instance;
	}

	@Override
	public Icon icon() {
		return Icon.SPRINT;
	}

	// ------------------------------------------------- the game's options

	/** The key that switches sprint, or sneak, between toggle and hold. */
	public KeySetting switchKey(boolean sprint) {
		return sprint ? sprintKey : sneakKey;
	}

	/** Tie the two switch-key settings to their key bindings, which are also listed in Controls. */
	public void bind(KeyMapping sprintModeKey, KeyMapping sneakModeKey) {
		this.sprintSwitch = sprintModeKey;
		this.sneakSwitch = sneakModeKey;
	}

	/** The switch key was pressed: sprint (or sneak) goes from toggle to hold or back. */
	public void switchMode(Minecraft minecraft, boolean sprint) {
		pull(minecraft);
		if (options == null) {
			return;
		}
		ChoiceSetting<Mode> mode = sprint ? sprintMode : sneakMode;
		mode.cycle(1);
		minecraft.gui.hud.setOverlayMessage(
				net.minecraft.network.chat.Component.literal((sprint ? "Sprint: " : "Sneak: ") + mode.get()), false);
	}

	/** Take the modes and keys from the game, in case they were changed in Controls. */
	public void pull(Minecraft minecraft) {
		options = minecraft.options;
		if (options == null) {
			return;
		}
		if (sprintSwitch != null) {
			sprintKey.adoptMain(sprintSwitch.saveString());
			sneakKey.adoptMain(sneakSwitch.saveString());
		}
		sprintMode.set(options.toggleSprint().get() ? Mode.TOGGLE : Mode.HOLD);
		sneakMode.set(options.toggleCrouch().get() ? Mode.TOGGLE : Mode.HOLD);
	}

	@Override
	protected void settingChanged(Setting<?> setting) {
		if (options == null) {
			return;
		}
		if (setting == sprintMode) {
			pushMode(options.toggleSprint(), sprintMode, options.keySprint);
		} else if (setting == sneakMode) {
			pushMode(options.toggleCrouch(), sneakMode, options.keyShift);
		} else if (setting == sprintKey && sprintSwitch != null) {
			pushKey(sprintKey, sprintSwitch);
		} else if (setting == sneakKey && sneakSwitch != null) {
			pushKey(sneakKey, sneakSwitch);
		}
	}

	private void pushMode(OptionInstance<Boolean> option, ChoiceSetting<Mode> mode, KeyMapping mapping) {
		boolean toggle = mode.get() == Mode.TOGGLE;
		if (option.get() == toggle) {
			return;
		}
		// Let go first, in the old mode: a key left toggled on would otherwise stay down
		// in hold mode until it is next pressed.
		if (mapping.isDown()) {
			mapping.setDown(option.get());
		}
		option.set(toggle);
		options.save();
	}

	private void pushKey(KeySetting key, KeyMapping mapping) {
		if (mapping.saveString().equals(key.main())) {
			return;
		}
		try {
			mapping.setKey(InputConstants.getKey(key.main()));
		} catch (RuntimeException e) {
			// Not a key name the game knows: leave the binding as it was.
			key.adoptMain(mapping.saveString());
			return;
		}
		KeyMapping.resetMapping();
		options.save();
	}

	// ------------------------------------------------------------ the tick

	@Override
	public void tick(Minecraft minecraft) {
		pull(minecraft);
		LocalPlayer player = minecraft.player;
		if (player == null || options == null) {
			respawn.forget();
			return;
		}
		boolean toggleMode = options.toggleSprint().get();
		boolean press = respawn.step(player.isDeadOrDying(), minecraft.gui.screen() != null,
				toggleMode && options.keySprint.isDown(), keepSprint.get());
		if (press && toggleMode) {
			// In toggle mode a press flips the key: back on, or off, whichever is wanted.
			options.keySprint.setDown(true);
		}
	}

	/**
	 * Remembers whether sprint was toggled on when the player died, and says when to flip
	 * the key so that it ends up kept or dropped, as the setting asks. What the game does
	 * by itself depends on how the player respawns: through the death screen the toggle
	 * comes back when the screen closes, and with immediate respawn it is dropped. The
	 * game lets every key go while a screen is open, so the state is only read with no
	 * screen open, and only corrected once the death screen has gone.
	 */
	public static final class RespawnKeep {
		private boolean toggled;
		private boolean dead;
		private boolean pending;

		void forget() {
			toggled = false;
			dead = false;
			pending = false;
		}

		/** Once a tick. Returns true on the tick the sprint key should be flipped. */
		public boolean step(boolean playerDead, boolean screenOpen, boolean sprintToggled, boolean keep) {
			if (playerDead) {
				if (!dead) {
					dead = true;
					pending = toggled;
				}
				return false;
			}
			if (dead) {
				if (screenOpen) {
					return false;
				}
				dead = false;
				boolean press = pending && keep != sprintToggled;
				pending = false;
				toggled = sprintToggled != press;
				return press;
			}
			if (!screenOpen) {
				toggled = sprintToggled;
			}
			return false;
		}
	}

	// ---------------------------------------------------------- flight boost

	/** What to multiply this player's flying speed by: 1 unless the boost applies right now. */
	public float flyFactor(Player player) {
		return isEnabled() && flyBoost.get() && boosts(player.getAbilities().flying, player.isPassenger(), player.isSprinting(),
				player.isCreative() || player.isSpectator()) ? flyMultiplier.get() : 1f;
	}

	static boolean boosts(boolean flying, boolean riding, boolean sprinting, boolean creative) {
		return flying && !riding && sprinting && creative;
	}

	// ------------------------------------------------------------- the HUD

	/** Which line describes the player now. */
	public static State state(boolean flying, boolean boosted, boolean sneakDown, boolean sneakToggle, boolean sprintDown,
			boolean sprintToggle, boolean sprinting) {
		if (flying) {
			return boosted ? State.FLY_BOOST : State.FLYING;
		}
		if (sneakDown) {
			return sneakToggle ? State.SNEAK_TOGGLED : State.SNEAK_HELD;
		}
		if (sprintDown) {
			return sprintToggle ? State.SPRINT_TOGGLED : State.SPRINT_HELD;
		}
		return sprinting ? State.SPRINT_VANILLA : State.NONE;
	}

	/** The line for a state, empty for none. The same String until the setting changes. */
	public String text(State state) {
		return state == State.NONE ? "" : texts[state.ordinal()].get();
	}

	@Override
	protected void update(Minecraft minecraft) {
		State state = State.NONE;
		if (indicator.get()) {
			LocalPlayer player = minecraft.player;
			Options game = minecraft.options;
			if (player != null) {
				state = state(player.getAbilities().flying, flyFactor(player) != 1f,
						game.keyShift.isDown(), game.toggleCrouch().get(),
						game.keySprint.isDown(), game.toggleSprint().get(), player.isSprinting());
			}
			// Something to drag about in the HUD editor.
			if (state == State.NONE && (player == null || dev.glintclient.hud.HudManager.showingOff(minecraft))) {
				state = State.SPRINT_TOGGLED;
			}
		}
		String text = text(state);
		shown = text;
		showing = !text.isEmpty();
		if (showing) {
			setLineCount(1);
			setLine(0, text);
		} else {
			setLineCount(0);
		}
	}

	/** The line on the HUD right now, empty for none. */
	public String line() {
		// Switched off it isn't drawn, whatever it last had to say (a sample, in the setup's preview).
		return isEnabled() && showing ? shown : "";
	}

	@Override
	protected void draw(GuiGraphicsExtractor graphics, Font font) {
		// Nothing at all, not even the backdrop, when there is nothing to say.
		if (showing) {
			super.draw(graphics, font);
		}
	}
}
