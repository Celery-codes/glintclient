package dev.glintclient;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import dev.glintclient.config.PlacesSetting;
import dev.glintclient.config.PlacesSetting.Place;
import dev.glintclient.features.ArmorHud;
import dev.glintclient.features.ArmorHud.Durability;
import dev.glintclient.features.Coords;
import dev.glintclient.features.PotionHud;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The parts of the coordinates and potion HUDs that can be worked out without the game. */
class HudFeaturesTest {
	@Test
	void facingHasEightDirections() {
		assertEquals("S", Coords.facingName(0f, false));
		assertEquals("SW", Coords.facingName(45f, false));
		assertEquals("W", Coords.facingName(90f, false));
		assertEquals("NW", Coords.facingName(135f, false));
		assertEquals("N", Coords.facingName(180f, false));
		assertEquals("N", Coords.facingName(-180f, false));
		assertEquals("NE", Coords.facingName(-135f, false));
		assertEquals("E", Coords.facingName(-90f, false));
		assertEquals("SE", Coords.facingName(-45f, false));
		assertEquals("S", Coords.facingName(22f, false), "a direction covers 22.5 degrees either side");
		assertEquals("SW", Coords.facingName(23f, false));
		assertEquals("E", Coords.facingName(270f + 720f, false), "a yaw that has wound round still works");
		assertEquals("North", Coords.facingName(180f, true));
		assertEquals("Southeast", Coords.facingName(-45f, true));
	}

	@Test
	void numbersAreBlocksOrDecimals() {
		assertEquals("12", Coords.number(12.9, 0));
		assertEquals("-13", Coords.number(-12.1, 0), "a block position rounds down, as the game's does");
		assertEquals("12.9", Coords.number(12.94, 1));
		assertEquals("-12.10", Coords.number(-12.1, 2));
		assertEquals("0.0", Coords.number(-0.01, 1), "never minus zero");
		assertEquals(Coords.step(12.94, 1), Coords.step(12.86, 1), "the same text is the same step");
		assertFalse(Coords.step(12.94, 1) == Coords.step(12.96, 1));
	}

	@Test
	void otherDimensionIsEightTimesOrAnEighth() {
		assertTrue(Coords.hasOther(Coords.OVERWORLD));
		assertTrue(Coords.hasOther(Coords.NETHER));
		assertFalse(Coords.hasOther(Coords.END));
		assertEquals(Coords.NETHER, Coords.otherDimension(Coords.OVERWORLD));
		assertEquals(Coords.OVERWORLD, Coords.otherDimension(Coords.NETHER));
		assertEquals(100.0, Coords.toOther(Coords.OVERWORLD, 800));
		assertEquals(-800.0, Coords.toOther(Coords.NETHER, -100));
		assertEquals("-2", Coords.number(Coords.toOther(Coords.OVERWORLD, -9), 0), "-9 / 8 is in block -2");
		assertEquals("Overworld", Coords.dimensionName(Coords.OVERWORLD));
		assertEquals("Nether", Coords.dimensionName(Coords.NETHER));
		assertEquals("End", Coords.dimensionName(Coords.END));
		assertEquals("Twilight forest", Coords.dimensionName("somemod:twilight_forest"));
	}

	@Test
	void copyFormatFillsInItsPlaceholders() {
		assertEquals("1 2 3", Coords.fill("{x} {y} {z}", "1", "2", "3", "Nether", "N"));
		assertEquals("/tp 1 2 3", Coords.fill("/tp {x} {y} {z}", "1", "2", "3", "Nether", "N"));
		assertEquals("[1, 3] in the Nether facing N {w}", Coords.fill("[{x}, {z}] in the {dim} facing {facing} {w}", "1", "2", "3", "Nether", "N"));
	}

	private static PlacesSetting places(String world) {
		PlacesSetting places = new PlacesSetting("places", "Saved", "");
		places.source(
				() -> world == null ? null : new Place(places.freeName(world), world, Coords.NETHER, 1, 2, 3),
				() -> world,
				place -> place.x() + "/" + place.y() + "/" + place.z());
		return places;
	}

	@Test
	void placesAreSavedRenamedCopiedAndDeleted() {
		PlacesSetting places = places("Home");
		int[] changes = {0};
		places.onChange(() -> changes[0]++);
		assertTrue(places.canSave());
		assertEquals(0, places.saveHere());
		assertEquals(1, places.saveHere());
		assertEquals("Place 1", places.places().get(0).name());
		assertEquals("Place 2", places.places().get(1).name(), "a new place gets a name not in use");
		assertEquals(2, changes[0]);

		places.rename(0, "  Base \n");
		assertEquals("Base", places.places().get(0).name());
		places.rename(0, "   ");
		assertEquals("Base", places.places().get(0).name(), "an emptied name keeps the old one");
		places.rename(0, "Base");
		assertEquals(3, changes[0], "only a real change counts");
		places.rename(1, "x".repeat(80));
		assertEquals(PlacesSetting.MAX_NAME, places.places().get(1).name().length());

		assertEquals("1/2/3", places.copyText(0));
		assertEquals("", places.copyText(9));
		assertEquals("Place 1", places.freeName("Home"), "the first name is free again after the rename");

		places.remove(0);
		assertEquals(1, places.places().size());
		places.remove(5);
		assertEquals(1, places.places().size());
	}

	@Test
	void placesOutsideAWorldCannotBeSaved() {
		PlacesSetting places = places(null);
		assertFalse(places.canSave());
		assertEquals(-1, places.saveHere());
		assertTrue(places.places().isEmpty());
	}

	@Test
	void placesInThisWorldAreListedFirst() {
		PlacesSetting places = places("Home");
		places.add(new Place("a", "Server", Coords.OVERWORLD, 0, 0, 0));
		places.add(new Place("b", "Home", Coords.OVERWORLD, 0, 0, 0));
		places.add(new Place("c", "Server", Coords.END, 0, 0, 0));
		places.add(new Place("d", "Home", Coords.NETHER, 0, 0, 0));
		assertArrayEquals(new int[] {1, 3, 0, 2}, places.order("Home"));
		assertArrayEquals(new int[] {0, 2, 1, 3}, places.order("Server"));
		assertArrayEquals(new int[] {0, 1, 2, 3}, places.order(null));
	}

	@Test
	void placesSurviveSavingAndBadFiles() {
		PlacesSetting places = places("Home");
		places.add(new Place("Base", "Home", Coords.OVERWORLD, 10, 64, -20));
		places.add(new Place("Portal", "mc.example.net", Coords.NETHER, 1, 2, 3));
		JsonElement saved = places.toJson();

		PlacesSetting loaded = places("Home");
		loaded.fromJson(saved);
		assertEquals(places.places(), loaded.places());

		loaded.fromJson(JsonParser.parseString("\"nonsense\""));
		assertEquals(2, loaded.places().size(), "a value of the wrong shape is ignored");
		loaded.fromJson(JsonParser.parseString("[{\"name\":\"ok\",\"x\":1,\"y\":2,\"z\":3},{\"name\":\"no numbers\"},7]"));
		assertEquals(1, loaded.places().size(), "entries that are not places are dropped");
		assertEquals(new Place("ok", "", "", 1, 2, 3), loaded.places().get(0));
	}

	@Test
	void potionTimesAndLevels() {
		assertEquals("0:00", PotionHud.time(0));
		assertEquals("0:08", PotionHud.time(8 * 20 + 19));
		assertEquals("1:30", PotionHud.time(90 * 20));
		assertEquals("59:59", PotionHud.time(3599 * 20));
		assertEquals("1:02:03", PotionHud.time(3723 * 20));
		assertEquals("I", PotionHud.level(0));
		assertEquals("IV", PotionHud.level(3));
		assertEquals("X", PotionHud.level(9));
		assertEquals("11", PotionHud.level(10));
		assertEquals("Speed", PotionHud.title("Speed", 0, true, true), "level I goes unsaid after a name");
		assertEquals("Speed II", PotionHud.title("Speed", 1, true, true));
		assertEquals("Speed", PotionHud.title("Speed", 1, true, false));
		assertEquals("I", PotionHud.title("Speed", 0, false, true), "but is shown alone");
		assertEquals("", PotionHud.title("Speed", 3, false, false));
	}

	@Test
	void armorDurabilityTextColorAndWarning() {
		assertEquals("363", ArmorHud.durabilityText(Durability.NUMBER, 363, 363));
		assertEquals("100%", ArmorHud.durabilityText(Durability.PERCENT, 363, 363));
		assertEquals("50%", ArmorHud.durabilityText(Durability.PERCENT, 264, 528));
		assertEquals("1%", ArmorHud.durabilityText(Durability.PERCENT, 1, 2000), "not yet broken is never 0%");
		assertEquals("0%", ArmorHud.durabilityText(Durability.PERCENT, 0, 2000));
		assertEquals("", ArmorHud.durabilityText(Durability.BAR, 10, 20));
		assertEquals("", ArmorHud.durabilityText(Durability.NONE, 10, 20));

		assertEquals(0xFF00FF20, ArmorHud.durabilityColor(1f), "green when new");
		assertEquals(0xFFFFFF20, ArmorHud.durabilityColor(0.5f), "yellow at half");
		assertEquals(0xFFFF0020, ArmorHud.durabilityColor(0f), "red when gone");
		assertEquals(ArmorHud.durabilityColor(1f), ArmorHud.durabilityColor(7f), "out of range is clamped");

		assertTrue(ArmorHud.low(0.10f, 10f), "at the threshold counts");
		assertTrue(ArmorHud.low(0.04f, 10f));
		assertFalse(ArmorHud.low(0.11f, 10f));
		assertFalse(ArmorHud.low(-1f, 10f), "something that doesn't wear never warns");
	}

	@Test
	void aBiomeIsNamedByTheGameOrFromItsId() {
		java.util.Map<String, String> language = java.util.Map.of("biome.minecraft.windswept_hills", "Windswept Hills");
		assertEquals("Windswept Hills", Coords.biomeName("minecraft", "windswept_hills", language::containsKey, language::get));
		// A data pack's biome with no name in the language file.
		assertEquals("Crystal Caves", Coords.biomeName("pack", "crystal_caves", language::containsKey, language::get));
		assertEquals("Deep Rift", Coords.biomeName("pack", "under/deep_rift", language::containsKey, language::get));
		assertEquals("Unknown", Coords.biomeName("pack", "", language::containsKey, language::get));
	}
}
