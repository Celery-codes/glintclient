package dev.glintclient.notify;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.glintclient.GlintClient;
import net.minecraft.client.Minecraft;

/**
 * The game's end of a line to the launcher, over which the launcher sends notices to
 * show in game (see {@link GlintToast}).
 *
 * <p>The launcher listens on this machine only and says where in
 * {@code <glintclient.shared>/notify.json} ({@code port} and a {@code token} that proves
 * the reader of that file). One background thread connects and then sleeps inside a
 * read until the launcher writes a line, so while nothing is happening this costs the
 * game nothing. If the launcher is not there, the thread looks again now and then.
 */
public final class LauncherLink {
	private static final long RETRY_MS = 5_000;
	private static final long RETRY_MAX_MS = 60_000;
	/** No notice is worth more text than this; a longer line is not from the launcher. */
	private static final int MAX_LINE = 4096;

	private LauncherLink() {
	}

	/** Start listening, if the game was started by the launcher. */
	public static void start() {
		String shared = System.getProperty("glintclient.shared");
		if (shared == null || shared.isBlank()) {
			return;
		}
		Path file = Path.of(shared, "notify.json");
		Thread thread = new Thread(() -> run(file), "Glint launcher link");
		thread.setDaemon(true);
		thread.setPriority(Thread.MIN_PRIORITY);
		thread.start();
	}

	private static void run(Path file) {
		long wait = RETRY_MS;
		while (true) {
			try {
				listen(file);
				// The launcher closed the line (it quit, or restarted): look for it again soon.
				wait = RETRY_MS;
			} catch (IOException | RuntimeException e) {
				// No launcher, or no file yet. Look less and less often.
				wait = Math.min(wait * 2, RETRY_MAX_MS);
			}
			try {
				Thread.sleep(wait);
			} catch (InterruptedException e) {
				return;
			}
		}
	}

	private static void listen(Path file) throws IOException {
		JsonObject where = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
		int port = where.get("port").getAsInt();
		String token = where.get("token").getAsString();
		try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
			socket.getOutputStream().write((token + "\n").getBytes(StandardCharsets.UTF_8));
			socket.getOutputStream().flush();
			BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
			String line;
			while ((line = in.readLine()) != null) {
				if (line.length() > MAX_LINE) {
					return;
				}
				show(line);
			}
		}
	}

	private static void show(String line) {
		String title;
		String body;
		try {
			JsonObject notice = JsonParser.parseString(line).getAsJsonObject();
			title = notice.get("title").getAsString();
			body = notice.has("body") ? notice.get("body").getAsString() : "";
		} catch (RuntimeException e) {
			GlintClient.LOG.debug("Ignored a line from the launcher that wasn't a notice");
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		// Toasts belong to the render thread.
		minecraft.execute(() -> minecraft.gui.toastManager().addToast(new GlintToast(title, body)));
	}
}
