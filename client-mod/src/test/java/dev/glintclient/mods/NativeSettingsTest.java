package dev.glintclient.mods;

import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ChoiceSetting;
import dev.glintclient.config.Choices;
import dev.glintclient.config.ListSetting;
import dev.glintclient.config.TextSetting;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The plumbing between another mod's options and Glint's settings, without any config library. */
class NativeSettingsTest {
	enum Mode { FAST, FANCY }

	@Test
	void changesArePushedAtOnceAndSavedOnceWhenFlushed() {
		NativeSettings settings = new NativeSettings("Test");
		List<String> pushed = new ArrayList<>();
		int[] saves = {0};
		BoolSetting flag = settings.add("General", new BoolSetting(settings.id("General", "Flag"), "Flag", "", false),
				() -> pushed.add("flag"));
		TextSetting text = settings.add("General", new TextSetting(settings.id("General", "Text"), "Text", "", "a"),
				() -> pushed.add("text"));
		settings.saver(() -> saves[0]++);

		settings.flush();
		assertEquals(0, saves[0], "nothing changed, nothing saved");

		flag.toggle();
		text.set("b");
		text.set("b");
		assertEquals(List.of("flag", "text"), pushed);
		assertEquals(0, saves[0], "the file isn't written on every change");
		settings.flush();
		settings.flush();
		assertEquals(1, saves[0]);
		assertEquals("General", flag.group());
	}

	@Test
	void aFailingModDoesNotBreakTheMenu() {
		NativeSettings settings = new NativeSettings("Test");
		BoolSetting flag = settings.add("", new BoolSetting("flag", "Flag", "", false), () -> {
			throw new IllegalStateException("the other mod threw");
		});
		settings.saver(() -> {
			throw new IllegalStateException("so did its save");
		});
		flag.toggle();
		settings.flush();
		assertTrue(flag.get());
	}

	@Test
	void idsAreStableAndUnique() {
		NativeSettings settings = new NativeSettings("Test");
		assertEquals("general/render_distance", settings.id("General", "Render distance"));
		assertEquals("general/render_distance_2", settings.id("General", "Render distance"));
		assertEquals("/fog", settings.id("", "Fog"));
		// The same names in a fresh reading give the same ids, which is what lets search jump to one.
		assertEquals("general/render_distance", new NativeSettings("Test").id("General", "Render distance"));
	}

	@Test
	void onlySmallFiniteRangesBecomeSliders() {
		assertTrue(NativeSettings.sliderWorthy(0, 100, 1));
		assertTrue(NativeSettings.sliderWorthy(0, 1, 0.01));
		assertFalse(NativeSettings.sliderWorthy(0, Integer.MAX_VALUE, 1));
		assertFalse(NativeSettings.sliderWorthy(Double.NEGATIVE_INFINITY, 10, 1));
		assertFalse(NativeSettings.sliderWorthy(5, 5, 1));
		assertFalse(NativeSettings.sliderWorthy(0, 10, 0));
	}

	@Test
	void namesFromOtherModsAreTidied() {
		assertEquals("Two lines of text", NativeSettings.clean("  Two lines\n\tof text "));
		assertEquals("", NativeSettings.clean(null));
	}

	@Test
	void textSettingsRefuseWhatTheirOwnerRefuses() {
		TextSetting number = new TextSetting("n", "N", "", "5", text -> text.matches("\\d{1,3}"));
		assertTrue(number.offer("250"));
		assertFalse(number.offer("2500"));
		assertFalse(number.offer("abc"));
		assertFalse(number.offer(null));
		assertEquals("250", number.get());
	}

	@Test
	void listsAndEnumsAreBothChoices() {
		ListSetting list = new ListSetting("l", "L", "", new String[] {"One", "Two", "Three"}, 7);
		assertEquals(2, list.index(), "an out-of-range start is brought into the list");
		list.cycle(1);
		assertEquals(0, list.index());
		list.cycle(-1);
		assertEquals(2, list.index());
		list.select(99);
		assertEquals(2, list.index());

		Choices choice = new ChoiceSetting<>("c", "C", "", Mode.FAST);
		assertArrayEquals(new String[] {"FAST", "FANCY"}, choice.labels());
		choice.cycle(1);
		assertEquals(1, choice.index());
	}

	@Test
	void longAuthorListsAreShortened() {
		assertEquals("A, B, C", InstalledMods.joinNames(List.of("A", "B", "C")));
		assertEquals("A, B, C and 2 more", InstalledMods.joinNames(List.of("A", "B", "C", "D", "E")));
		assertEquals("", InstalledMods.joinNames(List.of()));
	}
}
