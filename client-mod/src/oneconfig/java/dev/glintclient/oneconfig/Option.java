package dev.glintclient.oneconfig;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import org.polyfrost.compose.render.PolyColor;
import org.polyfrost.oneconfig.api.config.v1.ValueFormatter;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * One option of a mod's config: the field it lives in, and what its annotation says
 * about it. The field is the truth; the mod reads it directly, so setting an option is
 * setting the field.
 */
public final class Option {
	public enum Kind {
		SWITCH, SLIDER, COLOR, DROPDOWN, TEXT, ITEM_LIST,
		/** A note, with no value. */
		INFO,
		/** Saved with the rest, never shown. */
		HIDDEN
	}

	private static final String COLOR_CLASS = "org.polyfrost.compose.render.PolyColor";

	public final Kind kind;
	/** The field's name, which is also its key in the config file. */
	public final String name;
	public final String title;
	public final String description;
	public final String category;
	public final String subcategory;
	/** The whole mod's on/off switch. */
	public final boolean master;
	/** A slider's range and step; the step is 0 when the mod names none. */
	public final float min;
	public final float max;
	public final float step;
	/** A dropdown's choices. */
	public final String[] choices;
	/** Whether a color's transparency can be chosen. */
	public final boolean alpha;

	private final Field field;
	private final Object owner;
	private final ValueFormatter formatter;
	private final List<Runnable> callbacks = new CopyOnWriteArrayList<>();
	private final List<java.util.function.Predicate<Object>> checks = new CopyOnWriteArrayList<>();
	private Runnable changed = () -> { };

	Option(Kind kind, Field field, Object owner, String title, String description, String category, String subcategory,
			boolean master, float min, float max, float step, String[] choices, boolean alpha, ValueFormatter formatter) {
		this.kind = kind;
		this.field = field;
		this.owner = owner;
		this.name = field.getName();
		this.title = title;
		this.description = description;
		this.category = category;
		this.subcategory = subcategory;
		this.master = master;
		this.min = min;
		this.max = max;
		this.step = step;
		this.choices = choices;
		this.alpha = alpha;
		this.formatter = formatter;
	}

	/** Whether the field holds a whole number. */
	public boolean whole() {
		Class<?> type = field.getType();
		return type == int.class || type == long.class || type == short.class || type == byte.class
				|| type == Integer.class || type == Long.class;
	}

	public Class<?> type() {
		return field.getType();
	}

	/** The field's value now. */
	public Object get() {
		try {
			return field.get(owner);
		} catch (IllegalAccessException e) {
			throw new IllegalStateException(e);
		}
	}

	/** A color option's value as one ARGB number. */
	public int argb() {
		return get() instanceof PolyColor color ? color.getArgb() : 0xFFFFFFFF;
	}

	/** A slider's value as the mod wants it shown, or null if it has no say. */
	public String format(Number value) {
		if (formatter == null) {
			return null;
		}
		try {
			return formatter.format(value);
		} catch (RuntimeException e) {
			return null;
		}
	}

	/**
	 * Set the field, tell the mod (if it asked to be told) and mark the config as
	 * needing to be saved.
	 *
	 * @throws IllegalArgumentException if the value doesn't fit the field
	 */
	public void set(Object value) {
		Object fitted = fit(value);
		for (java.util.function.Predicate<Object> check : checks) {
			try {
				if (check.test(fitted)) {
					// The mod refuses the change.
					return;
				}
			} catch (RuntimeException e) {
				Standin.LOG.warn("A change callback for {} failed", name, e);
			}
		}
		write(fitted);
		changed.run();
		for (Runnable callback : callbacks) {
			try {
				callback.run();
			} catch (RuntimeException e) {
				Standin.LOG.warn("A change callback for {} failed", name, e);
			}
		}
	}

	void onCheck(java.util.function.Predicate<Object> check) {
		checks.add(check);
	}

	void onChange(Runnable callback) {
		callbacks.add(callback);
	}

	void whenChanged(Runnable changed) {
		this.changed = changed;
	}

	private void write(Object value) {
		try {
			field.set(owner, fit(value));
		} catch (IllegalAccessException e) {
			throw new IllegalStateException(e);
		}
	}

	/** The value as the field's type, or an exception if it can't be one. */
	@SuppressWarnings({"unchecked", "rawtypes"})
	private Object fit(Object value) {
		Class<?> type = field.getType();
		if (type == boolean.class || type == Boolean.class) {
			if (value instanceof Boolean) {
				return value;
			}
		} else if (type == int.class || type == Integer.class) {
			if (value instanceof Number number) {
				return Math.round(number.floatValue());
			}
		} else if (type == long.class || type == Long.class) {
			if (value instanceof Number number) {
				return Math.round(number.doubleValue());
			}
		} else if (type == float.class || type == Float.class) {
			if (value instanceof Number number) {
				return number.floatValue();
			}
		} else if (type == double.class || type == Double.class) {
			if (value instanceof Number number) {
				return number.doubleValue();
			}
		} else if (type == String.class) {
			if (value instanceof String) {
				return value;
			}
		} else if (type == PolyColor.class) {
			if (value instanceof PolyColor) {
				return value;
			}
			if (value instanceof Number number) {
				return new PolyColor(number.intValue());
			}
		} else if (type.isEnum()) {
			Object[] constants = type.getEnumConstants();
			if (type.isInstance(value)) {
				return value;
			}
			if (value instanceof Number number && number.intValue() >= 0 && number.intValue() < constants.length) {
				return constants[number.intValue()];
			}
			if (value instanceof String text) {
				return Enum.valueOf((Class) type, text);
			}
		} else if (List.class.isAssignableFrom(type)) {
			if (value instanceof List<?> list) {
				// A list of its own, which the mod may change.
				return new ArrayList<>(list);
			}
		}
		throw new IllegalArgumentException(value + " doesn't fit " + name + " (" + type.getSimpleName() + ")");
	}

	// ------------------------------------------------------------------ the file

	/** The value as OneConfig writes it to a config file, or null for nothing to write. */
	JsonElement toJson() {
		Object value = get();
		if (kind == Kind.INFO || value == null) {
			return null;
		}
		if (value instanceof Boolean flag) {
			return new JsonPrimitive(flag);
		}
		if (value instanceof Number number) {
			return new JsonPrimitive(number);
		}
		if (value instanceof String text) {
			return new JsonPrimitive(text);
		}
		if (value instanceof Enum<?> constant) {
			return new JsonPrimitive(constant.name());
		}
		if (value instanceof PolyColor color) {
			JsonArray parts = new JsonArray();
			parts.add(color.getRed());
			parts.add(color.getGreen());
			parts.add(color.getBlue());
			parts.add(color.getAlpha());
			JsonObject json = new JsonObject();
			json.add("value", parts);
			json.addProperty("class", COLOR_CLASS);
			return json;
		}
		if (value instanceof List<?> list) {
			JsonArray array = new JsonArray();
			for (Object each : list) {
				array.add(String.valueOf(each));
			}
			return array;
		}
		return null;
	}

	/** Take the value from a config file. Anything that doesn't fit leaves the field as it is. */
	void fromJson(JsonElement json) {
		if (kind == Kind.INFO || json == null || json.isJsonNull()) {
			return;
		}
		try {
			Class<?> type = field.getType();
			if (type == PolyColor.class) {
				JsonArray parts = json.getAsJsonObject().getAsJsonArray("value");
				write(new PolyColor(parts.get(0).getAsInt(), parts.get(1).getAsInt(), parts.get(2).getAsInt(),
						parts.size() > 3 ? parts.get(3).getAsInt() : 255));
			} else if (List.class.isAssignableFrom(type)) {
				List<String> list = new ArrayList<>();
				for (JsonElement each : json.getAsJsonArray()) {
					list.add(each.getAsString());
				}
				write(list);
			} else if (type == boolean.class || type == Boolean.class) {
				write(json.getAsBoolean());
			} else if (type == String.class || type.isEnum()) {
				write(json.getAsString());
			} else {
				write(json.getAsNumber());
			}
		} catch (RuntimeException e) {
			Standin.LOG.warn("Ignoring the saved value of {}: {}", name, e.toString());
		}
	}
}
