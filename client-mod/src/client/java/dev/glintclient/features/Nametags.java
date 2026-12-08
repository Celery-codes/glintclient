package dev.glintclient.features;

import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ColorSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.Setting;
import dev.glintclient.feature.Category;
import dev.glintclient.feature.Feature;
import dev.glintclient.ui.Icon;
import net.minecraft.client.Minecraft;

/**
 * How name tags look: the plate behind the name, a text shadow, the size, a fade with
 * distance and a distance limit, and your own name in third person.
 *
 * <p>Which names show is still the game's decision. Glint restyles a tag only where the
 * game has already decided to draw it, and can only take tags away (too far) or make
 * them fainter, with one exception: your own, which the game never draws.
 */
public final class Nametags extends Feature {
	/** Below this a tag is left out: the game draws almost-transparent text unreliably. */
	private static final float FAINTEST = 0.06f;

	private static Nametags instance;

	private final ColorSetting background;
	private final BoolSetting shadow;
	private final FloatSetting scale;
	private final BoolSetting own;
	private final BoolSetting fade;
	private final FloatSetting fadeStart;
	private final FloatSetting maxDistance;

	private int plainBackground;
	private boolean plainShadow;
	private float plainScale = 1f;
	private boolean plainOwn;
	private boolean fading;
	private float fadeFrom;
	private float limit;
	/** How see-through the tag being drawn right now is; 1 outside a tag. */
	private float alpha = 1f;
	private int styled;

	public Nametags() {
		super("nametags", "Nametags", "Restyle the name tags above players and mobs.", Category.VISUAL, false);
		group("Look");
		background = setting(new ColorSetting("background", "Background", "The plate behind the name. Drag the opacity bar down to remove it.",
				0x40000000, true));
		shadow = setting(new BoolSetting("shadow", "Text shadow", "", false));
		scale = setting(new FloatSetting("scale", "Scale", "", 1f, 0.5f, 2f, 0.1f, "x"));
		own = setting(new BoolSetting("own", "Show your own in third person", "", false));
		group("Distance");
		maxDistance = setting(new FloatSetting("max-distance", "Max distance", "Names further away are not drawn. The game stops at 64.",
				64f, 8f, 64f, 4f, " blocks"));
		fade = setting(new BoolSetting("fade", "Fade with distance", "Names get fainter as they near the max distance.", false));
		fadeStart = setting(new FloatSetting("fade-start", "Fade starts at", "", 16f, 0f, 60f, 4f, " blocks"));
		instance = this;
		readSettings();
	}

	/** The feature, for the hooks. Null before the mod is initialized. */
	public static Nametags get() {
		return instance;
	}

	@Override
	public Icon icon() {
		return Icon.NAMETAG;
	}

	@Override
	protected void settingChanged(Setting<?> setting) {
		readSettings();
	}

	private void readSettings() {
		plainBackground = background.get();
		plainShadow = shadow.get();
		plainScale = scale.get();
		plainOwn = own.get();
		fading = fade.get();
		limit = maxDistance.get();
		fadeFrom = Math.min(fadeStart.get(), limit - 1f);
	}

	/** How visible a tag is at a distance: 1 is fully, 0 is not drawn. */
	public static float visibility(float distance, float fadeFrom, float limit, boolean fading) {
		if (distance > limit) {
			return 0f;
		}
		if (!fading || distance <= fadeFrom) {
			return 1f;
		}
		return Math.clamp((limit - distance) / (limit - fadeFrom), 0f, 1f);
	}

	/**
	 * An entity's name is about to be drawn. False means leave it out; otherwise
	 * {@link #end} must follow once it has been submitted.
	 */
	public boolean begin(double distanceSq) {
		if (!isEnabled()) {
			return true;
		}
		float visible = visibility((float) Math.sqrt(distanceSq), fadeFrom, limit, fading);
		if (visible < FAINTEST) {
			return false;
		}
		alpha = visible;
		return true;
	}

	public void end() {
		alpha = 1f;
	}

	/** Whether your own name should be drawn: only ever in third person. */
	public boolean showsOwn(Minecraft minecraft) {
		return plainOwn && isEnabled() && !minecraft.options.getCameraType().isFirstPerson();
	}

	public float scale() {
		return isEnabled() ? plainScale : 1f;
	}

	/** The plate's color, given the game's. */
	public int background(int vanilla) {
		if (!isEnabled()) {
			return vanilla;
		}
		styled++;
		return faded(plainBackground);
	}

	/** The text's color, given the game's. */
	public int text(int vanilla) {
		return isEnabled() ? faded(vanilla) : vanilla;
	}

	public boolean shadow(boolean vanilla) {
		return isEnabled() ? plainShadow : vanilla;
	}

	private int faded(int argb) {
		return alpha >= 1f ? argb : argb & 0x00FFFFFF | Math.round((argb >>> 24) * alpha) << 24;
	}

	/** How many tags have been restyled, for tests. */
	public int styledTags() {
		return styled;
	}
}
