package dev.glintclient.ui;

import com.mojang.blaze3d.platform.NativeImage;
import dev.glintclient.GlintClient;
import dev.glintclient.config.Setting;
import dev.glintclient.feature.Feature;
import dev.glintclient.features.Crosshair;
import dev.glintclient.hud.HudElement;
import dev.glintclient.theme.Theme;
import dev.glintclient.ui.title.Backgrounds;
import dev.glintclient.ui.title.SmoothTexture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;

import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * What a mod's slide in the first-time setup shows beside its settings, so a change can
 * be seen as it is made.
 *
 * <ul>
 * <li>Something drawn on the HUD is drawn here, live, over a picture of the game.
 * <li>The crosshair likewise.
 * <li>Something that only shows in a world has photographs: the game without it on the
 * left and with it on the right, with a line between that follows the cursor. Where the
 * photographs differ by a setting (the kind of weather), the one for the setting's value
 * is shown. They are {@code textures/setup/<feature id>/off.jpg}, {@code on.jpg} and
 * {@code <value>.jpg}, taken by the in-game test's {@code SetupCapture}; a feature has
 * photographs if it has an {@code off.jpg}.
 * <li>Anything else gets its picture and a line saying where it will be seen.
 * </ul>
 */
final class SetupPreview {
	/** What kind of preview a feature has. */
	enum Kind {
		PICTURES,
		HUD,
		CROSSHAIR,
		PLAIN
	}

	/** A photograph, loaded. */
	private record Shot(Identifier texture, int width, int height) {
	}

	/** The setting whose value picks the photograph, for the features that have more than one. */
	private static final Map<String, String> VARIES_BY = Map.of("weather", "kind", "fullbright", "mode", "time", "fixed");
	/** Photographs asked for so far, by "feature/name"; a missing one is remembered as absent. */
	private static final Map<String, Optional<Shot>> SHOTS = new HashMap<>();
	private static int made;

	private final Feature feature;
	private final Kind kind;
	/** Where the line between before and after is, from 0 at the left to 1. */
	private float split = 0.5f;
	/** What was drawn last frame, for the in-game test. */
	private String showing = "";

	SetupPreview(Feature feature) {
		this.feature = feature;
		if (shot(feature.id, "off") != null) {
			kind = Kind.PICTURES;
		} else if (feature instanceof HudElement) {
			kind = Kind.HUD;
		} else if (feature instanceof Crosshair) {
			kind = Kind.CROSSHAIR;
		} else {
			kind = Kind.PLAIN;
		}
	}

	Kind kind() {
		return kind;
	}

	/** The name of what is shown: "hud", "crosshair", "plain", or the photograph's name. */
	String showing() {
		return showing;
	}

	/** Let go of every photograph: the setup has closed. */
	static void release() {
		Minecraft minecraft = Minecraft.getInstance();
		for (Optional<Shot> shot : SHOTS.values()) {
			shot.ifPresent(loaded -> minecraft.getTextureManager().release(loaded.texture));
		}
		SHOTS.clear();
	}

	/** A photograph by feature and name, loaded the first time it is asked for; null if there is none. */
	private static Shot shot(String featureId, String name) {
		return SHOTS.computeIfAbsent(featureId + "/" + name, key -> Optional.ofNullable(load(featureId, name))).orElse(null);
	}

	private static Shot load(String featureId, String name) {
		Minecraft minecraft = Minecraft.getInstance();
		Identifier file = GlintClient.id("textures/setup/" + featureId + "/" + name + ".jpg");
		Optional<Resource> resource = minecraft.getResourceManager().getResource(file);
		if (resource.isEmpty()) {
			return null;
		}
		try (InputStream in = resource.get().open()) {
			// The game reads only PNG, and photographs as PNG would make Glint several times its size.
			BufferedImage decoded = javax.imageio.ImageIO.read(in);
			if (decoded == null) {
				return null;
			}
			int width = decoded.getWidth();
			int height = decoded.getHeight();
			NativeImage image = new NativeImage(width, height, false);
			int[] row = new int[width];
			for (int y = 0; y < height; y++) {
				decoded.getRGB(0, y, width, 1, row, 0, width);
				for (int x = 0; x < width; x++) {
					image.setPixel(x, y, row[x] | 0xFF000000);
				}
			}
			Identifier texture = GlintClient.id("setup/shot_" + made++);
			minecraft.getTextureManager().register(texture, new SmoothTexture("glint setup preview", image));
			return new Shot(texture, width, height);
		} catch (Throwable e) {
			// No picture, then: the slide still has its settings.
			GlintClient.LOG.warn("Couldn't load the setup picture {}", file, e);
			return null;
		}
	}

	/** The photograph for how the feature is set now. */
	private String variant() {
		String by = VARIES_BY.get(feature.id);
		if (by != null) {
			for (Setting<?> setting : feature.settings()) {
				if (setting.id().equals(by)) {
					// A time of day is the nearest of the four that were photographed; anything else goes by its name.
					String name = setting.get() instanceof Float time
							? (time < 3000f || time >= 21000f ? "sunrise" : time < 9000f ? "noon" : time < 15000f ? "sunset" : "midnight")
							: String.valueOf(setting.get()).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
					if (!name.isEmpty() && shot(feature.id, name) != null) {
						return name;
					}
				}
			}
		}
		return "on";
	}

	/** Part of a photograph, cropped to fill a rectangle: {@code from} and {@code to} are how much of the rectangle's width to draw, 0 to 1. */
	private static void cover(Canvas c, Shot shot, int x, int y, int w, int h, float from, float to) {
		int tint = c.tint(0xFFFFFFFF);
		if (tint >>> 24 == 0 || to <= from) {
			return;
		}
		float paneShape = w / (float) h;
		float shotShape = shot.width / (float) shot.height;
		float regionW = shotShape > paneShape ? shot.height * paneShape : shot.width;
		float regionH = shotShape > paneShape ? shot.height : shot.width / paneShape;
		float u = (shot.width - regionW) / 2f;
		float v = (shot.height - regionH) / 2f;
		int left = x + Math.round(w * from);
		int right = x + Math.round(w * to);
		c.g.blit(RenderPipelines.GUI_TEXTURED, shot.texture, left, y, u + regionW * (left - x) / w, v, right - left, h,
				Math.round(regionW * (right - left) / w), Math.round(regionH), shot.width, shot.height, tint);
	}

	private static void pill(Canvas c, String label, int x, int y, boolean accent) {
		int width = c.font.width(label) + 10;
		c.round(x, y, width, 13, 2, accent ? Theme.ACCENT : 0xD0101218);
		c.text(label, x + 5, y + 3, accent ? Theme.ON_ACCENT : 0xFFFFFFFF);
	}

	/** A view of the game for something to be drawn over: Glint's own photograph, or failing that the title screen's picture. */
	private static void scene(Canvas c, int x, int y, int w, int h, int viewWidth, int viewHeight) {
		Shot scene = shot("scene", "on");
		if (scene != null) {
			cover(c, scene, x, y, w, h, 0f, 1f);
			return;
		}
		c.g.enableScissor(x, y, x + w, y + h);
		if (!Backgrounds.draw(c.g, viewWidth, viewHeight, 0f, 0f, c.tint(0xFFFFFFFF))) {
			c.gradient(x, y, w, h, 0xFF1B2538, 0xFF0E131E);
		}
		c.g.disableScissor();
	}

	/**
	 * Draw the preview into a rectangle.
	 *
	 * @param viewWidth the whole screen's size in the canvas's units, for the picture behind a HUD element
	 */
	void draw(Canvas c, int x, int y, int w, int h, int viewWidth, int viewHeight) {
		Minecraft minecraft = Minecraft.getInstance();
		GuiGraphicsExtractor g = c.g;
		c.rect(x - 1, y - 1, w + 2, h + 2, Theme.BORDER);
		c.rect(x, y, w, h, 0xFF0B0E16);
		boolean over = Widget.inside(c.mouseX, c.mouseY, x, y, w, h);
		switch (kind) {
			case PICTURES -> {
				String name = variant();
				Shot after = shot(feature.id, name);
				Shot before = shot(feature.id, "off");
				showing = after == null ? "off" : name;
				if (before == null) {
					break;
				}
				if (after == null) {
					// Set to what the game does anyway (clear weather): the one picture, whole.
					cover(c, before, x, y, w, h, 0f, 1f);
					break;
				}
				// The line between the two goes where the cursor is, and back to the middle when it leaves.
				split = c.approach(split, over ? Math.clamp((c.mouseX - x) / (float) w, 0.04f, 0.96f) : 0.5f, over ? 24f : 8f);
				cover(c, before, x, y, w, h, 0f, split);
				cover(c, after, x, y, w, h, split, 1f);
				int line = x + Math.round(w * split);
				c.rect(line - 1, y, 2, h, 0xFFFFFFFF);
				c.round(line - 5, y + h / 2 - 9, 10, 18, 2, 0xFFFFFFFF);
				c.rect(line - 2, y + h / 2 - 4, 1, 8, 0xFF3A4152);
				c.rect(line + 1, y + h / 2 - 4, 1, 8, 0xFF3A4152);
				if (split > 0.2f) {
					pill(c, "Off", x + 6, y + 6, false);
				}
				if (split < 0.8f) {
					String label = name.equals("on") ? "On" : Character.toUpperCase(name.charAt(0)) + name.substring(1).replace('-', ' ');
					pill(c, label, x + w - 6 - c.font.width(label) - 10, y + 6, true);
				}
			}
			case HUD -> {
				HudElement hud = (HudElement) feature;
				scene(c, x, y, w, h, viewWidth, viewHeight);
				c.gradient(x, y, w, h, 0x30000000, 0x70000000);
				hud.measure(minecraft);
				int width = hud.width();
				int height = hud.height();
				showing = "hud";
				if (width <= 0 || height <= 0 || c.alpha < 0.5f) {
					break;
				}
				// As large as fits comfortably, in half steps so its pixels stay even.
				float size = Math.min(3f, Math.min(w * 0.72f / width, h * 0.62f / height));
				size = Math.max(0.5f, (float) Math.floor(size * 2f) / 2f);
				g.enableScissor(x, y, x + w, y + h);
				g.pose().pushMatrix();
				g.pose().translate(x + Math.round((w - width * size) / 2f), y + Math.round((h - height * size) / 2f));
				g.pose().scale(size, size);
				hud.drawHere(g, minecraft);
				g.pose().popMatrix();
				g.disableScissor();
			}
			case CROSSHAIR -> {
				scene(c, x, y, w, h, viewWidth, viewHeight);
				showing = "crosshair";
				if (c.alpha < 0.5f) {
					break;
				}
				float size = Math.max(2f, Math.min(4f, (float) Math.floor(h / 40f)));
				g.enableScissor(x, y, x + w, y + h);
				g.pose().pushMatrix();
				g.pose().translate(x + w / 2f, y + h / 2f);
				g.pose().scale(size, size);
				// The corner of the game's own 15 by 15 crosshair, whose middle is the middle of the pane.
				((Crosshair) feature).draw(g, -7, -7);
				g.pose().popMatrix();
				g.disableScissor();
			}
			case PLAIN -> {
				showing = "plain";
				c.gradient(x, y, w, h, Theme.SURFACE, Theme.BG);
				int tile = Math.min(48, Math.max(24, h / 3));
				int tileX = x + (w - tile) / 2;
				int tileY = y + (h - tile) / 2 - 16;
				c.round(tileX, tileY, tile, tile, 2, Theme.RAISED);
				c.outline(tileX, tileY, tile, tile, 2, Theme.BORDER);
				float size = Math.max(1f, (float) Math.floor(tile / 2f / Icon.SIZE));
				g.pose().pushMatrix();
				g.pose().translate(tileX + (tile - Icon.SIZE * size) / 2f, tileY + (tile - Icon.SIZE * size) / 2f);
				g.pose().scale(size, size);
				// Told how large it is drawn, the icon is made for exactly those pixels and stays crisp.
				float usual = c.pixels;
				c.pixels = usual * size;
				c.icon(feature.icon(), 0, 0, Theme.ACCENT);
				c.pixels = usual;
				g.pose().popMatrix();
				c.wideTextCentered(feature.name, x + w / 2, tileY + tile + 9, Theme.TEXT);
				java.util.List<String> lines = Canvas.wrap(c.font, "Nothing to picture: you will notice this one as you play.", w - 16);
				for (int i = 0; i < lines.size(); i++) {
					c.textCentered(lines.get(i), x + w / 2, tileY + tile + 21 + i * 10, Theme.FAINT);
				}
			}
		}
	}
}
