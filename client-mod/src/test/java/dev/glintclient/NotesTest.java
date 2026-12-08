package dev.glintclient;

import com.google.gson.JsonParser;
import dev.glintclient.notes.Calc;
import dev.glintclient.notes.NoteBook;
import dev.glintclient.notes.NoteBook.Note;
import dev.glintclient.notes.Stacks;
import dev.glintclient.notes.Stacks.Top;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The calculator, the item count converter and the notes themselves. */
class NotesTest {
	private static String calc(String line) {
		Calc.Result result = Calc.evaluate(line);
		return result.ok() ? result.text() : "error: " + result.error();
	}

	@Test
	void arithmeticHasTheUsualOrder() {
		assertEquals("1740", calc("64*27 + 12"));
		assertEquals("14", calc("2 + 3 * 4"));
		assertEquals("20", calc("(2 + 3) * 4"));
		assertEquals("2.5", calc("10 / 4"));
		assertEquals("1", calc("10 % 3"));
		assertEquals("512", calc("2^3^2"), "powers go right to left");
		assertEquals("-4", calc("-2^2"), "and bind tighter than a minus in front");
		assertEquals("0.5", calc("2^-1"));
		assertEquals("7", calc("  3+4  "));
		assertEquals("-7", calc("-(3 + 4)"));
		assertEquals("12", calc("3 × 4"));
		assertEquals("0.333333", calc("1/3"), "six decimals at most");
		assertEquals("0.1", calc(".1"));
		assertEquals("0.3", calc("0.1 + 0.2"), "no stray digits from binary fractions");
		assertEquals("12345678901234", calc("12345678901234"), "big numbers are written out");
	}

	@Test
	void functionsAndNames() {
		assertEquals("12", calc("sqrt(144)"));
		assertEquals("3", calc("floor(3.9)"));
		assertEquals("4", calc("ceil(3.1)"));
		assertEquals("4", calc("round(3.5)"));
		assertEquals("-3", calc("round(-3.4)"));
		assertEquals("5", calc("abs(-5)"));
		assertEquals("2", calc("min(2, 9)"));
		assertEquals("9", calc("max(2, 9)"));
		assertEquals("3.141593", calc("pi"));
		assertEquals("6.283185", calc("2 * PI"));
	}

	@Test
	void endingsCountItems() {
		assertEquals("192", calc("3s"));
		assertEquals("1728", calc("1sb"));
		assertEquals("3456", calc("1dc"));
		assertEquals("5952", calc("3sb + 12s"));
		assertEquals("5000", calc("5k"));
		assertEquals("96", calc("1.5s"));
		assertEquals("128", calc("(1+1)s"));
	}

	@Test
	void mistakesAreNamedNotGuessed() {
		assertEquals("error: ", calc(""));
		assertEquals("error: ", calc("   "));
		assertEquals("error: Can't divide by zero", calc("5 / 0"));
		assertEquals("error: Can't divide by zero", calc("5 % 0"));
		assertEquals("error: Missing )", calc("(2 + 3"));
		assertEquals("error: Unfinished", calc("2 +"));
		assertEquals("error: Didn't expect \")\"", calc("2 + 3)"));
		assertEquals("error: Don't know \"stacks\"", calc("3stacks"));
		assertEquals("error: Don't know \"foo\"", calc("foo(2)"));
		assertEquals("error: min takes two numbers", calc("min(2)"));
		assertEquals("error: No square root of a number below zero", calc("sqrt(-1)"));
		assertEquals("error: \"1.2.3\" isn't a number", calc("1.2.3"));
		assertEquals("error: Didn't expect \"s\"", calc("3 s"), "an ending has to touch its number");
	}

	@Test
	void countsBecomeStacksBoxesAndChests() {
		assertEquals("78 stacks + 8", Stacks.describe(5000, 64, Top.STACKS));
		assertEquals("2 shulker boxes + 24 stacks + 8", Stacks.describe(5000, 64, Top.SHULKERS));
		assertEquals("1 double chest + 24 stacks + 8", Stacks.describe(5000, 64, Top.DOUBLE_CHESTS));
		assertEquals("1 stack", Stacks.describe(64, 64, Top.SHULKERS));
		assertEquals("63", Stacks.describe(63, 64, Top.SHULKERS));
		assertEquals("1 shulker box", Stacks.describe(1728, 64, Top.SHULKERS));
		assertEquals("1 shulker box + 1", Stacks.describe(1729, 64, Top.SHULKERS));
		assertEquals("2 double chests", Stacks.describe(6912, 64, Top.DOUBLE_CHESTS));
		assertEquals("0", Stacks.describe(0, 64, Top.STACKS));
		assertEquals("0", Stacks.describe(-5, 64, Top.STACKS));
	}

	@Test
	void smallerStacksFillMoreSlots() {
		assertEquals("312 stacks + 8", Stacks.describe(5000, 16, Top.STACKS));
		assertEquals("11 shulker boxes + 15 stacks + 8", Stacks.describe(5000, 16, Top.SHULKERS));
		assertEquals("5 double chests + 42 stacks + 8", Stacks.describe(5000, 16, Top.DOUBLE_CHESTS));
		assertEquals("5000", Stacks.describe(5000, 1, Top.STACKS), "things that don't stack are just counted");
		assertEquals("185 shulker boxes + 5", Stacks.describe(5000, 1, Top.SHULKERS));
		assertEquals("92 double chests + 32", Stacks.describe(5000, 1, Top.DOUBLE_CHESTS));
		assertEquals(79, Stacks.slots(5000, 64));
		assertEquals(313, Stacks.slots(5000, 16));
		assertEquals(5000, Stacks.slots(5000, 1));
		assertEquals(1, Stacks.slots(1, 64));
		assertEquals(0, Stacks.slots(0, 64));
	}

	@Test
	void notesBelongEverywhereOrToOneWorld() {
		NoteBook book = new NoteBook();
		Note everywhere = book.add("Ideas", NoteBook.GLOBAL);
		Note here = book.add("Base", "My world");
		Note there = book.add("Farm", "mc.example.net");
		assertEquals(java.util.List.of(everywhere, here), book.visible("My world"), "the ones for everywhere first, then this world's");
		assertEquals(java.util.List.of(everywhere, there), book.visible("mc.example.net"));
		assertEquals(java.util.List.of(everywhere), book.visible(null), "outside a world, only the ones for everywhere");
		assertEquals("Note 1", book.freeName("My world"));
		book.add("note 1", NoteBook.GLOBAL);
		assertEquals("Note 2", book.freeName("My world"));
		book.remove(here);
		assertEquals(2, book.visible("My world").size());
	}

	@Test
	void linesAndChecklists() {
		NoteBook book = new NoteBook();
		Note note = book.add("Build", NoteBook.GLOBAL);
		assertEquals(1, note.lines.size(), "a new note has a line to type in");
		book.setText(note, 0, "Materials");
		assertEquals(1, book.addLine(note, 0, true));
		book.setText(note, 1, "Oak logs");
		assertEquals(2, book.addLine(note, 1, true));
		book.setText(note, 2, "Glass");
		assertEquals(1, book.addLine(note, 0, false), "a line goes in after the one given");
		assertEquals("Oak logs", note.lines.get(2).text);
		assertEquals("0/2", note.progress());
		note.lines.get(2).checked = true;
		assertEquals("1/2", note.progress());
		book.removeLine(note, 1);
		assertEquals(3, note.lines.size());
		book.removeLine(note, 0);
		book.removeLine(note, 0);
		book.removeLine(note, 0);
		assertEquals(1, note.lines.size(), "the last line is emptied, not taken away");
		assertEquals("", note.lines.get(0).text);
		assertEquals("", book.add("Plain", NoteBook.GLOBAL).progress(), "no boxes, no progress");
	}

	@Test
	void changesAreNoticedOnce() {
		NoteBook book = new NoteBook();
		assertFalse(book.takeDirty());
		int version = book.version();
		Note note = book.add("A", NoteBook.GLOBAL);
		assertTrue(book.version() > version);
		assertTrue(book.takeDirty());
		assertFalse(book.takeDirty(), "asking clears it");
		book.setText(note, 0, "");
		assertFalse(book.takeDirty(), "the same text again is not a change");
		book.rename(note, "  ");
		assertEquals("A", note.name, "an empty name keeps the old one");
		book.rename(note, "B");
		assertTrue(book.takeDirty());
	}

	@Test
	void notesSurviveTheFile() {
		NoteBook book = new NoteBook();
		Note note = book.add("Build", "My world");
		note.pinned = true;
		book.setText(note, 0, "Plain line");
		book.addLine(note, 0, true);
		book.setText(note, 1, "Ticked \"item\"");
		note.lines.get(1).checked = true;
		book.addLine(note, 1, true);
		book.setText(note, 2, "Not yet");

		NoteBook read = new NoteBook();
		read.fromJson(JsonParser.parseString(book.toJson().toString()));
		assertEquals(1, read.notes().size());
		Note back = read.notes().get(0);
		assertEquals("Build", back.name);
		assertEquals("My world", back.world);
		assertTrue(back.pinned);
		assertEquals(3, back.lines.size());
		assertFalse(back.lines.get(0).box);
		assertTrue(back.lines.get(1).box && back.lines.get(1).checked);
		assertEquals("Ticked \"item\"", back.lines.get(1).text);
		assertTrue(back.lines.get(2).box && !back.lines.get(2).checked);
		assertFalse(read.takeDirty(), "reading is not a change to save");

		read.fromJson(JsonParser.parseString("{\"notes\":[{\"name\":\"\",\"lines\":7},5,{\"name\":\"Ok\"}]}"));
		assertEquals(2, read.notes().size(), "odd entries are left out, odd fields filled in");
		assertEquals("Note", read.notes().get(0).name);
		assertEquals(1, read.notes().get(0).lines.size());
		read.fromJson(JsonParser.parseString("[1,2]"));
		assertTrue(read.notes().isEmpty());
		assertNull(new NoteBook().add("x", null) == null ? "" : null);
	}

	@Test
	void thereIsALimitToEverything() {
		NoteBook book = new NoteBook();
		Note note = book.add("A", NoteBook.GLOBAL);
		for (int i = 0; i < NoteBook.MAX_LINES + 5; i++) {
			book.addLine(note, 0, false);
		}
		assertEquals(NoteBook.MAX_LINES, note.lines.size());
		book.setText(note, 0, "x".repeat(500));
		assertEquals(NoteBook.MAX_TEXT, note.lines.get(0).text.length());
		for (int i = 0; i < NoteBook.MAX_NOTES + 5; i++) {
			book.add("n", NoteBook.GLOBAL);
		}
		assertEquals(NoteBook.MAX_NOTES, book.notes().size());
	}
}
