package dev.glintclient.profiles;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.GlintClient;
import dev.glintclient.config.KeySetting;
import dev.glintclient.config.Setting;
import dev.glintclient.feature.Feature;
import dev.glintclient.feature.FeatureRegistry;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * The keybind profiles saved in the Glint launcher, and switching to one in the game.
 *
 * <p>The launcher keeps each settings profile as a JSON file in the {@code profiles}
 * folder of its shared folder, which it names when it starts the game
 * ({@code -Dglintclient.shared=<folder>}); started any other way there are none. Only a
 * profile's keybinds are used here: its other settings need the game restarted, and
 * are applied from the launcher. The launcher's side is {@code glint-core/src/profiles.rs}.
 *
 * <p>Switching copies the profile's keys into the game's bindings and Glint's key
 * settings, and saves both. It doesn't tie the two together: rebinding a key afterwards
 * changes the game, not the profile.
 */
public final class KeybindProfiles {
	/** A real profile is a few tens of kilobytes. Anything far past that isn't one. */
	private static final long MAX_FILE_BYTES = 4L * 1024 * 1024;
	/** The folder is looked at again when the list is asked for this long after the last look. */
	private static final long LOOK_EVERY_NANOS = 1_000_000_000L;

	private Path folder;
	private List<KeybindProfile> known = List.of();
	private long lookedAt;
	private boolean looked;

	public KeybindProfiles() {
		String shared = System.getProperty("glintclient.shared");
		if (shared != null && !shared.isBlank()) {
			folder = Path.of(shared, "profiles");
		}
	}

	/** Read the profiles in this folder instead. For tests. */
	public void use(Path folder) {
		this.folder = folder;
		looked = false;
	}

	/** The profiles that have keybinds, by name. Read from disk at most once a second. */
	public List<KeybindProfile> list() {
		long now = System.nanoTime();
		if (!looked || now - lookedAt > LOOK_EVERY_NANOS) {
			looked = true;
			lookedAt = now;
			known = folder == null ? List.of() : read(folder);
		}
		return known;
	}

	/** The profile with this id, or null. */
	public KeybindProfile find(String id) {
		for (KeybindProfile profile : list()) {
			if (profile.id().equals(id)) {
				return profile;
			}
		}
		return null;
	}

	/** Every profile in a folder that has keybinds, by name. Files that aren't profiles are skipped. */
	public static List<KeybindProfile> read(Path folder) {
		List<KeybindProfile> profiles = new ArrayList<>();
		if (!Files.isDirectory(folder)) {
			return profiles;
		}
		try (Stream<Path> files = Files.list(folder)) {
			for (Path file : (Iterable<Path>) files::iterator) {
				KeybindProfile profile = readFile(file);
				if (profile != null) {
					profiles.add(profile);
				}
			}
		} catch (IOException e) {
			GlintClient.LOG.warn("Couldn't list the keybind profiles: {}", e.getMessage());
		}
		profiles.sort(Comparator.comparing((KeybindProfile p) -> p.name().toLowerCase(Locale.ROOT)).thenComparing(KeybindProfile::id));
		return profiles;
	}

	private static KeybindProfile readFile(Path file) {
		String fileName = file.getFileName().toString();
		if (!fileName.endsWith(".json")) {
			return null;
		}
		try {
			if (Files.size(file) > MAX_FILE_BYTES) {
				return null;
			}
			JsonElement parsed = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
			return parsed.isJsonObject() ? parse(fileName.substring(0, fileName.length() - ".json".length()), parsed.getAsJsonObject()) : null;
		} catch (IOException | JsonParseException e) {
			// Half-written by the launcher this instant, or not a profile: it's skipped this time.
			return null;
		}
	}

	/** A profile file's keybinds, or null if it has none or isn't the profile its name says. */
	static KeybindProfile parse(String id, JsonObject root) {
		if (!id.equals(string(root.get("id")))) {
			return null;
		}
		String name = string(root.get("name"));
		JsonObject keybinds = object(root.get("keybinds"));
		if (name == null || name.isBlank() || keybinds == null) {
			return null;
		}
		Map<String, String> game = strings(object(keybinds.get("game")));
		Map<String, Map<String, String>> glint = new LinkedHashMap<>();
		JsonObject features = object(keybinds.get("glint"));
		if (features != null) {
			for (Map.Entry<String, JsonElement> feature : features.entrySet()) {
				Map<String, String> keys = strings(object(feature.getValue()));
				if (!keys.isEmpty()) {
					glint.put(feature.getKey(), keys);
				}
			}
		}
		if (game.isEmpty() && glint.isEmpty()) {
			return null;
		}
		return new KeybindProfile(id, name.trim(), game, glint);
	}

	private static String string(JsonElement json) {
		return json != null && json.isJsonPrimitive() && json.getAsJsonPrimitive().isString() ? json.getAsString() : null;
	}

	private static JsonObject object(JsonElement json) {
		return json != null && json.isJsonObject() ? json.getAsJsonObject() : null;
	}

	/** The entries of an object whose values are text. */
	private static Map<String, String> strings(JsonObject json) {
		Map<String, String> values = new LinkedHashMap<>();
		if (json != null) {
			for (Map.Entry<String, JsonElement> entry : json.entrySet()) {
				String value = string(entry.getValue());
				if (value != null) {
					values.put(entry.getKey(), value);
				}
			}
		}
		return values;
	}

	/**
	 * Switch to a profile's keybinds, now. A binding the profile doesn't mention (one
	 * from a mod that wasn't there when it was saved) keeps its key; one it names that
	 * this game doesn't have is passed over.
	 *
	 * @param pull has each Glint feature take its binding's new key, as when the game's
	 *             Controls screen has changed it
	 * @return how many bindings changed
	 */
	public static int apply(Minecraft minecraft, FeatureRegistry features, KeybindProfile profile, Runnable pull) {
		int changed = 0;
		for (KeyMapping mapping : minecraft.options.keyMappings) {
			String key = profile.game().get(mapping.getName());
			if (key == null || key.equals(mapping.saveString())) {
				continue;
			}
			try {
				mapping.setKey(InputConstants.getKey(key));
				changed++;
			} catch (RuntimeException e) {
				// Not a key name this game knows: the binding stays as it was.
			}
		}
		KeyMapping.resetMapping();
		// Glint's key settings follow their bindings, then take the profile's own, which
		// can add modifiers the game's bindings can't hold.
		pull.run();
		for (Feature feature : features.all()) {
			Map<String, String> keys = profile.glint().get(feature.id);
			if (keys == null) {
				continue;
			}
			for (Setting<?> setting : feature.settings()) {
				String binding = keys.get(setting.id());
				if (binding != null && setting instanceof KeySetting key && !binding.equals(key.get())) {
					key.set(binding);
					changed++;
				}
			}
		}
		KeyMapping.resetMapping();
		// A key held under its old binding mustn't stay held under none.
		KeyMapping.releaseAll();
		minecraft.options.save();
		return changed;
	}
}
