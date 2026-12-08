package dev.glintclient;

import com.sun.net.httpserver.HttpServer;
import dev.glintclient.cosmetics.SkinApi;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The calls to Minecraft's profile service, against a small server standing in for it. */
class SkinApiTest {
	private static final String PROFILE = "{\"id\":\"069a79f444e94726a5befca90e38aaf5\",\"name\":\"Notch\",\"skins\":["
			+ "{\"id\":\"old\",\"state\":\"INACTIVE\",\"url\":\"http://textures.minecraft.net/texture/old\",\"variant\":\"CLASSIC\"},"
			+ "{\"id\":\"s\",\"state\":\"ACTIVE\",\"url\":\"http://textures.minecraft.net/texture/x\",\"variant\":\"SLIM\"}],"
			+ "\"capes\":[{\"id\":\"c1\",\"state\":\"ACTIVE\",\"url\":\"http://textures.minecraft.net/texture/c\",\"alias\":\"Pan\"},"
			+ "{\"id\":\"c2\",\"state\":\"INACTIVE\",\"url\":\"http://textures.minecraft.net/texture/d\",\"alias\":\"\"}],\"profileActions\":{}}";

	private HttpServer server;
	private SkinApi api;
	/** What the stand-in answers next: a status and a body. */
	private int status = 200;
	private String answer = PROFILE;
	private final List<String> seen = new ArrayList<>();
	private String lastBody = "";
	private String lastType = "";

	@BeforeEach
	void start() throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", exchange -> {
			lastBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1);
			lastType = String.valueOf(exchange.getRequestHeaders().getFirst("Content-Type"));
			seen.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath() + " " + exchange.getRequestHeaders().getFirst("Authorization"));
			byte[] out = answer.getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(status, out.length == 0 ? -1 : out.length);
			if (out.length > 0) {
				exchange.getResponseBody().write(out);
			}
			exchange.close();
		});
		server.start();
		api = new SkinApi("http://127.0.0.1:" + server.getAddress().getPort());
	}

	@AfterEach
	void stop() {
		server.stop(0);
	}

	@Test
	void readsTheSkinWornAndTheCapesOwned() {
		SkinApi.Profile profile = api.profile("token");
		assertEquals(List.of("GET /minecraft/profile Bearer token"), seen);
		assertEquals("http://textures.minecraft.net/texture/x", profile.skinUrl());
		assertTrue(profile.slim());
		assertEquals(2, profile.capes().size());
		assertEquals("Pan", profile.activeCape().alias());
		// A cape Minecraft gives no name still gets one to show.
		assertEquals("Cape", profile.capes().get(1).alias());
		assertFalse(profile.capes().get(1).active());
	}

	@Test
	void uploadsASkinAsAFormWithItsArmModel() {
		byte[] png = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 1, 2, 3, (byte) 0xFF, 0};
		SkinApi.Profile profile = api.uploadSkin("token", png, true);
		assertEquals(List.of("POST /minecraft/profile/skins Bearer token"), seen);
		assertTrue(lastType.startsWith("multipart/form-data; boundary="), lastType);
		String boundary = lastType.substring(lastType.indexOf("boundary=") + 9);
		String file = new String(png, StandardCharsets.ISO_8859_1);
		assertEquals("--" + boundary + "\r\nContent-Disposition: form-data; name=\"variant\"\r\n\r\nslim\r\n"
				+ "--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"skin.png\"\r\nContent-Type: image/png\r\n\r\n"
				+ file + "\r\n--" + boundary + "--\r\n", lastBody);
		assertTrue(profile.slim());

		api.uploadSkin("token", png, false);
		assertTrue(lastBody.contains("name=\"variant\"\r\n\r\nclassic\r\n"));
	}

	@Test
	void putsACapeOnAndTakesItOff() {
		answer = "";
		api.setCape("token", "c2");
		assertEquals("{\"capeId\":\"c2\"}", lastBody);
		api.setCape("token", null);
		assertEquals(List.of("PUT /minecraft/profile/capes/active Bearer token", "DELETE /minecraft/profile/capes/active Bearer token"), seen);
	}

	@Test
	void aRefusalIsPutInWords() {
		status = 401;
		answer = "";
		assertTrue(assertThrows(SkinApi.Refused.class, () -> api.profile("bad")).getMessage().contains("Glint launcher"));
		status = 429;
		assertTrue(assertThrows(SkinApi.Refused.class, () -> api.profile("t")).getMessage().contains("slow down"));
		status = 400;
		answer = "{\"path\":\"/minecraft/profile/skins\",\"errorMessage\":\"Could not validate image data.\"}";
		assertEquals("Minecraft refused that: Could not validate image data.",
				assertThrows(SkinApi.Refused.class, () -> api.uploadSkin("t", new byte[] {1}, false)).getMessage());
		status = 503;
		answer = "<html>down</html>";
		assertTrue(assertThrows(SkinApi.Refused.class, () -> api.profile("t")).getMessage().contains("503"));
	}

	@Test
	void aServerThatIsNotThereIsARefusalToo() {
		server.stop(0);
		assertTrue(assertThrows(SkinApi.Refused.class, () -> api.profile("t")).getMessage().contains("Couldn't reach"));
	}

	@Test
	void anAnswerThatIsNotAProfileIsNotTrusted() {
		answer = "not json";
		assertThrows(SkinApi.Refused.class, () -> api.profile("t"));
		answer = "{}";
		SkinApi.Profile empty = api.profile("t");
		assertNull(empty.skinUrl());
		assertNull(empty.activeCape());
	}
}
