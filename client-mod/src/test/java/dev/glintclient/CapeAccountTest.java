package dev.glintclient;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.glintclient.cosmetics.CapeService;
import dev.glintclient.cosmetics.CapeService.Account;
import dev.glintclient.cosmetics.CapeSettingsFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What the mod shares with the launcher: the player's record from the cape service, and the settings file. */
class CapeAccountTest {
	private static Account account(String json) throws Exception {
		var method = CapeService.class.getDeclaredMethod("parseAccount", JsonObject.class);
		method.setAccessible(true);
		return (Account) method.invoke(null, JsonParser.parseString(json).getAsJsonObject());
	}

	private static final String LIBRARY = """
			"capes":[{"id":"0123456789ab","name":"Dragon","url":"https://blob.example/custom/abc/1111aaaa.png","frames":4,"frame_ms":100,"updated":7},
			         {"id":"0123456789ac","name":"Plain","url":"https://blob.example/custom/abc/2222bbbb.png"}]""";

	@Test
	void readsTheRecordTheServiceGives() throws Exception {
		Account worn = account("{\"cape\":\"custom\",\"id\":\"0123456789ab\",\"style\":\"rigid\",\"url\":\"x\"," + LIBRARY + "}");
		assertEquals("custom", worn.cape());
		assertEquals(2, worn.capes().size());
		assertEquals("Dragon", worn.worn().name());
		assertEquals(4, worn.worn().cape().frames());
		assertEquals(1, worn.capes().get(1).cape().frames());
		// The game draws exactly the image the record names.
		assertEquals("https://blob.example/custom/abc/1111aaaa.png", worn.equip().custom().url());

		Account catalog = account("{\"cape\":\"glint\",\"style\":\"wavy\"," + LIBRARY + "}");
		assertNull(catalog.worn());
		assertEquals("glint", catalog.equip().cape());
		assertNull(catalog.equip().custom());

		Account nothing = account("{\"cape\":null,\"style\":\"wavy\"," + LIBRARY + "}");
		assertNull(nothing.equip());
		assertEquals(2, nothing.capes().size());
		assertNull(Account.EMPTY.equip());
	}

	@Test
	void aChangedImageIsADifferentTexture() throws Exception {
		Account before = account("{\"cape\":null,\"style\":\"wavy\"," + LIBRARY + "}");
		Account after = account("{\"cape\":null,\"style\":\"wavy\"," + LIBRARY.replace("1111aaaa", "3333cccc") + "}");
		String idBefore = before.capes().get(0).cape().id();
		String idAfter = after.capes().get(0).cape().id();
		assertNotEquals(idBefore, idAfter, "replacing a cape's image gives it a new texture name");
		assertEquals(before.capes().get(1).cape().id(), after.capes().get(1).cape().id());
		assertTrue(idAfter.matches("[a-z0-9/._-]+"), "texture names use only the characters the game allows: " + idAfter);
		assertNotEquals(before.capes(), after.capes(), "so the menu knows to list the capes again");
	}

	@Test
	void choosingChangesOnlyWhatIsWorn() throws Exception {
		Account record = account("{\"cape\":\"glint\",\"style\":\"rigid\"," + LIBRARY + "}");
		Account custom = record.wearing("custom", "0123456789ac");
		assertEquals("Plain", custom.worn().name());
		assertEquals(record.capes(), custom.capes());
		assertEquals(record.style(), custom.style());
		assertNull(custom.wearing("ember", "0123456789ac").customId(), "a catalog cape carries no upload id");
		assertNull(record.wearing(null, null).equip());
		assertNull(record.wearing("custom", "ffffffffffff").equip(), "an upload that is gone can't be worn");
		assertEquals(record, record.wearing("glint", null));
	}

	private static JsonObject settings(boolean wavy, int flow) {
		JsonObject json = new JsonObject();
		json.addProperty("wavy", wavy);
		json.addProperty("flow", flow);
		return json;
	}

	/** Tick until the file hands something over, or a second has passed. */
	private static JsonObject look(CapeSettingsFile shared, JsonObject mine) {
		for (int i = 0; i < 20; i++) {
			JsonObject read = shared.tick(() -> mine);
			if (read != null) {
				return read;
			}
		}
		return null;
	}

	@Test
	void theSettingsFileStartsFromThisSideWhenThereIsNone(@TempDir Path dir) throws IOException {
		Path file = dir.resolve("shared").resolve("capes.json");
		CapeSettingsFile shared = new CapeSettingsFile();
		shared.use(file);
		assertNull(look(shared, settings(true, 35)), "nothing to read yet");
		assertEquals(settings(true, 35), JsonParser.parseString(Files.readString(file)), "so this side's settings are written");
		assertNull(look(shared, settings(true, 35)), "and its own file isn't read back as a change");
	}

	@Test
	void theLaunchersChangesAreReadAndTheGamesAreWritten(@TempDir Path dir) throws IOException {
		Path file = dir.resolve("capes.json");
		Files.writeString(file, "{\"wavy\":true,\"flow\":80}");
		CapeSettingsFile shared = new CapeSettingsFile();
		shared.use(file);
		// What the file holds wins when the game starts.
		JsonObject first = look(shared, settings(false, 60));
		assertNotNull(first);
		assertEquals(80, first.get("flow").getAsInt());
		assertNull(look(shared, settings(true, 80)), "unchanged since: nothing to apply");

		// The launcher writes; the game sees it within half a second.
		Files.writeString(file, "{\"wavy\":false,\"flow\":10}");
		Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis() + 5000));
		JsonObject second = look(shared, settings(true, 80));
		assertNotNull(second);
		assertEquals(10, second.get("flow").getAsInt());

		// The game changes a setting: written once the changes pause, and not read back.
		shared.changed();
		shared.changed();
		assertNull(look(shared, settings(true, 25)));
		assertEquals(settings(true, 25), JsonParser.parseString(Files.readString(file)));

		// Half a file (the launcher mid-write) is passed over, then read once whole.
		Files.writeString(file, "{\"wavy\":tr");
		Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis() + 9000));
		assertNull(look(shared, settings(true, 25)));
		Files.writeString(file, "{\"wavy\":false,\"flow\":45}");
		Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis() + 9000));
		assertEquals(45, look(shared, settings(true, 25)).get("flow").getAsInt());
	}

	@Test
	void withoutTheLauncherThereIsNoFile() {
		// Started outside the launcher, nothing says where the shared folder is.
		CapeSettingsFile shared = new CapeSettingsFile();
		shared.changed();
		assertNull(look(shared, settings(true, 1)));
	}
}
