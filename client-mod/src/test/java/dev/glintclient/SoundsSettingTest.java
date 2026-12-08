package dev.glintclient;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import dev.glintclient.config.SoundsSetting;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The sound controller's list of volumes, mutes and presets. */
class SoundsSettingTest {
	private static final String BREAK = "minecraft:block.stone.break";
	private static final String STEP = "minecraft:block.stone.step";
	private static final String CAVE = "minecraft:ambient.cave";

	private static SoundsSetting sounds(List<String> played) {
		SoundsSetting sounds = new SoundsSetting("sounds", "Sounds", "");
		sounds.source(() -> List.of(STEP, CAVE, BREAK), played::add);
		return sounds;
	}

	@Test
	void volumesAndMutesAreKeptOnlyWhereTheyDiffer() {
		List<String> played = new ArrayList<>();
		SoundsSetting sounds = sounds(played);
		int[] changes = {0};
		sounds.onChange(() -> changes[0]++);
		assertEquals(List.of(CAVE, BREAK, STEP), sounds.ids(), "listed in order of id");
		assertEquals(1f, sounds.volume(BREAK));
		assertEquals(1f, sounds.factor(BREAK));
		assertFalse(sounds.changed(BREAK));

		sounds.setVolume(BREAK, 1.52f);
		assertEquals(1.5f, sounds.volume(BREAK), "volumes snap to steps of 5%");
		assertEquals(1.5f, sounds.factor(BREAK));
		assertTrue(sounds.changed(BREAK));
		sounds.setVolume(BREAK, 9f);
		assertEquals(SoundsSetting.MAX_VOLUME, sounds.volume(BREAK), "no louder than twice");
		sounds.setVolume(BREAK, -1f);
		assertEquals(0f, sounds.volume(BREAK));
		assertEquals(3, changes[0]);
		sounds.setVolume(BREAK, 0f);
		assertEquals(3, changes[0], "setting the same again is not a change");

		sounds.setVolume(STEP, 0.5f);
		sounds.setMuted(STEP, true);
		assertEquals(0f, sounds.factor(STEP), "muted is silent");
		assertEquals(0.5f, sounds.volume(STEP), "and keeps its volume for when it is unmuted");
		sounds.setMuted(STEP, false);
		assertEquals(0.5f, sounds.factor(STEP));
		assertEquals(2, sounds.changedCount());

		sounds.reset(STEP);
		assertFalse(sounds.changed(STEP));
		sounds.setVolume(BREAK, 1f);
		assertEquals(0, sounds.changedCount(), "back to normal, nothing is kept");
		assertEquals("{\"sounds\":{},\"presets\":{}}", sounds.toJson().toString());

		sounds.play(CAVE);
		assertEquals(List.of(CAVE), played);
	}

	@Test
	void presetsAreSavedLoadedAndDeleted() {
		SoundsSetting sounds = sounds(new ArrayList<>());
		sounds.setVolume(BREAK, 2f);
		sounds.setMuted(CAVE, true);
		assertFalse(sounds.savePreset("   "), "a preset needs a name");
		assertTrue(sounds.savePreset(" Mining "));
		assertEquals(List.of("Mining"), sounds.presetNames());

		sounds.resetAll();
		assertEquals(0, sounds.changedCount());
		assertEquals(List.of("Mining"), sounds.presetNames(), "resetting the sounds keeps the presets");
		sounds.setVolume(STEP, 0.2f);
		assertTrue(sounds.loadPreset("Mining"));
		assertEquals(2f, sounds.volume(BREAK));
		assertTrue(sounds.muted(CAVE));
		assertFalse(sounds.changed(STEP), "a sound the preset doesn't mention goes back to normal");
		assertFalse(sounds.loadPreset("Nothing"));

		sounds.setVolume(BREAK, 0.5f);
		assertTrue(sounds.savePreset("Mining"), "saving under the same name replaces it");
		assertEquals(1, sounds.presetNames().size());
		sounds.resetAll();
		sounds.loadPreset("Mining");
		assertEquals(0.5f, sounds.volume(BREAK));

		sounds.deletePreset("Mining");
		assertTrue(sounds.presetNames().isEmpty());
		assertEquals(0.5f, sounds.volume(BREAK), "deleting a preset leaves the sounds as they are");

		for (int i = 0; i < SoundsSetting.MAX_PRESETS; i++) {
			assertTrue(sounds.savePreset("p" + i));
		}
		assertFalse(sounds.savePreset("one too many"));
		assertTrue(sounds.savePreset("p3"), "but an existing one can still be replaced");
	}

	@Test
	void soundsSurviveSavingAndBadFiles() {
		SoundsSetting sounds = sounds(new ArrayList<>());
		sounds.setVolume(BREAK, 1.5f);
		sounds.setMuted(CAVE, true);
		sounds.savePreset("Mining");
		sounds.setVolume(STEP, 0.25f);
		JsonElement saved = sounds.toJson();

		SoundsSetting loaded = sounds(new ArrayList<>());
		loaded.fromJson(saved);
		assertEquals(sounds.changes(), loaded.changes());
		assertEquals(List.of("Mining"), loaded.presetNames());
		loaded.loadPreset("Mining");
		assertFalse(loaded.changed(STEP));
		assertEquals(1.5f, loaded.volume(BREAK));

		loaded.fromJson(JsonParser.parseString("7"));
		assertEquals(1.5f, loaded.volume(BREAK), "a value of the wrong shape is ignored");
		loaded.fromJson(JsonParser.parseString(
				"{\"sounds\":{\"a:b\":{\"volume\":99},\"c:d\":\"loud\",\"e:f\":{\"volume\":1},\"g:h\":{\"muted\":true}}}"));
		assertEquals(SoundsSetting.MAX_VOLUME, loaded.volume("a:b"), "a volume out of range is brought into it");
		assertFalse(loaded.changed("c:d"));
		assertFalse(loaded.changed("e:f"), "normal is not kept");
		assertTrue(loaded.muted("g:h"));
		assertTrue(loaded.presetNames().isEmpty());
	}

	@Test
	void soundsAreNamedAndGrouped() {
		assertEquals("Block", SoundsSetting.heading(BREAK));
		assertEquals("Stone break", SoundsSetting.label(BREAK));
		assertEquals("Ambient", SoundsSetting.heading(CAVE));
		assertEquals("Cave", SoundsSetting.label(CAVE));
		assertEquals("Entity", SoundsSetting.heading("minecraft:entity.ender_dragon.growl"));
		assertEquals("Ender dragon growl", SoundsSetting.label("minecraft:entity.ender_dragon.growl"));
		assertEquals("Other", SoundsSetting.heading("minecraft:intentionally_empty"));
		assertEquals("Intentionally empty", SoundsSetting.label("minecraft:intentionally_empty"));
		assertEquals("Some mod", SoundsSetting.heading("some_mod:machine.hum"));
		assertEquals("Machine hum", SoundsSetting.label("some_mod:machine.hum"));
	}
}
