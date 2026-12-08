package dev.glintclient;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.config.KeySetting;
import dev.glintclient.config.KeySetting.Modifier;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeySettingTest {
	private static KeySetting key(String value) {
		KeySetting setting = new KeySetting("key", "Key", "", KeySetting.NONE);
		setting.set(value);
		return setting;
	}

	@Test
	void aPlainKeyHasNoModifiers() {
		KeySetting plain = key("key.keyboard.right.shift");
		assertEquals("key.keyboard.right.shift", plain.main());
		assertTrue(plain.modifiers().isEmpty());
		assertTrue(plain.isBound());
		assertEquals("Right Shift", plain.describe(name -> "Right Shift"));
	}

	@Test
	void aCombinationKeepsItsModifiersInOneOrder() {
		assertEquals("ctrl+alt+key.mouse.left", KeySetting.combine(EnumSet.of(Modifier.ALT, Modifier.CTRL), "key.mouse.left"));
		// However it was written, it is stored the same way.
		KeySetting combo = key("alt+ctrl+key.mouse.left");
		assertEquals("ctrl+alt+key.mouse.left", combo.get());
		assertEquals("key.mouse.left", combo.main());
		assertEquals(Set.of(Modifier.CTRL, Modifier.ALT), combo.modifiers());
		assertEquals("Ctrl + Alt + Left Button", combo.describe(name -> "Left Button"));
	}

	@Test
	void unknownPartsAndEmptyValuesAreDropped() {
		assertEquals("alt+key.keyboard.g", key("alt+meta+key.keyboard.g").get());
		assertEquals(KeySetting.NONE, key("").get());
		assertEquals(KeySetting.NONE, key("alt+" + KeySetting.NONE).get());
		assertFalse(key("alt+" + KeySetting.NONE).isBound());
		assertEquals("Not Bound", key(KeySetting.NONE).describe(name -> name));
	}

	@Test
	void theGameChangingTheKeyDropsTheModifiers() {
		KeySetting combo = key("alt+key.keyboard.g");
		// The same key coming back from the game's binding keeps Alt.
		combo.adoptMain("key.keyboard.g");
		assertEquals("alt+key.keyboard.g", combo.get());
		// Another key chosen in the game's Controls is a new binding.
		combo.adoptMain("key.keyboard.h");
		assertEquals("key.keyboard.h", combo.get());
	}

	@Test
	void aCombinationSurvivesARestart() {
		// Saved in Glint's config; the game's options only ever hold the key itself.
		KeySetting before = key("alt+key.mouse.right");
		assertTrue(before.persisted(), "key settings are saved, so their modifiers are");
		KeySetting after = new KeySetting("key", "Key", "", KeySetting.NONE);
		after.fromJson(before.toJson());
		// At start-up the game's binding is read back in: the same key keeps Alt.
		after.adoptMain("key.mouse.right");
		assertEquals("alt+key.mouse.right", after.get());
	}

	@Test
	void modifiersAreKnownByEitherKey() {
		assertEquals(Modifier.ALT, Modifier.of(InputConstants.KEY_LALT));
		assertEquals(Modifier.ALT, Modifier.of(InputConstants.KEY_RALT));
		assertEquals(Modifier.SHIFT, Modifier.of(InputConstants.KEY_RSHIFT));
		assertEquals(Modifier.CTRL, Modifier.of(InputConstants.KEY_LCONTROL));
		assertEquals(null, Modifier.of(InputConstants.KEY_G));
	}
}
