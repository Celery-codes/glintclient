package dev.glintclient.ui;

import com.mojang.blaze3d.platform.NativeImage;
import dev.glintclient.GlintClient;
import dev.glintclient.features.GlintSettings;
import dev.glintclient.mixin.FontAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GlyphSource;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.font.glyphs.EffectGlyph;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.resources.Identifier;

import java.util.HashMap;
import java.util.Map;

/**
 * Glint's smooth look: rounded shapes with soft edges and a smooth typeface, in place
 * of the stepped corners and the game's pixel font. Which look is in use is the "Menu
 * theme" setting ({@link GlintSettings#menuTheme}); {@link Canvas} asks here when it
 * draws.
 *
 * <p><b>Shapes.</b> The game draws rectangles and pictures, nothing curved. A rounded
 * corner is therefore a small picture of a quarter circle with a soft edge, made for
 * the exact number of screen pixels the corner covers and drawn one picture pixel to
 * one screen pixel, so it is as sharp as the screen allows at any GUI scale. The
 * pictures are white and tinted when drawn, and are kept: a session uses a handful.
 *
 * <p><b>Text.</b> Ordinary text is Inter Medium (the free face closest to SF Pro, which
 * the user asked for and Apple does not license for this) or, by the "Font" setting
 * ({@link GlintSettings#menuFont}), Figtree Medium, with the game's own font behind
 * it for anything the face has no letter for. Headings, the larger buttons and Glint's name
 * are the launcher's heading face, Archivo set wide and bold. The game draws text from pictures of the letters and does not smooth a picture
 * it shrinks or stretches, so a letter is only clean when its picture was made for the
 * exact number of screen pixels it covers. There is therefore one font per scale
 * ({@code font/text_2.json} is ordinary text at two screen pixels per unit), and whoever
 * draws says how many screen pixels its units are. The menu draws and measures through a
 * {@link Font} of its own that answers "the default font" with Inter, so none of the
 * menu's code has to say which font it means.
 */
public final class Smooth {
	/** The largest scale a font was made for; past it the nearest is used. */
	private static final int MAX_SCALE = 8;
	/** How tall the heading font is, in the units ordinary text is 9 tall in. */
	public static final int HEAD_SIZE = 14;
	/** Corner pictures by their size: radius in pixels, and the line's thickness for an outline (0 for filled). */
	private static final Map<Integer, Identifier> CORNERS = new HashMap<>();
	/** The fonts made so far, by resource name. */
	private static final Map<String, Font> FONTS = new HashMap<>();
	/** The game's font the smooth ones were made from; a resource reload replaces it. */
	private static Font madeFrom;

	private Smooth() {
	}

	/** Whether the smooth look is chosen. False before the mod has started. */
	public static boolean on() {
		GlintClient glint = GlintClient.get();
		return glint != null && !glint.settings().menuTheme.get().pixel();
	}

	private static int scale(float pixels) {
		return Math.clamp(Math.round(pixels), 1, MAX_SCALE);
	}

	/** Ordinary text for the game's own GUI scale, by name: what the game's screens Glint restyles are handed. */
	public static FontDescription description() {
		String name = face() + "text_" + scale(Minecraft.getInstance().getWindow().getGuiScale());
		return TEXT.computeIfAbsent(name, made -> new FontDescription.Resource(GlintClient.id(made)));
	}

	/** Ordinary text's font names, made as they are asked for. */
	private static final Map<String, FontDescription> TEXT = new HashMap<>();

	/** What the chosen text face's font files start with ({@link GlintSettings#menuFont}): nothing for Inter. */
	private static String face() {
		GlintClient glint = GlintClient.get();
		return glint == null ? "" : glint.settings().menuFont.get().prefix();
	}

	private static Font made(Minecraft minecraft, String face, float pixels) {
		if (madeFrom != minecraft.font) {
			madeFrom = minecraft.font;
			FONTS.clear();
			SCALES.clear();
		}
		String name = face + "_" + scale(pixels);
		Font font = FONTS.get(name);
		if (font == null) {
			FontDescription wanted = new FontDescription.Resource(GlintClient.id(name));
			Font.Provider game = ((FontAccessor) minecraft.font).glint$provider();
			font = new Font(new Font.Provider() {
				@Override
				public GlyphSource glyphs(FontDescription description) {
					return game.glyphs(FontDescription.DEFAULT.equals(description) ? wanted : description);
				}

				@Override
				public EffectGlyph effect() {
					return game.effect();
				}
			});
			FONTS.put(name, font);
			SCALES.put(font, scale(pixels));
		}
		return font;
	}

	/** The font for Glint's own screens in the look that is chosen, drawn at the game's GUI scale. */
	public static Font font(Minecraft minecraft) {
		return font(minecraft, minecraft.getWindow().getGuiScale());
	}

	/**
	 * The font for ordinary text in the look that is chosen.
	 *
	 * @param pixels how many screen pixels one unit of whoever draws with it covers
	 */
	public static Font font(Minecraft minecraft, float pixels) {
		return on() ? made(minecraft, face() + "text", pixels) : minecraft.font;
	}

	/** The launcher's heading face at the size of ordinary text: for buttons and names. In the pixel look, the game's font. */
	public static Font wide(Minecraft minecraft, float pixels) {
		return on() ? made(minecraft, "wide", pixels) : minecraft.font;
	}

	/** The text face in a bolder weight (SemiBold): for list-screen buttons and ones too narrow for {@link #wide}. In the pixel look, the game's font. */
	public static Font bold(Minecraft minecraft, float pixels) {
		return on() ? made(minecraft, face() + "bold", pixels) : minecraft.font;
	}

	/** The scale each smooth font was made for. */
	private static final Map<Font, Integer> SCALES = new java.util.IdentityHashMap<>();

	/**
	 * How far to the right the second copy of a bold letter is drawn in a font, or 0 if
	 * the font is not a smooth one and the game's own distance stands. About two fifths
	 * of a unit, in whole screen pixels: enough to thicken a stroke, never enough to part
	 * the two copies.
	 */
	public static float boldOffset(Font font) {
		Integer scale = SCALES.get(font);
		if (scale == null) {
			Minecraft minecraft = Minecraft.getInstance();
			if (font != minecraft.font || !dev.glintclient.ui.title.ScreenSkin.smoothFont()) {
				return 0f;
			}
			// The game's font, standing in for Glint's on a restyled screen.
			scale = scale(minecraft.getWindow().getGuiScale());
		}
		return Math.max(1, Math.round(scale * 0.4f)) / (float) scale;
	}

	/** The heading face at {@link #HEAD_SIZE}: a screen's title. Only in the smooth look; the pixel look scales the game's font. */
	public static Font head(Minecraft minecraft, float pixels) {
		return made(minecraft, "head", pixels);
	}

	/** How far a stepped corner of this size is rounded in the smooth look, in canvas units. */
	static float radius(int stepped) {
		return stepped <= 0 ? 0f : stepped == 1 ? 3f : 5f;
	}

	/**
	 * A white circle of this radius with a soft edge (or, with a thickness, a ring), as a
	 * texture twice the radius across. Its four quarters are the four corners. Under the
	 * circle is one more row, solid white, for the straight parts of a shape to be painted
	 * from, so that a whole shape comes from one picture ({@link RoundRect}).
	 */
	private static Identifier corner(int radius, int thickness) {
		int key = radius << 8 | thickness;
		Identifier texture = CORNERS.get(key);
		if (texture == null) {
			int size = radius * 2;
			NativeImage image = new NativeImage(size, size + 1, true);
			for (int x = 0; x < size; x++) {
				image.setPixel(x, size, 0xFFFFFFFF);
			}
			for (int y = 0; y < size; y++) {
				for (int x = 0; x < size; x++) {
					// From this pixel's middle to the circle's.
					double distance = Math.hypot(x + 0.5 - radius, y + 0.5 - radius);
					double cover = clamp(radius - distance + 0.5);
					if (thickness > 0) {
						cover -= clamp(radius - thickness - distance + 0.5);
					}
					image.setPixel(x, y, (int) Math.round(cover * 255) << 24 | 0xFFFFFF);
				}
			}
			texture = GlintClient.id("ui/round/" + radius + "_" + thickness);
			Minecraft.getInstance().getTextureManager().register(texture, new DynamicTexture(() -> "glint corner", image));
			CORNERS.put(key, texture);
		}
		return texture;
	}

	private static final Map<Integer, Identifier> MARKS = new HashMap<>();

	/**
	 * Glint's mark, the four-pointed sparkle, drawn from its shape rather than from the
	 * 12 by 12 icon: for the title screen, where it is shown large and the icon's pixels
	 * would show. Made for the exact number of screen pixels it covers.
	 *
	 * @param size its width and height in canvas units
	 */
	public static void mark(GuiGraphicsExtractor g, float x, float y, float size, int color, float pixels) {
		int side = Math.max(4, Math.round(size * pixels));
		Identifier texture = MARKS.get(side);
		if (texture == null) {
			NativeImage image = new NativeImage(side, side, true);
			for (int py = 0; py < side; py++) {
				for (int px = 0; px < side; px++) {
					// Sixteen samples a pixel, for a soft edge.
					int inside = 0;
					for (int sy = 0; sy < 4; sy++) {
						for (int sx = 0; sx < 4; sx++) {
							double u = Math.abs((px + (sx + 0.5) / 4) / side * 2 - 1);
							double v = Math.abs((py + (sy + 0.5) / 4) / side * 2 - 1);
							// A star whose sides curve inward: the launcher's sparkle.
							if (Math.pow(u, 0.56) + Math.pow(v, 0.56) <= 1) {
								inside++;
							}
						}
					}
					image.setPixel(px, py, Math.round(inside * 255f / 16f) << 24 | 0xFFFFFF);
				}
			}
			texture = GlintClient.id("ui/mark_" + side);
			Minecraft.getInstance().getTextureManager().register(texture, new DynamicTexture(() -> "glint mark", image));
			MARKS.put(side, texture);
		}
		g.pose().pushMatrix();
		g.pose().translate(x, y);
		g.pose().scale(1f / pixels, 1f / pixels);
		g.blit(RenderPipelines.GUI_TEXTURED, texture, 0, 0, 0f, 0f, side, side, side, side, color);
		g.pose().popMatrix();
	}

	private static final Map<Integer, Identifier> WORDMARKS = new HashMap<>();
	/** The outline of "Glint" in the heading face: closed runs of x, y in cap heights, from the top of the capitals down. */
	private static float[][] wordmarkOutlines;
	/** The box the letters fill: left, top, right, bottom. */
	private static float[] wordmarkBox;

	private static boolean wordmarkLoaded() {
		if (wordmarkOutlines == null) {
			try (java.io.InputStream in = Smooth.class.getResourceAsStream("/assets/glintclient/ui/wordmark.txt")) {
				String[] lines = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.US_ASCII).strip().split("\n");
				String[] box = lines[0].trim().split(" ");
				float[] read = new float[4];
				for (int i = 0; i < 4; i++) {
					read[i] = Float.parseFloat(box[i]);
				}
				float[][] outlines = new float[lines.length - 1][];
				for (int i = 1; i < lines.length; i++) {
					String[] points = lines[i].trim().split(" ");
					float[] outline = new float[points.length * 2];
					for (int j = 0; j < points.length; j++) {
						int comma = points[j].indexOf(',');
						outline[j * 2] = Float.parseFloat(points[j].substring(0, comma));
						outline[j * 2 + 1] = Float.parseFloat(points[j].substring(comma + 1));
					}
					outlines[i - 1] = outline;
				}
				wordmarkBox = read;
				wordmarkOutlines = outlines;
			} catch (java.io.IOException | RuntimeException e) {
				wordmarkOutlines = new float[0][];
				wordmarkBox = new float[] {0f, 0f, 0f, 1f};
			}
		}
		return wordmarkOutlines.length > 0;
	}

	/** How wide {@link #wordmark} is with capitals this tall, in the same units. */
	public static float wordmarkWidth(float capHeight) {
		return wordmarkLoaded() ? (wordmarkBox[2] - wordmarkBox[0]) * capHeight : 0f;
	}

	/**
	 * Glint's name in the launcher's heading face, drawn from the letters' outlines rather
	 * than through a font: made for the exact screen pixels it covers at any size, and
	 * there before the game has loaded a font (the startup screen).
	 *
	 * @param x         the left edge of the G
	 * @param capTop    the top of the G
	 * @param capHeight how tall the G is, in canvas units
	 * @return false if there is nothing to draw it from
	 */
	public static boolean wordmark(GuiGraphicsExtractor g, float x, float capTop, float capHeight, int color, float pixels) {
		if (!wordmarkLoaded()) {
			return false;
		}
		int cap = Math.max(4, Math.round(capHeight * pixels));
		// A pixel of room all round for the soft edge.
		int width = (int) Math.ceil((wordmarkBox[2] - wordmarkBox[0]) * cap) + 2;
		int height = (int) Math.ceil((wordmarkBox[3] - wordmarkBox[1]) * cap) + 2;
		Identifier texture = WORDMARKS.get(cap);
		if (texture == null) {
			NativeImage image = new NativeImage(width, height, true);
			final int rowsPerPixel = 5;
			float[] cover = new float[width];
			float[] crossings = new float[64];
			int[] turns = new int[64];
			for (int py = 0; py < height; py++) {
				java.util.Arrays.fill(cover, 0f);
				for (int sub = 0; sub < rowsPerPixel; sub++) {
					// This line across the letters, in their own units.
					float v = wordmarkBox[1] + (py - 1 + (sub + 0.5f) / rowsPerPixel) / cap;
					int count = 0;
					for (float[] outline : wordmarkOutlines) {
						int points = outline.length / 2;
						for (int i = 0; i < points; i++) {
							int next = (i + 1) % points;
							float y0 = outline[i * 2 + 1];
							float y1 = outline[next * 2 + 1];
							if ((y0 <= v) == (y1 <= v)) {
								continue;
							}
							float x0 = outline[i * 2];
							float x1 = outline[next * 2];
							if (count == crossings.length) {
								crossings = java.util.Arrays.copyOf(crossings, count * 2);
								turns = java.util.Arrays.copyOf(turns, count * 2);
							}
							crossings[count] = ((x0 + (v - y0) / (y1 - y0) * (x1 - x0)) - wordmarkBox[0]) * cap + 1f;
							turns[count] = y1 > y0 ? 1 : -1;
							count++;
						}
					}
					// In order from the left. Few enough to sort simply.
					for (int i = 1; i < count; i++) {
						float cx = crossings[i];
						int turn = turns[i];
						int j = i - 1;
						while (j >= 0 && crossings[j] > cx) {
							crossings[j + 1] = crossings[j];
							turns[j + 1] = turns[j];
							j--;
						}
						crossings[j + 1] = cx;
						turns[j + 1] = turn;
					}
					// Inside wherever the outlines wind around the point: overlapping outlines count once.
					int winding = 0;
					float from = 0f;
					for (int i = 0; i < count; i++) {
						int before = winding;
						winding += turns[i];
						if (before == 0 && winding != 0) {
							from = crossings[i];
						} else if (before != 0 && winding == 0) {
							float to = crossings[i];
							int first = Math.max(0, (int) Math.floor(from));
							int last = Math.min(width - 1, (int) Math.floor(to));
							for (int px = first; px <= last; px++) {
								cover[px] += Math.max(0f, Math.min(to, px + 1) - Math.max(from, px));
							}
						}
					}
				}
				for (int px = 0; px < width; px++) {
					image.setPixel(px, py, Math.round(Math.min(1f, cover[px] / rowsPerPixel) * 255f) << 24 | 0xFFFFFF);
				}
			}
			texture = GlintClient.id("ui/wordmark_" + cap);
			Minecraft.getInstance().getTextureManager().register(texture, new DynamicTexture(() -> "glint wordmark", image));
			WORDMARKS.put(cap, texture);
		}
		g.pose().pushMatrix();
		g.pose().scale(1f / pixels, 1f / pixels);
		g.blit(RenderPipelines.GUI_TEXTURED, texture, Math.round(x * pixels) - 1, Math.round(capTop * pixels) + Math.round(wordmarkBox[1] * cap) - 1,
				0f, 0f, width, height, width, height, color);
		g.pose().popMatrix();
		return true;
	}

	private static double clamp(double value) {
		return Math.max(0, Math.min(1, value));
	}

	/**
	 * A filled rounded rectangle.
	 *
	 * @param radius in canvas units
	 * @param pixels how many screen pixels one canvas unit is
	 */
	static void fill(GuiGraphicsExtractor g, float x, float y, float w, float h, float radius, int color, float pixels) {
		draw(g, x, y, w, h, radius, 0f, color, pixels);
	}

	/** The outline of a rounded rectangle, {@code line} canvas units thick. */
	static void outline(GuiGraphicsExtractor g, float x, float y, float w, float h, float radius, float line, int color, float pixels) {
		draw(g, x, y, w, h, radius, Math.max(line, 1f / pixels), color, pixels);
	}

	// The rounded shape being asked for right now, between draw() and the game queuing it. 0 for none.
	private static int pendingRadius;
	private static int pendingLine;

	/**
	 * Called as the game queues a picture to draw: the one {@link #draw} has just asked
	 * for becomes the rounded shape, and any other is left as it is.
	 */
	public static net.minecraft.client.renderer.state.gui.GuiElementRenderState rounded(
			net.minecraft.client.renderer.state.gui.GuiElementRenderState queued) {
		int radius = pendingRadius;
		if (radius == 0 || !(queued instanceof net.minecraft.client.renderer.state.gui.BlitRenderState whole)) {
			return queued;
		}
		pendingRadius = 0;
		return new RoundRect(whole, radius, pendingLine);
	}

	private static void draw(GuiGraphicsExtractor g, float x, float y, float w, float h, float radius, float line, int color, float pixels) {
		// Work in whole screen pixels, so corner pictures are drawn one to one.
		int left = Math.round(x * pixels);
		int top = Math.round(y * pixels);
		int right = Math.round((x + w) * pixels);
		int bottom = Math.round((y + h) * pixels);
		int r = Math.min(Math.round(radius * pixels), Math.min(right - left, bottom - top) / 2);
		int t = line > 0f ? Math.max(1, Math.round(line * pixels)) : 0;
		if (right <= left || bottom <= top) {
			return;
		}
		g.pose().pushMatrix();
		g.pose().scale(1f / pixels, 1f / pixels);
		if (r >= 2) {
			// One thing for the game to draw, not eight: ask for a plain picture over the whole
			// area, and it is swapped for the rounded shape as it is queued (see rounded()).
			Identifier texture = corner(r, Math.min(t, r));
			pendingRadius = r;
			pendingLine = t;
			try {
				g.blit(RenderPipelines.GUI_TEXTURED, texture, left, top, 0f, 0f, right - left, bottom - top, 1, 1, color);
			} finally {
				pendingRadius = 0;
			}
			g.pose().popMatrix();
			return;
		}
		r = 0;
		if (t == 0) {
			g.fill(left, top, right, bottom, color);
		} else {
			g.fill(left + r, top, right - r, top + t, color);
			g.fill(left + r, bottom - t, right - r, bottom, color);
			g.fill(left, top + r, left + t, bottom - r, color);
			g.fill(right - t, top + r, right, bottom - r, color);
		}
		g.pose().popMatrix();
	}
}
