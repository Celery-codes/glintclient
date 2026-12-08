package dev.glintclient.setup;

import dev.glintclient.config.Setting;
import dev.glintclient.feature.Feature;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * What the first-time setup knows that the features don't say themselves: which of them
 * a way of playing turns on, and which few of a feature's settings matter enough to be
 * on its slide before "All settings" is asked for.
 *
 * <p>Everything is by id, and an id that no longer exists is passed over, so renaming a
 * feature or a setting can't break the setup; a unit test keeps the lists honest.
 */
public final class SetupPlan {
	/** The ways of playing Quick setup offers. Each turns its features on and leaves the rest as they were. */
	public enum Playstyle {
		PVP("PvP", "Fights and minigames: see your keys, your armor and your effects, and aim with your own crosshair.",
				"Keys, armor and effects on screen, and your own crosshair.",
				"fps", "keystrokes", "armor", "potions", "crosshair", "hit-color", "sprint", "zoom", "fullbright", "tab-list", "performance"),
		SURVIVAL("Survival", "Long worlds and servers with friends: where you are, what you are wearing, and a tidier chat.",
				"Coordinates, armor, map previews and a tidier chat.",
				"fps", "coordinates", "armor", "potions", "zoom", "fullbright", "sprint", "map-previews", "chat", "chat-tweaks", "tab-list",
				"performance"),
		BUILDING("Building", "Creative and big projects: a free camera, mixed block placing, notes and a clear look at every block.",
				"Free camera, mixed block placing, notes and block outlines.",
				"fps", "coordinates", "zoom", "fullbright", "freecam", "texture-builder", "notes", "block-outline", "map-previews", "sprint",
				"performance"),
		ALL_ROUND("A bit of everything", "The things most people keep on, whatever they play.",
				"What most people keep on, whatever they play.",
				"fps", "coordinates", "armor", "potions", "zoom", "fullbright", "sprint", "chat-tweaks", "tab-list", "performance");

		public final String label;
		public final String blurb;
		/** The same in a line, for where there is no room for more. */
		public final String brief;
		private final List<String> features;

		Playstyle(String label, String blurb, String brief, String... features) {
			this.label = label;
			this.blurb = blurb;
			this.brief = brief;
			this.features = List.of(features);
		}

		/** The ids of the features this turns on. */
		public List<String> featureIds() {
			return features;
		}

		/** The features this turns on, out of those there are, in the order they are listed in. */
		public List<Feature> features(List<Feature> all) {
			List<Feature> found = new ArrayList<>();
			for (Feature feature : all) {
				if (features.contains(feature.id) && feature.toggleable()) {
					found.add(feature);
				}
			}
			return found;
		}

		/** Turn this way of playing's features on. Nothing is turned off: a preset's own choices stay. */
		public void apply(List<Feature> all) {
			for (Feature feature : features(all)) {
				feature.enabled.set(true);
			}
		}
	}

	/** How many settings a slide shows when nothing was picked for its feature. */
	private static final int UNPICKED = 5;

	/** The settings on a feature's slide, by the feature's id. */
	private static final Map<String, List<String>> KEY = Map.ofEntries(
			Map.entry("fps", List.of("label")),
			Map.entry("coordinates", List.of("layout", "direction", "biome", "decimals", "other-dimension")),
			Map.entry("potions", List.of("style", "show-name", "show-time", "layout", "warning")),
			Map.entry("armor", List.of("layout", "text-side", "hide-empty", "color-by-durability", "warning")),
			Map.entry("keystrokes", List.of("mouse", "jump", "pressed_color", "text_color")),
			Map.entry("velocity", List.of("unit", "show-horizontal", "show-vertical", "show-total", "show-graph")),
			Map.entry("tnt-timer", List.of("show-label", "size", "unit", "show-list", "show-radius")),
			Map.entry("map-previews", List.of("tooltip", "tooltip-size", "in-slots", "hotbar")),
			Map.entry("texture-builder", List.of("key", "mode", "restock")),
			Map.entry("notes", List.of("key", "background", "text-shadow")),
			Map.entry("tab-list", List.of("mode", "animate", "heads", "ping", "max-players")),
			Map.entry("sprint", List.of("sprint-mode", "sprint-key", "sneak-mode", "sneak-key", "indicator")),
			Map.entry("zoom", List.of("key", "mode", "level", "scroll", "easing")),
			Map.entry("freecam", List.of("key", "speed", "exit-on-damage", "show-player")),
			Map.entry("autoclicker", List.of("clicks", "cps", "activation", "key")),
			Map.entry("chat", List.of("tabs-on", "copy", "heads", "smooth-messages", "background")),
			Map.entry("chat-tweaks", List.of("compact", "timestamps", "highlight-name", "name-color-on")),
			Map.entry("crosshair", List.of("shape", "color", "scale", "outline", "dynamic")),
			Map.entry("hit-color", List.of("show", "mob-color", "player-color", "fade")),
			Map.entry("hitboxes", List.of("key", "distance", "mark-target", "eye-line")),
			Map.entry("nametags", List.of("background", "shadow", "scale", "own")),
			Map.entry("particles", List.of("multiplier", "always-crit", "always-sharp", "hide-own-effects")),
			Map.entry("time", List.of("mode", "fixed", "smooth")),
			Map.entry("weather", List.of("kind", "intensity", "snow-anywhere")),
			Map.entry("motion-blur", List.of("strength", "pause-for-shaders")),
			Map.entry("fullbright", List.of("mode", "gamma", "toggle-key")),
			Map.entry("block-outline", List.of("lines", "color", "thickness", "fill", "fill-color")),
			Map.entry("glint-capes", List.of("others", "wavy", "wave")));

	private SetupPlan() {
	}

	/** The ids picked for a feature's slide, or null if none were. For the test that checks them. */
	public static List<String> pickedIds(String featureId) {
		return KEY.get(featureId);
	}

	/**
	 * The settings a feature's slide starts with: the ones picked for it, in the order
	 * the feature lists them, or its first few where nothing was picked.
	 */
	public static List<Setting<?>> keySettings(Feature feature) {
		List<String> picked = KEY.get(feature.id);
		List<Setting<?>> key = new ArrayList<>();
		for (Setting<?> setting : feature.settings()) {
			if (picked == null ? key.size() < UNPICKED : picked.contains(setting.id())) {
				key.add(setting);
			}
		}
		return key;
	}
}
