package dev.glintclient.config;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Positions the player saved, each with a name, the world or server it is in and its
 * dimension. The menu lists them to rename, copy and delete.
 *
 * <p>The setting's own value is just a counter that goes up with every change.
 */
public final class PlacesSetting extends Setting<Integer> {
	public static final int MAX_PLACES = 200;
	public static final int MAX_NAME = 32;

	/** One saved position. Unchanging: a rename makes a new one. */
	public record Place(String name, String world, String dimension, int x, int y, int z) {
		public Place renamed(String newName) {
			return new Place(newName, world, dimension, x, y, z);
		}
	}

	private final List<Place> places = new ArrayList<>();
	private Supplier<Place> here = () -> null;
	private Supplier<String> world = () -> null;
	private Function<Place, String> copyText = place -> place.x() + " " + place.y() + " " + place.z();

	public PlacesSetting(String id, String name, String description) {
		super(id, name, description, 0);
	}

	/**
	 * @param here     where the player is now, named for the list, or null outside a world
	 * @param world    the world or server the player is in, or null outside one
	 * @param copyText what copying a place puts on the clipboard
	 */
	public void source(Supplier<Place> here, Supplier<String> world, Function<Place, String> copyText) {
		this.here = here;
		this.world = world;
		this.copyText = copyText;
	}

	public List<Place> places() {
		return Collections.unmodifiableList(places);
	}

	public boolean full() {
		return places.size() >= MAX_PLACES;
	}

	/** Whether there is a position to save: the player is in a world and the list has room. */
	public boolean canSave() {
		return !full() && world.get() != null;
	}

	/** The world or server the player is in now, or null. */
	public String currentWorld() {
		return world.get();
	}

	/** Save where the player is. Returns its index, or -1 if there is nowhere to save or no room. */
	public int saveHere() {
		Place place = full() ? null : here.get();
		return place == null ? -1 : add(place);
	}

	/** Add a place. Returns its index, or -1 if the list is full. */
	public int add(Place place) {
		if (full() || place == null) {
			return -1;
		}
		places.add(clean(place));
		bump();
		return places.size() - 1;
	}

	public void rename(int index, String name) {
		if (index < 0 || index >= places.size()) {
			return;
		}
		String cleaned = cleanName(name);
		// A name wiped out keeps the old one: every place has a name.
		if (!cleaned.isEmpty() && !cleaned.equals(places.get(index).name())) {
			places.set(index, places.get(index).renamed(cleaned));
			bump();
		}
	}

	public void remove(int index) {
		if (index >= 0 && index < places.size()) {
			places.remove(index);
			bump();
		}
	}

	/** What copying this place puts on the clipboard. */
	public String copyText(int index) {
		return index >= 0 && index < places.size() ? copyText.apply(places.get(index)) : "";
	}

	/** A name not used yet in this world: "Place 1", "Place 2" and so on. */
	public String freeName(String inWorld) {
		for (int number = 1; ; number++) {
			String candidate = "Place " + number;
			boolean taken = false;
			for (Place place : places) {
				if (place.world().equals(inWorld) && place.name().equalsIgnoreCase(candidate)) {
					taken = true;
					break;
				}
			}
			if (!taken) {
				return candidate;
			}
		}
	}

	/**
	 * The places in the order the menu lists them, as indexes into {@link #places}: the
	 * ones in this world first, then the rest, each group in the order saved.
	 */
	public int[] order(String inWorld) {
		int[] order = new int[places.size()];
		int at = 0;
		for (int pass = 0; pass < 2; pass++) {
			for (int i = 0; i < places.size(); i++) {
				boolean local = places.get(i).world().equals(inWorld);
				if (local == (pass == 0)) {
					order[at++] = i;
				}
			}
		}
		return order;
	}

	private static String cleanName(String name) {
		String trimmed = name == null ? "" : name.replaceAll("[\\r\\n]+", " ").trim();
		return trimmed.length() > MAX_NAME ? trimmed.substring(0, MAX_NAME).trim() : trimmed;
	}

	private static Place clean(Place place) {
		String name = cleanName(place.name());
		return new Place(
				name.isEmpty() ? "Place" : name,
				place.world() == null ? "" : place.world(),
				place.dimension() == null ? "" : place.dimension(),
				place.x(), place.y(), place.z());
	}

	private void bump() {
		// Never back to zero, which means "reset".
		set(get() == Integer.MAX_VALUE ? 1 : get() + 1);
	}

	@Override
	public JsonElement toJson() {
		JsonArray json = new JsonArray();
		for (Place place : places) {
			JsonObject one = new JsonObject();
			one.addProperty("name", place.name());
			one.addProperty("world", place.world());
			one.addProperty("dimension", place.dimension());
			one.addProperty("x", place.x());
			one.addProperty("y", place.y());
			one.addProperty("z", place.z());
			json.add(one);
		}
		return json;
	}

	@Override
	public void fromJson(JsonElement json) {
		if (json == null || !json.isJsonArray()) {
			return;
		}
		List<Place> read = new ArrayList<>();
		for (JsonElement element : json.getAsJsonArray()) {
			if (read.size() >= MAX_PLACES || !element.isJsonObject()) {
				continue;
			}
			JsonObject one = element.getAsJsonObject();
			if (!isNumber(one.get("x")) || !isNumber(one.get("y")) || !isNumber(one.get("z"))) {
				continue;
			}
			read.add(clean(new Place(
					string(one.get("name")), string(one.get("world")), string(one.get("dimension")),
					one.get("x").getAsInt(), one.get("y").getAsInt(), one.get("z").getAsInt())));
		}
		if (!read.equals(places)) {
			places.clear();
			places.addAll(read);
			bump();
		}
	}

	private static boolean isNumber(JsonElement element) {
		return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber();
	}

	private static String string(JsonElement element) {
		return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString() ? element.getAsString() : "";
	}
}
