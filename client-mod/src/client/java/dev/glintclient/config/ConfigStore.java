package dev.glintclient.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.glintclient.feature.Feature;
import dev.glintclient.feature.FeatureRegistry;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Reads and writes every feature's state as one JSON file. Changes mark the store dirty
 * and are written a moment later, so dragging a slider doesn't hit the disk every frame.
 */
public final class ConfigStore {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final int VERSION = 1;

	private final Path file;
	private final FeatureRegistry registry;
	private boolean dirty;
	/** Set while loading, so applying saved values doesn't count as a change. */
	private boolean loading;

	public ConfigStore(Path file, FeatureRegistry registry) {
		this.file = file;
		this.registry = registry;
		for (Feature feature : registry.all()) {
			feature.onChange(this::markDirty);
		}
	}

	private void markDirty() {
		if (!loading) {
			dirty = true;
		}
	}

	public boolean isDirty() {
		return dirty;
	}

	public JsonObject toJson() {
		JsonObject features = new JsonObject();
		for (Feature feature : registry.all()) {
			JsonObject entry = new JsonObject();
			entry.add("enabled", feature.enabled.toJson());
			JsonObject settings = new JsonObject();
			for (Setting<?> setting : feature.settings()) {
				if (setting.persisted()) {
					settings.add(setting.id(), setting.toJson());
				}
			}
			entry.add("settings", settings);
			feature.writeExtra(entry);
			features.add(feature.id, entry);
		}
		JsonObject root = new JsonObject();
		root.addProperty("version", VERSION);
		root.add("features", features);
		return root;
	}

	/** Apply saved state. Unknown features and settings are skipped; missing ones keep their defaults. */
	public void apply(JsonObject root) {
		loading = true;
		try {
			JsonObject features = object(root, "features");
			if (features == null) {
				return;
			}
			for (Feature feature : registry.all()) {
				JsonObject entry = object(features, feature.id);
				if (entry == null) {
					continue;
				}
				feature.enabled.fromJson(entry.get("enabled"));
				JsonObject settings = object(entry, "settings");
				if (settings != null) {
					for (Setting<?> setting : feature.settings()) {
						if (setting.persisted()) {
							setting.fromJson(settings.get(setting.id()));
						}
					}
				}
				feature.readExtra(entry);
			}
		} finally {
			loading = false;
		}
	}

	private static JsonObject object(JsonObject parent, String key) {
		JsonElement element = parent == null ? null : parent.get(key);
		return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
	}

	/** Load the file if there is one. A corrupt file is reported and left alone, and defaults are used. */
	public void load() throws IOException {
		if (!Files.exists(file)) {
			return;
		}
		String text = Files.readString(file, StandardCharsets.UTF_8);
		JsonElement parsed;
		try {
			parsed = JsonParser.parseString(text);
		} catch (RuntimeException e) {
			throw new IOException("Config file is not valid JSON: " + file, e);
		}
		if (parsed.isJsonObject()) {
			apply(parsed.getAsJsonObject());
		}
	}

	public void saveIfDirty() throws IOException {
		if (dirty) {
			save();
		}
	}

	public void save() throws IOException {
		Files.createDirectories(file.getParent());
		// Write beside the real file and swap it in, so a crash can't leave half a config.
		Path temp = file.resolveSibling(file.getFileName() + ".tmp");
		Files.writeString(temp, GSON.toJson(toJson()), StandardCharsets.UTF_8);
		try {
			Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException e) {
			Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
		}
		dirty = false;
	}
}
