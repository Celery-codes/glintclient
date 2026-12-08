package dev.glintclient.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import dev.glintclient.theme.Theme;

/** An ARGB color, saved as {@code #AARRGGBB} so the config file stays readable. */
public final class ColorSetting extends Setting<Integer> {
	private final boolean alpha;

	/** A fully opaque color: any transparency in a saved or picked value is dropped. */
	public ColorSetting(String id, String name, String description, int defaultValue) {
		this(id, name, description, defaultValue, false);
	}

	/** @param alpha whether the color may be see-through, which adds an opacity bar to its picker */
	public ColorSetting(String id, String name, String description, int defaultValue, boolean alpha) {
		super(id, name, description, alpha ? defaultValue : defaultValue | 0xFF000000);
		this.alpha = alpha;
	}

	public boolean hasAlpha() {
		return alpha;
	}

	@Override
	protected Integer sanitize(Integer candidate) {
		if (candidate == null) {
			return defaultValue();
		}
		return alpha ? candidate : Integer.valueOf(candidate | 0xFF000000);
	}

	@Override
	public JsonElement toJson() {
		return new JsonPrimitive(Theme.toHex(get()));
	}

	@Override
	public void fromJson(JsonElement json) {
		if (json != null && json.isJsonPrimitive() && json.getAsJsonPrimitive().isString()) {
			Integer parsed = Theme.parseHex(json.getAsString());
			if (parsed != null) {
				set(parsed);
			}
		}
	}
}
