package dev.glintclient.config;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Which hotbar slots a builder draws from and how heavily each counts, with named
 * presets of the same ("Stone wall", "Path").
 *
 * <p>The setting's own value is just a counter that goes up with every change; back at
 * zero (a reset) every slot is in the pool again at the default weight. Presets stay.
 */
public final class PoolSetting extends Setting<Integer> {
	public static final int SLOTS = 9;
	public static final int MAX_WEIGHT = 100;
	public static final int DEFAULT_WEIGHT = 50;
	public static final int MAX_PRESETS = 24;
	public static final int MAX_NAME = 32;

	/** A saved pool. Unchanging: a rename makes a new one. */
	public record Preset(String name, boolean[] in, int[] weight) {
		Preset renamed(String newName) {
			return new Preset(newName, in, weight);
		}
	}

	private final boolean[] in = new boolean[SLOTS];
	private final int[] weight = new int[SLOTS];
	private final List<Preset> presets = new ArrayList<>();

	public PoolSetting(String id, String name, String description) {
		super(id, name, description, 0);
		defaults();
	}

	private void defaults() {
		Arrays.fill(in, true);
		Arrays.fill(weight, DEFAULT_WEIGHT);
	}

	@Override
	protected Integer sanitize(Integer candidate) {
		if (candidate != null && candidate == 0 && in != null) {
			defaults();
		}
		return candidate == null ? get() : candidate;
	}

	public boolean in(int slot) {
		return in[slot];
	}

	public int weight(int slot) {
		return weight[slot];
	}

	public void setIn(int slot, boolean value) {
		if (in[slot] != value) {
			in[slot] = value;
			bump();
		}
	}

	public void setWeight(int slot, int value) {
		int clean = Math.clamp(value, 0, MAX_WEIGHT);
		if (weight[slot] != clean) {
			weight[slot] = clean;
			bump();
		}
	}

	// ------------------------------------------------------------- presets

	public List<Preset> presets() {
		return Collections.unmodifiableList(presets);
	}

	public boolean full() {
		return presets.size() >= MAX_PRESETS;
	}

	/** A name no preset has yet: "Pool 1", "Pool 2" and so on. */
	public String freeName() {
		for (int number = 1; ; number++) {
			String candidate = "Pool " + number;
			if (find(candidate) < 0) {
				return candidate;
			}
		}
	}

	/** The preset with this name, whatever its capitals, or -1. */
	public int find(String name) {
		for (int i = 0; i < presets.size(); i++) {
			if (presets.get(i).name().equalsIgnoreCase(name)) {
				return i;
			}
		}
		return -1;
	}

	/**
	 * Keep the pool as it is now under a name. A preset of that name is replaced. Returns
	 * its index, or -1 if the name is empty or there is no room for another.
	 */
	public int save(String name) {
		String cleaned = cleanName(name);
		if (cleaned.isEmpty()) {
			return -1;
		}
		Preset preset = new Preset(cleaned, in.clone(), weight.clone());
		int existing = find(cleaned);
		if (existing >= 0) {
			presets.set(existing, preset);
			bump();
			return existing;
		}
		if (full()) {
			return -1;
		}
		presets.add(preset);
		bump();
		return presets.size() - 1;
	}

	/** Make the pool what a preset holds. */
	public void load(int index) {
		if (index < 0 || index >= presets.size()) {
			return;
		}
		Preset preset = presets.get(index);
		System.arraycopy(preset.in(), 0, in, 0, SLOTS);
		System.arraycopy(preset.weight(), 0, weight, 0, SLOTS);
		bump();
	}

	public void rename(int index, String name) {
		if (index < 0 || index >= presets.size()) {
			return;
		}
		String cleaned = cleanName(name);
		int taken = find(cleaned);
		// An empty name, or another preset's, keeps the old one.
		if (!cleaned.isEmpty() && (taken < 0 || taken == index) && !cleaned.equals(presets.get(index).name())) {
			presets.set(index, presets.get(index).renamed(cleaned));
			bump();
		}
	}

	public void remove(int index) {
		if (index >= 0 && index < presets.size()) {
			presets.remove(index);
			bump();
		}
	}

	/** Whether the pool is exactly what a preset holds. */
	public boolean matches(int index) {
		return index >= 0 && index < presets.size()
				&& Arrays.equals(presets.get(index).in(), in) && Arrays.equals(presets.get(index).weight(), weight);
	}

	private static String cleanName(String name) {
		String trimmed = name == null ? "" : name.replaceAll("[\\r\\n]+", " ").trim();
		return trimmed.length() > MAX_NAME ? trimmed.substring(0, MAX_NAME).trim() : trimmed;
	}

	private void bump() {
		// Never back to zero, which means "reset".
		set(get() == Integer.MAX_VALUE ? 1 : get() + 1);
	}

	// ---------------------------------------------------------------- file

	private static JsonArray slotsJson(boolean[] in, int[] weight) {
		JsonArray slots = new JsonArray();
		for (int i = 0; i < SLOTS; i++) {
			JsonObject slot = new JsonObject();
			slot.addProperty("in", in[i]);
			slot.addProperty("weight", weight[i]);
			slots.add(slot);
		}
		return slots;
	}

	/** Read nine slots into the arrays. Returns false, leaving them alone, if the shape is wrong. */
	private static boolean readSlots(JsonElement json, boolean[] in, int[] weight) {
		if (json == null || !json.isJsonArray() || json.getAsJsonArray().size() != SLOTS) {
			return false;
		}
		boolean[] readIn = new boolean[SLOTS];
		int[] readWeight = new int[SLOTS];
		for (int i = 0; i < SLOTS; i++) {
			JsonElement element = json.getAsJsonArray().get(i);
			if (!element.isJsonObject()) {
				return false;
			}
			JsonElement on = element.getAsJsonObject().get("in");
			JsonElement much = element.getAsJsonObject().get("weight");
			if (on == null || !on.isJsonPrimitive() || !on.getAsJsonPrimitive().isBoolean()
					|| much == null || !much.isJsonPrimitive() || !much.getAsJsonPrimitive().isNumber()) {
				return false;
			}
			readIn[i] = on.getAsBoolean();
			readWeight[i] = Math.clamp(much.getAsInt(), 0, MAX_WEIGHT);
		}
		System.arraycopy(readIn, 0, in, 0, SLOTS);
		System.arraycopy(readWeight, 0, weight, 0, SLOTS);
		return true;
	}

	@Override
	public JsonElement toJson() {
		JsonObject json = new JsonObject();
		json.add("slots", slotsJson(in, weight));
		JsonArray saved = new JsonArray();
		for (Preset preset : presets) {
			JsonObject one = new JsonObject();
			one.addProperty("name", preset.name());
			one.add("slots", slotsJson(preset.in(), preset.weight()));
			saved.add(one);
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
		boolean changed = readSlots(object.get("slots"), in, weight);
		JsonElement saved = object.get("presets");
		if (saved != null && saved.isJsonArray()) {
			presets.clear();
			for (JsonElement element : saved.getAsJsonArray()) {
				if (presets.size() >= MAX_PRESETS || !element.isJsonObject()) {
					continue;
				}
				JsonElement name = element.getAsJsonObject().get("name");
				boolean[] presetIn = new boolean[SLOTS];
				int[] presetWeight = new int[SLOTS];
				if (name == null || !name.isJsonPrimitive() || !name.getAsJsonPrimitive().isString()
						|| !readSlots(element.getAsJsonObject().get("slots"), presetIn, presetWeight)) {
					continue;
				}
				String cleaned = cleanName(name.getAsString());
				if (!cleaned.isEmpty() && find(cleaned) < 0) {
					presets.add(new Preset(cleaned, presetIn, presetWeight));
				}
			}
			changed = true;
		}
		if (changed) {
			bump();
		}
	}
}
