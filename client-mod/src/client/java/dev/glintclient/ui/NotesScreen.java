package dev.glintclient.ui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.GlintClient;
import dev.glintclient.features.NoteItems;
import dev.glintclient.features.Notes;
import dev.glintclient.notes.Breakdown;
import dev.glintclient.notes.Calc;
import dev.glintclient.notes.Litematica;
import dev.glintclient.notes.MaterialBook;
import dev.glintclient.notes.MaterialBook.Materials;
import dev.glintclient.notes.NoteBook;
import dev.glintclient.notes.NoteBook.Line;
import dev.glintclient.notes.NoteBook.Note;
import dev.glintclient.notes.Stacks;
import dev.glintclient.theme.Theme;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.ToLongFunction;
import java.util.stream.Stream;

/**
 * Notes, a calculator and an item count converter, drawn over the game, which goes on
 * behind it: the screen never pauses.
 *
 * <p>Everything typed into is one of the game's own text boxes, so typing, selecting,
 * copying and pasting work as they do in chat. The rest (tabs, buttons, checkboxes) is
 * drawn here, and each thing that can be clicked puts its rectangle on a list as it is
 * drawn, which is what a click is looked up in.
 */
public final class NotesScreen extends Screen {
	/** Something clickable, where it was drawn this frame. */
	private record Hit(String key, int x, int y, int w, int h, Runnable left, Runnable right) {
		boolean covers(double mouseX, double mouseY) {
			return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
		}
	}

	public static final String[] TABS = {"Notes", "Calculator", "Converter", "Materials", "Crafting"};
	private static final int NOTES = 0;
	private static final int CALCULATOR = 1;
	private static final int CONVERTER = 2;
	private static final int MATERIALS = 3;
	private static final int CRAFTING = 4;
	private static final int ITEM_ROW = 18;
	private static final int NEEDED_WIDTH = 46;
	private static final int STATUS_WIDTH = 58;
	private static final int ADD_WIDTH = 96;
	private static final int AMOUNT_WIDTH = 40;
	/** How many of the matching items the Materials tab's list shows at once; the wheel brings the rest. */
	private static final int MOST_MATCHES = 5;
	/** How many matching items are looked for at all. */
	private static final int MATCH_LIMIT = 200;
	private static final int MOST_FILES = 6;
	private static final long MAX_FILE = 2_000_000L;
	private static final int PAD = 8;
	private static final int TAB_HEIGHT = 16;
	private static final int LIST_WIDTH = 104;
	private static final int ROW = 14;
	private static final int BOX = 7;
	private static final int MAX_HISTORY = 8;
	private static final String SYNTAX = "+ - * / % ^ ( )   sqrt abs floor ceil round min max pi   After a number: k = 1000, s = a stack, sb = a shulker box, dc = a double chest";

	private final Notes notes;
	private final NoteBook book;
	private final List<Hit> hits = new ArrayList<>();
	private final List<Hit> lastHits = new ArrayList<>();
	private String world;
	private List<Note> shown = List.of();

	// The panel.
	private int px;
	private int py;
	private int pw;
	private int ph;
	private int top;

	// The notes tab.
	private EditBox nameBox;
	private EditBox[] lineBoxes = new EditBox[0];
	private int lineScroll;
	private int listScroll;
	private int lineRows;
	private int listRows;

	// The calculator and the converter.
	private EditBox calcBox;
	private EditBox convertBox;
	private Calc.Result result = Calc.evaluate("");
	private Calc.Result converted = Calc.evaluate("");
	private long copiedAt;

	// The materials tab.
	private List<Materials> lists = List.of();
	private EditBox listNameBox;
	private EditBox addBox;
	private EditBox addAmountBox;
	private EditBox[] neededBoxes = new EditBox[0];
	private int entryScroll;
	private int entryRows;
	private List<Item> matches = List.of();
	/** How far down the matching items the list has been scrolled, and how many it shows. */
	private int matchScroll;
	private int matchRows = MOST_MATCHES;
	/** The Litematica files on offer, or null while that list is put away. */
	private List<Path> files;
	private String message = "";
	private final Map<String, ItemStack> icons = new HashMap<>();

	// The crafting tab.
	private EditBox craftBox;
	private EditBox craftAmountBox;
	private Breakdown.Result craft;
	private int craftScroll;
	private int craftRows = 1;
	private String copiedKey = "";
	private int mouseX;
	private int mouseY;

	public NotesScreen(Notes notes) {
		super(Component.literal("Notes"));
		this.notes = notes;
		this.book = notes.book();
	}

	// --------------------------------------------------------------- layout

	private Note note() {
		return shown.isEmpty() ? null : shown.get(Math.clamp(notes.selected, 0, shown.size() - 1));
	}

	@Override
	protected void init() {
		world = Notes.world(minecraft);
		shown = book.visible(world);
		notes.selected = shown.isEmpty() ? 0 : Math.clamp(notes.selected, 0, shown.size() - 1);
		pw = Math.min(380, width - 16);
		ph = Math.min(236, height - 16);
		px = (width - pw) / 2;
		py = (height - ph) / 2;
		top = py + PAD + TAB_HEIGHT + 6;
		nameBox = null;
		lineBoxes = new EditBox[0];
		calcBox = null;
		convertBox = null;
		listNameBox = null;
		addBox = null;
		addAmountBox = null;
		neededBoxes = new EditBox[0];
		craftBox = null;
		craftAmountBox = null;
		files = null;
		switch (notes.tab) {
			case CALCULATOR -> initCalculator();
			case CONVERTER -> initConverter();
			case MATERIALS -> initMaterials();
			case CRAFTING -> initCrafting();
			default -> initNotes();
		}
	}

	private int rightX() {
		return px + PAD + LIST_WIDTH + 8;
	}

	private int rightW() {
		return px + pw - PAD - rightX();
	}

	private int linesTop() {
		return top + 20;
	}

	private void initNotes() {
		listRows = Math.max(1, (py + ph - PAD - 16 - top) / ROW);
		listScroll = Math.clamp(listScroll, 0, Math.max(0, shown.size() - listRows));
		Note note = note();
		if (note == null) {
			return;
		}
		int rx = rightX();
		int rw = rightW();
		nameBox = plain(rx + 3, top + 3, rw - 62 - 44 - 16 - 12, note.name, NoteBook.MAX_NAME);
		nameBox.setResponder(text -> book.rename(note, text));
		addRenderableWidget(nameBox);

		lineRows = Math.max(1, (py + ph - PAD - 16 - linesTop()) / ROW);
		lineScroll = Math.clamp(lineScroll, 0, Math.max(0, note.lines.size() - lineRows));
		int count = Math.min(lineRows, note.lines.size() - lineScroll);
		lineBoxes = new EditBox[count];
		for (int row = 0; row < count; row++) {
			int index = lineScroll + row;
			Line line = note.lines.get(index);
			EditBox box = plain(rx + 14, linesTop() + row * ROW + 3, rw - 14 - 16, line.text, NoteBook.MAX_TEXT);
			box.setTextColor(line.box && line.checked ? Theme.FAINT : Theme.TEXT);
			box.setResponder(text -> book.setText(note, index, text));
			lineBoxes[row] = addRenderableWidget(box);
		}
	}

	private void initCalculator() {
		calcBox = new EditBox(font, px + PAD + 1, top + 1, pw - PAD * 2 - 2 - 44, 16, Component.literal("Calculation"));
		calcBox.setMaxLength(120);
		calcBox.setHint(Component.literal("64*27 + 12"));
		calcBox.setValue(notes.calculation);
		calcBox.setResponder(text -> {
			notes.calculation = text;
			result = Calc.evaluate(text);
		});
		result = Calc.evaluate(notes.calculation);
		addRenderableWidget(calcBox);
		setInitialFocus(calcBox);
	}

	private void initConverter() {
		convertBox = new EditBox(font, px + PAD + 1, top + 1, 120, 16, Component.literal("Number of items"));
		convertBox.setMaxLength(60);
		convertBox.setHint(Component.literal("5000"));
		convertBox.setValue(notes.converting);
		convertBox.setResponder(text -> {
			notes.converting = text;
			converted = Calc.evaluate(text);
		});
		converted = Calc.evaluate(notes.converting);
		addRenderableWidget(convertBox);
		setInitialFocus(convertBox);
	}

	/** A text box with no frame of its own: the row it is in is its frame. */
	private EditBox plain(int x, int y, int w, String value, int maxLength) {
		EditBox box = new EditBox(font, x, y, w, 10, Component.empty());
		box.setBordered(false);
		box.setTextShadow(false);
		box.setMaxLength(maxLength);
		box.setTextColor(Theme.TEXT);
		box.setValue(value);
		box.moveCursorToStart(false);
		return box;
	}

	/** Lay everything out again after the notes changed shape, and put the caret in a line (or nowhere, with -1). */
	private void refresh(int focusLine) {
		Note note = note();
		if (note != null && focusLine >= 0) {
			// Keep the line in view.
			if (focusLine < lineScroll) {
				lineScroll = focusLine;
			} else if (lineRows > 0 && focusLine >= lineScroll + lineRows) {
				lineScroll = focusLine - lineRows + 1;
			}
		}
		rebuildWidgets();
		int row = focusLine - lineScroll;
		if (focusLine >= 0 && row >= 0 && row < lineBoxes.length) {
			setFocused(lineBoxes[row]);
			lineBoxes[row].moveCursorToEnd(false);
		}
	}

	private int focusedLine() {
		for (int row = 0; row < lineBoxes.length; row++) {
			if (getFocused() == lineBoxes[row]) {
				return lineScroll + row;
			}
		}
		return -1;
	}

	// ------------------------------------------------------------- drawing

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		// A light veil only: the game behind stays in view, and is not blurred.
		graphics.fill(0, 0, width, height, 0x50000000);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		this.mouseX = mouseX;
		this.mouseY = mouseY;
		hits.clear();
		graphics.fill(px - 1, py - 1, px + pw + 1, py + ph + 1, Theme.BORDER);
		graphics.fill(px, py, px + pw, py + ph, Theme.BG);
		int x = px + PAD;
		for (int tab = 0; tab < TABS.length; tab++) {
			int w = font.width(TABS[tab]) + 14;
			int chosen = tab;
			button(graphics, "tab:" + tab, x, py + PAD, w, TAB_HEIGHT, TABS[tab], notes.tab == tab, () -> {
				notes.tab = chosen;
				rebuildWidgets();
			});
			x += w + 4;
		}
		if (x + font.width("Esc closes") <= px + pw - PAD) {
			graphics.text(font, "Esc closes", px + pw - PAD - font.width("Esc closes"), py + PAD + 4, Theme.FAINT, false);
		}
		switch (notes.tab) {
			case CALCULATOR -> drawCalculator(graphics);
			case CONVERTER -> drawConverter(graphics);
			case MATERIALS -> drawMaterials(graphics);
			case CRAFTING -> drawCrafting(graphics);
			default -> drawNotes(graphics);
		}
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
		// Over the text boxes, which the line above drew.
		drawPopups(graphics);
		lastHits.clear();
		lastHits.addAll(hits);
	}

	private boolean hovering(int x, int y, int w, int h) {
		return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
	}

	private void hit(String key, int x, int y, int w, int h, Runnable left, Runnable right) {
		hits.add(new Hit(key, x, y, w, h, left, right));
	}

	private void button(GuiGraphicsExtractor graphics, String key, int x, int y, int w, int h, String label, boolean chosen, Runnable action) {
		boolean over = hovering(x, y, w, h);
		graphics.fill(x, y, x + w, y + h, chosen ? Theme.ACCENT : over ? Theme.BORDER : Theme.RAISED);
		graphics.text(font, label, x + (w - font.width(label)) / 2, y + (h - 8) / 2, chosen ? Theme.ON_ACCENT : Theme.TEXT, false);
		hit(key, x, y, w, h, action, null);
	}

	private void drawNotes(GuiGraphicsExtractor graphics) {
		int listX = px + PAD;
		int bottom = py + ph - PAD;
		graphics.fill(listX, top, listX + LIST_WIDTH, bottom - 16, Theme.SURFACE);
		for (int row = 0; row < listRows && listScroll + row < shown.size(); row++) {
			int index = listScroll + row;
			Note each = shown.get(index);
			int y = top + row * ROW;
			boolean chosen = index == notes.selected;
			if (chosen || hovering(listX, y, LIST_WIDTH, ROW)) {
				graphics.fill(listX, y, listX + LIST_WIDTH, y + ROW, chosen ? Theme.RAISED : Theme.withAlpha(Theme.RAISED, 0x80));
			}
			if (chosen) {
				graphics.fill(listX, y, listX + 2, y + ROW, Theme.ACCENT);
			}
			String mark = (each.pinned ? "* " : "") + (each.global() ? "" : "W ");
			int markWidth = font.width(mark);
			graphics.text(font, Canvas.fit(font, each.name, LIST_WIDTH - 10 - markWidth), listX + 6, y + 3, chosen ? Theme.TEXT : Theme.MUTED, false);
			if (!mark.isEmpty()) {
				graphics.text(font, mark.trim(), listX + LIST_WIDTH - 3 - font.width(mark.trim()), y + 3, Theme.FAINT, false);
			}
			hit("note:" + index, listX, y, LIST_WIDTH, ROW, () -> {
				notes.selected = index;
				lineScroll = 0;
				refresh(-1);
			}, null);
		}
		button(graphics, "new", listX, bottom - 14, LIST_WIDTH, 14, "+ New note", false, this::newNote);

		Note note = note();
		int rx = rightX();
		int rw = rightW();
		if (note == null) {
			graphics.text(font, "No notes yet.", rx, top + 4, Theme.MUTED, false);
			graphics.text(font, "\"+ New note\" starts one.", rx, top + 16, Theme.FAINT, false);
			return;
		}
		// The name, then where it belongs, whether it is pinned, and deleting it.
		int nameW = rw - 62 - 44 - 16 - 6;
		graphics.fill(rx, top, rx + nameW, top + 14, Theme.SURFACE);
		int bx = rx + nameW + 2;
		boolean inWorld = world != null && !world.isEmpty();
		button(graphics, "scope", bx, top, 62, 14, note.global() ? "Everywhere" : "This world", !note.global(), () -> {
			if (inWorld) {
				note.world = note.global() ? world : NoteBook.GLOBAL;
				book.changed();
				// The list puts this world's notes after the ones for everywhere, so the note has moved in it.
				notes.selected = book.visible(world).indexOf(note);
				refresh(-1);
			}
		});
		button(graphics, "pin", bx + 64, top, 42, 14, note.pinned ? "Pinned" : "Pin", note.pinned, () -> {
			note.pinned = !note.pinned;
			book.changed();
		});
		boolean overDelete = hovering(bx + 108, top, 14, 14);
		graphics.fill(bx + 108, top, bx + 122, top + 14, overDelete ? Theme.DANGER : Theme.RAISED);
		graphics.text(font, "x", bx + 112, top + 3, overDelete ? Theme.TEXT : Theme.MUTED, false);
		hit("delete", bx + 108, top, 14, 14, this::deleteNote, null);

		int focused = focusedLine();
		for (int row = 0; row < lineBoxes.length; row++) {
			int index = lineScroll + row;
			Line line = note.lines.get(index);
			int y = linesTop() + row * ROW;
			graphics.fill(rx, y, rx + rw, y + ROW - 1, index == focused ? Theme.RAISED : Theme.SURFACE);
			if (line.box) {
				Notes.box(graphics, rx + 3, y + 3, line.checked, line.checked ? Theme.FAINT : Theme.TEXT);
			} else {
				graphics.fill(rx + 5, y + 6, rx + 8, y + 7, Theme.FAINT);
			}
			hit("box:" + index, rx, y, 13, ROW - 1, () -> {
				// A plain line becomes a checklist item; a checklist item is ticked and unticked.
				if (line.box) {
					line.checked = !line.checked;
				} else {
					line.box = true;
				}
				book.changed();
				refresh(focusedLine());
			}, () -> {
				line.box = false;
				line.checked = false;
				book.changed();
				refresh(focusedLine());
			});
			boolean overRemove = hovering(rx + rw - 13, y, 13, ROW - 1);
			graphics.text(font, "x", rx + rw - 9, y + 3, overRemove ? Theme.DANGER : Theme.FAINT, false);
			hit("remove:" + index, rx + rw - 13, y, 13, ROW - 1, () -> {
				book.removeLine(note, index);
				refresh(-1);
			}, null);
		}
		if (note.lines.size() > lineRows) {
			// How far down the note this is.
			int trackTop = linesTop();
			int trackHeight = lineRows * ROW - 1;
			int thumb = Math.max(8, trackHeight * lineRows / note.lines.size());
			int offset = (trackHeight - thumb) * lineScroll / Math.max(1, note.lines.size() - lineRows);
			graphics.fill(rx + rw + 2, trackTop + offset, rx + rw + 4, trackTop + offset + thumb, Theme.BORDER);
		}
		button(graphics, "add-line", rx, bottom - 14, 50, 14, "+ Line", false, () -> addLine(false));
		button(graphics, "add-box", rx + 52, bottom - 14, 70, 14, "+ Checkbox", false, () -> addLine(true));
		String hint = Canvas.fit(font, "Enter: next line. Click a dash to make it a checkbox, right-click to undo.", rw - 126);
		graphics.text(font, hint, rx + 126, bottom - 11, Theme.FAINT, false);
	}

	private void drawCalculator(GuiGraphicsExtractor graphics) {
		int x = px + PAD;
		int y = top + 24;
		boolean copied = "copy".equals(copiedKey) && System.currentTimeMillis() - copiedAt < 1200;
		button(graphics, "copy", px + pw - PAD - 42, top, 42, 18, copied ? "Copied" : "Copy", false, () -> copy("copy", result.text()));
		if (result.ok()) {
			graphics.text(font, "= " + result.text(), x, y, Theme.ACCENT, false);
		} else if (!result.error().isEmpty()) {
			graphics.text(font, result.error(), x, y, Theme.DANGER, false);
		} else {
			graphics.text(font, "Type a calculation. Enter keeps it below.", x, y, Theme.FAINT, false);
		}
		y += 16;
		for (int i = 0; i < notes.history.size(); i++) {
			String line = notes.history.get(i);
			boolean over = hovering(x, y, pw - PAD * 2, 11);
			if (over) {
				graphics.fill(x, y - 1, px + pw - PAD, y + 10, Theme.SURFACE);
			}
			graphics.text(font, Canvas.fit(font, line, pw - PAD * 2 - 4), x + 2, y, over ? Theme.TEXT : Theme.MUTED, false);
			hit("history:" + i, x, y - 1, pw - PAD * 2, 11, () -> {
				// The calculation, without what it came to, back in the box.
				calcBox.setValue(line.substring(0, line.lastIndexOf(" = ")));
				setFocused(calcBox);
			}, null);
			y += 11;
		}
		int bottom = py + ph - PAD;
		List<String> syntax = Canvas.wrap(font, SYNTAX, pw - PAD * 2);
		int syntaxY = bottom - syntax.size() * 10;
		for (String line : syntax) {
			graphics.text(font, line, x, syntaxY, Theme.FAINT, false);
			syntaxY += 10;
		}
	}

	/** How many items the converter was given, or -1 if that isn't a count. */
	private long count() {
		if (!converted.ok() || converted.value() < 0 || converted.value() > 1e15) {
			return -1;
		}
		return (long) Math.floor(converted.value() + 1e-9);
	}

	private void drawConverter(GuiGraphicsExtractor graphics) {
		int x = px + PAD;
		graphics.text(font, "items, in stacks of", x + 128, top + 5, Theme.MUTED, false);
		int sx = x + 128 + font.width("items, in stacks of") + 6;
		for (int size : Stacks.SIZES) {
			String label = Integer.toString(size);
			int w = font.width(label) + 12;
			button(graphics, "size:" + size, sx, top + 1, w, 16, label, notes.stackSize == size, () -> notes.stackSize = size);
			sx += w + 3;
		}
		int y = top + 28;
		long count = count();
		if (count < 0) {
			String message = converted.ok() ? "That isn't a number of items." : converted.error().isEmpty()
					? "Type a number of items, or a calculation that comes to one." : converted.error();
			graphics.text(font, message, x, y, converted.ok() || !converted.error().isEmpty() ? Theme.DANGER : Theme.FAINT, false);
			return;
		}
		for (Stacks.Top unit : Stacks.Top.values()) {
			String words = Stacks.describe(count, notes.stackSize, unit);
			String sentence = count + " = " + words;
			boolean over = hovering(x, y - 2, pw - PAD * 2, 22);
			graphics.fill(x, y - 2, px + pw - PAD, y + 20, over ? Theme.RAISED : Theme.SURFACE);
			graphics.text(font, unit.label, x + 4, y, Theme.FAINT, false);
			graphics.text(font, Canvas.fit(font, words, pw - PAD * 2 - 60), x + 4, y + 10, Theme.TEXT, false);
			boolean copied = ("convert:" + unit.ordinal()).equals(copiedKey) && System.currentTimeMillis() - copiedAt < 1200;
			String action = copied ? "Copied" : "Click to copy";
			graphics.text(font, action, px + pw - PAD - 4 - font.width(action), y + 5, copied ? Theme.ACCENT : Theme.FAINT, false);
			hit("convert:" + unit.ordinal(), x, y - 2, pw - PAD * 2, 22, () -> copy("convert:" + unit.ordinal(), sentence), null);
			y += 25;
		}
		graphics.text(font, "Fills " + Stacks.slots(count, notes.stackSize) + " slots.", x + 4, y + 2, Theme.MUTED, false);
	}

	// -------------------------------------------------------------- actions

	private void copy(String key, String text) {
		if (text.isEmpty()) {
			return;
		}
		minecraft.keyboardHandler.setClipboard(text);
		copiedKey = key;
		copiedAt = System.currentTimeMillis();
	}

	private void newNote() {
		Note added = book.add(book.freeName(world), NoteBook.GLOBAL);
		if (added == null) {
			return;
		}
		shown = book.visible(world);
		notes.selected = shown.indexOf(added);
		lineScroll = 0;
		// Into view in the list.
		if (notes.selected >= listScroll + listRows) {
			listScroll = notes.selected - listRows + 1;
		}
		refresh(-1);
		// The name is selected, so typing replaces it.
		setFocused(nameBox);
		nameBox.moveCursorToEnd(false);
		nameBox.setHighlightPos(0);
	}

	private void deleteNote() {
		Note note = note();
		if (note != null) {
			book.remove(note);
			lineScroll = 0;
			refresh(-1);
		}
	}

	private void addLine(boolean box) {
		Note note = note();
		if (note == null) {
			return;
		}
		int focused = focusedLine();
		int added = book.addLine(note, focused >= 0 ? focused : note.lines.size() - 1, box);
		if (added >= 0) {
			refresh(added);
		}
	}

	/** Keep the calculation in the box, with what it came to, at the top of the list below. */
	private void keep() {
		if (!result.ok()) {
			return;
		}
		String line = notes.calculation.trim() + " = " + result.text();
		notes.history.remove(line);
		notes.history.add(0, line);
		while (notes.history.size() > MAX_HISTORY) {
			notes.history.remove(notes.history.size() - 1);
		}
	}

	// ---------------------------------------------------------------- input

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		for (int i = lastHits.size() - 1; i >= 0; i--) {
			Hit hit = lastHits.get(i);
			if (!hit.covers(event.x(), event.y())) {
				continue;
			}
			Runnable action = event.button() == InputConstants.MOUSE_BUTTON_RIGHT ? hit.right : event.button() == InputConstants.MOUSE_BUTTON_LEFT ? hit.left : null;
			if (action != null) {
				action.run();
			}
			return true;
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (scrollY == 0 || notes.tab == CALCULATOR || notes.tab == CONVERTER) {
			return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
		}
		int step = scrollY > 0 ? -1 : 1;
		if (offering()) {
			// The wheel belongs to the list of matching items while it is up.
			matchScroll = Math.clamp(matchScroll + step, 0, Math.max(0, matches.size() - matchRows));
			return true;
		}
		if (notes.tab == CRAFTING) {
			if (craft != null) {
				craftScroll = Math.clamp(craftScroll + step, 0, Math.max(0, craft.raw().size() - craftRows));
			}
			return true;
		}
		if (notes.tab == MATERIALS) {
			Materials list = list();
			if (mouseX < rightX()) {
				listScroll = Math.clamp(listScroll + step, 0, Math.max(0, lists.size() - listRows));
			} else if (list != null) {
				entryScroll = Math.clamp(entryScroll + step, 0, Math.max(0, list.entries.size() - entryRows));
				rebuildWidgets();
			}
			return true;
		}
		Note note = note();
		if (mouseX < rightX()) {
			listScroll = Math.clamp(listScroll + step, 0, Math.max(0, shown.size() - listRows));
		} else if (note != null) {
			int focused = focusedLine();
			lineScroll = Math.clamp(lineScroll + step, 0, Math.max(0, note.lines.size() - lineRows));
			rebuildWidgets();
			int row = focused - lineScroll;
			if (focused >= 0 && row >= 0 && row < lineBoxes.length) {
				setFocused(lineBoxes[row]);
			}
		}
		return true;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		Note note = note();
		int line = focusedLine();
		if (note != null && line >= 0) {
			if (event.isConfirmation()) {
				int added = book.addLine(note, line, note.lines.get(line).box);
				if (added >= 0) {
					refresh(added);
				}
				return true;
			}
			if (event.input() == InputConstants.KEY_BACKSPACE && note.lines.get(line).text.isEmpty() && note.lines.size() > 1) {
				book.removeLine(note, line);
				refresh(Math.max(0, line - 1));
				return true;
			}
			if (event.isUp() && line > 0) {
				refresh(line - 1);
				return true;
			}
			if (event.isDown() && line < note.lines.size() - 1) {
				refresh(line + 1);
				return true;
			}
		}
		if (calcBox != null && getFocused() == calcBox && event.isConfirmation()) {
			keep();
			return true;
		}
		// Enter takes the first of the items a typed name matches.
		if (event.isConfirmation() && !matches.isEmpty()) {
			if (addBox != null && getFocused() == addBox) {
				addEntry(topMatch());
				return true;
			}
			if (craftBox != null && getFocused() == craftBox && notes.craftItem.isEmpty()) {
				pick(topMatch());
				return true;
			}
		}
		if (event.isEscape() && files != null) {
			files = null;
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public void removed() {
		notes.save();
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	// ------------------------------------------------------- materials tab

	/** Put a new list of matching items on offer, from its top. */
	private void offer(List<Item> found) {
		matches = found;
		matchScroll = 0;
	}

	/** Whether the items a typed name matches are on show right now. */
	private boolean offering() {
		if (matches.isEmpty()) {
			return false;
		}
		return notes.tab == MATERIALS ? files == null && addBox != null && getFocused() == addBox
				: notes.tab == CRAFTING && notes.craftItem.isEmpty();
	}

	/** The matching item at the top of what is shown: the one Enter takes. */
	private Item topMatch() {
		return matches.get(Math.clamp(matchScroll, 0, matches.size() - 1));
	}

	/** A scroll bar for the matching items, down the right edge of where they are listed. */
	private void matchBar(GuiGraphicsExtractor graphics, int x, int y, int rows) {
		if (matches.size() <= rows) {
			return;
		}
		int track = rows * ITEM_ROW;
		int thumb = Math.max(8, track * rows / matches.size());
		int offset = (track - thumb) * matchScroll / Math.max(1, matches.size() - rows);
		graphics.fill(x, y + offset, x + 2, y + offset + thumb, Theme.FAINT);
	}

	private Materials list() {
		return lists.isEmpty() ? null : lists.get(Math.clamp(notes.selectedList, 0, lists.size() - 1));
	}

	private int entriesBottom() {
		return py + ph - PAD - 18;
	}

	private void initMaterials() {
		lists = notes.materials().visible(world);
		notes.selectedList = lists.isEmpty() ? 0 : Math.clamp(notes.selectedList, 0, lists.size() - 1);
		listRows = Math.max(1, (py + ph - PAD - 16 - top) / ROW);
		listScroll = Math.clamp(listScroll, 0, Math.max(0, lists.size() - listRows));
		Materials list = list();
		int rx = rightX();
		int rw = rightW();
		int bottom = py + ph - PAD;
		neededBoxes = new EditBox[0];
		if (list == null) {
			return;
		}
		listNameBox = plain(rx + 3, top + 3, rw - 62 - 44 - 16 - 12, list.name, MaterialBook.MAX_NAME);
		listNameBox.setResponder(text -> notes.materials().rename(list, text));
		addRenderableWidget(listNameBox);

		entryRows = Math.max(1, (entriesBottom() - linesTop()) / ITEM_ROW);
		entryScroll = Math.clamp(entryScroll, 0, Math.max(0, list.entries.size() - entryRows));
		int count = Math.min(entryRows, list.entries.size() - entryScroll);
		neededBoxes = new EditBox[count];
		for (int row = 0; row < count; row++) {
			MaterialBook.Entry entry = list.entries.get(entryScroll + row);
			EditBox box = plain(neededX() + 3, linesTop() + row * ITEM_ROW + 5, NEEDED_WIDTH - 6, Long.toString(entry.needed), 14);
			box.setResponder(text -> {
				// A calculation is fine here too: 3s is three stacks.
				Calc.Result typed = Calc.evaluate(text);
				if (typed.ok() && typed.value() >= 1) {
					notes.materials().setNeeded(entry, (long) Math.floor(typed.value() + 1e-9));
				}
			});
			neededBoxes[row] = addRenderableWidget(box);
		}

		addBox = plain(rx + 3, bottom - 11, ADD_WIDTH - 6, "", 40);
		addBox.setHint(Component.literal("Add an item"));
		addBox.setResponder(text -> offer(notes.items().search(minecraft, text, MATCH_LIMIT)));
		addRenderableWidget(addBox);
		addAmountBox = plain(rx + ADD_WIDTH + 2 + 3, bottom - 11, AMOUNT_WIDTH - 6, "", 14);
		addAmountBox.setHint(Component.literal("64"));
		addRenderableWidget(addAmountBox);
		offer(List.of());
	}

	private int neededX() {
		return rightX() + rightW() - 13 - 4 - STATUS_WIDTH - NEEDED_WIDTH;
	}

	private ItemStack icon(String id) {
		if (!dev.glintclient.features.Stacks.ready()) {
			// Too early for the game to make items; not kept, so the icon appears once it can.
			return ItemStack.EMPTY;
		}
		return icons.computeIfAbsent(id, key -> {
			Item item = NoteItems.item(key);
			return item == null ? ItemStack.EMPTY : item.getDefaultInstance();
		});
	}

	private void drawMaterials(GuiGraphicsExtractor graphics) {
		int listX = px + PAD;
		int bottom = py + ph - PAD;
		ToLongFunction<String> have = id -> notes.items().have(minecraft, id);
		graphics.fill(listX, top, listX + LIST_WIDTH, bottom - 16, Theme.SURFACE);
		for (int row = 0; row < listRows && listScroll + row < lists.size(); row++) {
			int index = listScroll + row;
			Materials each = lists.get(index);
			int y = top + row * ROW;
			boolean chosen = index == notes.selectedList;
			if (chosen || hovering(listX, y, LIST_WIDTH, ROW)) {
				graphics.fill(listX, y, listX + LIST_WIDTH, y + ROW, chosen ? Theme.RAISED : Theme.withAlpha(Theme.RAISED, 0x80));
			}
			if (chosen) {
				graphics.fill(listX, y, listX + 2, y + ROW, Theme.ACCENT);
			}
			String progress = each.progress(have);
			graphics.text(font, Canvas.fit(font, each.name, LIST_WIDTH - 14 - font.width(progress)), listX + 6, y + 3, chosen ? Theme.TEXT : Theme.MUTED, false);
			graphics.text(font, progress, listX + LIST_WIDTH - 3 - font.width(progress), y + 3, Theme.FAINT, false);
			hit("list:" + index, listX, y, LIST_WIDTH, ROW, () -> {
				notes.selectedList = index;
				entryScroll = 0;
				message = "";
				rebuildWidgets();
			}, null);
		}
		button(graphics, "new-list", listX, bottom - 14, LIST_WIDTH, 14, "+ New list", false, () -> newList(notes.materials().freeName(world)));

		Materials list = list();
		int rx = rightX();
		int rw = rightW();
		// Bringing a list in works with no list yet: it makes one.
		int importX = rx + rw - 104;
		button(graphics, "paste", importX, bottom - 14, 50, 14, "Paste list", false, this::pasteList);
		button(graphics, "files", importX + 52, bottom - 14, 52, 14, "Litematica", false, this::listFiles);
		if (list == null) {
			graphics.text(font, "No materials lists yet.", rx, top + 4, Theme.MUTED, false);
			int y = top + 18;
			for (String line : Canvas.wrap(font, "\"+ New list\" starts one. A Litematica material list can be pasted, picked from its folder, or dropped on the window.", rw)) {
				graphics.text(font, line, rx, y, Theme.FAINT, false);
				y += 10;
			}
			drawMessage(graphics, rx, y + 6, rw);
			return;
		}
		int nameW = rw - 62 - 44 - 16 - 6;
		graphics.fill(rx, top, rx + nameW, top + 14, Theme.SURFACE);
		int bx = rx + nameW + 2;
		boolean inWorld = world != null && !world.isEmpty();
		button(graphics, "list-scope", bx, top, 62, 14, list.global() ? "Everywhere" : "This world", !list.global(), () -> {
			if (inWorld) {
				list.world = list.global() ? world : NoteBook.GLOBAL;
				notes.materials().changed();
				notes.selectedList = notes.materials().visible(world).indexOf(list);
				rebuildWidgets();
			}
		});
		button(graphics, "list-pin", bx + 64, top, 42, 14, list.pinned ? "Pinned" : "Pin", list.pinned, () -> {
			list.pinned = !list.pinned;
			notes.materials().changed();
		});
		boolean overDelete = hovering(bx + 108, top, 14, 14);
		graphics.fill(bx + 108, top, bx + 122, top + 14, overDelete ? Theme.DANGER : Theme.RAISED);
		graphics.text(font, "x", bx + 112, top + 3, overDelete ? Theme.TEXT : Theme.MUTED, false);
		hit("list-delete", bx + 108, top, 14, 14, () -> {
			notes.materials().remove(list);
			entryScroll = 0;
			message = "";
			rebuildWidgets();
		}, null);

		int neededX = neededX();
		for (int row = 0; row < neededBoxes.length; row++) {
			int index = entryScroll + row;
			MaterialBook.Entry entry = list.entries.get(index);
			int y = linesTop() + row * ITEM_ROW;
			long missing = MaterialBook.missing(entry, have);
			graphics.fill(rx, y, rx + rw, y + ITEM_ROW - 1, Theme.SURFACE);
			if (entry.known()) {
				graphics.item(icon(entry.item), rx + 1, y);
			} else {
				graphics.text(font, "?", rx + 6, y + 5, Theme.FAINT, false);
			}
			String carried = entry.known() ? have.applyAsLong(entry.item) + " /" : "? /";
			int carriedX = neededX - 4 - font.width(carried);
			graphics.text(font, Canvas.fit(font, entry.label, carriedX - 6 - (rx + 20)), rx + 20, y + 5, missing == 0 ? Theme.FAINT : Theme.TEXT, false);
			graphics.text(font, carried, carriedX, y + 5, Theme.MUTED, false);
			graphics.fill(neededX, y + 2, neededX + NEEDED_WIDTH, y + ITEM_ROW - 3, Theme.BG);
			String status = missing == 0 ? "Done" : !entry.known() ? "Not an item" : missing + " left";
			graphics.text(font, Canvas.fit(font, status, STATUS_WIDTH - 4), neededX + NEEDED_WIDTH + 4, y + 5, missing == 0 ? Theme.ACCENT : Theme.MUTED, false);
			boolean overRemove = hovering(rx + rw - 13, y, 13, ITEM_ROW - 1);
			graphics.text(font, "x", rx + rw - 9, y + 5, overRemove ? Theme.DANGER : Theme.FAINT, false);
			hit("entry-remove:" + index, rx + rw - 13, y, 13, ITEM_ROW - 1, () -> {
				notes.materials().removeEntry(list, index);
				rebuildWidgets();
			}, null);
		}
		if (list.entries.isEmpty()) {
			graphics.text(font, "Nothing on this list yet. Type an item's name below.", rx + 2, linesTop() + 4, Theme.FAINT, false);
		}
		if (list.entries.size() > entryRows) {
			int trackHeight = entryRows * ITEM_ROW - 1;
			int thumb = Math.max(8, trackHeight * entryRows / list.entries.size());
			int offset = (trackHeight - thumb) * entryScroll / Math.max(1, list.entries.size() - entryRows);
			graphics.fill(rx + rw + 2, linesTop() + offset, rx + rw + 4, linesTop() + offset + thumb, Theme.BORDER);
		}
		drawMessage(graphics, rx, entriesBottom() - 9, rw);
		graphics.fill(rx, bottom - 14, rx + ADD_WIDTH, bottom, Theme.SURFACE);
		graphics.fill(rx + ADD_WIDTH + 2, bottom - 14, rx + ADD_WIDTH + 2 + AMOUNT_WIDTH, bottom, Theme.SURFACE);
	}

	private void drawMessage(GuiGraphicsExtractor graphics, int x, int y, int room) {
		if (message.isEmpty()) {
			return;
		}
		// Up to two lines, the second where y is and the first above it.
		List<String> lines = Canvas.wrap(font, message, room - 4);
		int shown = Math.min(2, lines.size());
		int lineY = y - (shown - 1) * 10;
		graphics.fill(x, lineY - 2, x + room, y + 10, Theme.BG);
		for (int i = 0; i < shown; i++) {
			String line = i == shown - 1 && lines.size() > shown ? Canvas.fit(font, line(lines, i), room - 4) : lines.get(i);
			graphics.text(font, line, x + 2, lineY + i * 10, Theme.ACCENT, false);
		}
	}

	/** A line and everything after it, for cutting short with an ellipsis. */
	private static String line(List<String> lines, int from) {
		return String.join(" ", lines.subList(from, lines.size()));
	}

	/** What is drawn over everything else: the items a typed name matches, or the files to bring in. */
	private void drawPopups(GuiGraphicsExtractor graphics) {
		if (notes.tab != MATERIALS) {
			return;
		}
		int rx = rightX();
		int bottom = py + ph - PAD;
		if (files != null) {
			int w = Math.min(rightW(), 230);
			int x = rx + rightW() - w;
			int h = Math.max(1, files.size()) * ROW + 2;
			int y = bottom - 16 - h;
			graphics.fill(x - 1, y - 1, x + w + 1, y + h + 1, Theme.BORDER);
			graphics.fill(x, y, x + w, y + h, Theme.RAISED);
			if (files.isEmpty()) {
				graphics.text(font, Canvas.fit(font, "No material lists in config/litematica.", w - 6), x + 3, y + 4, Theme.MUTED, false);
			}
			for (int i = 0; i < files.size(); i++) {
				Path file = files.get(i);
				int rowY = y + 1 + i * ROW;
				if (hovering(x, rowY, w, ROW)) {
					graphics.fill(x, rowY, x + w, rowY + ROW, Theme.BORDER);
				}
				graphics.text(font, Canvas.fit(font, file.getFileName().toString(), w - 6), x + 3, rowY + 3, Theme.TEXT, false);
				hit("file:" + i, x, rowY, w, ROW, () -> {
					files = null;
					importFile(file);
				}, null);
			}
			return;
		}
		if (addBox == null || getFocused() != addBox || matches.isEmpty()) {
			return;
		}
		int w = 150;
		matchRows = MOST_MATCHES;
		int rows = Math.min(matchRows, matches.size());
		matchScroll = Math.clamp(matchScroll, 0, matches.size() - rows);
		int h = rows * ITEM_ROW;
		int y = bottom - 16 - h;
		graphics.fill(rx - 1, y - 1, rx + w + 1, y + h + 1, Theme.BORDER);
		graphics.fill(rx, y, rx + w, y + h, Theme.RAISED);
		for (int i = 0; i < rows; i++) {
			Item item = matches.get(matchScroll + i);
			int rowY = y + i * ITEM_ROW;
			if (i == 0 || hovering(rx, rowY, w, ITEM_ROW)) {
				graphics.fill(rx, rowY, rx + w, rowY + ITEM_ROW, Theme.BORDER);
			}
			graphics.item(icon(NoteItems.id(item)), rx + 1, rowY + 1);
			graphics.text(font, Canvas.fit(font, NoteItems.label(NoteItems.id(item)), w - 24), rx + 20, rowY + 5, Theme.TEXT, false);
			hit("match:" + i, rx, rowY, w, ITEM_ROW, () -> addEntry(item), null);
		}
		matchBar(graphics, rx + w - 3, y, rows);
	}

	private void newList(String name) {
		Materials added = notes.materials().add(name, NoteBook.GLOBAL);
		if (added == null) {
			return;
		}
		message = "";
		select(added);
		setFocused(listNameBox);
		listNameBox.moveCursorToEnd(false);
		listNameBox.setHighlightPos(0);
	}

	private void select(Materials list) {
		lists = notes.materials().visible(world);
		notes.selectedList = Math.max(0, lists.indexOf(list));
		entryScroll = 0;
		if (notes.selectedList >= listScroll + listRows) {
			listScroll = notes.selectedList - listRows + 1;
		}
		rebuildWidgets();
	}

	/** How many the amount box beside the item box asks for; one if it is empty or not a number. */
	private long addAmount() {
		Calc.Result typed = Calc.evaluate(addAmountBox == null ? "" : addAmountBox.getValue());
		return typed.ok() && typed.value() >= 1 ? (long) Math.floor(typed.value() + 1e-9) : 1;
	}

	private void addEntry(Item item) {
		Materials list = list();
		if (list == null) {
			return;
		}
		String id = NoteItems.id(item);
		notes.materials().put(list, id, NoteItems.label(id), addAmount());
		message = "";
		// The newest entry in view, and the caret back in the box for the next one.
		entryScroll = Math.max(0, list.entries.size() - entryRows);
		rebuildWidgets();
		setFocused(addBox);
	}

	/** Put the rows of a Litematica list on a materials list: the one open if it is empty, otherwise a new one. */
	private void importRows(List<Litematica.Row> rows, String name) {
		if (rows.isEmpty()) {
			message = "That isn't a Litematica material list.";
			return;
		}
		Materials target = list() != null && list().entries.isEmpty() ? list() : notes.materials().add(name, NoteBook.GLOBAL);
		if (target == null) {
			message = "There is no room for another list.";
			return;
		}
		int added = 0;
		List<String> unknown = new ArrayList<>();
		for (Litematica.Row row : rows) {
			Item item = notes.items().named(minecraft, row.name());
			MaterialBook.Entry entry = item != null
					? notes.materials().put(target, NoteItems.id(item), NoteItems.label(NoteItems.id(item)), row.total())
					: notes.materials().put(target, "", row.name(), row.total());
			if (entry != null) {
				added++;
				if (item == null) {
					unknown.add(row.name());
				}
			}
		}
		// A name no item has is kept as it is written, and said, not matched to something close.
		message = "Added " + added + (added == 1 ? " item." : " items.")
				+ (unknown.isEmpty() ? "" : " " + unknown.size() + " not recognized, kept by name: " + String.join(", ", unknown));
		select(target);
	}

	private void pasteList() {
		files = null;
		importRows(Litematica.parse(minecraft.keyboardHandler.getClipboard()), notes.materials().freeName(world));
	}

	/** The material lists Litematica has written to its folder, newest first; a second press puts the list away. */
	private void listFiles() {
		if (files != null) {
			files = null;
			return;
		}
		List<Path> found = new ArrayList<>();
		Path folder = FabricLoader.getInstance().getConfigDir().resolve("litematica");
		if (Files.isDirectory(folder)) {
			try (Stream<Path> inside = Files.list(folder)) {
				inside.filter(path -> {
					String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
					return name.startsWith("material_list") && (name.endsWith(".txt") || name.endsWith(".csv")) && Files.isRegularFile(path);
				}).forEach(found::add);
			} catch (IOException e) {
				GlintClient.LOG.warn("Couldn't look in {}", folder, e);
			}
		}
		found.sort(Comparator.comparingLong((Path path) -> path.toFile().lastModified()).reversed());
		files = found.size() > MOST_FILES ? new ArrayList<>(found.subList(0, MOST_FILES)) : found;
	}

	private void importFile(Path file) {
		try {
			if (Files.size(file) > MAX_FILE) {
				message = file.getFileName() + " is too big to be a material list.";
				return;
			}
			String name = file.getFileName().toString();
			int dot = name.lastIndexOf('.');
			importRows(Litematica.parse(new String(Files.readAllBytes(file), StandardCharsets.UTF_8)), dot > 0 ? name.substring(0, dot) : name);
		} catch (IOException e) {
			message = "Couldn't read " + file.getFileName() + ".";
			GlintClient.LOG.warn("Couldn't read {}", file, e);
		}
	}

	@Override
	public void onFilesDrop(List<Path> dropped) {
		if (notes.tab != MATERIALS) {
			notes.tab = MATERIALS;
			rebuildWidgets();
		}
		for (Path file : dropped) {
			importFile(file);
		}
	}

	// -------------------------------------------------------- crafting tab

	private void initCrafting() {
		craftBox = new EditBox(font, px + PAD + 1, top + 1, 150, 16, Component.literal("Item to craft"));
		craftBox.setMaxLength(40);
		craftBox.setHint(Component.literal("Item to craft"));
		craftBox.setValue(notes.craftItem.isEmpty() ? "" : NoteItems.label(notes.craftItem));
		craftBox.setResponder(text -> {
			// Typing something else lets go of the item picked and offers matches again.
			if (!notes.craftItem.isEmpty() && !text.equals(NoteItems.label(notes.craftItem))) {
				notes.craftItem = "";
			}
			offer(notes.craftItem.isEmpty() ? notes.items().search(minecraft, text, MATCH_LIMIT) : List.of());
			breakDown();
		});
		addRenderableWidget(craftBox);
		craftAmountBox = new EditBox(font, px + PAD + 1 + 150 + 16, top + 1, 60, 16, Component.literal("How many"));
		craftAmountBox.setMaxLength(20);
		craftAmountBox.setValue(notes.craftAmount);
		craftAmountBox.setResponder(text -> {
			notes.craftAmount = text;
			breakDown();
		});
		addRenderableWidget(craftAmountBox);
		offer(List.of());
		breakDown();
		if (notes.craftItem.isEmpty()) {
			setInitialFocus(craftBox);
		}
	}

	private long craftAmount() {
		Calc.Result typed = Calc.evaluate(notes.craftAmount);
		return typed.ok() && typed.value() >= 1 && typed.value() <= MaterialBook.MAX_NEEDED ? (long) Math.floor(typed.value() + 1e-9) : -1;
	}

	/** Work out what the picked item comes down to, from the recipes known right now. */
	private void breakDown() {
		craft = null;
		craftScroll = 0;
		long amount = craftAmount();
		if (notes.craftItem.isEmpty() || amount < 0) {
			return;
		}
		Map<String, List<Breakdown.Recipe>> recipes = notes.items().recipes(minecraft);
		craft = new Breakdown(id -> recipes.getOrDefault(id, List.of())).of(notes.craftItem, amount);
	}

	/** What is known about recipes here, said plainly: a server sends only the ones the recipe book has unlocked. */
	private String craftNote() {
		notes.items().recipes(minecraft);
		int count = notes.items().recipeCount();
		if (notes.items().source() == NoteItems.Source.WORLD) {
			return "Using this world's " + count + " crafting recipes.";
		}
		return count == 0
				? "This server has sent no recipes, so nothing can be broken down here."
				: "On a server only the recipes your recipe book has unlocked are known (" + count + "). An item with none is listed as it is, not guessed at.";
	}

	private void pick(Item item) {
		notes.craftItem = NoteItems.id(item);
		offer(List.of());
		craftBox.setValue(NoteItems.label(notes.craftItem));
		breakDown();
		setFocused(craftAmountBox);
	}

	private void drawCrafting(GuiGraphicsExtractor graphics) {
		int x = px + PAD;
		int w = pw - PAD * 2;
		int bottom = py + ph - PAD;
		graphics.text(font, "x", x + 157, top + 5, Theme.MUTED, false);
		int y = top + 22;
		for (String line : Canvas.wrap(font, craftNote(), w)) {
			graphics.text(font, line, x, y, Theme.FAINT, false);
			y += 10;
		}
		y += 4;
		if (notes.craftItem.isEmpty()) {
			matchRows = Math.max(1, (bottom - y) / ITEM_ROW);
			int rows = Math.min(matchRows, matches.size());
			matchScroll = Math.clamp(matchScroll, 0, matches.size() - rows);
			matchBar(graphics, x + w + 2, y, rows);
			for (int i = 0; i < rows; i++) {
				Item item = matches.get(matchScroll + i);
				boolean over = hovering(x, y, w, ITEM_ROW - 1);
				graphics.fill(x, y, x + w, y + ITEM_ROW - 1, i == 0 || over ? Theme.RAISED : Theme.SURFACE);
				graphics.item(icon(NoteItems.id(item)), x + 1, y);
				graphics.text(font, NoteItems.label(NoteItems.id(item)), x + 20, y + 5, Theme.TEXT, false);
				hit("craft-match:" + i, x, y, w, ITEM_ROW - 1, () -> pick(item), null);
				y += ITEM_ROW;
			}
			if (matches.isEmpty()) {
				graphics.text(font, craftBox.getValue().isBlank() ? "Type an item's name and pick it." : "No item is called that.", x, y, Theme.MUTED, false);
			}
			return;
		}
		if (craft == null) {
			graphics.text(font, "How many? A number, or a calculation that comes to one.", x, y, Theme.DANGER, false);
			return;
		}
		String label = NoteItems.label(notes.craftItem);
		if (!craft.brokenDown()) {
			String why = notes.items().source() == NoteItems.Source.WORLD
					? label + " has no crafting recipe: it is a raw material."
					: "No crafting recipe for " + label + " is known here.";
			graphics.text(font, Canvas.fit(font, why, w), x, y, Theme.MUTED, false);
			return;
		}
		graphics.text(font, "Raw materials (" + craft.crafts() + (craft.crafts() == 1 ? " craft)" : " crafts)"), x, y, Theme.MUTED, false);
		button(graphics, "to-materials", x + w - 96, y - 3, 96, 14, "Add to materials", false, this::craftToMaterials);
		y += 14;
		int rows = Math.max(1, (bottom - 12 - y) / ITEM_ROW);
		craftRows = rows;
		List<Map.Entry<String, Long>> raw = new ArrayList<>(craft.raw().entrySet());
		craftScroll = Math.clamp(craftScroll, 0, Math.max(0, raw.size() - rows));
		for (int row = 0; row < rows && craftScroll + row < raw.size(); row++) {
			Map.Entry<String, Long> entry = raw.get(craftScroll + row);
			graphics.fill(x, y, x + w, y + ITEM_ROW - 1, Theme.SURFACE);
			graphics.item(icon(entry.getKey()), x + 1, y);
			String count = Long.toString(entry.getValue());
			graphics.text(font, count, x + 22, y + 5, Theme.ACCENT, false);
			graphics.text(font, NoteItems.label(entry.getKey()), x + 22 + Math.max(34, font.width(count) + 8), y + 5, Theme.TEXT, false);
			String stacks = Stacks.describe(entry.getValue(), NoteItems.stackSize(entry.getKey()), Stacks.Top.SHULKERS);
			if (!stacks.equals(count)) {
				graphics.text(font, stacks, x + w - 4 - font.width(stacks), y + 5, Theme.FAINT, false);
			}
			y += ITEM_ROW;
		}
		if (raw.size() > rows) {
			graphics.text(font, (craftScroll + 1) + " to " + Math.min(raw.size(), craftScroll + rows) + " of " + raw.size() + ", scroll for more", x, bottom - 20, Theme.FAINT, false);
		}
		if (!craft.leftovers().isEmpty()) {
			StringBuilder over = new StringBuilder("Left over: ");
			int shown = 0;
			for (Map.Entry<String, Long> entry : craft.leftovers().entrySet()) {
				over.append(shown++ == 0 ? "" : ", ").append(entry.getValue()).append(' ').append(NoteItems.label(entry.getKey()));
			}
			graphics.text(font, Canvas.fit(font, over.toString(), w), x, bottom - 9, Theme.FAINT, false);
		}
	}

	/** Put the raw materials on a materials list: the one open in the Materials tab, or a new one named after what is being made. */
	private void craftToMaterials() {
		if (craft == null || craft.raw().isEmpty()) {
			return;
		}
		lists = notes.materials().visible(world);
		Materials target = list();
		if (target == null) {
			target = notes.materials().add(NoteItems.label(notes.craftItem) + " x" + craftAmount(), NoteBook.GLOBAL);
		}
		if (target == null) {
			return;
		}
		for (Map.Entry<String, Long> entry : craft.raw().entrySet()) {
			notes.materials().put(target, entry.getKey(), NoteItems.label(entry.getKey()), entry.getValue());
		}
		Materials chosen = target;
		notes.tab = MATERIALS;
		rebuildWidgets();
		message = "Added the raw materials for " + craftAmount() + " " + NoteItems.label(notes.craftItem) + " to " + chosen.name + ".";
		select(chosen);
	}

	// ---------------------------------------------------------------- tests

	/** How many items the typed name matches, shown or not. */
	public int matchCount() {
		return matches.size();
	}

	/** The id of the matching item in a row of the list as it is scrolled now, or null. */
	public String matchAt(int row) {
		return matchScroll + row < matches.size() ? NoteItems.id(matches.get(matchScroll + row)) : null;
	}

	/** Where something is on screen (x, y, width, height), for the in-game test: a clickable thing by its key, or a text box as {@code text:name}, {@code text:line:N}, {@code text:calc}, {@code text:convert}. Null if it isn't there. */
	public int[] locate(String key) {
		if (key.startsWith("text:")) {
			EditBox box = switch (key) {
				case "text:name" -> nameBox;
				case "text:calc" -> calcBox;
				case "text:convert" -> convertBox;
				case "text:list-name" -> listNameBox;
				case "text:add" -> addBox;
				case "text:add-amount" -> addAmountBox;
				case "text:craft" -> craftBox;
				case "text:craft-amount" -> craftAmountBox;
				default -> {
					if (key.startsWith("text:needed:")) {
						int row = Integer.parseInt(key.substring(12)) - entryScroll;
						yield row >= 0 && row < neededBoxes.length ? neededBoxes[row] : null;
					}
					int row = key.startsWith("text:line:") ? Integer.parseInt(key.substring(10)) - lineScroll : -1;
					yield row >= 0 && row < lineBoxes.length ? lineBoxes[row] : null;
				}
			};
			return box == null ? null : new int[] {box.getX(), box.getY(), box.getWidth(), box.getHeight()};
		}
		for (Hit hit : lastHits) {
			if (hit.key.equals(key)) {
				return new int[] {hit.x, hit.y, hit.w, hit.h};
			}
		}
		return null;
	}

	/** What the calculator shows: the number, or the reason there isn't one. */
	public String calculated() {
		return result.ok() ? result.text() : result.error();
	}

	/** What the materials tab last said about bringing a list in or adding to one. */
	public String message() {
		return message;
	}

	/** The breakdown on the crafting tab as "id=count" lines, most needed first; "raw" for an item with no recipe, nothing with no item picked. */
	public String crafted() {
		if (craft == null) {
			return "";
		}
		if (!craft.brokenDown()) {
			return "raw";
		}
		StringBuilder out = new StringBuilder();
		for (Map.Entry<String, Long> entry : craft.raw().entrySet()) {
			out.append(out.length() == 0 ? "" : "\n").append(entry.getKey()).append('=').append(entry.getValue());
		}
		return out.toString();
	}

	/** What the crafting tab says about the recipes known here. */
	public String recipesNote() {
		return craftNote();
	}

	/** The line a text box of the note holds the caret in, or -1. */
	public int caretLine() {
		return focusedLine();
	}
}
