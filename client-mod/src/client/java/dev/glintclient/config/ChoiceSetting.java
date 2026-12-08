package dev.glintclient.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

import java.util.Locale;

/** One of a fixed list of options, backed by an enum. The enum's {@code toString} is its label. */
public final class ChoiceSetting<E extends Enum<E>> extends Setting<E> implements Choices {
	private final E[] options;

	public ChoiceSetting(String id, String name, String description, E defaultValue) {
		super(id, name, description, defaultValue);
		this.options = defaultValue.getDeclaringClass().getEnumConstants();
	}

	public E[] options() {
		return options;
	}

	/** The options' labels, in order, for a dropdown. */
	@Override
	public String[] labels() {
		String[] labels = new String[options.length];
		for (int i = 0; i < options.length; i++) {
			labels[i] = options[i].toString();
		}
		return labels;
	}

	@Override
	public int index() {
		return get().ordinal();
	}

	@Override
	public void select(int index) {
		if (index >= 0 && index < options.length) {
			set(options[index]);
		}
	}

	/** Move to the next option, wrapping around. */
	@Override
	public void cycle(int direction) {
		int next = Math.floorMod(get().ordinal() + direction, options.length);
		set(options[next]);
	}

	@Override
	public JsonElement toJson() {
		return new JsonPrimitive(get().name().toLowerCase(Locale.ROOT));
	}

	@Override
	public void fromJson(JsonElement json) {
		if (json == null || !json.isJsonPrimitive() || !json.getAsJsonPrimitive().isString()) {
			return;
		}
		String saved = json.getAsString();
		for (E option : options) {
			if (option.name().equalsIgnoreCase(saved)) {
				set(option);
				return;
			}
		}
	}
}
