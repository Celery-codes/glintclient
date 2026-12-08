package dev.glintclient.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

/**
 * A switch and a scale for each of a long list of named things, such as every kind of
 * particle. Only the entries that differ from "on, at normal size" are kept and saved,
 * so the list itself can come from the game and change between versions. The menu shows
 * it as a searchable list.
 *
 * <p>The setting's own value is just a counter that goes up with every change.
 */
public final class KeyedSetting extends Setting<Integer> {
	public static final float MIN_SCALE = 0.25f;
	public static final float MAX_SCALE = 4f;
	public static final float SCALE_STEP = 0.25f;

	private record Entry(boolean on, float scale) {
		static final Entry DEFAULT = new Entry(true, 1f);
	}

	private final Supplier<List<String>> keySource;
	private final Map<String, Entry> entries = new HashMap<>();
	private List<String> keys;

	/** @param keys the things to list, asked for when first needed (the game may not be ready earlier) */
	public KeyedSetting(String id, String name, String description, Supplier<List<String>> keys) {
		super(id, name, description, 0);
		this.keySource = keys;
	}

	/** Every key, in the order to list them. */
	public List<String> keys() {
		if (keys == null) {
			keys = new ArrayList<>(keySource.get());
			keys.sort(null);
		}
		return keys;
	}

	/** A key as a name to read: {@code enchanted_hit} becomes "Enchanted hit". */
	public static String label(String key) {
		String words = key.replace('_', ' ');
		return words.isEmpty() ? words : words.substring(0, 1).toUpperCase(Locale.ROOT) + words.substring(1);
	}

	public boolean on(String key) {
		return entries.getOrDefault(key, Entry.DEFAULT).on;
	}

	public float scale(String key) {
		return entries.getOrDefault(key, Entry.DEFAULT).scale;
	}

	public void setOn(String key, boolean on) {
		put(key, new Entry(on, scale(key)));
	}

	public void setScale(String key, float scale) {
		float snapped = Math.round(Math.clamp(scale, MIN_SCALE, MAX_SCALE) / SCALE_STEP) * SCALE_STEP;
		put(key, new Entry(on(key), snapped));
	}

	/** Switch every listed key on or off, keeping the scales. */
	public void setAll(boolean on) {
		boolean changed = false;
		for (String key : keys()) {
			if (on(key) != on) {
				store(key, new Entry(on, scale(key)));
				changed = true;
			}
		}
		if (changed) {
			set(get() + 1);
		}
	}

	private void put(String key, Entry entry) {
		if (!entry.equals(entries.getOrDefault(key, Entry.DEFAULT))) {
			store(key, entry);
			set(get() + 1);
		}
	}

	private void store(String key, Entry entry) {
		if (entry.equals(Entry.DEFAULT)) {
			entries.remove(key);
		} else {
			entries.put(key, entry);
		}
	}

	/** Whether anything differs from the defaults. */
	public boolean changed() {
		return !entries.isEmpty();
	}

	@Override
	protected Integer sanitize(Integer candidate) {
		// Zero is the default value: a reset, which forgets every entry.
		if (candidate == null || candidate == 0) {
			entries.clear();
			return 0;
		}
		return candidate;
	}

	@Override
	public JsonElement toJson() {
		JsonObject json = new JsonObject();
		List<String> saved = new ArrayList<>(entries.keySet());
		saved.sort(null);
		for (String key : saved) {
			Entry entry = entries.get(key);
			JsonObject one = new JsonObject();
			one.addProperty("on", entry.on);
			one.addProperty("scale", entry.scale);
			json.add(key, one);
		}
		return json;
	}

	@Override
	public void fromJson(JsonElement json) {
		if (json == null || !json.isJsonObject()) {
			return;
		}
		entries.clear();
		for (Map.Entry<String, JsonElement> saved : json.getAsJsonObject().entrySet()) {
			if (!saved.getValue().isJsonObject()) {
				continue;
			}
			JsonObject one = saved.getValue().getAsJsonObject();
			// Off only if the file plainly says so.
			boolean on = !(one.has("on") && one.get("on").isJsonPrimitive() && one.get("on").getAsJsonPrimitive().isBoolean()
					&& !one.get("on").getAsBoolean());
			float scale = one.has("scale") && one.get("scale").isJsonPrimitive() && one.get("scale").getAsJsonPrimitive().isNumber()
					? one.get("scale").getAsFloat() : 1f;
			if (Float.isNaN(scale)) {
				scale = 1f;
			}
			float snapped = Math.round(Math.clamp(scale, MIN_SCALE, MAX_SCALE) / SCALE_STEP) * SCALE_STEP;
			store(saved.getKey(), new Entry(on, snapped));
		}
		set(get() + 1);
	}
}
