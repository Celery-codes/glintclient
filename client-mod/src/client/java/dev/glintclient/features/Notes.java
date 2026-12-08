package dev.glintclient.features;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.GlintClient;
import dev.glintclient.config.ActionSetting;
import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ColorSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.KeySetting;
import dev.glintclient.config.Setting;
import dev.glintclient.feature.Category;
import dev.glintclient.hud.HudElement;
import dev.glintclient.hud.HudPosition;
import dev.glintclient.hud.HudPosition.AnchorX;
import dev.glintclient.hud.HudPosition.AnchorY;
import dev.glintclient.notes.NoteBook;
import dev.glintclient.notes.NoteBook.Line;
import dev.glintclient.notes.NoteBook.Note;
import dev.glintclient.theme.Theme;
import dev.glintclient.ui.Canvas;
import dev.glintclient.ui.Icon;
import dev.glintclient.ui.NotesScreen;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Notes and a calculator, opened over the game with a key. The notes are kept in a file
 * of their own, {@code glintclient-notes.json}, beside Glint's settings. Notes that are
 * pinned are drawn on the HUD: this feature's HUD element, placed in the HUD editor.
 */
public final class Notes extends HudElement {
	/** One line of the pinned block as drawn. */
	private record Row(String text, boolean title, boolean box, boolean checked) {
	}

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
	private static final int PADDING = 3;
	private static final int ROW = 10;
	private static final int BOX = 7;
	private static final int NOTE_GAP = 4;
	private static final int BACKDROP = 0x90000000;

	private static Notes instance;

	private final KeySetting key = setting(new KeySetting("key", "Open key", "Opens notes and the calculator over the game. The game goes on behind it.", KeySetting.NONE));
	private final ActionSetting open = setting(new ActionSetting("open", "Notes and calculator", "", index -> open(Minecraft.getInstance()), "Open"));

	{
		group("Pinned notes and materials");
	}

	private final FloatSetting pinnedWidth = setting(new FloatSetting("pinned-width", "Widest", "Longer lines are cut short.", 160f, 60f, 320f, 10f, " px"));
	private final FloatSetting pinnedLines = setting(new FloatSetting("pinned-lines", "Most lines of a note", "", 10f, 1f, 40f, 1f, ""));
	private final BoolSetting hideChecked = setting(new BoolSetting(
			"hide-checked", "Leave out ticked items", "A checklist item disappears from the HUD once it is ticked, and a material once you carry enough of it.", false));
	private final BoolSetting background = setting(new BoolSetting("background", "Background", "", true));
	private final ColorSetting titleColor = setting(new ColorSetting("title-color", "Title color", "", 0xFFF2C14E));
	private final ColorSetting textColor = setting(new ColorSetting("text-color", "Text color", "", 0xFFFFFFFF));
	private final BoolSetting textShadow = setting(new BoolSetting("text-shadow", "Text shadow", "", false));

	private final NoteBook book = new NoteBook();
	private final dev.glintclient.notes.MaterialBook materials = new dev.glintclient.notes.MaterialBook();
	private final NoteItems items = new NoteItems();
	private int shownMaterials = -1;
	private int shownInventory = -1;
	private final List<Row> rows = new ArrayList<>();
	private Path file;
	private KeyMapping mapping;
	private int shownVersion = -1;
	private String shownWorld;
	private boolean shownEditing;
	private boolean stale = true;
	private int width;
	private int height;
	private int saves;

	// What the overlay was last showing, for the next time it opens.
	public int tab;
	public int selected;
	public String calculation = "";
	public String converting = "";
	public int stackSize = 64;
	public final List<String> history = new ArrayList<>();
	public int selectedList;
	/** The crafting tab: the item being broken down (its id, or nothing) and how many. */
	public String craftItem = "";
	public String craftAmount = "1";

	public Notes() {
		super("notes", "Notes", "Notes with checklists, a calculator and an item count converter, over the game.", Category.QOL, false,
				new HudPosition(AnchorX.RIGHT, AnchorY.TOP, 4, 4, 1f));
		instance = this;
	}

	public static Notes get() {
		return instance;
	}

	@Override
	public Icon icon() {
		return Icon.NOTE;
	}

	public NoteBook book() {
		return book;
	}

	public dev.glintclient.notes.MaterialBook materials() {
		return materials;
	}

	/** What the notes ask of the game about items: how many are carried, names, recipes. */
	public NoteItems items() {
		return items;
	}

	/** The world or server the player is in, as notes are kept by; null outside one. */
	public static String world(Minecraft minecraft) {
		return minecraft.level == null ? null : CoordinatesHud.worldName(minecraft);
	}

	// ------------------------------------------------------------- the key

	public KeySetting key() {
		return key;
	}

	public void bind(KeyMapping openKey) {
		this.mapping = openKey;
		pull();
	}

	public void pull() {
		if (mapping != null) {
			key.adoptMain(mapping.saveString());
		}
	}

	/** Open the overlay. Does nothing outside a world, or with another screen open. */
	public void open(Minecraft minecraft) {
		if (minecraft.player == null || minecraft.gui.screen() instanceof NotesScreen) {
			return;
		}
		minecraft.setScreenAndShow(new NotesScreen(this));
	}

	@Override
	protected void settingChanged(Setting<?> setting) {
		stale = true;
		if (setting != key || mapping == null || mapping.saveString().equals(key.main())) {
			return;
		}
		try {
			mapping.setKey(InputConstants.getKey(key.main()));
		} catch (RuntimeException e) {
			pull();
			return;
		}
		KeyMapping.resetMapping();
		Minecraft.getInstance().options.save();
	}

	// ------------------------------------------------------------ the file

	/** Read the notes from their file. A file that can't be read is left where it is and the notes start empty. */
	public void load(Path path) {
		this.file = path;
		if (!Files.isRegularFile(path)) {
			return;
		}
		try {
			com.google.gson.JsonElement json = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8));
			book.fromJson(json);
			book.takeDirty();
			materials.fromJson(json.isJsonObject() ? json.getAsJsonObject().get("materials") : null);
			materials.takeDirty();
		} catch (IOException | JsonParseException | IllegalStateException e) {
			GlintClient.LOG.error("Couldn't read the notes in {}; starting with none and leaving the file alone", path, e);
			// Never written over: the next change goes to another file beside it.
			this.file = path.resolveSibling(path.getFileName() + ".new");
		}
	}

	/** Write the notes if they changed. Written to a temporary file first, so a crash part-way leaves the old file whole. */
	public void save() {
		// Both asked, so neither is left marked as changed.
		boolean changed = book.takeDirty() | materials.takeDirty();
		if (file == null || !changed) {
			return;
		}
		try {
			Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
			com.google.gson.JsonObject json = book.toJson();
			json.add("materials", materials.toJson());
			Files.writeString(temporary, GSON.toJson(json), StandardCharsets.UTF_8);
			Files.move(temporary, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			saves++;
		} catch (IOException e) {
			GlintClient.LOG.error("Couldn't save the notes to {}", file, e);
		}
	}

	// ------------------------------------------------------------- the HUD

	@Override
	protected void update(Minecraft minecraft) {
		String world = world(minecraft);
		boolean editing = minecraft.player == null || dev.glintclient.hud.HudManager.showingOff(minecraft);
		// The pinned materials say how many are left to get, so they follow the inventory too.
		int inventory = items.inventoryVersion(minecraft);
		if (!stale && book.version() == shownVersion && materials.version() == shownMaterials && inventory == shownInventory
				&& java.util.Objects.equals(world, shownWorld) && editing == shownEditing) {
			return;
		}
		stale = false;
		shownMaterials = materials.version();
		shownInventory = inventory;
		shownVersion = book.version();
		shownWorld = world;
		shownEditing = editing;
		rows.clear();
		Font font = minecraft.font;
		int widest = Math.round(pinnedWidth.get());
		int most = Math.round(pinnedLines.get());
		boolean skipTicked = hideChecked.get();
		for (Note note : book.visible(world)) {
			if (!note.pinned) {
				continue;
			}
			String progress = note.progress();
			rows.add(new Row(Canvas.fit(font, progress.isEmpty() ? note.name : note.name + "  " + progress, widest), true, false, false));
			int shown = 0;
			for (Line line : note.lines) {
				if (line.box && line.checked && skipTicked || line.text.isEmpty() && !line.box) {
					continue;
				}
				if (shown == most) {
					rows.add(new Row("...", false, false, false));
					break;
				}
				rows.add(new Row(Canvas.fit(font, line.text, widest - (line.box ? BOX + 3 : 0)), false, line.box, line.checked));
				shown++;
			}
		}
		java.util.function.ToLongFunction<String> have = id -> items.have(minecraft, id);
		for (dev.glintclient.notes.MaterialBook.Materials list : materials.visible(world)) {
			if (!list.pinned) {
				continue;
			}
			rows.add(new Row(Canvas.fit(font, list.name + "  " + list.progress(have), widest), true, false, false));
			int shown = 0;
			for (dev.glintclient.notes.MaterialBook.Entry entry : list.entries) {
				long missing = dev.glintclient.notes.MaterialBook.missing(entry, have);
				if (missing == 0 && skipTicked) {
					continue;
				}
				if (shown == most) {
					rows.add(new Row("...", false, false, false));
					break;
				}
				// What is still to get, in front, so it is not what a long name cuts off.
				String text = missing == 0 ? entry.label : missing + "  " + entry.label;
				rows.add(new Row(Canvas.fit(font, text, widest - BOX - 3), false, true, missing == 0));
				shown++;
			}
		}
		if (rows.isEmpty() && editing) {
			// Something to move in the HUD editor.
			rows.add(new Row("Pinned note", true, false, false));
			rows.add(new Row("Oak logs", false, true, true));
			rows.add(new Row("Glass", false, true, false));
		}
		width = 0;
		height = 0;
		for (int i = 0; i < rows.size(); i++) {
			Row row = rows.get(i);
			width = Math.max(width, font.width(row.text) + (row.box ? BOX + 3 : 0));
			height += ROW + (row.title && i > 0 ? NOTE_GAP : 0);
		}
		if (!rows.isEmpty()) {
			width += PADDING * 2;
			height += PADDING * 2 - 1;
		}
	}

	@Override
	public int width() {
		return width;
	}

	@Override
	public int height() {
		return height;
	}

	@Override
	protected void draw(GuiGraphicsExtractor graphics, Font font) {
		if (rows.isEmpty()) {
			return;
		}
		if (background.get()) {
			graphics.fill(0, 0, width, height, BACKDROP);
		}
		boolean shadow = textShadow.get();
		int text = textColor.get();
		int dim = text & 0x00FFFFFF | 0x80000000;
		int y = PADDING;
		for (int i = 0; i < rows.size(); i++) {
			Row row = rows.get(i);
			if (row.title && i > 0) {
				y += NOTE_GAP;
			}
			int x = PADDING;
			if (row.box) {
				box(graphics, x, y, row.checked, row.checked ? dim : text);
				x += BOX + 3;
			}
			graphics.text(font, row.text, x, y, row.title ? titleColor.get() : row.checked ? dim : text, shadow);
			y += ROW;
		}
	}

	/** A small checkbox, ticked or not. */
	public static void box(GuiGraphicsExtractor graphics, int x, int y, boolean checked, int color) {
		graphics.fill(x, y, x + BOX, y + 1, color);
		graphics.fill(x, y + BOX - 1, x + BOX, y + BOX, color);
		graphics.fill(x, y + 1, x + 1, y + BOX - 1, color);
		graphics.fill(x + BOX - 1, y + 1, x + BOX, y + BOX - 1, color);
		if (checked) {
			graphics.fill(x + 2, y + 2, x + BOX - 2, y + BOX - 2, Theme.ACCENT);
		}
	}

	// --------------------------------------------------------------- tests

	/** The pinned block as drawn, a line each: a title as it is, a line with "[x] " or "[ ] " in front if it has a box. */
	public String pinned() {
		StringBuilder out = new StringBuilder();
		for (Row row : rows) {
			if (out.length() > 0) {
				out.append('\n');
			}
			out.append(row.box ? row.checked ? "[x] " : "[ ] " : "").append(row.text);
		}
		return out.toString();
	}

	/** How many times the notes file has been written. */
	public int saves() {
		return saves;
	}
}
