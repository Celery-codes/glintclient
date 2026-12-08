package dev.glintclient.ui.title;

import dev.glintclient.GlintClient;
import dev.glintclient.theme.Theme;
import dev.glintclient.ui.Canvas;
import dev.glintclient.ui.Icon;
import net.minecraft.client.Minecraft;
import dev.glintclient.ui.Smooth;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Glint's loading screens.
 *
 * <p>The first, while the game starts (and whenever resources reload), is the game's
 * {@code LoadingOverlay} with its drawing swapped: Glint's mark and name on the theme's
 * background, and a progress bar in the accent. The game has no font or textures loaded
 * when it first shows, so everything on it is plain filled rectangles, the letters
 * included.
 *
 * <p>The others (loading a world, connecting, saving) keep the game's screens and what
 * they say, over a plain Glint background instead of the game's panorama; or, if the
 * player chooses, over the title screen's picture, dimmed.
 */
public final class GlintLoading {
	/** G, L, I, N, T as 5 by 7 drawings: there is no font to write with yet. */
	private static final String[][] LETTERS = {
			{".###.", "#...#", "#....", "#.###", "#...#", "#...#", ".###."},
			{"#....", "#....", "#....", "#....", "#....", "#....", "#####"},
			{"#####", "..#..", "..#..", "..#..", "..#..", "..#..", "#####"},
			{"#...#", "##..#", "#.#.#", "#..##", "#...#", "#...#", "#...#"},
			{"#####", "..#..", "..#..", "..#..", "..#..", "..#..", "..#.."},
	};

	private static int startupFrames;
	private static int backdropFrames;

	private GlintLoading() {
	}

	/** Whether Glint draws the loading screens. False until the mod has started, and when switched off. */
	public static boolean on() {
		GlintClient glint = GlintClient.get();
		return glint != null && glint.settings().customLoading.get();
	}

	/** The color behind the startup screen. */
	public static int background() {
		return Theme.BG;
	}

	/** How many frames of each kind Glint has drawn, for tests. */
	public static int startupFrames() {
		return startupFrames;
	}

	public static int backdropFrames() {
		return backdropFrames;
	}

	private static int faded(int color, float alpha) {
		return color & 0x00FFFFFF | Math.round((color >>> 24) * Math.max(0f, Math.min(1f, alpha))) << 24;
	}

	/** Glint's mark, its middle at {@code centerX}, each of its 12 by 12 pixels drawn {@code cell} wide. */
	private static void mark(GuiGraphicsExtractor g, int centerX, int top, int cell, int color) {
		// The drawing sits half a pixel left of its box's middle; this centers the star itself.
		int left = centerX - cell * 11 / 2;
		if (Smooth.on()) {
			try {
				Smooth.mark(g, left, top, cell * 11, color, Math.max(1, Minecraft.getInstance().getWindow().getGuiScale()));
				return;
			} catch (RuntimeException e) {
				// Too early in the game's start for a texture of Glint's own: the stepped mark needs none.
			}
		}
		for (int y = 0; y < Icon.SIZE; y++) {
			for (int x = 0; x < Icon.SIZE; x++) {
				if (Icon.GLINT.filled(x, y)) {
					g.fill(left + x * cell, top + y * cell, left + (x + 1) * cell, top + (y + 1) * cell, color);
				}
			}
		}
	}

	/** The startup screen's middle: the mark with "GLINT" under it. */
	public static void startup(GuiGraphicsExtractor g, float alpha) {
		startupFrames++;
		int width = g.guiWidth();
		int height = g.guiHeight();
		int cell = Math.max(2, Math.min(width, height) / 70);
		int letter = Math.max(1, cell / 2);
		int markTop = height / 2 - cell * 9;
		mark(g, width / 2, markTop, cell, faded(Theme.ACCENT, alpha));

		int text = faded(Theme.TEXT, alpha);
		if (Smooth.on()) {
			// Glint's name as the launcher writes it, drawn from the letters' shapes: no font is needed.
			float capital = cell * 3.5f;
			try {
				if (Smooth.wordmark(g, width / 2f - Smooth.wordmarkWidth(capital) / 2f, markTop + cell * 14, capital, text,
						Math.max(1, Minecraft.getInstance().getWindow().getGuiScale()))) {
					return;
				}
			} catch (RuntimeException e) {
				// Too early in the game's start for a texture of Glint's own: the letters below need none.
			}
		}
		// Letters five wide with three between them: set wide, like the launcher's headings.
		int advance = letter * 8;
		int left = width / 2 - (advance * LETTERS.length - letter * 3) / 2;
		int top = markTop + cell * 14;
		for (int i = 0; i < LETTERS.length; i++) {
			for (int y = 0; y < 7; y++) {
				for (int x = 0; x < 5; x++) {
					if (LETTERS[i][y].charAt(x) == '#') {
						int x0 = left + i * advance + x * letter;
						g.fill(x0, top + y * letter, x0 + letter, top + (y + 1) * letter, text);
					}
				}
			}
		}
	}

	/** The startup screen's progress bar, in the box the game gives its own. */
	public static void bar(GuiGraphicsExtractor g, int left, int top, int right, int bottom, float progress, float alpha) {
		// A slim bar through the middle of the game's taller box.
		int thickness = Math.max(2, (bottom - top) / 3);
		int y = (top + bottom - thickness) / 2;
		g.fill(left, y, right, y + thickness, faded(Theme.BORDER, alpha));
		int filled = Math.round((right - left) * Math.max(0f, Math.min(1f, progress)));
		if (filled > 0) {
			g.fill(left, y, left + filled, y + thickness, faded(Theme.ACCENT, alpha));
		}
	}

	/**
	 * What is behind a loading screen: Glint's plain background (or the title screen's
	 * picture, dimmed so the game's words read on it) and Glint's mark in the corner. Returns false when Glint's loading screens are off.
	 */
	public static boolean backdrop(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		if (!on()) {
			return false;
		}
		backdropFrames++;
		int width = g.guiWidth();
		int height = g.guiHeight();
		// Plain, like the startup screen, unless the player asked for the title screen's picture here too.
		if (!GlintClient.get().settings().loadingBackground.get() || !Backgrounds.draw(g, width, height, 0f, 0f, 0xFF5A5F6B)) {
			g.fillGradient(0, 0, width, height, Theme.BG, Theme.SURFACE);
		}
		Canvas c = GlintTitle.canvas(g);
		c.icon(Icon.GLINT, 10, 9, Theme.ACCENT);
		c.wideText("Glint", 26, 11, Theme.TEXT);
		return true;
	}
}
