package dev.glintclient.cosmetics;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Minecraft's own profile service, for the two things the cosmetics screen changes: the
 * skin and the Minecraft cape. The same calls the Glint launcher makes, with the
 * sign-in the game was started with. Every method blocks; call them off the game's thread.
 */
public final class SkinApi {
	public static final String URL = System.getProperty("glintclient.profile-api", "https://api.minecraftservices.com");
	private static final Duration TIMEOUT = Duration.ofSeconds(20);

	/** A cape the account owns. {@code alias} is its name, such as "Pan". */
	public record OwnedCape(String id, String alias, String url, boolean active) {
	}

	/** What the service says about the account: the skin worn, and its capes. */
	public record Profile(String skinUrl, boolean slim, List<OwnedCape> capes) {
		public OwnedCape activeCape() {
			for (OwnedCape cape : capes) {
				if (cape.active()) {
					return cape;
				}
			}
			return null;
		}
	}

	/** A refusal, in words fit to show the player. */
	public static final class Refused extends RuntimeException {
		public Refused(String message) {
			super(message);
		}
	}

	private final String base;
	private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();

	public SkinApi() {
		this(URL);
	}

	public SkinApi(String base) {
		this.base = base;
	}

	public Profile profile(String token) {
		return parse(send(request("/minecraft/profile", token).GET().build()));
	}

	/** Put on a skin from its PNG. Answers with the profile as it is afterwards. */
	public Profile uploadSkin(String token, byte[] png, boolean slim) {
		String boundary = "glint" + Long.toHexString(System.nanoTime()) + Long.toHexString(Double.doubleToLongBits(Math.random()));
		ByteArrayOutputStream body = new ByteArrayOutputStream(png.length + 512);
		write(body, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"variant\"\r\n\r\n" + (slim ? "slim" : "classic") + "\r\n");
		write(body, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"skin.png\"\r\nContent-Type: image/png\r\n\r\n");
		body.writeBytes(png);
		write(body, "\r\n--" + boundary + "--\r\n");
		return parse(send(request("/minecraft/profile/skins", token)
				.header("Content-Type", "multipart/form-data; boundary=" + boundary)
				.POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
				.build()));
	}

	/** Wear one of the account's Minecraft capes, or none for null. */
	public void setCape(String token, String capeId) {
		HttpRequest.Builder request = request("/minecraft/profile/capes/active", token);
		if (capeId == null) {
			send(request.DELETE().build());
		} else {
			JsonObject body = new JsonObject();
			body.addProperty("capeId", capeId);
			send(request.header("Content-Type", "application/json").PUT(HttpRequest.BodyPublishers.ofString(body.toString())).build());
		}
	}

	private static void write(ByteArrayOutputStream out, String text) {
		out.writeBytes(text.getBytes(StandardCharsets.UTF_8));
	}

	private HttpRequest.Builder request(String path, String token) {
		return HttpRequest.newBuilder(URI.create(base + path))
				.timeout(TIMEOUT)
				.header("Authorization", "Bearer " + token)
				.header("Accept", "application/json");
	}

	private String send(HttpRequest request) {
		HttpResponse<String> response;
		try {
			response = http.send(request, HttpResponse.BodyHandlers.ofString());
		} catch (IOException e) {
			throw new Refused("Couldn't reach Minecraft's servers. Check your connection and try again.");
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new Refused("That was interrupted. Try again.");
		}
		int status = response.statusCode();
		if (status >= 200 && status < 300) {
			return response.body();
		}
		throw new Refused(switch (status) {
			case 401, 403 -> "Minecraft didn't accept this sign-in. Start the game from the Glint launcher, signed in with your Minecraft account.";
			case 429 -> "Minecraft is asking to slow down. Wait a minute and try again.";
			default -> {
				String said = said(response.body());
				yield said != null ? "Minecraft refused that: " + said : "Minecraft's servers answered with an error (" + status + "). Try again later.";
			}
		});
	}

	/** The reason in an error body, if it has one. */
	private static String said(String body) {
		try {
			JsonObject json = JsonParser.parseString(body).getAsJsonObject();
			for (String field : new String[] {"errorMessage", "error", "developerMessage"}) {
				if (json.has(field) && json.get(field).isJsonPrimitive() && !json.get(field).getAsString().isBlank()) {
					return json.get(field).getAsString();
				}
			}
		} catch (RuntimeException ignored) {
			// Not JSON: nothing worth showing.
		}
		return null;
	}

	static Profile parse(String body) {
		JsonObject json;
		try {
			json = JsonParser.parseString(body).getAsJsonObject();
		} catch (RuntimeException e) {
			throw new Refused("Minecraft's servers sent an answer Glint couldn't read.");
		}
		String skinUrl = null;
		boolean slim = false;
		if (json.has("skins") && json.get("skins").isJsonArray()) {
			for (JsonElement element : json.getAsJsonArray("skins")) {
				JsonObject skin = element.getAsJsonObject();
				if ("ACTIVE".equals(text(skin, "state"))) {
					skinUrl = text(skin, "url");
					slim = "SLIM".equalsIgnoreCase(text(skin, "variant"));
				}
			}
		}
		List<OwnedCape> capes = new ArrayList<>();
		if (json.has("capes") && json.get("capes").isJsonArray()) {
			for (JsonElement element : json.getAsJsonArray("capes")) {
				JsonObject cape = element.getAsJsonObject();
				String id = text(cape, "id");
				String url = text(cape, "url");
				if (id != null && url != null) {
					String alias = text(cape, "alias");
					capes.add(new OwnedCape(id, alias == null || alias.isBlank() ? "Cape" : alias, url, "ACTIVE".equals(text(cape, "state"))));
				}
			}
		}
		return new Profile(skinUrl, slim, List.copyOf(capes));
	}

	private static String text(JsonObject object, String field) {
		return object.has(field) && object.get(field).isJsonPrimitive() ? object.get(field).getAsString() : null;
	}
}
