package dev.glintclient.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

/**
 * A small square drawing made of on and off cells, such as a crosshair. It is held and
 * saved as its {@link GridCode}, which is also what players share; the cells are decoded
 * once per change. The menu shows it as a pixel editor with the presets beside it.
 */
public final class GridSetting extends Setting<String> {
	/** A ready-made drawing to start from. */
	public record Preset(String name, String code) {
	}

	private final int size;
	private final Preset[] presets;
	private boolean[] cells;
	private String cellsOf;

	public GridSetting(String id, String name, String description, int size, String defaultCode, Preset... presets) {
		super(id, name, description, defaultCode);
		if (GridCode.decode(defaultCode, size * size) == null) {
			throw new IllegalArgumentException("not a " + size + "x" + size + " drawing: " + defaultCode);
		}
		this.size = size;
		this.presets = presets;
	}

	/** How many cells wide and tall the drawing is. */
	public int size() {
		return size;
	}

	public Preset[] presets() {
		return presets;
	}

	/** The drawing's cells, row by row. Not to be changed: use {@link #paint}. */
	public boolean[] cells() {
		String code = get();
		if (!code.equals(cellsOf)) {
			cells = GridCode.decode(code, size * size);
			cellsOf = code;
		}
		return cells;
	}

	public boolean cell(int x, int y) {
		return cells()[y * size + x];
	}

	public void paint(int x, int y, boolean on) {
		if (x < 0 || y < 0 || x >= size || y >= size || cell(x, y) == on) {
			return;
		}
		boolean[] changed = cells().clone();
		changed[y * size + x] = on;
		set(GridCode.encode(changed));
	}

	public void clear() {
		set(GridCode.encode(new boolean[size * size]));
	}

	/** Take a pasted code. Returns false, changing nothing, if it isn't a drawing of this size. */
	public boolean offer(String code) {
		boolean[] decoded = GridCode.decode(code, size * size);
		if (decoded == null) {
			return false;
		}
		// Stored in the form encode() writes, whatever spacing came with the paste.
		set(GridCode.encode(decoded));
		return true;
	}

	@Override
	protected String sanitize(String candidate) {
		return GridCode.decode(candidate, size * size) == null ? get() : candidate.strip();
	}

	@Override
	public JsonElement toJson() {
		return new JsonPrimitive(get());
	}

	@Override
	public void fromJson(JsonElement json) {
		if (json != null && json.isJsonPrimitive() && json.getAsJsonPrimitive().isString()) {
			offer(json.getAsString());
		}
	}
}
