package dev.glintclient;

import com.google.gson.JsonObject;
import dev.glintclient.features.GlintSettings;
import dev.glintclient.setup.NewInstanceSetup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SetupTest {
	@AfterEach
	void forgetFile() {
		NewInstanceSetup.use(null);
	}

	@Test
	void newInstancesAreSetUpUnlessToldNotTo(@TempDir Path dir) throws Exception {
		assertTrue(NewInstanceSetup.wanted(), "with no shared folder the answer is yes");

		Path file = dir.resolve("shared").resolve("setup.json");
		NewInstanceSetup.use(file);
		assertTrue(NewInstanceSetup.wanted(), "and with no file yet");

		NewInstanceSetup.want(false);
		assertFalse(NewInstanceSetup.wanted());
		// The launcher writes the same file, pretty-printed.
		Files.writeString(file, "{\n  \"new_instances\": true\n}\n");
		assertTrue(NewInstanceSetup.wanted());

		Files.writeString(file, "not json");
		assertTrue(NewInstanceSetup.wanted(), "an unreadable file doesn't switch the setup off");
	}

	@Test
	void onlyAnInstanceThatNeverHadGlintSettingsNeedsSetup() {
		GlintSettings fresh = new GlintSettings();
		assertFalse(fresh.setupDone(), "a new instance hasn't been set up");

		// A config written before the setup existed: this instance is already in use.
		GlintSettings old = new GlintSettings();
		old.readExtra(new JsonObject());
		assertTrue(old.setupDone());

		JsonObject saved = new JsonObject();
		fresh.setupDone(true);
		fresh.writeExtra(saved);
		assertTrue(saved.get("setup_done").getAsBoolean());

		// Closed without an answer, the question is kept for next time.
		JsonObject unanswered = new JsonObject();
		unanswered.addProperty("setup_done", false);
		GlintSettings again = new GlintSettings();
		again.readExtra(unanswered);
		assertFalse(again.setupDone());
	}
}
