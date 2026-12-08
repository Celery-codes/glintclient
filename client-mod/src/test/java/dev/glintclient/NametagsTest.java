package dev.glintclient;

import dev.glintclient.features.Nametags;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NametagsTest {
	@Test
	void namesStopAtTheLimit() {
		assertEquals(1f, Nametags.visibility(10f, 16f, 32f, false));
		assertEquals(1f, Nametags.visibility(32f, 16f, 32f, false));
		assertEquals(0f, Nametags.visibility(32.5f, 16f, 32f, false));
	}

	@Test
	void namesFadeBetweenTheStartAndTheLimit() {
		assertEquals(1f, Nametags.visibility(16f, 16f, 32f, true));
		assertEquals(0.5f, Nametags.visibility(24f, 16f, 32f, true), 0.0001f);
		assertEquals(0f, Nametags.visibility(32f, 16f, 32f, true));
		assertEquals(0f, Nametags.visibility(40f, 16f, 32f, true));
		// A fade that starts at the player reaches every name.
		assertEquals(0.75f, Nametags.visibility(4f, 0f, 16f, true), 0.0001f);
	}
}
