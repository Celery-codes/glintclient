package dev.glintclient.config;

import com.google.gson.JsonElement;

import java.util.Objects;

/**
 * One user-adjustable value. A feature declares its settings and the menu, search and
 * config file are all driven from that declaration, so adding a setting is one line.
 */
public abstract class Setting<T> {
	private final String id;
	private final String name;
	private final String description;
	private final T defaultValue;
	private T value;
	private Runnable onChange = () -> { };
	private String group = "";
	private boolean persisted = true;
	private java.util.function.BooleanSupplier wanted = () -> true;

	protected Setting(String id, String name, String description, T defaultValue) {
		this.id = id;
		this.name = name;
		this.description = description;
		this.defaultValue = defaultValue;
		this.value = defaultValue;
	}

	/** The heading this setting is listed under in the menu; empty for none. */
	public final String group() {
		return group;
	}

	public final void group(String name) {
		this.group = name;
	}

	/**
	 * False for a setting that mirrors a value the game stores itself (a key binding),
	 * which the config file must not save a second copy of.
	 */
	public final boolean persisted() {
		return persisted;
	}

	public final void notPersisted() {
		this.persisted = false;
	}

	/** List this setting in the menu only while something holds (another setting being at a value that gives this one a meaning). */
	public final void shownWhen(java.util.function.BooleanSupplier condition) {
		this.wanted = condition;
	}

	/** Whether the menu should list this setting right now. */
	public final boolean shown() {
		return wanted.getAsBoolean();
	}

	/** Stable key used in the config file. */
	public final String id() {
		return id;
	}

	public final String name() {
		return name;
	}

	public final String description() {
		return description;
	}

	public final T get() {
		return value;
	}

	public final T defaultValue() {
		return defaultValue;
	}

	public final void set(T newValue) {
		T clean = sanitize(newValue);
		if (!Objects.equals(clean, value)) {
			value = clean;
			onChange.run();
		}
	}

	public final void reset() {
		set(defaultValue);
	}

	/** Bring a value into range. Called for every change, including ones read from disk. */
	protected T sanitize(T candidate) {
		return candidate;
	}

	/** Called whenever the value changes; used to mark the config as needing a save. */
	public final void onChange(Runnable listener) {
		this.onChange = listener;
	}

	public abstract JsonElement toJson();

	/**
	 * Read a value saved earlier. Anything of the wrong shape is ignored and the current
	 * value kept, so a hand-edited or outdated config file can't break a feature.
	 */
	public abstract void fromJson(JsonElement json);
}
