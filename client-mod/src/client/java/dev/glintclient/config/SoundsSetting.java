package dev.glintclient.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * A volume and a mute switch for every sound the game has, by the sound's id
 * ({@code minecraft:block.stone.break}), and named presets of them. Only the sounds that
 * differ from normal are kept, so the config file stays small.
 *
 * <p>The setting's own value is just a counter that goes up with every change.
 */
public final class SoundsSetting extends Setting<Integer> {
	/** A sound can be turned up to twice its normal volume. */
	public static final float MAX_VOLUME = 2f;
	public static final float VOLUME_STEP = 0.05f;
	public static final int MAX_PRESETS = 24;
	public static final int MAX_PRESET_NAME = 24;

	/** What is kept for one sound. */
	public record Level(float volume, boolean muted) {
		static final Level NORMAL = new Level(1f, false);

		boolean normal() {
			return volume == 1f && !muted;
		}
	}

	private final Map<String, Level> levels = new TreeMap<>();
	private final Map<String, Map<String, Level>> presets = new LinkedHashMap<>();
	private Supplier<Collection<String>> available = List::of;
	private Consumer<String> player = id -> { };

	public SoundsSetting(String id, String name, String description) {
		super(id, name, description, 0);
	}

	/**
	 * @param available the ids of every sound the game has now
	 * @param player    plays a sound, for the menu's test button
	 */
	public void source(Supplier<Collection<String>> available, Consumer<String> player) {
		this.available = available;
		this.player = player;
	}

	/** Every sound the game has, in alphabetical order of id. */
	public List<String> ids() {
		List<String> ids = new ArrayList<>(available.get());
		Collections.sort(ids);
		return ids;
	}

	/** Play a sound once, at the volume set for it. */
	public void play(String id) {
		player.accept(id);
	}

	// ---------------------------------------------------------------- one sound

	private Level level(String id) {
		Level level = levels.get(id);
		return level == null ? Level.NORMAL : level;
	}

	/** The sound's volume: 1 is normal, 2 twice as loud, 0 silent. */
	public float volume(String id) {
		return level(id).volume();
	}

	public boolean muted(String id) {
		return level(id).muted();
	}

	/** What the sound's volume is multiplied by: nothing when muted, otherwise its volume. */
	public float factor(String id) {
		Level level = level(id);
		return level.muted() ? 0f : level.volume();
	}

	/** Whether the sound differs from normal. */
	public boolean changed(String id) {
		return levels.containsKey(id);
	}

	/** How many sounds differ from normal. */
	public int changedCount() {
		return levels.size();
	}

	/** The sounds that differ from normal, with what they are set to. */
	public Map<String, Level> changes() {
		return Collections.unmodifiableMap(levels);
	}

	private static float clean(float volume) {
		if (Float.isNaN(volume)) {
			return 1f;
		}
		float snapped = Math.round(Math.clamp(volume, 0f, MAX_VOLUME) / VOLUME_STEP) * VOLUME_STEP;
		return Math.round(snapped * 100f) / 100f;
	}

	private void put(String id, Level level) {
		Level before = level(id);
		if (before.equals(level)) {
			return;
		}
		if (level.normal()) {
			levels.remove(id);
		} else {
			levels.put(id, level);
		}
		bump();
	}

	public void setVolume(String id, float volume) {
		put(id, new Level(clean(volume), muted(id)));
	}

	public void setMuted(String id, boolean muted) {
		put(id, new Level(volume(id), muted));
	}

	/** Put one sound back to normal. */
	public void reset(String id) {
		put(id, Level.NORMAL);
	}

	/** Put every sound back to normal. Presets are kept. */
	public void resetAll() {
		if (!levels.isEmpty()) {
			levels.clear();
			bump();
		}
	}

	// ------------------------------------------------------------------ presets

	public List<String> presetNames() {
		return new ArrayList<>(presets.keySet());
	}

	private static String cleanName(String name) {
		String trimmed = name == null ? "" : name.replaceAll("[\\r\\n]+", " ").trim();
		return trimmed.length() > MAX_PRESET_NAME ? trimmed.substring(0, MAX_PRESET_NAME).trim() : trimmed;
	}

	/**
	 * Keep the sounds as they are now under a name; a preset of that name is replaced.
	 * Returns false for an empty name or when there is no room for another.
	 */
	public boolean savePreset(String name) {
		String cleaned = cleanName(name);
		if (cleaned.isEmpty() || !presets.containsKey(cleaned) && presets.size() >= MAX_PRESETS) {
			return false;
		}
		presets.put(cleaned, new TreeMap<>(levels));
		bump();
		return true;
	}

	/** Set every sound as a preset has it; the sounds it doesn't mention go back to normal. */
	public boolean loadPreset(String name) {
		Map<String, Level> preset = presets.get(name);
		if (preset == null) {
			return false;
		}
		if (!levels.equals(preset)) {
			levels.clear();
			levels.putAll(preset);
			bump();
		}
		return true;
	}

	public void deletePreset(String name) {
		if (presets.remove(name) != null) {
			bump();
		}
	}

	// ------------------------------------------------------------------- naming

	/**
	 * The heading a sound is listed under: the first part of its name (Block, Entity,
	 * Music) for the game's own, the mod's name for a mod's.
	 */
	public static String heading(String id) {
		int colon = id.indexOf(':');
		String namespace = colon < 0 ? "minecraft" : id.substring(0, colon);
		String path = id.substring(colon + 1);
		if (!namespace.equals("minecraft")) {
			return words(namespace);
		}
		int dot = path.indexOf('.');
		return dot < 0 ? "Other" : words(path.substring(0, dot));
	}

	/** A sound's name in words, without its heading: {@code minecraft:block.stone.break} is "Stone break". */
	public static String label(String id) {
		int colon = id.indexOf(':');
		String namespace = colon < 0 ? "minecraft" : id.substring(0, colon);
		String path = id.substring(colon + 1);
		int dot = path.indexOf('.');
		if (namespace.equals("minecraft") && dot >= 0 && dot < path.length() - 1) {
			path = path.substring(dot + 1);
		}
		return words(path);
	}

	private static String words(String text) {
		String spaced = text.replace('.', ' ').replace('_', ' ').replace('/', ' ').trim();
		return spaced.isEmpty() ? text : Character.toUpperCase(spaced.charAt(0)) + spaced.substring(1);
	}

	// ------------------------------------------------------------------- saving

	private void bump() {
		// Never back to zero, which means "reset".
		set(get() == Integer.MAX_VALUE ? 1 : get() + 1);
	}

	private static JsonObject write(Map<String, Level> map) {
		JsonObject json = new JsonObject();
		for (Map.Entry<String, Level> entry : map.entrySet()) {
			JsonObject one = new JsonObject();
			one.addProperty("volume", entry.getValue().volume());
			if (entry.getValue().muted()) {
				one.addProperty("muted", true);
			}
			json.add(entry.getKey(), one);
		}
		return json;
	}

	private static Map<String, Level> read(JsonElement json) {
		Map<String, Level> map = new TreeMap<>();
		if (json == null || !json.isJsonObject()) {
			return map;
		}
		for (Map.Entry<String, JsonElement> entry : json.getAsJsonObject().entrySet()) {
			if (!entry.getValue().isJsonObject()) {
				continue;
			}
			JsonObject one = entry.getValue().getAsJsonObject();
			JsonElement volume = one.get("volume");
			JsonElement muted = one.get("muted");
			Level level = new Level(
					volume != null && volume.isJsonPrimitive() && volume.getAsJsonPrimitive().isNumber() ? clean(volume.getAsFloat()) : 1f,
					muted != null && muted.isJsonPrimitive() && muted.getAsJsonPrimitive().isBoolean() && muted.getAsBoolean());
			if (!level.normal()) {
				map.put(entry.getKey(), level);
			}
		}
		return map;
	}

	@Override
	public JsonElement toJson() {
		JsonObject json = new JsonObject();
		json.add("sounds", write(levels));
		JsonObject saved = new JsonObject();
		for (Map.Entry<String, Map<String, Level>> preset : presets.entrySet()) {
			saved.add(preset.getKey(), write(preset.getValue()));
		}
		json.add("presets", saved);
		return json;
	}

	@Override
	public void fromJson(JsonElement json) {
		if (json == null || !json.isJsonObject()) {
			return;
		}
		JsonObject object = json.getAsJsonObject();
		Map<String, Level> readLevels = read(object.get("sounds"));
		Map<String, Map<String, Level>> readPresets = new LinkedHashMap<>();
		JsonElement saved = object.get("presets");
		if (saved != null && saved.isJsonObject()) {
			for (Map.Entry<String, JsonElement> preset : saved.getAsJsonObject().entrySet()) {
				String name = cleanName(preset.getKey());
				if (!name.isEmpty() && readPresets.size() < MAX_PRESETS) {
					readPresets.put(name, read(preset.getValue()));
				}
			}
		}
		if (!readLevels.equals(levels) || !readPresets.equals(presets)) {
			levels.clear();
			levels.putAll(readLevels);
			presets.clear();
			presets.putAll(readPresets);
			bump();
		}
	}
}
