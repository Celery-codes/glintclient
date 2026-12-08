package dev.glintclient.perf;

import net.minecraft.core.BlockPos;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Glint's performance tweaks, and whether each is on. Players get one switch for all of
 * them ({@link #master}, the Performance feature); the benchmark switches them one at a
 * time to measure each. A hook asks {@link #on} and otherwise leaves the game alone.
 *
 * <p>Every tweak here does the same work as the game, less often: it remembers an answer
 * for as long as the answer cannot have changed (one game tick, usually) instead of
 * working it out again every frame. None changes what is drawn.
 */
public final class Tweaks {
	/** Every tweak, for the benchmark to pick from. */
	public enum Tweak {
		/** A particle's light is looked up once a tick, not once a frame: it only moves on ticks. */
		PARTICLE_LIGHT,
		/** A particle moving through nothing but air skips the game's collision search. */
		PARTICLE_COLLISION,
		/** Where rain and snow fall, how high the ground is and how bright it is: once a tick, not once a frame. */
		RAIN_COLUMNS,
		/** The F3 screen's lines are put together once a tick and shown again on the frames between. */
		DEBUG_SCREEN,
		/** Text drawn as a plain string is put in display order once and remembered. */
		TEXT_ORDER,
		/** The letters of a plain string, laid out and ready to draw, are kept while the same string is drawn in the same place. */
		TEXT_PREPARED;

		boolean enabled = true;
	}

	/** The player's switch. */
	public static boolean master;
	/** Set by the benchmark, which then owns {@link #master}. */
	public static boolean benchmarking;
	/** Counts game ticks; an answer remembered under one number is good until the next. */
	public static int tick;

	private Tweaks() {
	}

	public static boolean on(Tweak tweak) {
		return master && tweak.enabled;
	}

	/** For the benchmark: this tweak alone, or with null none of them. */
	public static void only(Tweak tweak) {
		for (Tweak each : Tweak.values()) {
			each.enabled = each == tweak;
		}
	}

	/** Every tweak on again, as players have them. */
	public static void all() {
		for (Tweak each : Tweak.values()) {
			each.enabled = true;
		}
	}

	// ----------------------------------------------------- particle collision

	/**
	 * Whether a box moving this far touches nothing but air, so that it cannot collide.
	 * False whenever that is not certain (another chunk, a chunk not loaded, any block at
	 * all), and the game then does its own search.
	 */
	public static boolean onlyAir(Level level, AABB box, Vec3 movement) {
		double dx = movement.x;
		double dy = movement.y;
		double dz = movement.z;
		int x0 = floor(Math.min(box.minX, box.minX + dx) - 1.0E-7);
		int x1 = floor(Math.max(box.maxX, box.maxX + dx) + 1.0E-7);
		// One lower: a fence or wall is taller than its block.
		int y0 = floor(Math.min(box.minY, box.minY + dy) - 1.0E-7) - 1;
		int y1 = floor(Math.max(box.maxY, box.maxY + dy) + 1.0E-7);
		int z0 = floor(Math.min(box.minZ, box.minZ + dz) - 1.0E-7);
		int z1 = floor(Math.max(box.maxZ, box.maxZ + dz) + 1.0E-7);
		if (x0 >> 4 != x1 >> 4 || z0 >> 4 != z1 >> 4 || (x1 - x0 + 1) * (y1 - y0 + 1) * (z1 - z0 + 1) > 48) {
			return false;
		}
		ChunkAccess chunk = level.getChunkSource().getChunk(x0 >> 4, z0 >> 4, ChunkStatus.FULL, false);
		if (chunk == null) {
			return false;
		}
		LevelChunkSection[] sections = chunk.getSections();
		for (int y = y0; y <= y1; y++) {
			if (chunk.isOutsideBuildHeight(y)) {
				continue;
			}
			LevelChunkSection section = sections[chunk.getSectionIndex(y)];
			if (section.hasOnlyAir()) {
				continue;
			}
			for (int x = x0; x <= x1; x++) {
				for (int z = z0; z <= z1; z++) {
					if (!section.getBlockState(x & 15, y & 15, z & 15).isAir()) {
						return false;
					}
				}
			}
		}
		return true;
	}

	private static int floor(double value) {
		int whole = (int) value;
		return value < whole ? whole - 1 : whole;
	}

	// ------------------------------------------------------------ rain columns

	/**
	 * What the game finds out about each column of rain around the camera, kept for the
	 * rest of the tick while the camera stays in the same block.
	 */
	public static final class Rain {
		private static final int HEIGHT = 1;
		private static final int FALLS = 2;
		private static final int LIGHT = 4;

		private static Object level;
		private static int centerX;
		private static int centerY;
		private static int centerZ;
		private static int radius = -1;
		private static int forTick = -1;
		private static byte[] known = new byte[0];
		private static int[] height = new int[0];
		private static Object[] falls = new Object[0];
		private static int[] light = new int[0];
		/** False while the tweak is off or the camera is somewhere the columns don't cover. */
		private static boolean usable;

		private Rain() {
		}

		/** A frame's columns are about to be worked out around this block. */
		public static void begin(Object forLevel, int x, int y, int z, int forRadius) {
			usable = on(Tweak.RAIN_COLUMNS) && forRadius > 0 && forRadius <= 32;
			if (!usable) {
				return;
			}
			int side = forRadius * 2 + 1;
			if (known.length != side * side) {
				known = new byte[side * side];
				height = new int[side * side];
				falls = new Object[side * side];
				light = new int[side * side];
			} else if (level == forLevel && centerX == x && centerY == y && centerZ == z && radius == forRadius && forTick == tick) {
				return;
			}
			java.util.Arrays.fill(known, (byte) 0);
			level = forLevel;
			centerX = x;
			centerY = y;
			centerZ = z;
			radius = forRadius;
			forTick = tick;
		}

		/** Which column this is, or -1 to leave it to the game. */
		public static int column(int x, int z) {
			if (!usable) {
				return -1;
			}
			int across = x - centerX + radius;
			int along = z - centerZ + radius;
			int side = radius * 2 + 1;
			return across < 0 || along < 0 || across >= side || along >= side ? -1 : along * side + across;
		}

		public static boolean hasHeight(int column) {
			return (known[column] & HEIGHT) != 0;
		}

		public static int height(int column) {
			return height[column];
		}

		public static void height(int column, int value) {
			height[column] = value;
			known[column] |= HEIGHT;
		}

		public static boolean hasFalls(int column) {
			return (known[column] & FALLS) != 0;
		}

		public static Object falls(int column) {
			return falls[column];
		}

		public static void falls(int column, Object value) {
			falls[column] = value;
			known[column] |= FALLS;
		}

		public static boolean hasLight(int column) {
			return (known[column] & LIGHT) != 0;
		}

		public static int light(int column) {
			return light[column];
		}

		public static void light(int column, int value) {
			light[column] = value;
			known[column] |= LIGHT;
		}

		/** The cache's key block, for a hook that only has a position: its x and z. */
		public static int column(BlockPos pos) {
			return column(pos.getX(), pos.getZ());
		}
	}

	// -------------------------------------------------------------- text order

	/** Strings already put in display order, the most recently used thousand. */
	public static final class TextOrder {
		private static final int LIMIT = 1024;
		private static Language language;
		private static final Map<String, Remembered> ordered = new LinkedHashMap<>(256, 0.75f, true) {
			@Override
			protected boolean removeEldestEntry(Map.Entry<String, Remembered> eldest) {
				return size() > LIMIT;
			}
		};
		/** Goes up whenever the game rebuilds its fonts; letters laid out before then are not drawn again. */
		private static int fonts;
		/** How many times laid-out letters were handed out again instead of being laid out, for tests. */
		public static long reused;

		private TextOrder() {
		}

		/** The string in display order: remembered, or worked out by the game and kept. */
		public static FormattedCharSequence of(Language current, String text, FormattedText asGiven) {
			if (language != current) {
				// Another language orders text its own way.
				language = current;
				ordered.clear();
			}
			Remembered known = ordered.get(text);
			if (known == null) {
				// A formatting code can ask for scrambled letters, which are picked afresh every
				// time they are laid out: text with any code in it is laid out each time, as ever.
				known = new Remembered(current.getVisualOrder(asGiven), text.indexOf('\u00a7') < 0);
				ordered.put(text, known);
			}
			return known;
		}

		/** The game has rebuilt its fonts (a resource reload, or a font option): every letter kept is of the old ones. */
		public static void fontsChanged() {
			fonts++;
			ordered.clear();
		}

		/**
		 * A string in display order, which can also keep its letters as last laid out: which
		 * letter shapes, where, in what color. Laying text out is most of what drawing it
		 * costs, and a HUD draws the same strings in the same places frame after frame.
		 *
		 * <p>One layout is kept, with everything it was made for. Asked for with anything
		 * different (another place, color, font), or after the fonts were rebuilt, there is
		 * nothing to hand out and the game lays the text out as usual.
		 */
		public static final class Remembered implements FormattedCharSequence {
			private final FormattedCharSequence order;
			private final boolean keepable;
			private Object laidOut;
			private Object font;
			private float x;
			private float y;
			private int color;
			private int background;
			private boolean shadow;
			private boolean includeEmpty;
			private int forFonts = -1;

			Remembered(FormattedCharSequence order, boolean keepable) {
				this.order = order;
				this.keepable = keepable;
			}

			@Override
			public boolean accept(net.minecraft.util.FormattedCharSink sink) {
				return order.accept(sink);
			}

			/** The letters as last laid out, if that was for exactly this; otherwise null. */
			public Object laidOut(Object font, float x, float y, int color, boolean shadow, boolean includeEmpty, int background) {
				if (laidOut != null && forFonts == fonts && this.font == font && this.x == x && this.y == y && this.color == color
						&& this.shadow == shadow && this.includeEmpty == includeEmpty && this.background == background) {
					reused++;
					return laidOut;
				}
				return null;
			}

			public void keep(Object laidOut, Object font, float x, float y, int color, boolean shadow, boolean includeEmpty, int background) {
				if (!keepable) {
					return;
				}
				this.laidOut = laidOut;
				this.font = font;
				this.x = x;
				this.y = y;
				this.color = color;
				this.shadow = shadow;
				this.includeEmpty = includeEmpty;
				this.background = background;
				this.forFonts = fonts;
			}
		}
	}
}
