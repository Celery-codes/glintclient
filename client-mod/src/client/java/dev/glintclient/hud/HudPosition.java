package dev.glintclient.hud;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Locale;

/**
 * Where a HUD element sits: a corner or edge of the screen to hang from, a distance from
 * it, and a size. Anchoring is what keeps an element in its corner when the window is
 * resized or the GUI scale changes.
 */
public final class HudPosition {
	public enum AnchorX { LEFT, CENTER, RIGHT }

	public enum AnchorY { TOP, MIDDLE, BOTTOM }

	public static final float MIN_SCALE = 0.5f;
	public static final float MAX_SCALE = 2.5f;

	public AnchorX anchorX;
	public AnchorY anchorY;
	/** Distance from the anchor, in GUI pixels. For CENTER/MIDDLE, an offset from centered. */
	public int offsetX;
	public int offsetY;
	public float scale;

	public HudPosition(AnchorX anchorX, AnchorY anchorY, int offsetX, int offsetY, float scale) {
		this.anchorX = anchorX;
		this.anchorY = anchorY;
		this.offsetX = offsetX;
		this.offsetY = offsetY;
		this.scale = scale;
	}

	public HudPosition copy() {
		return new HudPosition(anchorX, anchorY, offsetX, offsetY, scale);
	}

	public void set(HudPosition other) {
		anchorX = other.anchorX;
		anchorY = other.anchorY;
		offsetX = other.offsetX;
		offsetY = other.offsetY;
		scale = other.scale;
	}

	public static float clampScale(float scale) {
		return Math.clamp(Math.round(scale * 20f) / 20f, MIN_SCALE, MAX_SCALE);
	}

	public JsonObject toJson() {
		JsonObject json = new JsonObject();
		json.addProperty("anchor_x", anchorX.name().toLowerCase(Locale.ROOT));
		json.addProperty("anchor_y", anchorY.name().toLowerCase(Locale.ROOT));
		json.addProperty("x", offsetX);
		json.addProperty("y", offsetY);
		json.addProperty("scale", scale);
		return json;
	}

	/** Apply saved values, ignoring any that are missing or malformed. */
	public void fromJson(JsonObject json) {
		if (json == null) {
			return;
		}
		anchorX = enumValue(AnchorX.class, json.get("anchor_x"), anchorX);
		anchorY = enumValue(AnchorY.class, json.get("anchor_y"), anchorY);
		offsetX = intValue(json.get("x"), offsetX);
		offsetY = intValue(json.get("y"), offsetY);
		JsonElement savedScale = json.get("scale");
		if (isNumber(savedScale)) {
			scale = clampScale(savedScale.getAsFloat());
		}
	}

	private static boolean isNumber(JsonElement element) {
		return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber();
	}

	private static int intValue(JsonElement element, int fallback) {
		return isNumber(element) ? element.getAsInt() : fallback;
	}

	private static <E extends Enum<E>> E enumValue(Class<E> type, JsonElement element, E fallback) {
		if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
			return fallback;
		}
		for (E option : type.getEnumConstants()) {
			if (option.name().equalsIgnoreCase(element.getAsString())) {
				return option;
			}
		}
		return fallback;
	}
}
