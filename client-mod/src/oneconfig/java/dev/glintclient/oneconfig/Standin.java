package dev.glintclient.oneconfig;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.Screen;
import org.polyfrost.oneconfig.api.config.v1.Config;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Glint's stand-in for OneConfig: just enough of its classes for mods that only use it
 * to declare their options. It keeps every config such a mod makes, reads and writes
 * the same files OneConfig did, and leaves drawing the options to its host, Glint's
 * menu.
 */
public final class Standin {
	public static final String MOD_ID = "glint-oneconfig";
	public static final Logger LOG = LoggerFactory.getLogger("Glint/OneConfig");

	private static final List<Config> configs = new CopyOnWriteArrayList<>();
	/** Set when a config has been made that hasn't been read yet. */
	private static volatile boolean fresh;
	/** Where config files are; replaced in tests. */
	public static Supplier<Path> directory = () -> FabricLoader.getInstance().getConfigDir();
	private static volatile BiFunction<Config, Screen, Screen> screens;
	private static volatile Consumer<Config> opener;
	private static volatile java.util.function.BiConsumer<String, String> notifier;

	private Standin() {
	}

	/** Called by every config as it is constructed. */
	public static void register(Config config) {
		configs.add(config);
		fresh = true;
	}

	/** Read any config made since the last call. Cheap enough to call every tick. */
	public static void settle() {
		if (fresh) {
			fresh = false;
			configs();
		}
	}

	/**
	 * Every config, read from its file. A config is constructed while its class is
	 * still being set up, before its fields have their defaults, so reading waits
	 * until something asks.
	 */
	public static List<Config> configs() {
		List<Config> ready = new ArrayList<>(configs);
		for (Config config : ready) {
			config.initialize();
		}
		return ready;
	}

	public static Path file(String id) {
		// Mods name their own file. Keep it a file inside the config folder.
		String name = id.replaceAll("[\\\\/:*?\"<>|]", "_");
		if (name.isBlank() || name.startsWith(".")) {
			name = "oneconfig-" + Integer.toHexString(id.hashCode()) + ".json";
		}
		return directory.get().resolve(name);
	}

	/**
	 * Say how options are shown.
	 *
	 * @param screens makes a screen for a config, returning to the given screen
	 * @param opener  shows a config's options now
	 */
	public static void host(BiFunction<Config, Screen, Screen> screens, Consumer<Config> opener) {
		Standin.screens = screens;
		Standin.opener = opener;
	}

	/** Say how short messages from mods are shown to the player. */
	public static void notifier(java.util.function.BiConsumer<String, String> notifier) {
		Standin.notifier = notifier;
	}

	/** Show the player a short message from a mod. */
	public static void notify(String title, String message) {
		LOG.info("{}: {}", title, message);
		java.util.function.BiConsumer<String, String> show = notifier;
		if (show != null) {
			try {
				show.accept(title, message);
			} catch (RuntimeException e) {
				LOG.warn("Couldn't show a notification", e);
			}
		}
	}

	public static Screen screen(Config config, Screen parent) {
		BiFunction<Config, Screen, Screen> factory = screens;
		return factory == null ? null : factory.apply(config, parent);
	}

	public static void open(Config config) {
		Consumer<Config> open = opener;
		if (open != null) {
			open.accept(config);
		}
	}
}
