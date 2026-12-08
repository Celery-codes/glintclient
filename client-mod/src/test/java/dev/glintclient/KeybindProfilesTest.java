package dev.glintclient;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.glintclient.config.ProfileSetting;
import dev.glintclient.profiles.KeybindProfile;
import dev.glintclient.profiles.KeybindProfiles;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeybindProfilesTest {
	/** A profile as the launcher writes one, with every part. */
	private static final String FULL = """
			{"format":1,"id":"pvp","name":" PvP ","mc_version":"26.3","source_name":"Main","created_at":1,"updated_at":2,
			 "options_version":"5023",
			 "keybinds":{"game":{"key.jump":"key.keyboard.j","key.attack":"key.mouse.left","odd":5},
			             "glint":{"zoom":{"key":"alt+key.keyboard.z"},"empty":{},"autoclicker":{"fast-left-key":"alt+key.mouse.left"}}},
			 "game":{"options":{"fov":"0.5"},"sodium":{"quality":1}},
			 "glint":{"version":1,"features":{}}}
			""";

	private static JsonObject json(String text) {
		return JsonParser.parseString(text).getAsJsonObject();
	}

	private static KeybindProfile parse(String id, String text) {
		try {
			var method = KeybindProfiles.class.getDeclaredMethod("parse", String.class, JsonObject.class);
			method.setAccessible(true);
			return (KeybindProfile) method.invoke(null, id, json(text));
		} catch (ReflectiveOperationException e) {
			throw new AssertionError(e);
		}
	}

	@Test
	void readsTheKeybindsOfALauncherProfile() {
		KeybindProfile profile = parse("pvp", FULL);
		assertEquals("pvp", profile.id());
		assertEquals("PvP", profile.name());
		// Only what is text: a value of another kind isn't a key.
		assertEquals(Map.of("key.jump", "key.keyboard.j", "key.attack", "key.mouse.left"), profile.game());
		assertEquals(Map.of("zoom", Map.of("key", "alt+key.keyboard.z"), "autoclicker", Map.of("fast-left-key", "alt+key.mouse.left")),
				profile.glint());
	}

	@Test
	void aProfileWithoutKeybindsIsNotOne() {
		String settingsOnly = """
				{"format":1,"id":"video","name":"Video","mc_version":"26.3","game":{"options":{"fov":"0.5"}}}
				""";
		assertNull(parse("video", settingsOnly));
		assertNull(parse("empty", """
				{"id":"empty","name":"Empty","keybinds":{"game":{},"glint":{"zoom":{}}}}
				"""));
		assertNull(parse("nameless", """
				{"id":"nameless","name":" ","keybinds":{"game":{"key.jump":"key.keyboard.j"}}}
				"""));
		assertNull(parse("odd", """
				{"id":"odd","name":"Odd","keybinds":"yes"}
				"""));
		// A file renamed by hand, or one profile saved over another's name.
		assertNull(parse("other", FULL));
	}

	@Test
	void listsAFolderByNameAndSkipsWhatIsNotAProfile(@TempDir Path folder) throws IOException {
		Files.writeString(folder.resolve("pvp.json"), FULL);
		Files.writeString(folder.resolve("building.json"), """
				{"id":"building","name":"building","keybinds":{"game":{"key.jump":"key.keyboard.space"}}}
				""");
		Files.writeString(folder.resolve("video.json"), """
				{"id":"video","name":"Video","game":{"options":{"fov":"0.5"}}}
				""");
		Files.writeString(folder.resolve("junk.json"), "not json");
		Files.writeString(folder.resolve("list.json"), "[1,2]");
		Files.writeString(folder.resolve("pvp.json.part"), FULL);
		Files.writeString(folder.resolve("notes.txt"), FULL);
		Files.createDirectory(folder.resolve("folder.json"));

		List<KeybindProfile> profiles = KeybindProfiles.read(folder);
		assertEquals(List.of("building", "PvP"), profiles.stream().map(KeybindProfile::name).toList());
		assertTrue(KeybindProfiles.read(folder.resolve("missing")).isEmpty());

		KeybindProfiles known = new KeybindProfiles();
		known.use(folder);
		assertEquals(2, known.list().size());
		assertEquals("PvP", known.find("pvp").name());
		assertNull(known.find("video"));
		known.use(null);
		assertTrue(known.list().isEmpty());
	}

	@Test
	void theDropdownSwitchesOnlyWhenAProfileIsPicked() {
		List<KeybindProfile> there = new ArrayList<>(List.of(
				new KeybindProfile("building", "Building", Map.of(), Map.of()),
				new KeybindProfile("pvp", "PvP", Map.of(), Map.of())));
		List<String> switched = new ArrayList<>();
		ProfileSetting setting = new ProfileSetting("keybind-profile", "Keybind profile", "", () -> there, profile -> switched.add(profile.id()));
		int[] changes = {0};
		setting.onChange(() -> changes[0]++);

		assertArrayEquals(new String[] {"None", "Building", "PvP"}, setting.labels());
		assertEquals(0, setting.index());

		setting.select(2);
		assertEquals("pvp", setting.get());
		assertEquals(2, setting.index());
		assertEquals(List.of("pvp"), switched);
		assertEquals(1, changes[0]);
		// Picked again, it switches again: the keys may have been changed since.
		setting.select(2);
		assertEquals(List.of("pvp", "pvp"), switched);
		assertEquals(1, changes[0]);

		// Read back from the config, it is only remembered.
		ProfileSetting loaded = new ProfileSetting("keybind-profile", "Keybind profile", "", () -> there, profile -> switched.add(profile.id()));
		loaded.fromJson(setting.toJson());
		assertEquals("pvp", loaded.get());
		assertEquals(2, switched.size());

		// "None", and anything out of range, forgets the choice and switches nothing.
		setting.select(0);
		assertEquals("", setting.get());
		setting.cycle(1);
		assertEquals("building", setting.get());
		setting.select(9);
		assertEquals("", setting.get());
		assertEquals(List.of("pvp", "pvp", "building"), switched);

		// A profile deleted in the launcher since it was chosen shows as none.
		setting.select(2);
		there.remove(1);
		assertEquals(0, setting.index());
		assertArrayEquals(new String[] {"None", "Building"}, setting.labels());
		there.clear();
		assertArrayEquals(new String[] {"None saved"}, setting.labels());
	}
}
