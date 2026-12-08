package org.polyfrost.oneconfig.utils.v1;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import dev.glintclient.oneconfig.Standin;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** Reading JSON. */
public final class JsonUtils {
	private JsonUtils() {
	}

	/** Parse text as JSON, or null if it isn't. */
	public static JsonElement parseOrNull(String json) {
		try {
			return JsonParser.parseString(json);
		} catch (RuntimeException e) {
			return null;
		}
	}

	/** Fetch a web address and parse what it returns, or null if either fails. Blocks: call it off the main thread. */
	public static JsonElement parseFromUrl(String url) {
		try {
			URI address = URI.create(url);
			if (!"https".equals(address.getScheme()) && !"http".equals(address.getScheme())) {
				return null;
			}
			try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
					.followRedirects(HttpClient.Redirect.NORMAL).build()) {
				HttpRequest request = HttpRequest.newBuilder(address).timeout(Duration.ofSeconds(15))
						.header("Accept", "application/json").GET().build();
				HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
				return response.statusCode() / 100 == 2 ? parseOrNull(response.body()) : null;
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return null;
		} catch (Exception e) {
			Standin.LOG.debug("Couldn't fetch {}", url, e);
			return null;
		}
	}
}
