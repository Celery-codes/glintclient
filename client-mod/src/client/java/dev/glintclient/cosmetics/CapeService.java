package dev.glintclient.cosmetics;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.exceptions.AuthenticationException;
import com.mojang.authlib.minecraft.SessionService;
import dev.glintclient.GlintClient;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Talks to Glint's cape service: which capes exist, and who wears what. Every call is
 * asynchronous and never touches the game; callers hand results to the client thread.
 * See {@code capes/README.md} in the Glint repository for the endpoints.
 */
public final class CapeService {
	/** Overridable for testing against another deployment: {@code -Dglintclient.capes=...}. */
	public static final String URL = System.getProperty("glintclient.capes", "https://glintclient-capes.vercel.app");
	private static final Duration TIMEOUT = Duration.ofSeconds(15);

	public enum Style {
		WAVY, RIGID;

		static Style parse(String value) {
			return "rigid".equalsIgnoreCase(value) ? RIGID : WAVY;
		}
	}

	/** One cape in the catalog. Animated capes stack their frames vertically. */
	public record Cape(String id, String name, int frames, int frameMs, String url) {
	}

	/**
	 * What a player wears. For a cape they uploaded themselves ({@code cape} is
	 * {@code "custom"}) the texture's details come along as {@code custom}; otherwise it
	 * is null and the cape is looked up in the catalog. {@code style} is what the
	 * player's launcher last recorded; how capes move is each viewer's own setting now.
	 */
	public record Equip(String cape, Style style, Cape custom) {
		public Equip(String cape, Style style) {
			this(cape, style, null);
		}
	}

	/**
	 * An uploaded cape as a catalog-style entry. Its id, which names the textures the mod
	 * registers, comes from the image's address: the service gives a changed image a new
	 * address, so a new image is always a new texture here.
	 */
	static Cape customCape(String url, int frames, int frameMs) {
		StringBuilder id = new StringBuilder("uploaded");
		String path = URI.create(url).getPath();
		if (path.endsWith(".png")) {
			path = path.substring(0, path.length() - 4);
		}
		if (!path.startsWith("/")) {
			id.append('/');
		}
		// Texture names allow only these characters.
		for (char c : path.toLowerCase(java.util.Locale.ROOT).toCharArray()) {
			id.append(c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '/' || c == '.' || c == '_' || c == '-' ? c : '_');
		}
		return new Cape(id.toString(), "Custom", Math.max(1, frames), frameMs, url);
	}

	/** One of the signed-in player's own uploaded capes. */
	public record Owned(String id, String name, Cape cape) {
	}

	/**
	 * The signed-in player's record: what they wear ({@code cape} is a catalog id,
	 * {@code "custom"} with {@code customId} naming one of {@code capes}, or null) and the
	 * capes they uploaded in the launcher.
	 */
	public record Account(String cape, String customId, Style style, List<Owned> capes) {
		public static final Account EMPTY = new Account(null, null, Style.WAVY, List.of());

		/** The uploaded cape being worn, or null. */
		public Owned worn() {
			if (!"custom".equals(cape)) {
				return null;
			}
			for (Owned owned : capes) {
				if (owned.id().equals(customId)) {
					return owned;
				}
			}
			return null;
		}

		/** This record as the equip the game draws, or null when nothing is worn. */
		public Equip equip() {
			if (cape == null) {
				return null;
			}
			Owned worn = worn();
			if ("custom".equals(cape)) {
				return worn == null ? null : new Equip(cape, style, worn.cape());
			}
			return new Equip(cape, style);
		}

		/** The same record wearing something else. */
		public Account wearing(String cape, String customId) {
			return new Account(cape, "custom".equals(cape) ? customId : null, style, capes);
		}
	}

	/** Who is playing, as the game knows them: what the service needs to trust a change. */
	public record Player(UUID uuid, String name, String accessToken, SessionService sessions) {
	}

	/** A problem worth showing the player as it is worded. */
	public static final class ServiceException extends RuntimeException {
		public ServiceException(String message) {
			super(message);
		}
	}

	/** The service's token for the signed-in player, and when it lapses (unix ms). */
	private String token;
	private long tokenExpires;

	private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
	private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
		Thread thread = new Thread(runnable, "glint-capes");
		thread.setDaemon(true);
		return thread;
	});

	public CompletableFuture<Map<String, Cape>> catalog() {
		return CompletableFuture.supplyAsync(() -> {
			JsonObject json = getJson(URL + "/api/catalog");
			Map<String, Cape> capes = new LinkedHashMap<>();
			for (JsonElement element : json.getAsJsonArray("capes")) {
				JsonObject cape = element.getAsJsonObject();
				Cape parsed = new Cape(
						cape.get("id").getAsString(),
						cape.get("name").getAsString(),
						Math.max(1, cape.get("frames").getAsInt()),
						cape.get("frame_ms").getAsInt(),
						cape.get("url").getAsString());
				capes.put(parsed.id(), parsed);
			}
			return capes;
		}, executor);
	}

	/**
	 * What some players wear (those wearing nothing are absent) and which of them play
	 * with Glint, for the badge on their name tags.
	 */
	public record Lookup(Map<UUID, Equip> equips, Set<UUID> glint) {
	}

	/** Equips for these players, and which of them use Glint. */
	public CompletableFuture<Lookup> players(Collection<UUID> uuids) {
		return CompletableFuture.supplyAsync(() -> {
			Map<UUID, Equip> result = new HashMap<>();
			Set<UUID> glint = new HashSet<>();
			if (uuids.isEmpty()) {
				return new Lookup(result, glint);
			}
			StringBuilder query = new StringBuilder();
			for (UUID uuid : uuids) {
				if (!query.isEmpty()) {
					query.append(',');
				}
				query.append(uuid.toString().replace("-", ""));
			}
			JsonObject json = getJson(URL + "/api/players?uuids=" + URLEncoder.encode(query.toString(), StandardCharsets.UTF_8));
			JsonObject players = json.getAsJsonObject("players");
			for (Map.Entry<String, JsonElement> entry : players.entrySet()) {
				UUID uuid = undashed(entry.getKey());
				JsonObject equip = entry.getValue().getAsJsonObject();
				if (uuid != null && equip.has("cape") && !equip.get("cape").isJsonNull()) {
					String cape = equip.get("cape").getAsString();
					Cape custom = null;
					if ("custom".equals(cape)) {
						// An uploaded cape without its texture can't be drawn.
						if (!equip.has("url") || equip.get("url").isJsonNull()) {
							continue;
						}
						custom = customCape(equip.get("url").getAsString(),
								equip.has("frames") ? equip.get("frames").getAsInt() : 1,
								equip.has("frame_ms") ? equip.get("frame_ms").getAsInt() : 0);
					}
					result.put(uuid, new Equip(cape, Style.parse(equip.has("style") ? equip.get("style").getAsString() : "wavy"), custom));
				}
			}
			// Absent from an older service: then nobody gets a badge.
			if (json.has("glint") && json.get("glint").isJsonArray()) {
				for (JsonElement element : json.getAsJsonArray("glint")) {
					UUID uuid = element.isJsonPrimitive() ? undashed(element.getAsString()) : null;
					if (uuid != null) {
						glint.add(uuid);
					}
				}
			}
			return new Lookup(result, glint);
		}, executor);
	}

	/**
	 * Tell the service this player plays with Glint, so other Glint players see the
	 * badge on their name tag. Signs in the way a cape change does.
	 */
	public CompletableFuture<Void> hello(Player player) {
		return CompletableFuture.runAsync(() -> {
			String uuid = undashed(player.uuid());
			for (int attempt = 0; ; attempt++) {
				if (token == null || tokenExpires < System.currentTimeMillis() + 60_000) {
					signIn(player, uuid);
				}
				JsonObject body = new JsonObject();
				body.addProperty("uuid", uuid);
				body.addProperty("token", token);
				HttpResponse<String> response = post(URL + "/api/hello", body);
				if (response.statusCode() == 401 && attempt == 0) {
					token = null;
					continue;
				}
				checked(response);
				return;
			}
		}, executor);
	}

	/** The player's own record, uploaded capes included; fresh, not from the service's cache. */
	public CompletableFuture<Account> account(UUID uuid) {
		return CompletableFuture.supplyAsync(() -> {
			String id = undashed(uuid);
			JsonObject json = getJson(URL + "/api/players?uuids=" + id + "&full=1&t=" + System.currentTimeMillis());
			JsonElement record = json.getAsJsonObject("players").get(id);
			return record == null || !record.isJsonObject() ? Account.EMPTY : parseAccount(record.getAsJsonObject());
		}, executor);
	}

	/**
	 * Wear a catalog cape, one of the player's uploads ({@code cape} is {@code "custom"}
	 * and {@code customId} says which) or nothing ({@code cape} null). The service only
	 * takes this from the player themself, so the first change does Mojang's server-join
	 * handshake, as joining any server does, and the service checks it with Mojang.
	 */
	public CompletableFuture<Account> equip(Player player, String cape, String customId, Style style) {
		return CompletableFuture.supplyAsync(() -> {
			String uuid = undashed(player.uuid());
			for (int attempt = 0; ; attempt++) {
				if (token == null || tokenExpires < System.currentTimeMillis() + 60_000) {
					signIn(player, uuid);
				}
				JsonObject body = new JsonObject();
				body.addProperty("uuid", uuid);
				body.addProperty("token", token);
				body.addProperty("cape", cape);
				body.addProperty("id", "custom".equals(cape) ? customId : null);
				body.addProperty("style", style == Style.RIGID ? "rigid" : "wavy");
				HttpResponse<String> response = post(URL + "/api/equip", body);
				if (response.statusCode() == 401 && attempt == 0) {
					// The token was turned down (the service's secret changed, say): sign in once more.
					token = null;
					continue;
				}
				return parseAccount(checked(response));
			}
		}, executor);
	}

	/** Prove who is playing: a handshake id from the service, Mojang's join with it, then a token. */
	private void signIn(Player player, String uuid) {
		JsonObject challenge = getJson(URL + "/api/challenge");
		String serverId = challenge.get("serverId").getAsString();
		try {
			player.sessions().joinServer(player.uuid(), player.accessToken(), serverId);
		} catch (AuthenticationException e) {
			throw new ServiceException("Minecraft couldn't confirm your sign-in. Change your cape in the Glint launcher instead.");
		}
		JsonObject body = new JsonObject();
		body.addProperty("uuid", uuid);
		body.addProperty("username", player.name());
		body.addProperty("serverId", serverId);
		body.addProperty("challenge", challenge.get("challenge").getAsString());
		JsonObject session = checked(post(URL + "/api/session", body));
		token = session.get("token").getAsString();
		tokenExpires = session.get("expires").getAsLong();
	}

	/** A record as {@code /api/players?full=1} and {@code /api/equip} give it. */
	static Account parseAccount(JsonObject record) {
		List<Owned> capes = new ArrayList<>();
		if (record.has("capes") && record.get("capes").isJsonArray()) {
			for (JsonElement element : record.getAsJsonArray("capes")) {
				JsonObject cape = element.getAsJsonObject();
				capes.add(new Owned(cape.get("id").getAsString(), cape.get("name").getAsString(), customCape(
						cape.get("url").getAsString(),
						cape.has("frames") ? cape.get("frames").getAsInt() : 1,
						cape.has("frame_ms") ? cape.get("frame_ms").getAsInt() : 0)));
			}
		}
		String cape = record.has("cape") && !record.get("cape").isJsonNull() ? record.get("cape").getAsString() : null;
		String customId = record.has("id") && !record.get("id").isJsonNull() ? record.get("id").getAsString() : null;
		return new Account(cape, customId, Style.parse(record.has("style") ? record.get("style").getAsString() : "wavy"), List.copyOf(capes));
	}

	private HttpResponse<String> post(String url, JsonObject body) {
		try {
			HttpRequest request = HttpRequest.newBuilder(URI.create(url))
					.timeout(TIMEOUT)
					.header("User-Agent", "GlintClient/" + GlintClient.MOD_ID)
					.header("Content-Type", "application/json")
					.POST(HttpRequest.BodyPublishers.ofString(body.toString()))
					.build();
			return http.send(request, HttpResponse.BodyHandlers.ofString());
		} catch (IOException | InterruptedException e) {
			throw new ServiceException("Couldn't reach the cape service. Check your connection and try again.");
		}
	}

	/** The JSON of a successful answer; otherwise the service's own words for what went wrong. */
	private static JsonObject checked(HttpResponse<String> response) {
		JsonObject json = null;
		try {
			JsonElement parsed = JsonParser.parseString(response.body());
			json = parsed.isJsonObject() ? parsed.getAsJsonObject() : null;
		} catch (RuntimeException e) {
			// Not JSON: an error page from something in between.
		}
		if (response.statusCode() == 200 && json != null) {
			return json;
		}
		throw new ServiceException(json != null && json.has("error")
				? json.get("error").getAsString()
				: "The cape service answered " + response.statusCode() + ".");
	}

	static String undashed(UUID uuid) {
		return uuid.toString().replace("-", "");
	}

	public CompletableFuture<byte[]> download(String url) {
		return CompletableFuture.supplyAsync(() -> {
			try {
				HttpResponse<byte[]> response = http.send(request(url), HttpResponse.BodyHandlers.ofByteArray());
				if (response.statusCode() != 200) {
					throw new IllegalStateException("HTTP " + response.statusCode() + " for " + url);
				}
				return response.body();
			} catch (IOException | InterruptedException e) {
				throw new IllegalStateException("downloading " + url, e);
			}
		}, executor);
	}

	private JsonObject getJson(String url) {
		try {
			HttpResponse<String> response = http.send(request(url), HttpResponse.BodyHandlers.ofString());
			if (response.statusCode() != 200) {
				throw new IllegalStateException("HTTP " + response.statusCode() + " for " + url);
			}
			return JsonParser.parseString(response.body()).getAsJsonObject();
		} catch (IOException | InterruptedException e) {
			throw new IllegalStateException("fetching " + url, e);
		}
	}

	private static HttpRequest request(String url) {
		return HttpRequest.newBuilder(URI.create(url))
				.timeout(TIMEOUT)
				.header("User-Agent", "GlintClient/" + GlintClient.MOD_ID)
				.header("Accept", "application/json, image/png")
				.GET()
				.build();
	}

	/** Parse a UUID written without dashes, as the service and Mojang use. */
	static UUID undashed(String hex) {
		if (hex == null || hex.length() != 32) {
			return null;
		}
		try {
			long high = Long.parseUnsignedLong(hex.substring(0, 16), 16);
			long low = Long.parseUnsignedLong(hex.substring(16), 16);
			return new UUID(high, low);
		} catch (NumberFormatException e) {
			return null;
		}
	}
}
