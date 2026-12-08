package dev.glintclient.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;

import java.util.function.IntConsumer;

/**
 * A row of buttons that do something rather than hold a value, such as presets that
 * fill in other settings. Nothing about it is saved.
 */
public final class ActionSetting extends Setting<Integer> {
	private final String[] labels;
	private final IntConsumer action;

	/** @param action called with the index of the button pressed */
	public ActionSetting(String id, String name, String description, IntConsumer action, String... labels) {
		super(id, name, description, 0);
		this.labels = labels;
		this.action = action;
		notPersisted();
	}

	public String[] labels() {
		return labels;
	}

	public void press(int index) {
		if (index >= 0 && index < labels.length) {
			action.accept(index);
		}
	}

	@Override
	public JsonElement toJson() {
		return JsonNull.INSTANCE;
	}

	@Override
	public void fromJson(JsonElement json) {
	}
}
