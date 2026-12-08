package dev.glintclient;

import dev.glintclient.theme.LauncherAppearance;
import dev.glintclient.theme.Theme;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LauncherAppearanceTest {
	private int accent;
	private int hover;
	private int on;

	@BeforeEach
	void remember() {
		accent = Theme.ACCENT;
		hover = Theme.ACCENT_HOVER;
		on = Theme.ON_ACCENT;
	}

	@AfterEach
	void restore() {
		LauncherAppearance.use(null);
		Theme.ACCENT = accent;
		Theme.ACCENT_HOVER = hover;
		Theme.ON_ACCENT = on;
	}

	@Test
	void theLaunchersAccentBecomesTheGames(@TempDir Path dir) throws Exception {
		assertFalse(LauncherAppearance.load(), "with no shared folder there is nothing to read");

		Path file = dir.resolve("appearance.json");
		LauncherAppearance.use(file);
		assertFalse(LauncherAppearance.load(), "nor before the launcher has written the file");

		// As the launcher writes it: the whole Appearance, of which the game uses the accent.
		Files.writeString(file, "{\"theme\":\"light\",\"accent\":\"#4FD6CB\",\"background\":\"taiga\"}");
		assertTrue(LauncherAppearance.load());
		assertEquals(0xFF4FD6CB, Theme.ACCENT, "a bright accent is used as picked");
		assertNotEquals(Theme.ACCENT, Theme.ACCENT_HOVER);
		assertEquals("taiga", LauncherAppearance.current().get("background").getAsString());
		assertFalse(LauncherAppearance.load(), "an unchanged file isn't read twice");

		// Changed in the launcher while the game runs.
		Files.writeString(file, "{\"accent\":\"#101830\"}");
		Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis() + 5000));
		assertTrue(LauncherAppearance.load());
		assertNotEquals(0xFF101830, Theme.ACCENT, "a color too dark to read on the menu is lightened");
		assertTrue(contrast(Theme.ON_ACCENT, Theme.ACCENT) >= 4.5f, "and text on it stays readable");

		int before = Theme.ACCENT;
		Files.writeString(file, "{\"accent\":\"nonsense\"");
		Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis() + 10000));
		assertFalse(LauncherAppearance.load(), "a broken file changes nothing");
		assertEquals(before, Theme.ACCENT);
	}

	@Test
	void textOnTheAccentIsReadable() {
		int background = 0xFF0C1018;
		for (int picked : new int[] {0xFFF2C14E, 0xFFEC5B52, 0xFF5B9CF5, 0xFFCBD3E1, 0xFF000000, 0xFF202040, 0xFFFFFFFF}) {
			int[] colors = LauncherAppearance.accent(picked, background);
			assertTrue(contrast(colors[0], background) >= 4.5f, "accent readable on the menu: " + Theme.toHex(picked));
			assertTrue(contrast(colors[2], colors[0]) >= 4.5f, "text readable on the accent: " + Theme.toHex(picked));
		}
	}

	private static float contrast(int a, int b) {
		double la = luminance(a);
		double lb = luminance(b);
		return (float) ((Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05));
	}

	private static double luminance(int color) {
		double total = 0;
		double[] weights = {0.2126, 0.7152, 0.0722};
		for (int i = 0; i < 3; i++) {
			double c = ((color >> (16 - i * 8)) & 0xFF) / 255.0;
			total += weights[i] * (c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4));
		}
		return total;
	}
}
