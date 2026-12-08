package dev.glintclient.theme;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The look chosen in the launcher's Appearance tab, which the launcher writes to the
 * folder it shares with the mod ({@code shared/appearance.json}; its side is
 * {@code Appearance::share} in {@code glint-core/src/config.rs}). The accent color is
 * applied to {@link Theme} here; the rest (background, weather) is kept for the screens
 * that draw them.
 *
 * <p>The file is small and local, so it is looked at once a second: changing the accent
 * in the launcher recolors a running game.
 */
public final class LauncherAppearance {
	private static final int LOOK_EVERY_TICKS = 20;
	/** Accent-colored text and icons have to be readable on the menu's background. */
	private static final float READABLE = 4.5f;
	private static final int WHITE = 0xFFFFFFFF;
	private static final int BLACK = 0xFF000000;

	private static Path file = find();
	/** The file's modification time when it was last read. */
	private static long known = -1;
	private static int ticksToLook;
	private static JsonObject current = new JsonObject();

	private LauncherAppearance() {
	}

	private static Path find() {
		String folder = System.getProperty("glintclient.shared");
		return folder == null || folder.isBlank() ? null : Path.of(folder, "appearance.json");
	}

	/** Read the look from this file instead. For tests. */
	public static void use(Path path) {
		file = path;
		known = -1;
		ticksToLook = 0;
	}

	/** Everything the launcher saved, as it wrote it; empty when started without the launcher. */
	public static JsonObject current() {
		return current;
	}

	/** Called every tick: picks up a change made in the launcher while the game runs. */
	public static void tick() {
		if (--ticksToLook <= 0) {
			ticksToLook = LOOK_EVERY_TICKS;
			load();
		}
	}

	/** Read the file if it has changed since it was last read. Returns whether it had. */
	public static boolean load() {
		if (file == null) {
			return false;
		}
		try {
			if (!Files.exists(file)) {
				return false;
			}
			long modified = Files.getLastModifiedTime(file).toMillis();
			if (modified == known) {
				return false;
			}
			known = modified;
			JsonElement parsed = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
			if (parsed.isJsonObject()) {
				current = parsed.getAsJsonObject();
				apply(current);
				return true;
			}
		} catch (IOException | RuntimeException e) {
			// Half-written or unreadable: keep the colors as they are and look again later.
		}
		return false;
	}

	private static void apply(JsonObject json) {
		JsonElement accent = json.get("accent");
		Integer picked = accent != null && accent.isJsonPrimitive() ? Theme.parseHex(accent.getAsString()) : null;
		if (picked == null) {
			return;
		}
		launcherAccent = picked | BLACK;
		if (!ownAccent) {
			Theme.accent(launcherAccent);
		}
	}

	/** The accent chosen in the launcher, or null if it has not said. */
	private static Integer launcherAccent;
	/** Whether the game has an accent of its own, chosen in Glint's menu, which the launcher's then leaves alone. */
	private static boolean ownAccent;

	public static Integer launcherAccent() {
		return launcherAccent;
	}

	/** Use an accent chosen in the game (or, with null, go back to the launcher's). */
	public static void ownAccent(Integer color) {
		ownAccent = color != null;
		if (color != null) {
			Theme.accent(color);
		} else {
			Theme.accent(launcherAccent != null ? launcherAccent : Theme.builtInAccent());
		}
	}

	/**
	 * The accent as the game shows it, the hover shade, and the color for text on it. A
	 * picked color too dark to read on the menu's background is lightened, keeping its
	 * hue, only as far as it takes; the launcher does the same for its dark theme.
	 */
	public static int[] accent(int picked, int background) {
		int accent = picked;
		// Toward white on a dark background, toward black on a light one.
		boolean light = luminance(background) > 0.4;
		for (int step = 1; step <= 50 && contrast(accent, background) < (light ? 3.4f : READABLE); step++) {
			accent = mix(picked, light ? BLACK : WHITE, step / 50f);
		}
		// Text on the accent: near-black tinted with it, or white, whichever reads better.
		int dark = mix(accent, BLACK, 0.88f);
		int on = contrast(dark, accent) >= contrast(WHITE, accent) ? dark : WHITE;
		return new int[] {accent, mix(accent, light ? BLACK : WHITE, light ? 0.14f : 0.22f), on};
	}

	private static int mix(int from, int to, float amount) {
		int r = Math.round(((from >> 16) & 0xFF) + (((to >> 16) & 0xFF) - ((from >> 16) & 0xFF)) * amount);
		int g = Math.round(((from >> 8) & 0xFF) + (((to >> 8) & 0xFF) - ((from >> 8) & 0xFF)) * amount);
		int b = Math.round((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * amount);
		return BLACK | r << 16 | g << 8 | b;
	}

	private static double luminance(int color) {
		return 0.2126 * channel((color >> 16) & 0xFF) + 0.7152 * channel((color >> 8) & 0xFF) + 0.0722 * channel(color & 0xFF);
	}

	private static double channel(int value) {
		double c = value / 255.0;
		return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
	}

	static float contrast(int a, int b) {
		double la = luminance(a);
		double lb = luminance(b);
		return (float) ((Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05));
	}
}
