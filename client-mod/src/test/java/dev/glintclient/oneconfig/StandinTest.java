package dev.glintclient.oneconfig;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.polyfrost.compose.render.PolyColor;
import org.polyfrost.oneconfig.api.config.v1.Config;
import org.polyfrost.oneconfig.api.config.v1.Tree;
import org.polyfrost.oneconfig.api.config.v1.ValueFormatter;
import org.polyfrost.oneconfig.api.config.v1.annotations.Color;
import org.polyfrost.oneconfig.api.config.v1.annotations.Dropdown;
import org.polyfrost.oneconfig.api.config.v1.annotations.Include;
import org.polyfrost.oneconfig.api.config.v1.annotations.Info;
import org.polyfrost.oneconfig.api.config.v1.annotations.ItemList;
import org.polyfrost.oneconfig.api.config.v1.annotations.MasterToggle;
import org.polyfrost.oneconfig.api.config.v1.annotations.Slider;
import org.polyfrost.oneconfig.api.config.v1.annotations.Switch;
import org.polyfrost.oneconfig.api.config.v1.annotations.Text;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The stand-in against configs shaped like the ones real mods declare. */
class StandinTest {
	@TempDir
	static Path dir;

	@BeforeAll
	static void useTempDir() {
		Standin.directory = () -> dir;
	}

	/**
	 * The shape most mods use: the instance is made first, in the static initializer,
	 * so the constructor (and the save it calls) runs before any field has its default.
	 */
	public static class StaticConfig extends Config {
		public static StaticConfig INSTANCE = new StaticConfig();

		@MasterToggle
		public static boolean enabled = true;
		@Switch(title = "mod.switch", description = "mod.switch.description", category = "mod.hud", subcategory = "mod.fire")
		public static boolean removeFire = false;
		@Slider(title = "Opacity", formatter = Percent.class)
		public static float opacity = 90f;
		@Slider(title = "Count", max = 64f)
		public static int count = 3;
		@Color(title = "Tint", alpha = false)
		public static PolyColor tint = new PolyColor(0x7FFFFFFF);
		@Dropdown(title = "Units", options = {"Milliseconds", "Ticks", "Seconds"})
		public static int units = 2;
		@Text(title = "Format")
		public static String format = "%VALUE%";
		@Include
		public static float legacy = -1f;
		@Info(title = "Just so you know")
		private static Void note;
		public static int notAnOption = 7;
		static int initialized;
		static int tintChanges;

		private StaticConfig() {
			super("standin-static.json", "/assets/mod/icon.png", "Static", Category.QOL);
			addCallback("tint", () -> tintChanges++);
			save();
		}

		@Override
		protected void onInitialized(Tree tree) {
			initialized++;
			// As a mod migrating an old option does.
			if (legacy >= 0) {
				getProperty("opacity").setAs(legacy);
				getProperty("legacy").setAs(-1f);
				save();
			}
		}

		public static final class Percent implements ValueFormatter {
			@Override
			public String format(Number value) {
				return value + "%";
			}
		}
	}

	/** The other shape: instance fields, given their values in the constructor. */
	public static class InstanceConfig extends Config {
		@Switch(title = "Static items")
		public boolean staticItems = false;
		@Slider(title = "Scale", max = 3f, step = 0.1f)
		public float scale = 1f;
		@ItemList(title = "Items")
		public List<String> items = new ArrayList<>(List.of("minecraft:apple"));

		public InstanceConfig(String file) {
			super(file, "Instance", Category.QOL);
			save();
		}
	}

	private static Option option(Config config, String name) {
		return config.standinOptions().stream().filter(o -> o.name.equals(name)).findFirst().orElseThrow();
	}

	private static JsonObject file(String name) throws IOException {
		return JsonParser.parseString(Files.readString(dir.resolve(name))).getAsJsonObject();
	}

	@Test
	void aConfigMadeBeforeItsDefaultsKeepsThem() throws IOException {
		// What OneConfig left behind: saved values, one of them for an option that no longer exists.
		Files.writeString(dir.resolve("standin-static.json"), """
				{"removeFire": true, "count": 12, "legacy": 40.0, "gone": "kept",
				 "tint": {"value": [255, 0, 0, 255], "class": "org.polyfrost.compose.render.PolyColor"}}""");
		StaticConfig config = StaticConfig.INSTANCE;
		// Nothing was read or written while the class was still being set up.
		assertEquals(0, StaticConfig.initialized);
		assertEquals(3, StaticConfig.count);

		List<Option> options = config.standinOptions();
		assertEquals(1, StaticConfig.initialized);
		assertEquals(List.of("enabled", "removeFire", "opacity", "count", "tint", "units", "format", "legacy", "note"),
				options.stream().map(o -> o.name).toList());

		// Saved values are in the fields; the rest keep their defaults.
		assertTrue(StaticConfig.removeFire);
		assertEquals(12, StaticConfig.count);
		assertEquals(0xFFFF0000, StaticConfig.tint.getArgb());
		assertTrue(StaticConfig.enabled);
		assertEquals("%VALUE%", StaticConfig.format);
		// The mod's own migration ran, through getProperty and setAs.
		assertEquals(40f, StaticConfig.opacity);
		assertEquals(-1f, StaticConfig.legacy);

		Option opacity = option(config, "opacity");
		assertEquals(Option.Kind.SLIDER, opacity.kind);
		assertEquals(List.of(0f, 100f), List.of(opacity.min, opacity.max));
		assertEquals("40.0%", opacity.format(40f));
		assertFalse(opacity.whole());
		Option count = option(config, "count");
		assertEquals(64f, count.max);
		assertTrue(count.whole());
		assertNull(count.format(3));
		assertTrue(option(config, "enabled").master);
		assertEquals(Option.Kind.HIDDEN, option(config, "legacy").kind);
		assertEquals(Option.Kind.INFO, option(config, "note").kind);
		assertEquals("mod.fire", option(config, "removeFire").subcategory);
		assertEquals(3, option(config, "units").choices.length);

		// Setting an option sets the field, tells the mod, and is saved in OneConfig's format.
		option(config, "tint").set(0x80112233);
		assertEquals(0x80112233, StaticConfig.tint.getArgb());
		assertEquals(1, StaticConfig.tintChanges);
		count.set(20.4f);
		assertEquals(20, StaticConfig.count);
		option(config, "units").set(0);
		config.saveIfChanged();
		JsonObject saved = file("standin-static.json");
		assertEquals(20, saved.get("count").getAsInt());
		assertEquals(0, saved.get("units").getAsInt());
		assertEquals("[17,34,51,128]", saved.getAsJsonObject("tint").getAsJsonArray("value").toString());
		assertEquals("org.polyfrost.compose.render.PolyColor", saved.getAsJsonObject("tint").get("class").getAsString());
		// What it doesn't know is left in the file.
		assertEquals("kept", saved.get("gone").getAsString());
		assertFalse(saved.has("notAnOption"));

		// A value of the wrong kind is refused, by exception or by setAs's answer.
		assertFalse(config.getProperty("count").setAs("lots"));
		assertFalse(config.getProperty("nothing").setAs(1));
		assertEquals(20, StaticConfig.count);
	}

	@Test
	void instanceFieldsAndListsRoundTrip() throws IOException {
		InstanceConfig first = new InstanceConfig("standin-instance.json");
		// Nothing is written until the options are read: the constructor's save came too early.
		assertFalse(Files.exists(dir.resolve("standin-instance.json")));
		assertEquals(3, first.standinOptions().size());
		// A config with no file yet gets one, holding its defaults.
		assertEquals("[\"minecraft:apple\"]", file("standin-instance.json").getAsJsonArray("items").toString());

		option(first, "items").set(List.of("minecraft:apple", "minecraft:gold_ingot"));
		option(first, "scale").set(2.5f);
		option(first, "staticItems").set(true);
		first.saveIfChanged();

		InstanceConfig second = new InstanceConfig("standin-instance.json");
		second.preload();
		assertEquals(List.of("minecraft:apple", "minecraft:gold_ingot"), second.items);
		assertEquals(2.5f, second.scale);
		assertTrue(second.staticItems);
		// The mod may change its list; it isn't the immutable one it was set from.
		second.items.add("minecraft:player_head");

		assertTrue(Standin.configs().contains(first));
		assertEquals(dir.resolve("a_b.json"), Standin.file("a/b.json"));
	}
}
