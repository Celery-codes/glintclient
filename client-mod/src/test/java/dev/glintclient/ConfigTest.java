package dev.glintclient;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ChoiceSetting;
import dev.glintclient.config.ColorSetting;
import dev.glintclient.config.ConfigStore;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.feature.Category;
import dev.glintclient.feature.Feature;
import dev.glintclient.feature.FeatureRegistry;
import dev.glintclient.hud.HudPosition;
import dev.glintclient.theme.Theme;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigTest {
	enum Mode { FAST, FANCY }

	/** A feature with one setting of each kind and a HUD position, without needing the game. */
	static final class Sample extends Feature {
		final BoolSetting flag = setting(new BoolSetting("flag", "Flag", "", false));
		final FloatSetting size = setting(new FloatSetting("size", "Size", "", 1f, 0.5f, 3f, 0.25f, "x"));
		final ColorSetting color = setting(new ColorSetting("color", "Color", "", 0xFFFFFFFF, true));
		final ChoiceSetting<Mode> mode = setting(new ChoiceSetting<>("mode", "Mode", "", Mode.FAST));
		final HudPosition position = new HudPosition(HudPosition.AnchorX.LEFT, HudPosition.AnchorY.TOP, 4, 4, 1f);

		Sample(String id) {
			super(id, "Sample", "A sample", Category.HUD, true);
		}

		@Override
		public void writeExtra(JsonObject json) {
			json.add("hud", position.toJson());
		}

		@Override
		public void readExtra(JsonObject json) {
			if (json.has("hud") && json.get("hud").isJsonObject()) {
				position.fromJson(json.getAsJsonObject("hud"));
			}
		}
	}

	private static FeatureRegistry registryWith(Sample... samples) {
		FeatureRegistry registry = new FeatureRegistry();
		for (Sample sample : samples) {
			registry.register(sample);
		}
		return registry;
	}

	@Test
	void savesAndLoadsEverything(@TempDir Path dir) throws IOException {
		Path file = dir.resolve("config").resolve("glintclient.json");
		Sample original = new Sample("sample");
		ConfigStore store = new ConfigStore(file, registryWith(original));
		assertFalse(store.isDirty());

		original.enabled.set(false);
		original.flag.set(true);
		original.size.set(2.25f);
		original.color.set(0x80A78BFA);
		original.mode.set(Mode.FANCY);
		original.position.anchorX = HudPosition.AnchorX.RIGHT;
		original.position.offsetY = 30;
		original.position.scale = 1.5f;
		assertTrue(store.isDirty());
		store.saveIfDirty();
		assertFalse(store.isDirty());
		assertTrue(Files.exists(file));
		assertFalse(Files.exists(file.resolveSibling("glintclient.json.tmp")));

		Sample loaded = new Sample("sample");
		ConfigStore second = new ConfigStore(file, registryWith(loaded));
		second.load();
		assertFalse(loaded.isEnabled());
		assertTrue(loaded.flag.get());
		assertEquals(2.25f, loaded.size.get());
		assertEquals(0x80A78BFA, loaded.color.get());
		assertEquals(Mode.FANCY, loaded.mode.get());
		assertEquals(HudPosition.AnchorX.RIGHT, loaded.position.anchorX);
		assertEquals(30, loaded.position.offsetY);
		assertEquals(1.5f, loaded.position.scale);
		// Loading isn't a change that needs saving again.
		assertFalse(second.isDirty());
	}

	@Test
	void badValuesAreIgnoredNotFatal() {
		Sample sample = new Sample("sample");
		ConfigStore store = new ConfigStore(Path.of("unused.json"), registryWith(sample));
		store.apply(JsonParser.parseString("""
				{"features": {
				  "sample": {
				    "enabled": "yes",
				    "settings": {"flag": 3, "size": "big", "color": "purple", "mode": "turbo", "gone": true},
				    "hud": {"anchor_x": "sideways", "x": "far", "scale": 400}
				  },
				  "removed_feature": {"enabled": true}
				}}""").getAsJsonObject());
		assertTrue(sample.isEnabled());
		assertFalse(sample.flag.get());
		assertEquals(1f, sample.size.get());
		assertEquals(0xFFFFFFFF, sample.color.get());
		assertEquals(Mode.FAST, sample.mode.get());
		assertEquals(HudPosition.AnchorX.LEFT, sample.position.anchorX);
		assertEquals(4, sample.position.offsetX);
		// A number is a number, but an absurd one is clamped.
		assertEquals(HudPosition.MAX_SCALE, sample.position.scale);

		// Entirely the wrong shape.
		store.apply(JsonParser.parseString("{\"features\": []}").getAsJsonObject());
		store.apply(new JsonObject());
	}

	@Test
	void missingFileIsFineAndCorruptFileIsReported(@TempDir Path dir) throws IOException {
		Path file = dir.resolve("glintclient.json");
		ConfigStore store = new ConfigStore(file, registryWith(new Sample("sample")));
		store.load();

		Files.writeString(file, "{ this is not json");
		assertThrows(IOException.class, store::load);
		// The broken file is left for the user to look at, not overwritten.
		assertEquals("{ this is not json", Files.readString(file));
	}

	@Test
	void slidersClampAndSnap() {
		FloatSetting size = new FloatSetting("size", "Size", "", 1f, 0.5f, 3f, 0.25f, "x");
		size.set(99f);
		assertEquals(3f, size.get());
		size.set(1.1f);
		assertEquals(1f, size.get());
		size.set(1.13f);
		assertEquals(1.25f, size.get());
		size.setFraction(0.5f);
		assertEquals(1.75f, size.get());
		assertEquals(0.5f, size.fraction());
		assertEquals("1.75x", size.display());
		size.set(2f);
		assertEquals("2.0x", size.display());
		size.set(Float.NaN);
		assertEquals(1f, size.get());

		FloatSetting percent = new FloatSetting("p", "P", "", 80f, 0f, 100f, 1f, "%");
		assertEquals("80%", percent.display());
	}

	@Test
	void settingsOnlyReportRealChanges() {
		BoolSetting flag = new BoolSetting("flag", "Flag", "", false);
		int[] changes = {0};
		flag.onChange(() -> changes[0]++);
		flag.set(false);
		assertEquals(0, changes[0]);
		flag.toggle();
		flag.set(true);
		assertEquals(1, changes[0]);
		flag.reset();
		assertEquals(2, changes[0]);
		flag.fromJson(new JsonPrimitive("true"));
		assertEquals(2, changes[0]);
	}

	@Test
	void choicesCycleAndWrap() {
		ChoiceSetting<Mode> mode = new ChoiceSetting<>("mode", "Mode", "", Mode.FAST);
		mode.cycle(1);
		assertEquals(Mode.FANCY, mode.get());
		mode.cycle(1);
		assertEquals(Mode.FAST, mode.get());
		mode.cycle(-1);
		assertEquals(Mode.FANCY, mode.get());
		assertEquals("fancy", mode.toJson().getAsString());
	}

	@Test
	void colorsParseAndFormat() {
		assertEquals(0xFFA78BFA, Theme.parseHex("#A78BFA"));
		assertEquals(0x80A78BFA, Theme.parseHex("#80A78BFA"));
		assertEquals(0xFF000000, Theme.parseHex("000000"));
		assertNull(Theme.parseHex("#12"));
		assertNull(Theme.parseHex("#GGGGGG"));
		assertNull(Theme.parseHex(null));
		assertEquals("#80A78BFA", Theme.toHex(0x80A78BFA));
		assertEquals(0x40123456, Theme.withAlpha(0xFF123456, 0x40));
	}

	@Test
	void duplicateFeatureIdsAreRejected() {
		FeatureRegistry registry = registryWith(new Sample("same"));
		assertThrows(IllegalArgumentException.class, () -> registry.register(new Sample("same")));
	}
}
