package dev.glintclient.notes;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.ToLongFunction;

/**
 * Lists of materials: items with how many are needed. How many the player has is asked
 * of the game each time, so nothing about that is kept here. Free of game classes.
 */
public final class MaterialBook {
	public static final int MAX_LISTS = 100;
	public static final int MAX_ENTRIES = 500;
	public static final int MAX_NAME = 40;
	public static final long MAX_NEEDED = 100_000_000L;

	/** One material. */
	public static final class Entry {
		/** The item's id, such as {@code minecraft:oak_log}; empty for a name no item was found for. */
		public final String item;
		/** What it is called in the list. */
		public final String label;
		public long needed;

		Entry(String item, String label, long needed) {
			this.item = item;
			this.label = label;
			this.needed = needed;
		}

		/** Whether it is an item the game knows, so how many the player has can be counted. */
		public boolean known() {
			return !item.isEmpty();
		}
	}

	public static final class Materials {
		public String name;
		/** The world or server it belongs to, or {@link NoteBook#GLOBAL}. */
		public String world;
		public boolean pinned;
		public final List<Entry> entries = new ArrayList<>();

		Materials(String name, String world) {
			this.name = name;
			this.world = world;
		}

		public boolean global() {
			return world.isEmpty();
		}

		/** The entry for an item, or null. */
		public Entry find(String item) {
			for (Entry entry : entries) {
				if (entry.known() && entry.item.equals(item)) {
					return entry;
				}
			}
			return null;
		}

		/** How many of the entries the player has enough of, as "2/5". */
		public String progress(ToLongFunction<String> have) {
			int done = 0;
			for (Entry entry : entries) {
				if (missing(entry, have) == 0) {
					done++;
				}
			}
			return done + "/" + entries.size();
		}
	}

	/** How many of an entry are still to get. An entry the game doesn't know counts as all missing. */
	public static long missing(Entry entry, ToLongFunction<String> have) {
		return entry.known() ? Math.max(0, entry.needed - have.applyAsLong(entry.item)) : entry.needed;
	}

	private final List<Materials> lists = new ArrayList<>();
	private int version;
	private boolean dirty;

	public List<Materials> lists() {
		return Collections.unmodifiableList(lists);
	}

	public int version() {
		return version;
	}

	public void changed() {
		version++;
		dirty = true;
	}

	public boolean takeDirty() {
		boolean was = dirty;
		dirty = false;
		return was;
	}

	/** The lists shown in a world: the ones for everywhere, then that world's. */
	public List<Materials> visible(String world) {
		List<Materials> out = new ArrayList<>();
		for (Materials list : lists) {
			if (list.global()) {
				out.add(list);
			}
		}
		if (world != null && !world.isEmpty()) {
			for (Materials list : lists) {
				if (list.world.equals(world)) {
					out.add(list);
				}
			}
		}
		return out;
	}

	public String freeName(String world) {
		List<Materials> shown = visible(world);
		for (int number = 1; ; number++) {
			String candidate = "List " + number;
			boolean taken = false;
			for (Materials list : shown) {
				taken |= list.name.equalsIgnoreCase(candidate);
			}
			if (!taken) {
				return candidate;
			}
		}
	}

	/** A new, empty list, or null if there is no room for another. */
	public Materials add(String name, String world) {
		if (lists.size() >= MAX_LISTS) {
			return null;
		}
		String cleaned = cleanName(name);
		Materials list = new Materials(cleaned.isEmpty() ? "List" : cleaned, world == null ? NoteBook.GLOBAL : world);
		lists.add(list);
		changed();
		return list;
	}

	public void remove(Materials list) {
		if (lists.remove(list)) {
			changed();
		}
	}

	public void rename(Materials list, String name) {
		String cleaned = cleanName(name);
		if (!cleaned.isEmpty() && !cleaned.equals(list.name)) {
			list.name = cleaned;
			changed();
		}
	}

	/**
	 * Put an item on a list. An item already on it has the amount added to what it needs.
	 * Returns the entry, or null if the amount is nothing or the list is full.
	 */
	public Entry put(Materials list, String item, String label, long amount) {
		if (amount <= 0) {
			return null;
		}
		Entry existing = item.isEmpty() ? null : list.find(item);
		if (existing != null) {
			existing.needed = Math.min(MAX_NEEDED, existing.needed + amount);
			changed();
			return existing;
		}
		if (list.entries.size() >= MAX_ENTRIES) {
			return null;
		}
		Entry entry = new Entry(item, label == null || label.isBlank() ? item : label.trim(), Math.min(MAX_NEEDED, amount));
		list.entries.add(entry);
		changed();
		return entry;
	}

	/** Change how many of an entry are needed. Nothing or less leaves it as it was. */
	public void setNeeded(Entry entry, long needed) {
		if (needed > 0 && needed != entry.needed) {
			entry.needed = Math.min(MAX_NEEDED, needed);
			changed();
		}
	}

	public void removeEntry(Materials list, int index) {
		if (index >= 0 && index < list.entries.size()) {
			list.entries.remove(index);
			changed();
		}
	}

	private static String cleanName(String name) {
		String trimmed = name == null ? "" : name.replaceAll("[\\r\\n]+", " ").trim();
		return trimmed.length() > MAX_NAME ? trimmed.substring(0, MAX_NAME).trim() : trimmed;
	}

	// ---------------------------------------------------------------- file

	public JsonArray toJson() {
		JsonArray all = new JsonArray();
		for (Materials list : lists) {
			JsonObject one = new JsonObject();
			one.addProperty("name", list.name);
			one.addProperty("world", list.world);
			one.addProperty("pinned", list.pinned);
			JsonArray entries = new JsonArray();
			for (Entry entry : list.entries) {
				JsonObject each = new JsonObject();
				each.addProperty("item", entry.item);
				each.addProperty("label", entry.label);
				each.addProperty("needed", entry.needed);
				entries.add(each);
			}
			one.add("entries", entries);
			all.add(one);
		}
		return all;
	}

	/** Read lists saved earlier, in place of the ones held. Anything of the wrong shape is left out. */
	public void fromJson(JsonElement json) {
		lists.clear();
		version++;
		if (json == null || !json.isJsonArray()) {
			return;
		}
		for (JsonElement element : json.getAsJsonArray()) {
			if (lists.size() >= MAX_LISTS || !element.isJsonObject()) {
				continue;
			}
			JsonObject one = element.getAsJsonObject();
			String name = cleanName(string(one.get("name")));
			Materials list = new Materials(name.isEmpty() ? "List" : name, string(one.get("world")));
			JsonElement pinned = one.get("pinned");
			list.pinned = pinned != null && pinned.isJsonPrimitive() && pinned.getAsJsonPrimitive().isBoolean() && pinned.getAsBoolean();
			JsonElement entries = one.get("entries");
			if (entries != null && entries.isJsonArray()) {
				for (JsonElement each : entries.getAsJsonArray()) {
					if (list.entries.size() >= MAX_ENTRIES || !each.isJsonObject()) {
						continue;
					}
					JsonObject entry = each.getAsJsonObject();
					JsonElement needed = entry.get("needed");
					if (needed == null || !needed.isJsonPrimitive() || !needed.getAsJsonPrimitive().isNumber() || needed.getAsLong() <= 0) {
						continue;
					}
					String item = string(entry.get("item"));
					String label = string(entry.get("label"));
					if (item.isEmpty() && label.isEmpty()) {
						continue;
					}
					list.entries.add(new Entry(item, label.isEmpty() ? item : label, Math.min(MAX_NEEDED, needed.getAsLong())));
				}
			}
			lists.add(list);
		}
	}

	private static String string(JsonElement element) {
		return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString() ? element.getAsString() : "";
	}
}
