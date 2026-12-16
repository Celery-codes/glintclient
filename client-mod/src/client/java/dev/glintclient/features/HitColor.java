package dev.glintclient.features;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ColorSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.Setting;
import dev.glintclient.feature.Category;
import dev.glintclient.feature.Feature;
import dev.glintclient.ui.Icon;
import dev.glintclient.ui.PixelTexture;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

/**
 * The color living things flash when hurt: any color and strength, one for players
 * and one for everything else, optionally fading out, or no flash at all.
 *
 * <p>The game tints a hurt entity by pointing it at a row of a 16 by 16 "overlay"
 * texture that is solid red. Glint keeps a copy of that texture with its colors in rows
 * the game leaves unused, has the game draw with it, and points hurt entities there, so the tint costs what the game's
 * does: no extra drawing, and it works with any renderer that draws entities the game's
 * way (Sodium included). The texture is rewritten only when a setting changes.
 */
public final class HitColor extends Feature {
	/** Columns of the overlay texture, which Glint uses as steps of a fade. */
	public static final int STEPS = 16;
	/** The rows Glint's colors go in. The game only ever uses row 3 of the red half. */
	static final int MOB_ROW = 0;
	static final int PLAYER_ROW = 1;
	/** What the game fills the red half with: red at 30%. */
	private static final int VANILLA_RED = 0xB2FF0000;

	private static HitColor instance;

	private final BoolSetting show = setting(new BoolSetting("show", "Show the damage tint",
			"Turn off to have nothing flash when hurt.", true));
	private final ColorSetting mobColor;
	private final ColorSetting playerColor;
	private final BoolSetting fade;
	private final FloatSetting duration;

	private boolean shown = true;
	private boolean fading;
	private float durationTicks = 10f;
	/** The overlay texture doesn't match the settings yet. Starts true so the first frame writes it. */
	private boolean stale = true;
	/** Whether things are drawn with Glint's copy of the texture. */
	private boolean rowTaken;
	/** Glint's copy of the overlay texture, made the first time this is on. */
	private PixelTexture texture;

	public HitColor() {
		super("hit-color", "Hit color", "Choose the color players and mobs flash when they are hurt.", Category.PVP, false);
		group("Colors");
		mobColor = setting(new ColorSetting("mob-color", "Mobs", "The opacity bar sets how strong the tint is.", 0x4DFF0000, true));
		playerColor = setting(new ColorSetting("player-color", "Players", "", 0x4DFF0000, true));
		group("Timing");
		fade = setting(new BoolSetting("fade", "Fade out", "The tint fades away instead of switching off.", false));
		duration = setting(new FloatSetting("duration", "Duration", "How long the tint lasts after a hit.", 0.5f, 0.1f, 0.5f, 0.05f, "s"));
		instance = this;
		readSettings();
	}

	/** The feature, for the renderer hooks. Null before the mod is initialized. */
	public static HitColor get() {
		return instance;
	}

	@Override
	public Icon icon() {
		return Icon.HIT;
	}

	@Override
	protected void settingChanged(Setting<?> setting) {
		readSettings();
		stale = true;
	}

	private void readSettings() {
		shown = show.get();
		fading = fade.get();
		durationTicks = duration.get() * 20f;
	}

	/**
	 * Called once the game has filled in a living entity's render state: decide where its
	 * damage tint comes from this frame.
	 */
	public void apply(LivingEntity entity, LivingEntityRenderState state, float partialTick) {
		// The switch on the card counts as a change too, and isn't one of the settings.
		boolean enabled = isEnabled();
		if (stale || enabled != rowTaken) {
			write(enabled);
		}
		HurtTint tint = (HurtTint) state;
		if (!enabled || !state.hasRedOverlay) {
			tint.glintclient$overlay(-1);
			return;
		}
		if (!shown) {
			state.hasRedOverlay = false;
			tint.glintclient$overlay(-1);
			return;
		}
		int step = 0;
		// Something dying stays tinted until it is gone, as in the game.
		if (entity.deathTime <= 0) {
			float elapsed = entity.hurtDuration - entity.hurtTime + partialTick;
			if (elapsed >= durationTicks) {
				state.hasRedOverlay = false;
				tint.glintclient$overlay(-1);
				return;
			}
			if (fading) {
				step = step(elapsed, durationTicks);
			}
		}
		tint.glintclient$overlay(OverlayTexture.pack(step, entity instanceof Player ? PLAYER_ROW : MOB_ROW));
	}

	/** Which column of the fade a tint is at, this long into its life. */
	public static int step(float elapsed, float duration) {
		return Math.clamp((int) (elapsed / duration * STEPS), 0, STEPS - 1);
	}

	/**
	 * The overlay texture's pixel for a tint color at one step of its fade. The texture's
	 * alpha is how much of the entity's own color is kept, so it runs the other way from
	 * the setting's: opaque means no tint.
	 */
	public static int pixel(int color, int step) {
		float strength = (color >>> 24) / 255f * (1f - step / (float) STEPS);
		return Math.round((1f - strength) * 255f) << 24 | color & 0x00FFFFFF;
	}

	private void write(boolean enabled) {
		stale = false;
		rowTaken = enabled;
		if (!enabled) {
			// The game's own texture is drawn with again.
			return;
		}
		if (texture == null) {
			texture = new PixelTexture(() -> "glint hit color", gameOverlay());
		}
		NativeImage image = texture.getPixels();
		int mob = mobColor.get();
		int player = playerColor.get();
		for (int x = 0; x < STEPS; x++) {
			image.setPixel(x, MOB_ROW, pixel(mob, x));
			image.setPixel(x, PLAYER_ROW, pixel(player, x));
			// The game's own row, for the few things that point at it directly (the ender
			// dragon): the mob color, or the game's red when the tint is not shown.
			image.setPixel(x, OverlayTexture.RED_OVERLAY_V, shown ? pixel(mob, 0) : VANILLA_RED);
		}
		texture.upload();
	}

	/** The overlay texture as the game fills it: red above, and below it white that fades across. */
	private static NativeImage gameOverlay() {
		NativeImage image = new NativeImage(STEPS, STEPS, false);
		for (int y = 0; y < STEPS; y++) {
			for (int x = 0; x < STEPS; x++) {
				int kept = (int) ((1f - x / 15f * 0.75f) * 255f);
				image.setPixel(x, y, y < STEPS / 2 ? VANILLA_RED : kept << 24 | 0x00FFFFFF);
			}
		}
		return image;
	}

	/** The overlay texture to draw with: Glint's while this is on, else the game's. */
	public GpuTextureView overlay(GpuTextureView game) {
		return rowTaken && texture != null ? texture.textureView() : game;
	}
}
