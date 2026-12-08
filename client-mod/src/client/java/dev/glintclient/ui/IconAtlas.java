package dev.glintclient.ui;

import com.mojang.blaze3d.platform.NativeImage;
import dev.glintclient.GlintClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

/** Every {@link Icon} side by side in one small white texture, tinted when drawn. */
final class IconAtlas {
	static final Identifier TEXTURE = GlintClient.id("ui/icons");
	static final int WIDTH = Icon.SIZE * Icon.values().length;
	static final int HEIGHT = Icon.SIZE;

	private static boolean registered;

	private IconAtlas() {
	}

	/** Build the texture on first use, so nothing is made until the menu is opened. Render thread only. */
	static void ensure() {
		if (registered) {
			return;
		}
		registered = true;
		NativeImage image = new NativeImage(WIDTH, HEIGHT, true);
		for (Icon icon : Icon.values()) {
			int left = icon.ordinal() * Icon.SIZE;
			for (int y = 0; y < Icon.SIZE; y++) {
				for (int x = 0; x < Icon.SIZE; x++) {
					image.setPixel(left + x, y, icon.filled(x, y) ? 0xFFFFFFFF : 0);
				}
			}
		}
		Minecraft.getInstance().getTextureManager().register(TEXTURE, new DynamicTexture(() -> "glint icons", image));
	}

	private static final java.util.Map<Integer, Identifier> SMOOTH = new java.util.HashMap<>();
	/** The drawings' own grid: 24 by 24, drawn with a round pen 2 wide. */
	private static final float GRID = 24f;
	private static final float PEN = 2f;
	/**
	 * How much of an icon's box its 24 by 24 grid fills. A little more than all of it: the
	 * drawings keep a margin of their own, and without this they would look small beside
	 * the text.
	 */
	private static final float FILL = 13f / 12f;
	/** Each icon's pen strokes, by {@link Icon#ordinal}: runs of x, y on the grid. Null where there is no drawing. */
	private static float[][][] strokes;

	/** Read the smooth drawings (see {@code tools/make-icons.mjs}). An icon without one keeps its 12 by 12 drawing. */
	private static float[][][] strokes() {
		if (strokes == null) {
			float[][][] read = new float[Icon.values().length][][];
			try (java.io.InputStream in = IconAtlas.class.getResourceAsStream("/assets/glintclient/ui/icons.txt")) {
				for (String line : new String(in.readAllBytes(), java.nio.charset.StandardCharsets.US_ASCII).split("\n")) {
					int bar = line.indexOf('|');
					if (bar < 0) {
						continue;
					}
					Icon icon;
					try {
						icon = Icon.valueOf(line.substring(0, bar));
					} catch (IllegalArgumentException e) {
						continue;
					}
					String[] runs = line.substring(bar + 1).trim().split(";");
					float[][] drawing = new float[runs.length][];
					for (int i = 0; i < runs.length; i++) {
						String[] points = runs[i].trim().split(" ");
						float[] run = new float[points.length * 2];
						for (int j = 0; j < points.length; j++) {
							int comma = points[j].indexOf(',');
							run[j * 2] = Float.parseFloat(points[j].substring(0, comma));
							run[j * 2 + 1] = Float.parseFloat(points[j].substring(comma + 1));
						}
						drawing[i] = run;
					}
					read[icon.ordinal()] = drawing;
				}
			} catch (java.io.IOException | RuntimeException e) {
				GlintClient.LOG.warn("Could not read the smooth icons; using the pixel drawings", e);
			}
			strokes = read;
		}
		return strokes;
	}

	/**
	 * The icons for the smooth look, each {@code side} screen pixels square, so they are
	 * drawn one texture pixel to one screen pixel and nothing is stretched. Each is a line
	 * drawing (the launcher's icons, as pen strokes): a pixel is inked by how much of it
	 * the pen covers, which is what makes the edges soft at any size.
	 */
	static Identifier smooth(int side) {
		Identifier texture = SMOOTH.get(side);
		if (texture != null) {
			return texture;
		}
		NativeImage image = new NativeImage(side * Icon.values().length, side, true);
		float[][][] drawings = strokes();
		// Screen pixels per grid unit, and where the grid's corner falls so the drawing is centered.
		float zoom = side * FILL / GRID;
		float origin = (side - GRID * zoom) / 2f;
		// Never thinner than a pixel and a bit: a hairline goes grey.
		float reach = Math.max(PEN * zoom, 1.25f) / 2f;
		float unit = Icon.SIZE / (float) side;
		for (Icon icon : Icon.values()) {
			int left = icon.ordinal() * side;
			float[][] drawing = drawings[icon.ordinal()];
			for (int y = 0; y < side; y++) {
				for (int x = 0; x < side; x++) {
					float cover;
					if (drawing != null) {
						// How far this pixel's middle is from the nearest stroke, in screen pixels.
						float nearest = distance(drawing, (x + 0.5f - origin) / zoom, (y + 0.5f - origin) / zoom) * zoom;
						cover = Math.max(0f, Math.min(1f, reach - nearest + 0.5f));
					} else {
						int inside = 0;
						for (int sy = 0; sy < 4; sy++) {
							for (int sx = 0; sx < 4; sx++) {
								if (inked(icon, (x + (sx + 0.5f) / 4f) * unit, (y + (sy + 0.5f) / 4f) * unit)) {
									inside++;
								}
							}
						}
						cover = inside / 16f;
					}
					image.setPixel(left + x, y, Math.round(cover * 255f) << 24 | 0xFFFFFF);
				}
			}
		}
		texture = GlintClient.id("ui/icons_smooth_" + side);
		Minecraft.getInstance().getTextureManager().register(texture, new DynamicTexture(() -> "glint smooth icons", image));
		SMOOTH.put(side, texture);
		return texture;
	}

	/** How far a point is from the nearest of a drawing's strokes, in grid units. */
	private static float distance(float[][] drawing, float u, float v) {
		float best = Float.MAX_VALUE;
		for (float[] run : drawing) {
			for (int i = 0; i + 3 < run.length; i += 2) {
				float ax = run[i];
				float ay = run[i + 1];
				float dx = run[i + 2] - ax;
				float dy = run[i + 3] - ay;
				float length = dx * dx + dy * dy;
				float t = length == 0f ? 0f : Math.max(0f, Math.min(1f, ((u - ax) * dx + (v - ay) * dy) / length));
				float ox = u - (ax + dx * t);
				float oy = v - (ay + dy * t);
				best = Math.min(best, ox * ox + oy * oy);
			}
		}
		return (float) Math.sqrt(best);
	}

	/** Half the width of the pen for an icon that only has a 12 by 12 drawing, in that drawing's pixels. */
	private static final float HALF_LINE = 0.5f;

	private static boolean on(Icon icon, int x, int y) {
		return x >= 0 && y >= 0 && x < Icon.SIZE && y < Icon.SIZE && icon.filled(x, y);
	}

	/** Whether a point, in the icon's own pixels, is within the pen's reach of the drawing's lines. */
	private static boolean inked(Icon icon, float u, float v) {
		int cx = (int) Math.floor(u);
		int cy = (int) Math.floor(v);
		for (int ay = cy - 1; ay <= cy + 1; ay++) {
			for (int ax = cx - 1; ax <= cx + 1; ax++) {
				if (!on(icon, ax, ay)) {
					continue;
				}
				float px = ax + 0.5f;
				float py = ay + 0.5f;
				if (near(u, v, px, py, px, py)) {
					return true;
				}
				for (int dy = -1; dy <= 1; dy++) {
					for (int dx = -1; dx <= 1; dx++) {
						if ((dx == 0 && dy == 0) || !on(icon, ax + dx, ay + dy)) {
							continue;
						}
						// A slanted join only where the two pixels touch at a corner and nothing else:
						// inside an L it would fill the corner in.
						if (dx != 0 && dy != 0 && (on(icon, ax + dx, ay) || on(icon, ax, ay + dy))) {
							continue;
						}
						if (near(u, v, px, py, px + dx, py + dy)) {
							return true;
						}
					}
				}
			}
		}
		return false;
	}

	/** Whether a point is within the pen's reach of the line from a to b. */
	private static boolean near(float u, float v, float ax, float ay, float bx, float by) {
		float dx = bx - ax;
		float dy = by - ay;
		float length = dx * dx + dy * dy;
		float t = length == 0f ? 0f : Math.max(0f, Math.min(1f, ((u - ax) * dx + (v - ay) * dy) / length));
		float ox = u - (ax + dx * t);
		float oy = v - (ay + dy * t);
		return ox * ox + oy * oy <= HALF_LINE * HALF_LINE;
	}
}
