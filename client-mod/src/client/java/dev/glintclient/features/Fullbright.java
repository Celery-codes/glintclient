package dev.glintclient.features;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.config.ChoiceSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.KeySetting;
import dev.glintclient.config.Setting;
import dev.glintclient.feature.Category;
import dev.glintclient.feature.Feature;
import dev.glintclient.ui.Icon;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.LightmapRenderState;
import net.minecraft.network.chat.Component;

/**
 * Dark places drawn bright, by changing what goes into the game's light texture. Two ways:
 * as the night vision effect does it, without the player having the effect (so no icon
 * and no flicker as it ends), or by brightness ("gamma") turned up past the game's own
 * limit. The darkness effect still darkens, as it does through real night vision.
 */
public final class Fullbright extends Feature {
	public enum Mode {
		NIGHT_VISION("Night vision"),
		GAMMA("Gamma");

		private final String label;

		Mode(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	private static Fullbright instance;

	private final ChoiceSetting<Mode> mode = setting(new ChoiceSetting<>(
			"mode", "Mode", "Night vision lights everything evenly. Gamma keeps some shading between lit and dark places.", Mode.NIGHT_VISION));
	private final FloatSetting gamma = setting(new FloatSetting(
			"gamma", "Gamma level", "The game's own brightness slider stops at 1. Used in Gamma mode.", 10f, 1f, 15f, 0.5f, "x"));
	private final KeySetting toggleKey = setting(new KeySetting(
			"toggle-key", "On/off key", "Switches fullbright on and off.", KeySetting.NONE));
	private final KeySetting modeKey = setting(new KeySetting(
			"mode-key", "Mode key", "Switches between night vision and gamma.", KeySetting.NONE));

	private KeyMapping toggleMapping;
	private KeyMapping modeMapping;
	/** Set when something changed, so the game redraws its light texture without waiting for the next tick. */
	private boolean dirty;

	public Fullbright() {
		super("fullbright", "Fullbright", "See in the dark without torches.", Category.VISUAL, false);
		instance = this;
		enabled.onChange(() -> {
			dirty = true;
			changed();
		});
	}

	public static Fullbright get() {
		return instance;
	}

	@Override
	public Icon icon() {
		return Icon.BRIGHT;
	}

	public KeySetting toggleKey() {
		return toggleKey;
	}

	public KeySetting modeKey() {
		return modeKey;
	}

	public Mode mode() {
		return mode.get();
	}

	/** Tie the key settings to the game's key bindings, which are also listed in Controls. */
	public void bind(KeyMapping toggle, KeyMapping switchMode) {
		this.toggleMapping = toggle;
		this.modeMapping = switchMode;
	}

	/** Take the bindings' current keys, in case they were changed in Controls. */
	public void pull() {
		if (toggleMapping != null) {
			toggleKey.adoptMain(toggleMapping.saveString());
		}
		if (modeMapping != null) {
			modeKey.adoptMain(modeMapping.saveString());
		}
	}

	@Override
	protected void settingChanged(Setting<?> setting) {
		dirty = true;
		if (setting == toggleKey) {
			push(toggleKey, toggleMapping);
		} else if (setting == modeKey) {
			push(modeKey, modeMapping);
		}
	}

	private void push(KeySetting key, KeyMapping mapping) {
		if (mapping == null || mapping.saveString().equals(key.main())) {
			return;
		}
		try {
			mapping.setKey(InputConstants.getKey(key.main()));
		} catch (RuntimeException e) {
			// Not a key name the game knows: leave the binding as it was.
			pull();
			return;
		}
		KeyMapping.resetMapping();
		Minecraft.getInstance().options.save();
	}

	/** The on/off key was pressed. */
	public void toggle(Minecraft minecraft) {
		enabled.toggle();
		say(minecraft, isEnabled() ? "Fullbright: " + mode.get() : "Fullbright off");
	}

	/** The mode key was pressed: the other mode, switching fullbright on if it was off. */
	public void switchMode(Minecraft minecraft) {
		if (isEnabled()) {
			mode.cycle(1);
		} else {
			enabled.set(true);
		}
		say(minecraft, "Fullbright: " + mode.get());
	}

	private static void say(Minecraft minecraft, String text) {
		if (minecraft.player != null) {
			minecraft.gui.hud.setOverlayMessage(Component.literal(text), false);
		}
	}

	/** Whether the light texture should be redrawn now. Asking uses the answer up. */
	public boolean takeDirty() {
		boolean was = dirty;
		dirty = false;
		return was;
	}

	/** The brightness the light texture is drawn with in Gamma mode, less what the darkness effect takes off. */
	public static float brightness(float level, float darkness) {
		return Math.max(0f, level - darkness);
	}

	/**
	 * Change what the game worked out for its light texture.
	 *
	 * @param darkness how much the darkness effect takes off the brightness right now
	 */
	public void apply(LightmapRenderState state, float darkness) {
		if (!isEnabled()) {
			return;
		}
		if (mode.get() == Mode.NIGHT_VISION) {
			state.nightVisionEffectIntensity = 1f;
		} else {
			state.brightness = brightness(gamma.get(), darkness);
		}
	}
}
