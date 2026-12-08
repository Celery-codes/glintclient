package dev.glintclient.mods;

import dev.glintclient.GlintClient;
import dev.glintclient.config.Setting;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Another mod's options, read out of the config library it uses and turned into
 * Glint's own setting types, so the menu can draw them like any other settings and
 * search them. Changing one writes straight through to the mod; {@link #flush} then
 * has the library save its file.
 */
public final class NativeSettings {
	/** The library these were read from, for the menu to name. */
	public final String library;
	private final List<Setting<?>> settings = new ArrayList<>();
	private final Set<String> ids = new HashSet<>();
	private boolean complete = true;
	private boolean dirty;
	private Runnable saver = () -> { };

	NativeSettings(String library) {
		this.library = library;
	}

	public List<Setting<?>> settings() {
		return Collections.unmodifiableList(settings);
	}

	/**
	 * False if the mod has options Glint couldn't represent (a key binding, a list, a
	 * button). Those are still reachable in the mod's own screen.
	 */
	public boolean complete() {
		return complete;
	}

	void incomplete() {
		complete = false;
	}

	/** What to run to make the library write its config file. */
	void saver(Runnable save) {
		this.saver = save;
	}

	/** An id for a setting that stays the same between readings: its heading and name, made unique. */
	String id(String heading, String name) {
		String base = (heading + "/" + name).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9/]+", "_");
		String id = base;
		for (int n = 2; !ids.add(id); n++) {
			id = base + "_" + n;
		}
		return id;
	}

	/**
	 * Add a setting under a heading.
	 *
	 * @param push writes the setting's new value into the mod; called on every change
	 */
	<S extends Setting<?>> S add(String heading, S setting, Runnable push) {
		setting.group(heading);
		setting.onChange(() -> {
			try {
				push.run();
				dirty = true;
			} catch (Throwable e) {
				// Another mod's code. Report it and carry on; the menu must survive.
				GlintClient.LOG.warn("Couldn't change {} through {}", setting.name(), library, e);
			}
		});
		settings.add(setting);
		return setting;
	}

	/** Have the library save, if anything was changed since the last time. */
	public void flush() {
		if (!dirty) {
			return;
		}
		dirty = false;
		try {
			saver.run();
		} catch (Throwable e) {
			GlintClient.LOG.warn("{} couldn't save its config", library, e);
		}
	}

	/** Tidy a name or description from another mod: one line, no stray spaces. */
	static String clean(String text) {
		return text == null ? "" : text.replaceAll("\\s+", " ").strip();
	}

	/** Whether a number range is small enough to be a slider; otherwise it is typed. */
	static boolean sliderWorthy(double min, double max, double step) {
		return Double.isFinite(min) && Double.isFinite(max) && max > min && step > 0
				&& (max - min) / step <= 2000 && Math.abs(min) < 1e7 && Math.abs(max) < 1e7;
	}
}
