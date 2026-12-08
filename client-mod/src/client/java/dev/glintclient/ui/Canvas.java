package dev.glintclient.ui;

import dev.glintclient.theme.Theme;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

/**
 * What the menu's components draw with: the frame's graphics, the cursor, how much time
 * has passed, and Glint's flat shapes. One instance is reused for every frame.
 *
 * <p>Everything drawn through it is multiplied by {@link #alpha}, which is how a whole
 * page fades without each component knowing about it.
 */
public final class Canvas {
	public GuiGraphicsExtractor g;
	public Font font;
	/** Cursor position in menu pixels. */
	public int mouseX;
	public int mouseY;
	/** Seconds since the last frame, capped so a hitch can't make animations jump. */
	public float dt;
	/** False when the player turned animations off: every animated value snaps to its target. */
	public boolean animate = true;
	public float alpha = 1f;
	/** The top and bottom of the scrolling window being drawn into, for a long list to skip what is out of view. */
	public int clipTop = -1_000_000;
	public int clipBottom = 1_000_000;
	/** The smooth look ({@link Smooth}): rounded shapes with soft edges instead of stepped corners. */
	public boolean smooth;
	/** How many screen pixels one unit drawn through this canvas covers. Smooth shapes are made to fit them. */
	public float pixels = 1f;

	// ------------------------------------------------------------- animation

	/**
	 * Move {@code current} toward {@code target}, covering most of the distance in about
	 * {@code 3 / rate} seconds. Frame-rate independent.
	 */
	public float approach(float current, float target, float rate) {
		if (!animate) {
			return target;
		}
		float next = current + (target - current) * (1f - (float) Math.exp(-rate * dt));
		return Math.abs(target - next) < 0.004f ? target : next;
	}

	// ---------------------------------------------------------------- color

	private int faded(int color) {
		if (alpha >= 1f) {
			return color;
		}
		return (color & 0x00FFFFFF) | (Math.round((color >>> 24) * alpha) << 24);
	}

	/** A color as it is drawn now, with the canvas's fade applied: for shapes drawn past the canvas. */
	public int tint(int color) {
		return faded(color);
	}

	/** A color between two others; {@code t} of 0 is {@code from}, 1 is {@code to}. */
	public static int mix(int from, int to, float t) {
		if (t <= 0f) {
			return from;
		}
		if (t >= 1f) {
			return to;
		}
		int a = Math.round((from >>> 24) + ((to >>> 24) - (from >>> 24)) * t);
		int r = Math.round((from >> 16 & 0xFF) + ((to >> 16 & 0xFF) - (from >> 16 & 0xFF)) * t);
		int g = Math.round((from >> 8 & 0xFF) + ((to >> 8 & 0xFF) - (from >> 8 & 0xFF)) * t);
		int b = Math.round((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * t);
		return a << 24 | r << 16 | g << 8 | b;
	}

	/** Hue, saturation and value (each 0 to 1) as an opaque color. */
	public static int hsv(float hue, float saturation, float value) {
		float h = (hue - (float) Math.floor(hue)) * 6f;
		int sector = (int) h;
		float f = h - sector;
		float p = value * (1f - saturation);
		float q = value * (1f - saturation * f);
		float t = value * (1f - saturation * (1f - f));
		float r;
		float g;
		float b;
		switch (sector) {
			case 0 -> { r = value; g = t; b = p; }
			case 1 -> { r = q; g = value; b = p; }
			case 2 -> { r = p; g = value; b = t; }
			case 3 -> { r = p; g = q; b = value; }
			case 4 -> { r = t; g = p; b = value; }
			default -> { r = value; g = p; b = q; }
		}
		return 0xFF000000 | Math.round(r * 255f) << 16 | Math.round(g * 255f) << 8 | Math.round(b * 255f);
	}

	/** The reverse of {@link #hsv}: fills {@code out} with hue, saturation and value. */
	public static void toHsv(int color, float[] out) {
		float r = (color >> 16 & 0xFF) / 255f;
		float g = (color >> 8 & 0xFF) / 255f;
		float b = (color & 0xFF) / 255f;
		float max = Math.max(r, Math.max(g, b));
		float min = Math.min(r, Math.min(g, b));
		float delta = max - min;
		float hue;
		if (delta == 0f) {
			hue = 0f;
		} else if (max == r) {
			hue = ((g - b) / delta + 6f) % 6f;
		} else if (max == g) {
			hue = (b - r) / delta + 2f;
		} else {
			hue = (r - g) / delta + 4f;
		}
		out[0] = hue / 6f;
		out[1] = max == 0f ? 0f : delta / max;
		out[2] = max;
	}

	// ---------------------------------------------------------------- shapes

	public void rect(int x, int y, int w, int h, int color) {
		int c = faded(color);
		if (c >>> 24 != 0 && w > 0 && h > 0) {
			g.fill(x, y, x + w, y + h, c);
		}
	}

	/** A rectangle fading from one color at the top to another at the bottom. */
	public void gradient(int x, int y, int w, int h, int top, int bottom) {
		g.fillGradient(x, y, x + w, y + h, faded(top), faded(bottom));
	}

	/**
	 * A rectangle with stepped corners. A radius of 1 drops the corner pixel; 2 rounds a
	 * little further. Larger panels use 2, small controls 1.
	 */
	public void round(int x, int y, int w, int h, int radius, int color) {
		int c = faded(color);
		if (c >>> 24 == 0 || w <= 0 || h <= 0) {
			return;
		}
		if (smooth) {
			Smooth.fill(g, x, y, w, h, Smooth.radius(radius), c, pixels);
			return;
		}
		if (radius <= 0 || w < 5 || h < 5) {
			if (radius > 0 && w >= 3 && h >= 3) {
				g.fill(x + 1, y, x + w - 1, y + 1, c);
				g.fill(x, y + 1, x + w, y + h - 1, c);
				g.fill(x + 1, y + h - 1, x + w - 1, y + h, c);
			} else {
				g.fill(x, y, x + w, y + h, c);
			}
			return;
		}
		if (radius == 1) {
			g.fill(x + 1, y, x + w - 1, y + 1, c);
			g.fill(x, y + 1, x + w, y + h - 1, c);
			g.fill(x + 1, y + h - 1, x + w - 1, y + h, c);
			return;
		}
		g.fill(x + 2, y, x + w - 2, y + 1, c);
		g.fill(x + 1, y + 1, x + w - 1, y + 2, c);
		g.fill(x, y + 2, x + w, y + h - 2, c);
		g.fill(x + 1, y + h - 2, x + w - 1, y + h - 1, c);
		g.fill(x + 2, y + h - 1, x + w - 2, y + h, c);
	}

	/** A one-pixel border matching {@link #round}. */
	public void outline(int x, int y, int w, int h, int radius, int color) {
		int c = faded(color);
		if (c >>> 24 == 0 || w < 3 || h < 3) {
			return;
		}
		if (smooth) {
			Smooth.outline(g, x, y, w, h, Smooth.radius(radius), 1f, c, pixels);
			return;
		}
		int inset = radius >= 2 && w >= 5 && h >= 5 ? 2 : Math.min(radius, 1);
		g.fill(x + inset, y, x + w - inset, y + 1, c);
		g.fill(x + inset, y + h - 1, x + w - inset, y + h, c);
		// The sides stop short of the corners, which the top and bottom already cover.
		int side = Math.max(inset, 1);
		g.fill(x, y + side, x + 1, y + h - side, c);
		g.fill(x + w - 1, y + side, x + w, y + h - side, c);
		if (inset == 2) {
			g.fill(x + 1, y + 1, x + 2, y + 2, c);
			g.fill(x + w - 2, y + 1, x + w - 1, y + 2, c);
			g.fill(x + 1, y + h - 2, x + 2, y + h - 1, c);
			g.fill(x + w - 2, y + h - 2, x + w - 1, y + h - 1, c);
		}
	}

	/** The ring shown around whatever the keyboard has selected. */
	public void focusRing(int x, int y, int w, int h, int radius) {
		if (smooth) {
			// One unit out, so its corner is one unit rounder to stay parallel.
			Smooth.outline(g, x - 1, y - 1, w + 2, h + 2, Smooth.radius(radius) + 1f, 1f, faded(Theme.TEXT), pixels);
			return;
		}
		outline(x - 1, y - 1, w + 2, h + 2, radius, Theme.TEXT);
	}

	public void icon(Icon icon, int x, int y, int color) {
		int c = faded(color);
		if (c >>> 24 == 0) {
			return;
		}
		if (smooth && icon == Icon.GLINT) {
			// Glint's own mark is drawn from its shape, not from the 12 by 12 drawing: it is
			// the one icon people know from elsewhere (the launcher), where it has no steps.
			Smooth.mark(g, x, y, Icon.SIZE - 1, c, pixels);
			return;
		}
		if (smooth) {
			// Made for exactly the screen pixels it covers and drawn one to one, on a whole pixel.
			int side = Math.max(Icon.SIZE, Math.round(Icon.SIZE * pixels));
			g.pose().pushMatrix();
			g.pose().scale(1f / pixels, 1f / pixels);
			g.blit(RenderPipelines.GUI_TEXTURED, IconAtlas.smooth(side), Math.round(x * pixels), Math.round(y * pixels),
					(float) (icon.ordinal() * side), 0f, side, side, side * Icon.values().length, side, c);
			g.pose().popMatrix();
			return;
		}
		IconAtlas.ensure();
		g.blit(RenderPipelines.GUI_TEXTURED, IconAtlas.TEXTURE, x, y, icon.ordinal() * Icon.SIZE, 0,
				Icon.SIZE, Icon.SIZE, IconAtlas.WIDTH, IconAtlas.HEIGHT, c);
	}

	/** A whole square texture, drawn into a square of {@code size}. */
	public void image(Identifier texture, int x, int y, int size, int textureSize) {
		int c = faded(0xFFFFFFFF);
		if (c >>> 24 != 0) {
			g.blit(RenderPipelines.GUI_TEXTURED, texture, x, y, 0f, 0f, size, size, textureSize, textureSize, textureSize, textureSize, c);
		}
	}

	/** Part of a texture (a rectangle given in the texture's own units), drawn into a rectangle. */
	public void imageRegion(Identifier texture, int x, int y, int w, int h, int u, int v, int regionW, int regionH, int textureW, int textureH) {
		int c = faded(0xFFFFFFFF);
		if (c >>> 24 != 0) {
			g.blit(RenderPipelines.GUI_TEXTURED, texture, x, y, u, v, w, h, regionW, regionH, textureW, textureH, c);
		}
	}

	/**
	 * An on/off switch, 18 by 10. {@code on} runs from 0 to 1 so the knob can slide; it is
	 * moved with the canvas rather than by whole pixels, which keeps the slide smooth.
	 */
	public void toggle(int x, int y, float on, float hover) {
		int track = mix(mix(Theme.BORDER, Theme.FAINT, hover * 0.5f), mix(Theme.ACCENT, Theme.ACCENT_HOVER, hover), on);
		if (smooth) {
			// A pill with a round knob.
			Smooth.fill(g, x, y, TOGGLE_WIDTH, TOGGLE_HEIGHT, TOGGLE_HEIGHT / 2f, faded(track), pixels);
			Smooth.fill(g, x + 2 + on * 8f, y + 2, 6, 6, 3f, faded(mix(Theme.MUTED, Theme.ON_ACCENT, on)), pixels);
			return;
		}
		round(x, y, TOGGLE_WIDTH, TOGGLE_HEIGHT, 1, track);
		g.pose().pushMatrix();
		g.pose().translate(x + 2 + on * 8f, y + 2);
		round(0, 0, 6, 6, 1, mix(Theme.MUTED, Theme.ON_ACCENT, on));
		g.pose().popMatrix();
	}

	public static final int TOGGLE_WIDTH = 18;
	public static final int TOGGLE_HEIGHT = 10;

	// ------------------------------------------------------------------ text

	/** The game leaves out text that is almost transparent; skip it rather than risk it drawing solid. */
	private boolean visible(int color) {
		return color >>> 24 >= 8;
	}

	public void text(String text, int x, int y, int color) {
		int c = faded(color);
		if (visible(c)) {
			g.text(font, text, x, y, c, false);
		}
	}

	public void text(FormattedCharSequence text, int x, int y, int color) {
		int c = faded(color);
		if (visible(c)) {
			g.text(font, text, x, y, c, false);
		}
	}

	/**
	 * The launcher's heading face at the size of ordinary text: wide and bold. For names,
	 * titles and the larger buttons. In the pixel look it is the font everything else is in.
	 */
	public Font wide() {
		return smooth ? Smooth.wide(net.minecraft.client.Minecraft.getInstance(), pixels) : font;
	}

	/** Bold at the ordinary width: what a row of buttons too narrow for {@link #wide} is written in. */
	public Font bold() {
		return smooth ? Smooth.bold(net.minecraft.client.Minecraft.getInstance(), pixels) : font;
	}

	/** Text in the heading face ({@link #wide}). */
	public void wideText(String text, int x, int y, int color) {
		Font usual = font;
		font = wide();
		text(text, x, y, color);
		font = usual;
	}

	public void wideTextCentered(String text, int centerX, int y, int color) {
		wideText(text, centerX - wide().width(text) / 2, y, color);
	}

	/** How much larger a screen's title is than ordinary text. */
	private static final float HEADING = Smooth.HEAD_SIZE / 9f;

	/**
	 * A screen's title: the heading face, half as large again as ordinary text.
	 *
	 * @param y the top of its capital letters
	 */
	public void heading(String text, int x, int y, int color) {
		if (smooth) {
			Font usual = font;
			font = Smooth.head(net.minecraft.client.Minecraft.getInstance(), pixels);
			// Every font's letters stand on a line 7 below where they are drawn, whatever their
			// size; the heading's capitals are 10 tall.
			text(text, x, y + 3, color);
			font = usual;
			return;
		}
		g.pose().pushMatrix();
		g.pose().translate(x, y);
		g.pose().scale(HEADING, HEADING);
		text(text, 0, 0, color);
		g.pose().popMatrix();
	}

	/** How wide {@link #heading} draws this. */
	public int headingWidth(String text) {
		return smooth ? Smooth.head(net.minecraft.client.Minecraft.getInstance(), pixels).width(text) : (int) Math.ceil(font.width(text) * HEADING);
	}

	public void textCentered(String text, int centerX, int y, int color) {
		text(text, centerX - font.width(text) / 2, y, color);
	}

	public void textRight(String text, int right, int y, int color) {
		text(text, right - font.width(text), y, color);
	}

	/**
	 * Break text into lines no wider than {@code maxWidth}, at spaces where it can and
	 * inside a word only when the word alone is too wide. Nothing is left out.
	 */
	public static java.util.List<String> wrap(Font font, String text, int maxWidth) {
		java.util.List<String> lines = new java.util.ArrayList<>();
		if (text == null || text.isEmpty()) {
			return lines;
		}
		int width = Math.max(maxWidth, font.width("W"));
		String rest = text.strip();
		while (!rest.isEmpty()) {
			if (font.width(rest) <= width) {
				lines.add(rest);
				break;
			}
			String head = font.plainSubstrByWidth(rest, width);
			int space = head.lastIndexOf(' ');
			int cut = space > 0 ? space : Math.max(1, head.length());
			lines.add(rest.substring(0, cut).stripTrailing());
			rest = rest.substring(cut).strip();
		}
		return lines;
	}

	/** Shorten text to fit a width, ending in an ellipsis if anything was cut. */
	public static String fit(Font font, String text, int maxWidth) {
		if (font.width(text) <= maxWidth) {
			return text;
		}
		String ellipsis = "...";
		return font.plainSubstrByWidth(text, Math.max(0, maxWidth - font.width(ellipsis))).stripTrailing() + ellipsis;
	}
}
