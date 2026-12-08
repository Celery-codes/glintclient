package dev.glintclient;

import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ChoiceSetting;
import dev.glintclient.config.ColorSetting;
import dev.glintclient.config.ConfigStore;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.KeySetting;
import dev.glintclient.config.Setting;
import dev.glintclient.feature.Category;
import dev.glintclient.feature.Feature;
import dev.glintclient.feature.FeatureRegistry;
import dev.glintclient.ui.Canvas;
import dev.glintclient.ui.Icon;
import dev.glintclient.ui.MenuScale;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The parts of the menu that can be checked without the game running. */
class MenuTest {
	enum Mode {
		FAST("Fast"), FANCY("Fancy");

		private final String label;

		Mode(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	static final class Sample extends Feature {
		final List<String> changes = new ArrayList<>();
		final BoolSetting loose = setting(new BoolSetting("loose", "Loose", "", false));
		final KeySetting key;
		final ColorSetting solid;
		final ColorSetting clear;
		final ChoiceSetting<Mode> mode;
		final FloatSetting size;

		Sample() {
			super("sample", "Sample", "A sample", Category.QOL, true);
			group("Keys");
			key = setting(new KeySetting("key", "Key", "", "key.keyboard.right.shift"));
			group("Look");
			solid = setting(new ColorSetting("solid", "Solid", "", 0x00336699));
			clear = setting(new ColorSetting("clear", "Clear", "", 0x80336699, true));
			mode = setting(new ChoiceSetting<>("mode", "Mode", "", Mode.FAST));
			size = setting(new FloatSetting("size", "Size", "", 1f, 0.5f, 2f, 0.25f, "x"));
		}

		@Override
		protected void settingChanged(Setting<?> setting) {
			changes.add(setting.id());
		}
	}

	// ----------------------------------------------------------------- scale

	@Test
	void menuFollowsTheGuiScaleWhereItsLayoutFits() {
		// 1080p: every GUI scale from 2 to 4 is used as it is.
		assertEquals(2, MenuScale.pixels(1920, 1080, 2));
		assertEquals(3, MenuScale.pixels(1920, 1080, 3));
		assertEquals(4, MenuScale.pixels(1920, 1080, 4));
	}

	@Test
	void menuIsNeverTinyOrTooBigToFit() {
		// GUI scale 1 at 1080p would be tiny: it is drawn at 2.
		assertEquals(2, MenuScale.pixels(1920, 1080, 1));
		// A GUI scale too large for the window is brought down until the layout fits.
		assertEquals(4, MenuScale.pixels(1920, 1080, 6));
		// The game's default window: GUI scale 1 still fills most of it, so it is honored;
		// anything above 2 wouldn't fit.
		assertEquals(1, MenuScale.pixels(854, 480, 1));
		assertEquals(2, MenuScale.pixels(854, 480, 2));
		assertEquals(2, MenuScale.pixels(854, 480, 4));
		// 4K at GUI scale 2 would leave the menu small in the middle of the screen.
		assertEquals(3, MenuScale.pixels(3840, 2160, 2));
		// A window smaller than the layout still gets a whole pixel.
		assertEquals(1, MenuScale.pixels(300, 200, 3));
	}

	@Test
	void layoutAlwaysHasItsMinimumRoom() {
		for (int width = 854; width <= 3840; width += 37) {
			for (int scale = 1; scale <= 8; scale++) {
				int height = width * 9 / 16;
				int pixels = MenuScale.pixels(width, height, scale);
				assertTrue(width / pixels >= MenuScale.MIN_WIDTH, width + " wide at " + scale);
				assertTrue(height / pixels >= MenuScale.MIN_HEIGHT, height + " high at " + scale);
			}
		}
	}

	// -------------------------------------------------------------- settings

	@Test
	void settingsRememberTheirGroup() {
		Sample sample = new Sample();
		assertEquals("", sample.loose.group());
		assertEquals("Keys", sample.key.group());
		assertEquals("Look", sample.solid.group());
		assertEquals("Look", sample.size.group());
	}

	@Test
	void aFeatureHearsWhichSettingChanged() {
		Sample sample = new Sample();
		sample.loose.toggle();
		sample.mode.select(1);
		// Setting the value it already has isn't a change.
		sample.mode.select(1);
		assertEquals(List.of("loose", "mode"), sample.changes);
	}

	@Test
	void keySettingHoldsTheGamesKeyName() {
		KeySetting key = new KeySetting("key", "Key", "", "key.keyboard.right.shift");
		assertTrue(key.isBound());
		key.set("key.keyboard.g");
		assertEquals(new JsonPrimitive("key.keyboard.g"), key.toJson());
		key.set("  ");
		assertFalse(key.isBound());
		assertEquals(KeySetting.NONE, key.get());
		key.fromJson(new JsonPrimitive(12));
		assertEquals(KeySetting.NONE, key.get());
		key.fromJson(new JsonPrimitive("key.mouse.4"));
		assertEquals("key.mouse.4", key.get());
	}

	@Test
	void aSettingTheGameStoresIsLeftOutOfTheConfig() {
		Sample sample = new Sample();
		sample.key.notPersisted();
		FeatureRegistry registry = new FeatureRegistry();
		registry.register(sample);
		ConfigStore store = new ConfigStore(Path.of("unused.json"), registry);

		JsonObject saved = store.toJson().getAsJsonObject("features").getAsJsonObject("sample").getAsJsonObject("settings");
		assertFalse(saved.has("key"));
		assertTrue(saved.has("mode"));

		// And a value for it in an old or hand-edited file is ignored.
		saved.addProperty("key", "key.keyboard.g");
		saved.addProperty("mode", "fancy");
		JsonObject root = new JsonObject();
		JsonObject features = new JsonObject();
		JsonObject entry = new JsonObject();
		entry.add("settings", saved);
		features.add("sample", entry);
		root.add("features", features);
		store.apply(root);
		assertEquals("key.keyboard.right.shift", sample.key.get());
		assertEquals(Mode.FANCY, sample.mode.get());
	}

	@Test
	void colorsAreOpaqueUnlessTheSettingAllowsAlpha() {
		Sample sample = new Sample();
		assertEquals(0xFF336699, sample.solid.get());
		sample.solid.set(0x10ABCDEF);
		assertEquals(0xFFABCDEF, sample.solid.get());
		assertEquals(0x80336699, sample.clear.get());
		sample.clear.set(0x10ABCDEF);
		assertEquals(0x10ABCDEF, sample.clear.get());
	}

	@Test
	void choicesAndSlidersCanBeDrivenByIndexAndStep() {
		Sample sample = new Sample();
		assertArrayEquals(new String[] {"Fast", "Fancy"}, sample.mode.labels());
		sample.mode.select(1);
		assertEquals(1, sample.mode.index());
		sample.mode.select(7);
		assertEquals(Mode.FANCY, sample.mode.get());

		sample.size.nudge(2);
		assertEquals(1.5f, sample.size.get());
		sample.size.nudge(-10);
		assertEquals(0.5f, sample.size.get());
	}

	// ---------------------------------------------------------------- color

	@Test
	void hsvRoundTrips() {
		int[] colors = {0xFFFF0000, 0xFF00FF00, 0xFF0000FF, 0xFFF2C14E, 0xFF123456, 0xFFFFFFFF, 0xFF000000, 0xFF808080};
		float[] hsv = new float[3];
		for (int color : colors) {
			Canvas.toHsv(color, hsv);
			assertEquals(Integer.toHexString(color), Integer.toHexString(Canvas.hsv(hsv[0], hsv[1], hsv[2])));
		}
		assertEquals(0xFFFF0000, Canvas.hsv(0f, 1f, 1f));
		assertEquals(0xFF00FFFF, Canvas.hsv(0.5f, 1f, 1f));
	}

	@Test
	void mixBlendsEveryChannel() {
		assertEquals(0xFF000000, Canvas.mix(0xFF000000, 0xFFFFFFFF, 0f));
		assertEquals(0xFFFFFFFF, Canvas.mix(0xFF000000, 0xFFFFFFFF, 1f));
		assertEquals(0x80808080, Canvas.mix(0x00000000, 0xFFFFFFFF, 0.5f));
	}

	// ----------------------------------------------------------------- icons

	@Test
	void everyIconIsDrawnAndDistinct() {
		List<String> seen = new ArrayList<>();
		for (Icon icon : Icon.values()) {
			StringBuilder shape = new StringBuilder();
			int filled = 0;
			for (int y = 0; y < Icon.SIZE; y++) {
				for (int x = 0; x < Icon.SIZE; x++) {
					boolean on = icon.filled(x, y);
					shape.append(on ? '#' : '.');
					filled += on ? 1 : 0;
				}
			}
			assertTrue(filled >= 10, icon + " is nearly empty");
			assertFalse(seen.contains(shape.toString()), icon + " repeats another icon");
			seen.add(shape.toString());
		}
	}
}
