package dev.glintclient.theme;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Colors shared with the launcher. They come from {@code branding/tokens.json}, which
 * the build copies into the mod, so the two can't drift apart. The values here are only
 * the fallback if that file is missing or unreadable.
 */
public final class Theme {
	public static int ACCENT = 0xFFA78BFA;
	public static int ACCENT_HOVER = 0xFFB9A2FB;
	public static int ON_ACCENT = 0xFF15111F;
	public static int BG = 0xFF101013;
	public static int SURFACE = 0xFF17171C;
	public static int RAISED = 0xFF1F1F26;
	public static int BORDER = 0xFF2B2B34;
	public static int TEXT = 0xFFECECF1;
	public static int MUTED = 0xFF9C9CAA;
	public static int FAINT = 0xFF6C6C7A;
	public static int DANGER = 0xFFF87171;

	/** The look of Glint's menu. Each is a set of colors; the two Minecraft ones also mean the game's font and stepped corners. */
	public enum Look {
		DARK("Dark"),
		LIGHT("Light"),
		GLASS("Glass"),
		MINECRAFT("Minecraft"),
		MINECRAFT_DARK("Minecraft Dark");

		private final String label;

		Look(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}

		/** Whether this is one of the looks in the game's own style: its font, stepped corners, raised panels. */
		public boolean pixel() {
			return this == MINECRAFT || this == MINECRAFT_DARK;
		}
	}

	/** The face ordinary text is set in, in the smooth looks. Headings keep the launcher's wide face. */
	public enum Typeface {
		INTER("Inter", ""),
		FIGTREE("Figtree", "figtree_");

		private final String label;
		private final String prefix;

		Typeface(String label, String prefix) {
			this.label = label;
			this.prefix = prefix;
		}

		@Override
		public String toString() {
			return label;
		}

		/** What its font files' names start with: {@code font/<prefix>text_N.json} and {@code <prefix>bold_N.json}. */
		public String prefix() {
			return prefix;
		}
	}

	/** The dark colors, which everything outside the menu is drawn in: {bg, surface, raised, border, text, muted, faint, danger}. */
	private static int[] base = {BG, SURFACE, RAISED, BORDER, TEXT, MUTED, FAINT, DANGER};
	/** The accent as picked, before it is fitted to a background. */
	private static int pickedAccent = ACCENT;
	private static int[] baseAccent = {ACCENT, ACCENT_HOVER, ON_ACCENT};
	private static Look entered;

	private Theme() {
	}

	/** The colors of a look, in the order of {@link #base}. */
	public static int[] colors(Look look) {
		return switch (look) {
			case DARK -> base;
			case LIGHT -> new int[] {0xFFF3F4F8, 0xFFFFFFFF, 0xFFE8EAF1, 0xFFD3D7E1, 0xFF161922, 0xFF4E5566, 0xFF858C9D, 0xFFD23B3B};
			// See-through: the game shows behind it, blurred.
			case GLASS -> new int[] {0x8C0B0E16, 0x1EFFFFFF, 0x36FFFFFF, 0x3CFFFFFF, 0xFFFFFFFF, 0xD0FFFFFF, 0x96FFFFFF, 0xFFFF8585};
			// The grey of the game's own inventory, with its dark lettering.
			case MINECRAFT -> new int[] {0xFFC6C6C6, 0xFFB1B1B1, 0xFF9D9D9D, 0xFF555555, 0xFF222222, 0xFF3F3F3F, 0xFF5E5E5E, 0xFFA02020};
			// The same panels in the dark grey of the game's darker screens, with light lettering.
			case MINECRAFT_DARK -> new int[] {0xFF2E2E2E, 0xFF3A3A3A, 0xFF484848, 0xFF171717, 0xFFE6E6E6, 0xFFB4B4B4, 0xFF8C8C8C, 0xFFFF6E6E};
		};
	}

	/** What accent-colored text has to be readable on, in a look. */
	public static int backdrop(Look look) {
		return look == Look.GLASS ? 0xFF1A1E28 : colors(look)[0] | 0xFF000000;
	}

	/** The accent was picked anew (in the launcher, or in Glint's own settings). */
	public static void accent(int picked) {
		pickedAccent = picked | 0xFF000000;
		baseAccent = LauncherAppearance.accent(pickedAccent, base[0]);
		if (entered == null) {
			ACCENT = baseAccent[0];
			ACCENT_HOVER = baseAccent[1];
			ON_ACCENT = baseAccent[2];
		} else {
			enter(entered);
		}
	}

	/** The accent Glint comes with, for when neither the launcher nor the player has picked one. */
	private static int builtInAccent = ACCENT;

	public static int builtInAccent() {
		return builtInAccent;
	}

	/** The accent as it was picked. */
	public static int pickedAccent() {
		return pickedAccent;
	}

	/**
	 * Draw in a look's colors from here until {@link #leave}. Only Glint's menu does this:
	 * the HUD and the screens drawn over a picture stay in the dark colors.
	 */
	public static void enter(Look look) {
		entered = look;
		int[] c = colors(look);
		BG = c[0];
		SURFACE = c[1];
		RAISED = c[2];
		BORDER = c[3];
		TEXT = c[4];
		MUTED = c[5];
		FAINT = c[6];
		DANGER = c[7];
		int[] accent = look == Look.DARK ? baseAccent : LauncherAppearance.accent(pickedAccent, backdrop(look));
		ACCENT = accent[0];
		ACCENT_HOVER = accent[1];
		ON_ACCENT = accent[2];
	}

	public static void leave() {
		if (entered == null) {
			return;
		}
		entered = null;
		BG = base[0];
		SURFACE = base[1];
		RAISED = base[2];
		BORDER = base[3];
		TEXT = base[4];
		MUTED = base[5];
		FAINT = base[6];
		DANGER = base[7];
		ACCENT = baseAccent[0];
		ACCENT_HOVER = baseAccent[1];
		ON_ACCENT = baseAccent[2];
	}

	public static void load() {
		try (InputStream in = Theme.class.getResourceAsStream("/assets/glintclient/tokens.json")) {
			if (in == null) {
				return;
			}
			JsonObject colors = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8))
					.getAsJsonObject()
					.getAsJsonObject("color");
			ACCENT = color(colors, "accent", ACCENT);
			ACCENT_HOVER = color(colors, "accentHover", ACCENT_HOVER);
			ON_ACCENT = color(colors, "onAccent", ON_ACCENT);
			BG = color(colors, "bg", BG);
			SURFACE = color(colors, "surface", SURFACE);
			RAISED = color(colors, "raised", RAISED);
			BORDER = color(colors, "border", BORDER);
			TEXT = color(colors, "text", TEXT);
			MUTED = color(colors, "muted", MUTED);
			FAINT = color(colors, "faint", FAINT);
			DANGER = color(colors, "danger", DANGER);
		} catch (Exception e) {
			// Keep the built-in colors: a broken theme file shouldn't stop the game.
		}
		base = new int[] {BG, SURFACE, RAISED, BORDER, TEXT, MUTED, FAINT, DANGER};
		pickedAccent = ACCENT;
		builtInAccent = ACCENT;
		baseAccent = new int[] {ACCENT, ACCENT_HOVER, ON_ACCENT};
	}

	private static int color(JsonObject colors, String name, int fallback) {
		if (colors == null || !colors.has(name)) {
			return fallback;
		}
		Integer parsed = parseHex(colors.get(name).getAsString());
		return parsed != null ? parsed : fallback;
	}

	/** Parses {@code #RRGGBB} or {@code #AARRGGBB} into an ARGB int, or null if it isn't one. */
	public static Integer parseHex(String text) {
		if (text == null) {
			return null;
		}
		String hex = text.startsWith("#") ? text.substring(1) : text;
		try {
			if (hex.length() == 6) {
				return 0xFF000000 | Integer.parseInt(hex, 16);
			}
			if (hex.length() == 8) {
				return (int) Long.parseLong(hex, 16);
			}
		} catch (NumberFormatException e) {
			// Falls through to null.
		}
		return null;
	}

	public static String toHex(int argb) {
		return String.format("#%08X", argb);
	}

	/** The same color with a different opacity (0 to 255). */
	public static int withAlpha(int color, int alpha) {
		return (color & 0x00FFFFFF) | (alpha << 24);
	}
}
