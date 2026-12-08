package dev.glintclient;

import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ColorSetting;
import dev.glintclient.feature.Category;
import dev.glintclient.feature.Feature;
import dev.glintclient.ui.Search;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SearchTest {
	static final class Fake extends Feature {
		Fake(String id, String name, String description, Category category) {
			super(id, name, description, category, true);
		}

		Fake with(String settingName, String settingDescription) {
			setting(new BoolSetting(settingName.toLowerCase().replace(' ', '_'), settingName, settingDescription, false));
			return this;
		}

		Fake withColor(String settingName) {
			setting(new ColorSetting(settingName.toLowerCase().replace(' ', '_'), settingName, "", 0xFFFFFFFF));
			return this;
		}
	}

	private final Fake fps = new Fake("fps", "FPS", "Shows your frame rate.", Category.HUD)
			.with("Show label", "Show the unit after the number.").withColor("Text color");
	private final Fake coordinates = new Fake("coordinates", "Coordinates", "Shows your position.", Category.HUD)
			.with("Show direction", "Show which way you are facing.").withColor("Text color");
	private final Fake sprint = new Fake("sprint", "Toggle Sprint", "Keep sprinting without holding the key.", Category.PVP);
	private final List<Feature> all = List.of(fps, coordinates, sprint);

	private static List<String> names(List<Feature> features) {
		return features.stream().map(f -> f.name).toList();
	}

	private static Predicate<Feature> in(Category category) {
		return feature -> feature.category == category;
	}

	private static final Predicate<Feature> ANY = feature -> true;

	private List<String> hits(String query) {
		return Search.settings(all, query).stream().map(h -> h.feature().name + "/" + h.setting().name()).toList();
	}

	@Test
	void emptyQueryListsEverythingInACategory() {
		assertEquals(List.of("FPS", "Coordinates", "Toggle Sprint"), names(Search.features(all, "", ANY)));
		assertEquals(List.of("Toggle Sprint"), names(Search.features(all, "  ", in(Category.PVP))));
		assertTrue(Search.features(all, "", in(Category.VISUAL)).isEmpty());
		// No query means no setting results, not all of them.
		assertTrue(Search.settings(all, "").isEmpty());
	}

	@Test
	void featuresMatchOnNameDescriptionOrCategory() {
		assertEquals(List.of("FPS"), names(Search.features(all, "fps", ANY)));
		assertEquals(List.of("FPS"), names(Search.features(all, "FRAME rate", ANY)));
		assertEquals(List.of("Toggle Sprint"), names(Search.features(all, "pvp", ANY)));
		assertEquals(List.of("FPS", "Coordinates"), names(Search.features(all, "shows", ANY)));
		// Every word has to match.
		assertTrue(Search.features(all, "fps position", ANY).isEmpty());
		// A category filter still applies while searching.
		assertTrue(Search.features(all, "fps", in(Category.PVP)).isEmpty());
	}

	@Test
	void settingsAreFoundInsideAnyFeature() {
		assertEquals(List.of("Coordinates/Show direction"), hits("direction"));
		assertEquals(List.of("Coordinates/Show direction"), hits("facing"));
		assertEquals(List.of("FPS/Text color", "Coordinates/Text color"), hits("color"));
	}

	@Test
	void featureNameNarrowsSettingResults() {
		// "fps color": the color setting of FPS only.
		assertEquals(List.of("FPS/Text color"), hits("fps color"));
		// Just the feature's name doesn't dump all of its settings.
		assertTrue(hits("coordinates").isEmpty());
		assertTrue(hits("zzz").isEmpty());
	}
}
