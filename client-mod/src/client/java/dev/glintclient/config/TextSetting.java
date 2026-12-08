package dev.glintclient.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

import java.util.function.Predicate;

/**
 * A line of text, or a number typed as text. A value the {@code valid} test turns down
 * is never stored, so the setting always holds something usable.
 */
public final class TextSetting extends Setting<String> {
	private final Predicate<String> valid;

	public TextSetting(String id, String name, String description, String value) {
		this(id, name, description, value, text -> true);
	}

	/** @param valid says whether a typed value is acceptable; it is asked before every change */
	public TextSetting(String id, String name, String description, String value, Predicate<String> valid) {
		super(id, name, description, value == null ? "" : value);
		this.valid = valid;
	}

	public boolean accepts(String candidate) {
		return candidate != null && valid.test(candidate);
	}

	/** Store a value if it is acceptable. Returns whether it was. */
	public boolean offer(String candidate) {
		if (!accepts(candidate)) {
			return false;
		}
		set(candidate);
		return true;
	}

	@Override
	public JsonElement toJson() {
		return new JsonPrimitive(get());
	}

	@Override
	public void fromJson(JsonElement json) {
		if (json != null && json.isJsonPrimitive() && json.getAsJsonPrimitive().isString()) {
			offer(json.getAsString());
		}
	}
}
