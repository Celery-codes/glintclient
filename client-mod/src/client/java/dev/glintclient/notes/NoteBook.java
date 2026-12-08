package dev.glintclient.notes;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The player's notes: each with a name, lines of text of which any can be a checklist
 * item, and where it belongs (everywhere, or one world or server). Free of game classes.
 */
public final class NoteBook {
	public static final int MAX_NOTES = 200;
	public static final int MAX_LINES = 200;
	public static final int MAX_NAME = 40;
	public static final int MAX_TEXT = 200;
	/** The world of a note that is shown everywhere. */
	public static final String GLOBAL = "";

	/** One line of a note. */
	public static final class Line {
		public String text = "";
		/** Whether the line is a checklist item, with a box in front. */
		public boolean box;
		public boolean checked;

		Line(String text, boolean box, boolean checked) {
			this.text = text;
			this.box = box;
			this.checked = checked;
		}
	}

	public static final class Note {
		public String name;
		/** The world or server it belongs to, or {@link #GLOBAL}. */
		public String world;
		public boolean pinned;
		public final List<Line> lines = new ArrayList<>();

		Note(String name, String world) {
			this.name = name;
			this.world = world;
		}

		public boolean global() {
			return world.isEmpty();
		}

		/** How many checklist items it has, and how many of them are ticked, as "2/5"; nothing with none. */
		public String progress() {
			int boxes = 0;
			int ticked = 0;
			for (Line line : lines) {
				if (line.box) {
					boxes++;
					if (line.checked) {
						ticked++;
					}
				}
			}
			return boxes == 0 ? "" : ticked + "/" + boxes;
		}
	}

	private final List<Note> notes = new ArrayList<>();
	/** Goes up with every change, so what is drawn from the notes knows when to look again. */
	private int version;
	private boolean dirty;

	public List<Note> notes() {
		return Collections.unmodifiableList(notes);
	}

	public int version() {
		return version;
	}

	/** Something about a note was changed from outside (its text, a tick): note it for saving and redrawing. */
	public void changed() {
		version++;
		dirty = true;
	}

	/** Whether there is something to save; asking clears it. */
	public boolean takeDirty() {
		boolean was = dirty;
		dirty = false;
		return was;
	}

	/** The notes shown in a world: the ones for everywhere, then that world's. */
	public List<Note> visible(String world) {
		List<Note> out = new ArrayList<>();
		for (Note note : notes) {
			if (note.global()) {
				out.add(note);
			}
		}
		if (world != null && !world.isEmpty()) {
			for (Note note : notes) {
				if (note.world.equals(world)) {
					out.add(note);
				}
			}
		}
		return out;
	}

	/** A name no note shown in this world has: "Note 1", "Note 2" and so on. */
	public String freeName(String world) {
		List<Note> shown = visible(world);
		for (int number = 1; ; number++) {
			String candidate = "Note " + number;
			boolean taken = false;
			for (Note note : shown) {
				taken |= note.name.equalsIgnoreCase(candidate);
			}
			if (!taken) {
				return candidate;
			}
		}
	}

	/** A new note with one empty line, or null if there is no room for another. */
	public Note add(String name, String world) {
		if (notes.size() >= MAX_NOTES) {
			return null;
		}
		String cleaned = cleanName(name);
		Note note = new Note(cleaned.isEmpty() ? "Note" : cleaned, world == null ? GLOBAL : world);
		note.lines.add(new Line("", false, false));
		notes.add(note);
		changed();
		return note;
	}

	public void remove(Note note) {
		if (notes.remove(note)) {
			changed();
		}
	}

	public void rename(Note note, String name) {
		String cleaned = cleanName(name);
		if (!cleaned.isEmpty() && !cleaned.equals(note.name)) {
			note.name = cleaned;
			changed();
		}
	}

	/** A new line after a position (-1 for the top). Returns its position, or -1 if the note is full. */
	public int addLine(Note note, int after, boolean box) {
		if (note.lines.size() >= MAX_LINES) {
			return -1;
		}
		int at = Math.clamp(after + 1, 0, note.lines.size());
		note.lines.add(at, new Line("", box, false));
		changed();
		return at;
	}

	/** Take a line out. A note always keeps one line, so its last is emptied instead. */
	public void removeLine(Note note, int index) {
		if (index < 0 || index >= note.lines.size()) {
			return;
		}
		if (note.lines.size() == 1) {
			Line only = note.lines.get(0);
			only.text = "";
			only.checked = false;
		} else {
			note.lines.remove(index);
		}
		changed();
	}

	public void setText(Note note, int index, String text) {
		if (index < 0 || index >= note.lines.size()) {
			return;
		}
		String cleaned = cleanText(text);
		if (!cleaned.equals(note.lines.get(index).text)) {
			note.lines.get(index).text = cleaned;
			changed();
		}
	}

	private static String cleanName(String name) {
		String trimmed = name == null ? "" : name.replaceAll("[\\r\\n]+", " ").trim();
		return trimmed.length() > MAX_NAME ? trimmed.substring(0, MAX_NAME).trim() : trimmed;
	}

	private static String cleanText(String text) {
		String flat = text == null ? "" : text.replaceAll("[\\r\\n]+", " ");
		return flat.length() > MAX_TEXT ? flat.substring(0, MAX_TEXT) : flat;
	}

	// ---------------------------------------------------------------- file

	public JsonObject toJson() {
		JsonObject json = new JsonObject();
		JsonArray all = new JsonArray();
		for (Note note : notes) {
			JsonObject one = new JsonObject();
			one.addProperty("name", note.name);
			one.addProperty("world", note.world);
			one.addProperty("pinned", note.pinned);
			JsonArray lines = new JsonArray();
			for (Line line : note.lines) {
				JsonObject each = new JsonObject();
				each.addProperty("text", line.text);
				if (line.box) {
					each.addProperty("checked", line.checked);
				}
				lines.add(each);
			}
			one.add("lines", lines);
			all.add(one);
		}
		json.add("notes", all);
		return json;
	}

	/** Read notes saved earlier, in place of the ones held. Anything of the wrong shape is left out. */
	public void fromJson(JsonElement json) {
		notes.clear();
		version++;
		if (json == null || !json.isJsonObject() || !json.getAsJsonObject().has("notes") || !json.getAsJsonObject().get("notes").isJsonArray()) {
			return;
		}
		for (JsonElement element : json.getAsJsonObject().getAsJsonArray("notes")) {
			if (notes.size() >= MAX_NOTES || !element.isJsonObject()) {
				continue;
			}
			JsonObject one = element.getAsJsonObject();
			String name = cleanName(string(one.get("name")));
			Note note = new Note(name.isEmpty() ? "Note" : name, string(one.get("world")));
			note.pinned = bool(one.get("pinned"));
			JsonElement lines = one.get("lines");
			if (lines != null && lines.isJsonArray()) {
				for (JsonElement each : lines.getAsJsonArray()) {
					if (note.lines.size() >= MAX_LINES || !each.isJsonObject()) {
						continue;
					}
					JsonElement checked = each.getAsJsonObject().get("checked");
					note.lines.add(new Line(cleanText(string(each.getAsJsonObject().get("text"))), checked != null, bool(checked)));
				}
			}
			if (note.lines.isEmpty()) {
				note.lines.add(new Line("", false, false));
			}
			notes.add(note);
		}
	}

	private static String string(JsonElement element) {
		return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString() ? element.getAsString() : "";
	}

	private static boolean bool(JsonElement element) {
		return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isBoolean() && element.getAsBoolean();
	}
}
