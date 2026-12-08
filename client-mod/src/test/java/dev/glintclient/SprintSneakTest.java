package dev.glintclient;

import dev.glintclient.features.SprintSneak;
import dev.glintclient.features.SprintSneak.RespawnKeep;
import dev.glintclient.features.SprintSneak.State;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The parts of the sprint and sneak feature that can be worked out without the game. */
class SprintSneakTest {
	@Test
	void theLineNamesTheMostImportantState() {
		assertEquals(State.NONE, SprintSneak.state(false, false, false, false, false, false, false));
		assertEquals(State.SPRINT_VANILLA, SprintSneak.state(false, false, false, false, false, true, true));
		assertEquals(State.SPRINT_TOGGLED, SprintSneak.state(false, false, false, false, true, true, true));
		assertEquals(State.SPRINT_HELD, SprintSneak.state(false, false, false, false, true, false, false));
		assertEquals(State.SNEAK_TOGGLED, SprintSneak.state(false, false, true, true, true, true, false), "sneak before sprint");
		assertEquals(State.SNEAK_HELD, SprintSneak.state(false, false, true, false, false, false, false));
		assertEquals(State.FLYING, SprintSneak.state(true, false, true, true, true, true, true), "flying before both");
		assertEquals(State.FLY_BOOST, SprintSneak.state(true, true, false, false, true, true, true));
	}

	@Test
	void textsCanBeChangedAndEmptied() {
		SprintSneak sprint = new SprintSneak();
		assertFalse(sprint.isEnabled(), "off until turned on");
		assertEquals("[Sprinting (Toggled)]", sprint.text(State.SPRINT_TOGGLED));
		assertEquals("", sprint.text(State.NONE));
		((dev.glintclient.config.TextSetting) sprint.find("sprint-toggled-text")).set("Sprint!");
		assertEquals("Sprint!", sprint.text(State.SPRINT_TOGGLED));
		((dev.glintclient.config.TextSetting) sprint.find("flying-text")).set("");
		assertEquals("", sprint.text(State.FLYING));
		// The game's own options are shown, not saved a second time.
		assertFalse(sprint.find("sprint-mode").persisted());
		assertTrue(sprint.find("sneak-key").persisted(), "kept so a combination's modifiers survive a restart");
		assertTrue(sprint.find("keep-sprint").persisted());
	}

	@Test
	void aToggledSprintComesBackAfterRespawn() {
		RespawnKeep keep = new RespawnKeep();
		assertFalse(keep.step(false, false, true, true), "alive and sprinting");
		// The death screen opens and the game lets the key go.
		assertFalse(keep.step(true, true, false, true));
		assertFalse(keep.step(true, true, false, true));
		// Respawned, the screen still closing.
		assertFalse(keep.step(false, true, false, true));
		assertTrue(keep.step(false, false, false, true), "pressed again once the screen has gone");
		assertFalse(keep.step(false, false, true, true), "and only once");
	}

	@Test
	void nothingIsPressedWhenItShouldNotBe() {
		RespawnKeep off = new RespawnKeep();
		off.step(false, false, true, false);
		off.step(true, true, false, false);
		assertFalse(off.step(false, false, false, false), "the option is off");

		RespawnKeep notSprinting = new RespawnKeep();
		notSprinting.step(false, false, false, true);
		notSprinting.step(true, true, false, true);
		assertFalse(notSprinting.step(false, false, false, true), "sprint was not toggled on");

		RespawnKeep restored = new RespawnKeep();
		restored.step(false, false, true, true);
		restored.step(true, true, false, true);
		assertFalse(restored.step(false, false, true, true), "the game already put it back");

		RespawnKeep dropped = new RespawnKeep();
		dropped.step(false, false, true, false);
		dropped.step(true, true, false, false);
		assertTrue(dropped.step(false, false, true, false), "the option is off and the game put it back: flipped off");
		assertFalse(dropped.step(false, false, false, false));

		// An open inventory lets the key go too; that is not the player turning sprint off.
		RespawnKeep inventory = new RespawnKeep();
		inventory.step(false, false, true, true);
		inventory.step(false, true, false, true);
		inventory.step(true, true, false, true);
		assertTrue(inventory.step(false, false, false, true));
	}
}
