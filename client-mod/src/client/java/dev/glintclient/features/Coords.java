package dev.glintclient.features;

import java.util.Locale;

/**
 * The arithmetic and wording of the coordinates HUD: numbers, the way faced, the matching
 * place in the other dimension, and the text that is copied. Free of game classes so it
 * can be unit-tested.
 */
public final class Coords {
	public static final String OVERWORLD = "minecraft:overworld";
	public static final String NETHER = "minecraft:the_nether";
	public static final String END = "minecraft:the_end";
	/** How many Overworld blocks one Nether block is. */
	public static final int NETHER_SCALE = 8;

	private static final String[] LETTERS = {"S", "SW", "W", "NW", "N", "NE", "E", "SE"};
	private static final String[] WORDS = {"South", "Southwest", "West", "Northwest", "North", "Northeast", "East", "Southeast"};

	private Coords() {
	}

	/** Which of the eight directions a yaw is, counted from south and going west: 0 south, 2 west, 4 north, 6 east. */
	public static int facing(float yaw) {
		return Math.floorMod(Math.round(yaw / 45f), 8);
	}

	/** The way a yaw faces as a letter or two (N, NE) or a word (North, Northeast). */
	public static String facingName(float yaw, boolean word) {
		int index = facing(yaw);
		return word ? WORDS[index] : LETTERS[index];
	}

	/** A coordinate as shown: the block it is in with no decimals, otherwise rounded to that many. */
	public static String number(double value, int decimals) {
		if (decimals <= 0) {
			return Long.toString((long) Math.floor(value));
		}
		String text = String.format(Locale.ROOT, "%." + decimals + "f", value);
		// A hair below zero rounds to "-0.0", which is just zero.
		return text.startsWith("-") && step(value, decimals) == 0 ? text.substring(1) : text;
	}

	/** What {@link #number} turns on: two values with the same step show the same text. */
	public static long step(double value, int decimals) {
		return decimals <= 0 ? (long) Math.floor(value) : Math.round(value * Math.pow(10, decimals));
	}

	/** Whether a dimension has a matching place in another one. */
	public static boolean hasOther(String dimension) {
		return OVERWORLD.equals(dimension) || NETHER.equals(dimension);
	}

	/** The dimension whose coordinates match this one's: the Nether for the Overworld and the other way round. */
	public static String otherDimension(String dimension) {
		return NETHER.equals(dimension) ? OVERWORLD : NETHER;
	}

	/** An X or Z in the matching dimension: eight times as far from the Nether, an eighth from the Overworld. */
	public static double toOther(String dimension, double value) {
		return NETHER.equals(dimension) ? value * NETHER_SCALE : value / NETHER_SCALE;
	}

	/**
	 * A biome's name in words: what the game's language file calls it ({@code biome.minecraft.plains}
	 * is "Plains"), or for a biome with no such entry (a data pack's) its id tidied up, each word capitalized.
	 */
	public static String biomeName(String namespace, String path, java.util.function.Predicate<String> translated,
			java.util.function.UnaryOperator<String> translate) {
		String key = "biome." + namespace + "." + path.replace('/', '.');
		if (translated.test(key)) {
			return translate.apply(key);
		}
		StringBuilder name = new StringBuilder();
		for (String word : path.substring(path.lastIndexOf('/') + 1).split("_")) {
			if (!word.isEmpty()) {
				name.append(name.length() > 0 ? " " : "").append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
			}
		}
		return name.length() > 0 ? name.toString() : "Unknown";
	}

	/** A dimension's name in words: Overworld, Nether, End, or its id tidied up for another mod's. */
	public static String dimensionName(String dimension) {
		if (dimension == null || dimension.isEmpty()) {
			return "Unknown";
		}
		return switch (dimension) {
			case OVERWORLD -> "Overworld";
			case NETHER -> "Nether";
			case END -> "End";
			default -> {
				String path = dimension.substring(dimension.indexOf(':') + 1).replace('_', ' ').replace('/', ' ').trim();
				yield path.isEmpty() ? dimension : Character.toUpperCase(path.charAt(0)) + path.substring(1);
			}
		};
	}

	/**
	 * Fill in a copy format. {@code {x}}, {@code {y}} and {@code {z}} are the position,
	 * {@code {dim}} the dimension's name and {@code {facing}} the way faced; anything else
	 * is kept as typed.
	 */
	public static String fill(String format, String x, String y, String z, String dimension, String facing) {
		return format
				.replace("{x}", x)
				.replace("{y}", y)
				.replace("{z}", z)
				.replace("{dim}", dimension)
				.replace("{facing}", facing);
	}
}
