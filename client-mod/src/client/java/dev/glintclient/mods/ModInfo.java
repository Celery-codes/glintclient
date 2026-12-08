package dev.glintclient.mods;

import net.minecraft.client.gui.screens.Screen;

import java.nio.file.Path;
import java.util.function.Function;

/** One installed mod, as the menu shows it. */
public final class ModInfo {
	public final String id;
	public final String name;
	public final String version;
	public final String description;
	/** Names joined for display; empty if the mod lists none. */
	public final String authors;
	public final String license;
	/**
	 * A mod that is there for other mods: an API, a module bundled inside another mod's
	 * jar, the loader itself. Kept out of the list unless asked for.
	 */
	public final boolean library;
	/** The mod's icon inside its jar, or null if it has none. */
	final Path iconFile;
	/** Makes the mod's own config screen, given the screen to return to; null if it has none. */
	private Function<Screen, Screen> configScreen;
	/** The mod's options as last read, or null if Glint can't show them itself. */
	private NativeSettings settings;

	ModInfo(String id, String name, String version, String description, String authors, String license, boolean library, Path iconFile) {
		this.id = id;
		this.name = name;
		this.version = version;
		this.description = description;
		this.authors = authors;
		this.license = license;
		this.library = library;
		this.iconFile = iconFile;
	}

	void configScreen(Function<Screen, Screen> factory) {
		this.configScreen = factory;
	}

	/**
	 * Read the mod's options afresh, so they show what the mod holds now (it may have
	 * been changed in its own screen since). Returns null if they can't be shown natively.
	 */
	public NativeSettings readSettings(Screen parent) {
		if (settings != null) {
			settings.flush();
		}
		settings = SettingsReader.read(id, openConfigScreen(parent));
		if (settings != null && settings.library.equals("OneConfig")) {
			// Its "own screen" would be this menu again.
			configScreen = null;
		}
		return settings;
	}

	/** The options as they were last read, for search and for the card's badge; may be null. */
	public NativeSettings settings() {
		return settings;
	}

	/** Whether the mod has a config screen of its own that Glint can open. */
	public boolean hasConfigScreen() {
		return configScreen != null;
	}

	/**
	 * Build the mod's config screen. Returns null if the mod declines or fails, in which
	 * case it is treated as having none from then on.
	 */
	public Screen openConfigScreen(Screen parent) {
		if (configScreen == null) {
			return null;
		}
		try {
			Screen screen = configScreen.apply(parent);
			if (screen == null) {
				configScreen = null;
			}
			return screen;
		} catch (Throwable e) {
			// Another mod's code: whatever goes wrong there must not take the menu down.
			dev.glintclient.GlintClient.LOG.warn("Couldn't open the config screen of {}", id, e);
			configScreen = null;
			return null;
		}
	}
}
