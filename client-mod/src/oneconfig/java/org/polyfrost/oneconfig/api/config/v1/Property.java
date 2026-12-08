package org.polyfrost.oneconfig.api.config.v1;

import dev.glintclient.oneconfig.Option;

/** One option of a {@link Config}, by its field's name. */
public class Property<T> {
	private final Option option;

	Property(Option option) {
		this.option = option;
	}

	/** Set the option. False if there is no such option or the value doesn't fit it. */
	public boolean setAs(Object value) {
		if (option == null) {
			return false;
		}
		try {
			option.set(value);
			return true;
		} catch (RuntimeException e) {
			return false;
		}
	}

	@SuppressWarnings("unchecked")
	public T get() {
		return option == null ? null : (T) option.get();
	}
}
