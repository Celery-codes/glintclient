package dev.glintclient.setup;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.glintclient.GlintClient;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Whether new instances start with Glint's setup. One answer for every instance, so it
 * is kept in the folder the mod shares with the launcher ({@code shared/setup.json});
 * the launcher's side is {@code glint-core/src/setup.rs}. Started without the launcher
 * there is no such folder, and the answer is yes.
 */
public final class NewInstanceSetup {
	private static Path file = find();

	private NewInstanceSetup() {
	}

	private static Path find() {
		String folder = System.getProperty("glintclient.shared");
		return folder == null || folder.isBlank() ? null : Path.of(folder, "setup.json");
	}

	/** Keep the answer in this file instead. For tests. */
	public static void use(Path path) {
		file = path;
	}

	public static boolean wanted() {
		if (file == null || !Files.exists(file)) {
			return true;
		}
		try {
			JsonElement parsed = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
			JsonElement answer = parsed.isJsonObject() ? parsed.getAsJsonObject().get("new_instances") : null;
			return answer == null || !answer.isJsonPrimitive() || answer.getAsBoolean();
		} catch (IOException | RuntimeException e) {
			// Unreadable: better to offer the setup once too often than never.
			return true;
		}
	}

	public static void want(boolean wanted) {
		if (file == null) {
			return;
		}
		JsonObject json = new JsonObject();
		json.addProperty("new_instances", wanted);
		try {
			Files.createDirectories(file.getParent());
			Files.writeString(file, json.toString(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			GlintClient.LOG.warn("Couldn't save the choice about setting up new instances", e);
		}
	}
}
