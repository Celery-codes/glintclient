package dev.glintclient.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

/** A number on a slider: clamped to a range and rounded to a step. */
public final class FloatSetting extends Setting<Float> {
	private final float min;
	private final float max;
	private final float step;
	private final String unit;
	/** Another mod's own way of showing the value, if it has one. */
	private java.util.function.Function<Float, String> formatter;

	public FloatSetting(String id, String name, String description, float defaultValue, float min, float max, float step, String unit) {
		super(id, name, description, defaultValue);
		this.min = min;
		this.max = max;
		this.step = step;
		this.unit = unit;
	}

	/** Show the value as this says; where it answers null, the usual way. */
	public void formatter(java.util.function.Function<Float, String> formatter) {
		this.formatter = formatter;
	}

	public float min() {
		return min;
	}

	public float max() {
		return max;
	}

	/** Where the value sits in its range, from 0 to 1. */
	public float fraction() {
		return max == min ? 0 : (get() - min) / (max - min);
	}

	public void setFraction(float fraction) {
		set(min + Math.clamp(fraction, 0f, 1f) * (max - min));
	}

	/** Move by a number of steps; used by the arrow keys. */
	public void nudge(int steps) {
		set(get() + steps * step);
	}

	/** The value as shown next to the slider, e.g. {@code 1.5x} or {@code 80%}. */
	public String display() {
		float value = get();
		if (formatter != null) {
			String formatted = formatter.apply(value);
			if (formatted != null) {
				return formatted;
			}
		}
		String number = step >= 1 ? Integer.toString(Math.round(value)) : trimZeros(String.format(java.util.Locale.ROOT, "%.2f", value));
		return number + unit;
	}

	private static String trimZeros(String number) {
		String trimmed = number.contains(".") ? number.replaceAll("0+$", "") : number;
		return trimmed.endsWith(".") ? trimmed + "0" : trimmed;
	}

	@Override
	protected Float sanitize(Float candidate) {
		if (candidate == null || candidate.isNaN()) {
			return defaultValue();
		}
		float clamped = Math.clamp(candidate, min, max);
		// Snap to the step, measured from the minimum, and clean up float noise.
		float snapped = min + Math.round((clamped - min) / step) * step;
		return Math.clamp(Math.round(snapped * 1000f) / 1000f, min, max);
	}

	@Override
	public JsonElement toJson() {
		return new JsonPrimitive(get());
	}

	@Override
	public void fromJson(JsonElement json) {
		if (json != null && json.isJsonPrimitive() && json.getAsJsonPrimitive().isNumber()) {
			set(json.getAsFloat());
		}
	}
}
