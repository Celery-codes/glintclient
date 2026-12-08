package dev.glintclient.features;

import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ChoiceSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.Setting;
import dev.glintclient.feature.Category;
import dev.glintclient.feature.Feature;
import dev.glintclient.ui.Icon;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.biome.Biome;

/**
 * The weather as you see and hear it: clear, rain, snow or a thunderstorm, whatever the
 * server's weather is.
 *
 * <p>The game works weather out from two numbers on the level, how much it is raining
 * and how much it is thundering. Glint leaves the level's numbers alone and changes the
 * answer when they are read ({@code LevelMixin}), except where the game asks "is it
 * raining" to decide something that matters (whether a trident can riptide, whether
 * fire goes out): those still get the real weather, so what you do keeps matching the
 * server. Nothing is sent to the server.
 */
public final class Weather extends Feature {
	/** One flash in about this many ticks during a forced thunderstorm, at full intensity. */
	private static final int FLASH_TICKS = 300;

	public enum Kind {
		CLEAR("Clear"),
		RAIN("Rain"),
		SNOW("Snow"),
		THUNDER("Thunderstorm");

		private final String label;

		Kind(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	private static Weather instance;

	private final ChoiceSetting<Kind> kind;
	private final FloatSetting intensity;
	private final BoolSetting snowAnywhere;
	private final BoolSetting visuals;
	private final BoolSetting sounds;

	private Kind plainKind = Kind.CLEAR;
	private float plainIntensity = 1f;
	private boolean snowEverywhere;
	private boolean visible = true;
	private boolean audible = true;
	/** Above zero while the game is asking about the weather for something that matters. */
	private int real;
	/** True while the game is working out rain sounds and splashes. */
	private boolean effects;

	public Weather() {
		super("weather", "Weather", "Choose the weather you see: clear, rain, snow or a storm. Only you see it.", Category.VISUAL, false);
		kind = setting(new ChoiceSetting<>("kind", "Weather", "", Kind.CLEAR));
		intensity = setting(new FloatSetting("intensity", "Intensity", "How heavy the rain, snow or storm is.", 100f, 10f, 100f, 5f, "%"));
		snowAnywhere = setting(new BoolSetting("snow-anywhere", "Snow in any biome", "Rain falls as snow everywhere, deserts included.", false));
		group("Show and hear");
		visuals = setting(new BoolSetting("visuals", "Weather visuals", "Falling rain and snow, the darker sky, splashes and lightning flashes.", true));
		sounds = setting(new BoolSetting("sounds", "Weather sounds", "Rain, and thunder in a storm you chose.", true));
		instance = this;
		readSettings();
	}

	/** The feature, for the hooks. Null before the mod is initialized. */
	public static Weather get() {
		return instance;
	}

	@Override
	public Icon icon() {
		return Icon.WEATHER;
	}

	@Override
	protected void settingChanged(Setting<?> setting) {
		readSettings();
	}

	private void readSettings() {
		plainKind = kind.get();
		plainIntensity = intensity.get() / 100f;
		snowEverywhere = snowAnywhere.get();
		visible = visuals.get();
		audible = sounds.get();
	}

	/** The game is about to ask about the weather for something that matters; {@link #endReal} must follow. */
	public void beginReal() {
		real++;
	}

	public void endReal() {
		real--;
	}

	/** The game is working out rain sounds and splashes, or has finished. */
	public void effects(boolean running) {
		effects = running;
	}

	private boolean overriding() {
		return real == 0 && isEnabled();
	}

	/** How much it is raining, 0 to 1, or -1 to leave the level's own answer. */
	public float rain() {
		if (!overriding()) {
			return -1f;
		}
		// Sounds are worked out from the rain too, so that part hears it even when it isn't shown.
		if (effects ? !audible && !visible : !visible) {
			return 0f;
		}
		return level(plainKind, plainIntensity, false);
	}

	/** How much it is thundering, 0 to 1, or -1 to leave the level's own answer. */
	public float thunder() {
		if (!overriding()) {
			return -1f;
		}
		return visible ? level(plainKind, plainIntensity, true) : 0f;
	}

	/** The rain or thunder level a choice of weather means. */
	public static float level(Kind kind, float intensity, boolean thunder) {
		return switch (kind) {
			case CLEAR -> 0f;
			case RAIN, SNOW -> thunder ? 0f : intensity;
			case THUNDER -> intensity;
		};
	}

	/** What falls at a place, given what the biome says. */
	public Biome.Precipitation precipitation(Biome.Precipitation biome) {
		return isEnabled() ? precipitation(plainKind, snowEverywhere, biome) : biome;
	}

	public static Biome.Precipitation precipitation(Kind kind, boolean snowEverywhere, Biome.Precipitation biome) {
		if (kind == Kind.CLEAR) {
			return biome;
		}
		if (kind == Kind.SNOW || snowEverywhere) {
			return Biome.Precipitation.SNOW;
		}
		// Chosen rain falls as rain everywhere; a storm keeps the snow of cold places.
		return kind == Kind.RAIN || biome == Biome.Precipitation.NONE ? Biome.Precipitation.RAIN : biome;
	}

	/** Whether rain sounds should be left out. */
	public boolean silent() {
		return !audible && isEnabled();
	}

	/** Whether rain splashes on the ground should be left out. */
	public boolean hidesSplashes() {
		return !visible && isEnabled();
	}

	@Override
	public void tick(Minecraft minecraft) {
		ClientLevel level = minecraft.level;
		LocalPlayer player = minecraft.player;
		if (plainKind != Kind.THUNDER || level == null || player == null || minecraft.isPaused() || !level.canHaveWeather()) {
			return;
		}
		// A storm the server isn't having has no lightning of its own: flash and rumble now and then.
		if (level.getRandom().nextInt(Math.round(FLASH_TICKS / plainIntensity)) != 0) {
			return;
		}
		if (visible) {
			level.setSkyFlashTime(2);
		}
		if (audible) {
			level.playLocalSound(player.getX(), player.getY() + 40, player.getZ(), SoundEvents.LIGHTNING_BOLT_THUNDER,
					SoundSource.WEATHER, 10000f, 0.8f + level.getRandom().nextFloat() * 0.2f, false);
		}
	}
}
