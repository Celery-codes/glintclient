package dev.glintclient.cosmetics;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import dev.glintclient.GlintClient;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * The cape settings file the mod shares with the Glint launcher, so a change in the
 * game's menu shows on the launcher's Cosmetics page and the other way round. It lives
 * in the launcher's data folder, which the launcher names when it starts the game
 * ({@code -Dglintclient.shared=<folder>}); started any other way there is no such file
 * and the settings are only the mod's own. The launcher's side is {@code LocalSettings}
 * in {@code glint-core/src/capes.rs}.
 *
 * <p>The file is small and local, so it is simply looked at twice a second: if it has
 * changed since this side last read or wrote it, the other side changed it.
 */
public final class CapeSettingsFile {
	private static final int LOOK_EVERY_TICKS = 10;
	/** A slider being dragged changes many times a second; write once it pauses. */
	private static final int WRITE_AFTER_TICKS = 4;

	private Path file;
	/** The file's modification time when this side last read or wrote it. */
	private long known = -1;
	private int ticksToLook;
	private int ticksToWrite = -1;

	public CapeSettingsFile() {
		String folder = System.getProperty("glintclient.shared");
		if (folder != null && !folder.isBlank()) {
			file = Path.of(folder, "capes.json");
		}
	}

	/** Share the settings at this file instead. For tests. */
	public void use(Path file) {
		this.file = file;
		known = -1;
		ticksToLook = 0;
		ticksToWrite = -1;
	}

	/** A setting changed on this side: the file is written shortly. */
	public void changed() {
		if (file != null) {
			ticksToWrite = WRITE_AFTER_TICKS;
		}
	}

	/**
	 * Called every tick. Returns the other side's settings when it has changed them (or
	 * on the first look, whatever the file holds); null otherwise. {@code current} is
	 * asked for this side's settings when it is time to write them.
	 */
	public JsonObject tick(java.util.function.Supplier<JsonObject> current) {
		if (file == null) {
			return null;
		}
		if (ticksToWrite >= 0) {
			// Our own change is newer than anything in the file.
			if (ticksToWrite-- == 0) {
				write(current.get());
			}
			return null;
		}
		if (--ticksToLook > 0) {
			return null;
		}
		ticksToLook = LOOK_EVERY_TICKS;
		long modified;
		try {
			if (!Files.exists(file)) {
				// Nothing shared yet: start it with what this side has.
				if (known != 0) {
					write(current.get());
				}
				return null;
			}
			modified = Files.getLastModifiedTime(file).toMillis();
		} catch (IOException e) {
			return null;
		}
		if (modified == known) {
			return null;
		}
		JsonObject read = read();
		if (read != null) {
			known = modified;
		}
		// Unreadable means the launcher is half-way through writing it; look again soon.
		return read;
	}

	private JsonObject read() {
		try {
			JsonElement parsed = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
			return parsed.isJsonObject() ? parsed.getAsJsonObject() : null;
		} catch (IOException | JsonParseException e) {
			return null;
		}
	}

	private void write(JsonObject settings) {
		try {
			Files.createDirectories(file.getParent());
			// Whole or not at all, so the launcher never reads half a file.
			Path partial = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(partial, settings.toString(), StandardCharsets.UTF_8);
			Files.move(partial, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			known = Files.getLastModifiedTime(file).toMillis();
		} catch (IOException e) {
			// The launcher may be reading it this instant. Try again shortly.
			GlintClient.LOG.debug("Couldn't write the shared cape settings yet: {}", e.getMessage());
			ticksToWrite = WRITE_AFTER_TICKS;
			// Remember a failure happened so a missing file isn't rewritten every look.
			known = 0;
		}
	}
}
