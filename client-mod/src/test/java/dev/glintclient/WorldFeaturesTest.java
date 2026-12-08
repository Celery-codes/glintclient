package dev.glintclient;

import com.google.gson.JsonElement;
import dev.glintclient.config.KeyedSetting;
import dev.glintclient.features.Particles;
import dev.glintclient.features.TimeChanger;
import dev.glintclient.features.Weather;
import dev.glintclient.features.Weather.Kind;
import net.minecraft.world.level.biome.Biome.Precipitation;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The parts of the particles, time and weather features that can be worked out without the game. */
class WorldFeaturesTest {
	private static KeyedSetting kinds() {
		return new KeyedSetting("kinds", "Kinds", "", () -> List.of("smoke", "crit", "enchanted_hit"));
	}

	@Test
	void keyedSettingKeepsOnlyWhatDiffers() {
		KeyedSetting kinds = kinds();
		int[] changes = {0};
		kinds.onChange(() -> changes[0]++);
		assertEquals(List.of("crit", "enchanted_hit", "smoke"), kinds.keys(), "listed in order");
		assertEquals("Enchanted hit", KeyedSetting.label("enchanted_hit"));
		assertTrue(kinds.on("crit"));
		assertEquals(1f, kinds.scale("crit"));
		assertFalse(kinds.changed());

		kinds.setOn("crit", false);
		kinds.setScale("smoke", 1.6f);
		assertFalse(kinds.on("crit"));
		assertEquals(1.5f, kinds.scale("smoke"), "scales snap to quarters");
		assertEquals(2, changes[0]);
		kinds.setOn("crit", false);
		assertEquals(2, changes[0], "setting the same again is not a change");
		kinds.setScale("smoke", 99f);
		assertEquals(KeyedSetting.MAX_SCALE, kinds.scale("smoke"));

		assertEquals("{\"crit\":{\"on\":false,\"scale\":1.0},\"smoke\":{\"on\":true,\"scale\":4.0}}", kinds.toJson().toString());
		kinds.setOn("crit", true);
		kinds.setScale("smoke", 1f);
		assertFalse(kinds.changed(), "back to the defaults, nothing is kept");
		assertEquals("{}", kinds.toJson().toString());
	}

	@Test
	void keyedSettingSurvivesSavingAndBadFiles() {
		KeyedSetting kinds = kinds();
		kinds.setOn("crit", false);
		kinds.setScale("enchanted_hit", 2f);
		JsonElement saved = kinds.toJson();

		KeyedSetting loaded = kinds();
		loaded.fromJson(saved);
		assertFalse(loaded.on("crit"));
		assertEquals(2f, loaded.scale("enchanted_hit"));
		assertTrue(loaded.on("smoke"));

		loaded.fromJson(com.google.gson.JsonParser.parseString(
				"{\"crit\":7,\"smoke\":{\"on\":\"no\",\"scale\":\"big\"},\"gone_in_this_version\":{\"on\":false,\"scale\":-3}}"));
		assertTrue(loaded.on("crit"), "an entry of the wrong shape is skipped");
		assertTrue(loaded.on("smoke"));
		assertEquals(1f, loaded.scale("smoke"));
		assertEquals(KeyedSetting.MIN_SCALE, loaded.scale("gone_in_this_version"), "kept for a version that has it, clamped");

		loaded.setAll(false);
		assertFalse(loaded.on("smoke"));
		assertFalse(loaded.on("enchanted_hit"));
		loaded.reset();
		assertFalse(loaded.changed());
		assertTrue(loaded.on("smoke"));
	}

	@Test
	void particleAmountUsesChanceForTheFraction() {
		assertEquals(0, Particles.copies(0f, 0.5f));
		assertEquals(1, Particles.copies(1f, 0f));
		assertEquals(1, Particles.copies(1f, 0.99f));
		assertEquals(2, Particles.copies(1.25f, 0.2f));
		assertEquals(1, Particles.copies(1.25f, 0.3f));
		assertEquals(5, Particles.copies(5f, 0.5f));
		assertEquals(1, Particles.copies(0.5f, 0.4f));
		assertEquals(0, Particles.copies(0.5f, 0.6f));
	}

	@Test
	void realWorldTimeMapsOntoTheGameDay() {
		long hour = 3_600_000L;
		assertEquals(0, TimeChanger.realWorld(6 * hour), "6 in the morning is the start of the game's day");
		assertEquals(6000, TimeChanger.realWorld(12 * hour));
		assertEquals(12000, TimeChanger.realWorld(18 * hour));
		assertEquals(18000, TimeChanger.realWorld(0));
		assertEquals(23000, TimeChanger.realWorld(5 * hour));
	}

	@Test
	void timeGlidesTheShortWayRound() {
		assertEquals(6000, TimeChanger.approach(1000, 6000, 0.016, false), "without smoothing it jumps");
		double next = TimeChanger.approach(1000, 6000, 0.1, true);
		assertTrue(next > 1000 && next < 6000, "moves toward a later time: " + next);
		// From late evening to just after sunrise: forwards through midnight, not back through the day.
		double wrapped = TimeChanger.approach(23000, 1000, 0.1, true);
		assertTrue(wrapped > 23000 || wrapped < 1000, "goes forward across the end of the day: " + wrapped);
		double back = TimeChanger.approach(1000, 23000, 0.1, true);
		assertTrue(back < 1000 || back > 23000, "and backward the other way: " + back);
		assertEquals(6000, TimeChanger.approach(5990, 6000, 0.016, true), "close enough is simply set");
		double shown = 0;
		for (int frame = 0; frame < 600; frame++) {
			shown = TimeChanger.approach(shown, 12000, 1 / 60.0, true);
		}
		assertEquals(12000, shown, "it arrives");
	}

	@Test
	void weatherLevels() {
		assertEquals(0f, Weather.level(Kind.CLEAR, 1f, false));
		assertEquals(0f, Weather.level(Kind.CLEAR, 1f, true));
		assertEquals(0.5f, Weather.level(Kind.RAIN, 0.5f, false));
		assertEquals(0f, Weather.level(Kind.RAIN, 0.5f, true), "rain has no thunder");
		assertEquals(1f, Weather.level(Kind.SNOW, 1f, false));
		assertEquals(0.75f, Weather.level(Kind.THUNDER, 0.75f, false));
		assertEquals(0.75f, Weather.level(Kind.THUNDER, 0.75f, true));
	}

	@Test
	void whatFallsWhere() {
		assertEquals(Precipitation.NONE, Weather.precipitation(Kind.CLEAR, true, Precipitation.NONE), "clear changes nothing");
		assertEquals(Precipitation.RAIN, Weather.precipitation(Kind.RAIN, false, Precipitation.NONE), "chosen rain falls in a desert");
		assertEquals(Precipitation.RAIN, Weather.precipitation(Kind.RAIN, false, Precipitation.SNOW), "and as rain in the cold");
		assertEquals(Precipitation.SNOW, Weather.precipitation(Kind.RAIN, true, Precipitation.RAIN), "unless snow is wanted everywhere");
		assertEquals(Precipitation.SNOW, Weather.precipitation(Kind.SNOW, false, Precipitation.NONE));
		assertEquals(Precipitation.SNOW, Weather.precipitation(Kind.THUNDER, false, Precipitation.SNOW), "a storm keeps the snow of cold places");
		assertEquals(Precipitation.RAIN, Weather.precipitation(Kind.THUNDER, false, Precipitation.NONE));
	}
}
