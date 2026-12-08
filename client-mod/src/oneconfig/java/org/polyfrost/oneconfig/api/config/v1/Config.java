package org.polyfrost.oneconfig.api.config.v1;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.glintclient.oneconfig.Option;
import dev.glintclient.oneconfig.Options;
import dev.glintclient.oneconfig.Standin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A mod's options: a class whose annotated fields are the options. This is Glint's own
 * implementation of the class mods written for OneConfig extend; see {@link Standin}.
 */
public class Config {
	/** Where a mod files itself in OneConfig's list. Glint lists mods its own way. */
	public enum Category {
		COMBAT, HUD, HYPIXEL, QOL, OTHER
	}

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	private final String id;
	private final String title;
	private final String icon;
	private final Category category;
	private final Map<String, List<Runnable>> waiting = new LinkedHashMap<>();
	private final Map<String, List<java.util.function.Predicate<Object>>> waitingChecks = new LinkedHashMap<>();
	private final Map<String, List<String>> dependencies = new LinkedHashMap<>();
	private List<Option> options = List.of();
	private JsonObject stored = new JsonObject();
	private boolean initialized;
	private boolean initializing;

	/**
	 * @param id    the config's file name inside the game's config folder
	 * @param icon  a picture for the mod, as a path inside its jar
	 * @param title the mod's name
	 */
	public Config(String id, String icon, String title, Category category) {
		this.id = id;
		this.icon = icon;
		this.title = title;
		this.category = category;
		Standin.register(this);
	}

	public Config(String id, String title, Category category) {
		this(id, null, title, category);
	}

	/** Called once the options have been read from the file. */
	protected void onInitialized(Tree tree) {
	}

	/** Read the options now rather than when they are first needed. */
	public void preload() {
		initialize();
	}

	/**
	 * Write the options to the file. Does nothing before they have been read: mods
	 * call this from their constructor, when their fields don't have values yet.
	 */
	public void save() {
		if (!initialized) {
			return;
		}
		for (Option option : options) {
			JsonElement json = Options.json(option);
			if (json != null) {
				stored.add(option.name, json);
			}
		}
		Path file = Standin.file(id);
		try {
			Files.createDirectories(file.getParent());
			Path partial = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(partial, GSON.toJson(stored), StandardCharsets.UTF_8);
			Files.move(partial, file, StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException e) {
			Standin.LOG.warn("Couldn't save {}", file, e);
		}
	}

	/** The option in the field of this name. Never null: an unknown name gives one that refuses everything. */
	public Property<?> getProperty(String name) {
		initialize();
		for (Option option : options) {
			if (option.name.equals(name)) {
				return new Property<>(option);
			}
		}
		return new Property<>(null);
	}

	/** Run something whenever the option in the field of this name is changed. */
	public void addCallback(String name, Runnable callback) {
		synchronized (this) {
			if (!initialized && !initializing) {
				waiting.computeIfAbsent(name, key -> new ArrayList<>()).add(callback);
				return;
			}
		}
		for (Option option : options) {
			if (option.name.equals(name)) {
				Options.listen(option, callback);
			}
		}
	}

	/**
	 * Ask something each time the option in the field of this name is about to change.
	 * It is given the new value; answering true refuses the change.
	 */
	@SuppressWarnings({"unchecked", "rawtypes"})
	public void addCallback(String name, java.util.function.Predicate callback) {
		synchronized (this) {
			if (!initialized && !initializing) {
				waitingChecks.computeIfAbsent(name, key -> new ArrayList<>()).add(callback);
				return;
			}
		}
		for (Option option : options) {
			if (option.name.equals(name)) {
				Options.check(option, callback);
			}
		}
	}

	/** Say that one option only matters while another, a switch, is on. */
	public void addDependency(String name, String condition) {
		synchronized (this) {
			dependencies.computeIfAbsent(name, key -> new ArrayList<>()).add(condition);
		}
	}

	/** Say that every other option only matters while this one, a switch, is on. */
	public void disableAllUnless(String condition) {
		synchronized (this) {
			gate = condition;
		}
	}

	private String gate;

	/** The names of the switches the option of this name depends on. */
	public final List<String> standinDependencies(String name) {
		synchronized (this) {
			List<String> needed = new ArrayList<>(dependencies.getOrDefault(name, List.of()));
			if (gate != null && !gate.equals(name)) {
				needed.add(gate);
			}
			return List.copyOf(needed);
		}
	}

	/**
	 * Find the options and read their saved values. Safe to call any number of times,
	 * from anywhere but the config's own constructor.
	 */
	public final void initialize() {
		synchronized (this) {
			if (initialized || initializing) {
				return;
			}
			initializing = true;
		}
		try {
			options = Collections.unmodifiableList(Options.find(this));
			Path file = Standin.file(id);
			boolean existed = Files.isRegularFile(file);
			if (existed) {
				try {
					JsonElement json = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
					if (json.isJsonObject()) {
						stored = json.getAsJsonObject();
					}
				} catch (IOException | RuntimeException e) {
					Standin.LOG.warn("Couldn't read {}; its options start from their defaults", file, e);
				}
			}
			for (Option option : options) {
				Options.read(option, stored.get(option.name));
				Options.changed(option, this::changed);
				for (Runnable callback : waiting.getOrDefault(option.name, List.of())) {
					Options.listen(option, callback);
				}
				for (java.util.function.Predicate<Object> check : waitingChecks.getOrDefault(option.name, List.of())) {
					Options.check(option, check);
				}
			}
			waiting.clear();
			waitingChecks.clear();
			synchronized (this) {
				initialized = true;
			}
			try {
				onInitialized(new Tree(this));
			} catch (RuntimeException e) {
				Standin.LOG.warn("{} failed while starting up its options", title, e);
			}
			if (!existed) {
				save();
			}
		} finally {
			synchronized (this) {
				initializing = false;
			}
		}
	}

	private boolean dirty;

	private void changed() {
		dirty = true;
	}

	/** Save, if an option was set since the last time. */
	public final void saveIfChanged() {
		if (dirty) {
			dirty = false;
			save();
		}
	}

	/** The options, in the order the mod declares them. Named so no mod's own method collides with it. */
	public final List<Option> standinOptions() {
		initialize();
		return options;
	}

	public final String standinId() {
		return id;
	}

	public final String standinTitle() {
		return title;
	}

	public final String standinIcon() {
		return icon;
	}

	public final Category standinCategory() {
		return category;
	}
}
