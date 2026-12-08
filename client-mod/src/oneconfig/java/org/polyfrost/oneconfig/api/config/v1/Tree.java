package org.polyfrost.oneconfig.api.config.v1;

/** A config's options, as handed to {@link Config#onInitialized}. */
public class Tree {
	private final Config config;

	Tree(Config config) {
		this.config = config;
	}

	public Property<?> getProp(String name) {
		return config.getProperty(name);
	}
}
