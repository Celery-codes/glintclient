package dev.glintclient;

import com.google.gson.JsonParser;
import dev.glintclient.notes.Breakdown;
import dev.glintclient.notes.Breakdown.Recipe;
import dev.glintclient.notes.Litematica;
import dev.glintclient.notes.MaterialBook;
import dev.glintclient.notes.MaterialBook.Entry;
import dev.glintclient.notes.MaterialBook.Materials;
import dev.glintclient.notes.NoteBook;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToLongFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Materials lists, reading Litematica's material lists, and breaking an item down into raw materials. */
class MaterialsTest {
	@Test
	void whatIsMissingFollowsWhatIsCarried() {
		MaterialBook book = new MaterialBook();
		Materials list = book.add("Wall", NoteBook.GLOBAL);
		Entry stone = book.put(list, "minecraft:stone", "Stone", 120);
		Entry glass = book.put(list, "minecraft:glass", "Glass", 40);
		Entry odd = book.put(list, "", "Mystery Block", 5);
		Map<String, Long> carried = new HashMap<>();
		ToLongFunction<String> have = id -> carried.getOrDefault(id, 0L);
		assertEquals(120, MaterialBook.missing(stone, have));
		assertEquals("0/3", list.progress(have));
		carried.put("minecraft:stone", 100L);
		assertEquals(20, MaterialBook.missing(stone, have));
		carried.put("minecraft:stone", 500L);
		carried.put("minecraft:glass", 40L);
		assertEquals(0, MaterialBook.missing(stone, have), "more than enough is not below nothing");
		assertEquals(0, MaterialBook.missing(glass, have));
		assertEquals(5, MaterialBook.missing(odd, have), "something that is no item can't be counted, so all of it is missing");
		assertEquals("2/3", list.progress(have));
	}

	@Test
	void theSameItemAgainAddsToWhatIsNeeded() {
		MaterialBook book = new MaterialBook();
		Materials list = book.add("Wall", NoteBook.GLOBAL);
		book.put(list, "minecraft:stone", "Stone", 64);
		Entry again = book.put(list, "minecraft:stone", "Stone", 36);
		assertEquals(1, list.entries.size());
		assertEquals(100, again.needed);
		assertNull(book.put(list, "minecraft:glass", "Glass", 0), "nothing needed is not an entry");
		book.put(list, "", "Thing", 3);
		book.put(list, "", "Thing", 3);
		assertEquals(3, list.entries.size(), "names with no item are not merged: they may not be the same thing");
		book.setNeeded(again, 7);
		assertEquals(7, again.needed);
		book.setNeeded(again, 0);
		assertEquals(7, again.needed, "nothing leaves it as it was");
		book.removeEntry(list, 0);
		assertEquals(2, list.entries.size());
	}

	@Test
	void listsBelongEverywhereOrToOneWorldAndSurviveTheFile() {
		MaterialBook book = new MaterialBook();
		Materials everywhere = book.add("Tools", NoteBook.GLOBAL);
		Materials here = book.add("Base", "My world");
		here.pinned = true;
		book.put(here, "minecraft:oak_log", "Oak Log", 300);
		book.put(here, "", "Unknown \"thing\"", 2);
		assertEquals(List.of(everywhere, here), book.visible("My world"));
		assertEquals(List.of(everywhere), book.visible("Other"));
		assertEquals("List 1", book.freeName("My world"));
		assertTrue(book.takeDirty());

		MaterialBook read = new MaterialBook();
		read.fromJson(JsonParser.parseString(book.toJson().toString()));
		assertEquals(2, read.lists().size());
		Materials back = read.lists().get(1);
		assertEquals("Base", back.name);
		assertEquals("My world", back.world);
		assertTrue(back.pinned);
		assertEquals(300, back.find("minecraft:oak_log").needed);
		assertEquals("Unknown \"thing\"", back.entries.get(1).label);
		assertFalse(back.entries.get(1).known());
		assertFalse(read.takeDirty());

		read.fromJson(JsonParser.parseString("[{\"name\":\"A\",\"entries\":[{\"item\":\"x:y\",\"needed\":-3},{\"needed\":4},7]},3]"));
		assertEquals(1, read.lists().size());
		assertTrue(read.lists().get(0).entries.isEmpty(), "entries of the wrong shape are left out");
		read.fromJson(null);
		assertTrue(read.lists().isEmpty(), "a file from before there were materials has none");
	}

	@Test
	void litematicaTextTableIsRead() {
		String text = String.join("\n",
				"+------------------------------------------------------+",
				"| Material List for schematic 'My House'                |",
				"+----------------------+-------+---------+-----------+",
				"| Item                 | Total | Missing | Available |",
				"+----------------------+-------+---------+-----------+",
				"| Oak Planks           |  1204 |    1204 |         0 |",
				"| Glass Pane           |    86 |      40 |        46 |",
				"| Stone Brick Stairs   |     7 |       7 |         0 |",
				"+----------------------+-------+---------+-----------+",
				"| Item                 | Total | Missing | Available |",
				"+----------------------+-------+---------+-----------+",
				"");
		List<Litematica.Row> rows = Litematica.parse(text);
		assertEquals(List.of(new Litematica.Row("Oak Planks", 1204), new Litematica.Row("Glass Pane", 86), new Litematica.Row("Stone Brick Stairs", 7)), rows,
				"the title, the rules and both header lines are passed over, and Total is what is taken");
	}

	@Test
	void litematicaCsvIsRead() {
		String text = "\"Item\",\"Total\",\"Missing\",\"Available\"\r\n\"Oak Planks\",1204,1204,0\r\n\"Banner, \"\"Fancy\"\"\",3,3,0\r\nStone,12,0,12\r\n";
		assertEquals(List.of(new Litematica.Row("Oak Planks", 1204), new Litematica.Row("Banner, \"Fancy\"", 3), new Litematica.Row("Stone", 12)), Litematica.parse(text));
		assertEquals(List.of(new Litematica.Row("Stone", 1200)), Litematica.parse("Stone;1 200;0;0"), "a space inside a number, and semicolons, are fine");
	}

	@Test
	void whatIsNotAListGivesNoRows() {
		assertTrue(Litematica.parse("").isEmpty());
		assertTrue(Litematica.parse(null).isEmpty());
		assertTrue(Litematica.parse("hello there\nthis is chat").isEmpty());
		assertTrue(Litematica.parse("Stone,many").isEmpty());
		assertTrue(Litematica.parse("| Stone | 0 | 0 | 0 |").isEmpty(), "nothing needed is not a row");
	}

	private static Breakdown breakdown(Map<String, List<Recipe>> recipes) {
		return new Breakdown(id -> recipes.getOrDefault(id, List.of()));
	}

	private static Map<String, List<Recipe>> world() {
		Map<String, List<Recipe>> recipes = new HashMap<>();
		recipes.put("m:planks", List.of(new Recipe("m:planks", 4, Map.of("m:log", 1))));
		recipes.put("m:stick", List.of(
				new Recipe("m:stick_from_bamboo_item", 1, Map.of("m:bamboo", 2)),
				new Recipe("m:stick", 4, Map.of("m:planks", 2))));
		recipes.put("m:chest", List.of(new Recipe("m:chest", 1, Map.of("m:planks", 8))));
		recipes.put("m:pickaxe", List.of(new Recipe("m:pickaxe", 1, Map.of("m:ingot", 3, "m:stick", 2))));
		recipes.put("m:ingot", List.of(
				new Recipe("m:ingot_from_block", 9, Map.of("m:block", 1)),
				new Recipe("m:ingot_from_nuggets", 1, Map.of("m:nugget", 9))));
		recipes.put("m:block", List.of(new Recipe("m:block", 1, Map.of("m:ingot", 9))));
		recipes.put("m:nugget", List.of(new Recipe("m:nugget", 9, Map.of("m:ingot", 1))));
		recipes.put("m:hopper", List.of(new Recipe("m:hopper", 1, Map.of("m:ingot", 5, "m:chest", 1))));
		return recipes;
	}

	@Test
	void anItemComesDownToWhatHasNoRecipe() {
		Breakdown.Result chest = breakdown(world()).of("m:chest", 1);
		assertTrue(chest.brokenDown());
		assertEquals(Map.of("m:log", 2L), chest.raw(), "eight planks are two logs");
		assertEquals(3, chest.crafts(), "two crafts of planks and one of the chest");
		assertTrue(chest.leftovers().isEmpty());

		Breakdown.Result hoppers = breakdown(world()).of("m:hopper", 10);
		assertEquals(Map.of("m:ingot", 50L, "m:log", 20L), hoppers.raw());
		assertEquals(List.of("m:ingot", "m:log"), List.copyOf(hoppers.raw().keySet()), "most needed first");
	}

	@Test
	void whatIsLeftOverIsUsedBeforeMoreIsCrafted() {
		Breakdown.Result pick = breakdown(world()).of("m:pickaxe", 1);
		assertEquals(Map.of("m:ingot", 3L, "m:log", 1L), pick.raw(), "two sticks need two planks, which is one log");
		assertEquals(Map.of("m:planks", 2L, "m:stick", 2L), pick.leftovers(), "and the log and the craft of sticks both leave some over");

		// Two pickaxes need four sticks: one craft, with nothing over, and still one log.
		Breakdown.Result two = breakdown(world()).of("m:pickaxe", 2);
		assertEquals(Map.of("m:ingot", 6L, "m:log", 1L), two.raw());
		assertEquals(Map.of("m:planks", 2L), two.leftovers());

		Breakdown.Result sticks = breakdown(world()).of("m:stick", 5);
		assertEquals(Map.of("m:log", 1L), sticks.raw(), "five sticks are two crafts, four planks, one log");
		assertEquals(Map.of("m:stick", 3L), sticks.leftovers());
	}

	@Test
	void recipesThatOnlyUndoEachOtherAreNotAWayToGetSomething() {
		Breakdown breakdown = breakdown(world());
		Breakdown.Result ingot = breakdown.of("m:ingot", 4);
		assertFalse(ingot.brokenDown(), "an ingot from a block from ingots, or from nuggets from an ingot, is raw");
		assertEquals(Map.of("m:ingot", 4L), ingot.raw());
		Breakdown.Result block = breakdown.of("m:block", 2);
		assertTrue(block.brokenDown());
		assertEquals(Map.of("m:ingot", 18L), block.raw(), "but a block is made of ingots");
	}

	@Test
	void theRecipeNamedAfterTheItemIsTakenFirst() {
		Breakdown.Result sticks = breakdown(world()).of("m:stick", 4);
		assertEquals(Map.of("m:log", 1L), sticks.raw(), "sticks from planks, not from bamboo, though bamboo is listed first");
	}

	@Test
	void anItemWithNoRecipeIsItself() {
		Breakdown.Result log = breakdown(world()).of("m:log", 7);
		assertFalse(log.brokenDown());
		assertEquals(Map.of("m:log", 7L), log.raw());
		assertEquals(0, log.crafts());
		assertTrue(breakdown(Map.of()).of("m:chest", 3).raw().containsKey("m:chest"), "with no recipes known at all, nothing is guessed");
		assertTrue(breakdown(world()).of("m:chest", 0).raw().isEmpty());
	}

	@Test
	void aLoopOfRecipesDoesNotGoRoundForever() {
		Map<String, List<Recipe>> loop = new HashMap<>();
		loop.put("m:a", List.of(new Recipe("m:a", 1, Map.of("m:b", 1))));
		loop.put("m:b", List.of(new Recipe("m:b", 1, Map.of("m:c", 1))));
		loop.put("m:c", List.of(new Recipe("m:c", 1, Map.of("m:a", 1))));
		Breakdown.Result result = breakdown(loop).of("m:a", 2);
		assertEquals(1, result.raw().size(), "a ring of three comes to an end somewhere: " + result.raw());
		assertEquals(2L, result.raw().values().iterator().next());
	}
}
