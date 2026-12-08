package dev.glintclient.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

/**
 * One of a list of named options, held as its position in the list. For choices that
 * aren't one of Glint's own enums, such as another mod's.
 */
public final class ListSetting extends Setting<Integer> implements Choices {
	private final String[] labels;

	public ListSetting(String id, String name, String description, String[] labels, int chosen) {
		super(id, name, description, Math.clamp(chosen, 0, Math.max(0, labels.length - 1)));
		this.labels = labels.clone();
	}

	@Override
	public String[] labels() {
		return labels;
	}

	@Override
	public int index() {
		return get();
	}

	@Override
	public void select(int index) {
		set(index);
	}

	@Override
	protected Integer sanitize(Integer candidate) {
		if (candidate == null || labels == null) {
			return candidate == null ? defaultValue() : candidate;
		}
		return Math.clamp(candidate, 0, Math.max(0, labels.length - 1));
	}

	@Override
	public JsonElement toJson() {
		return new JsonPrimitive(get());
	}

	@Override
	public void fromJson(JsonElement json) {
		if (json != null && json.isJsonPrimitive() && json.getAsJsonPrimitive().isNumber()) {
			set(json.getAsInt());
		}
	}
}
