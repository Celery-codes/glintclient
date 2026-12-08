package dev.glintclient.features;

/**
 * The arithmetic and wording of the velocity HUD and the TNT timer, free of game classes
 * so it can be tested without the game.
 */
public final class Speed {
	public static final int TICKS_PER_SECOND = 20;
	/** Further than this in one tick is a teleport, not movement. */
	public static final double TELEPORT = 8.0;

	private Speed() {
	}

	/** One measure of movement, followed tick by tick: smoothed, with its peak and a history for the graph. */
	public static final class Track {
		private double value;
		private double peak;
		private boolean started;
		private float[] history = new float[0];
		private int head;
		private int filled;

		/**
		 * Take one tick's speed, in blocks a second.
		 *
		 * @param smoothing seconds the shown value takes to cover most of a change; 0 follows at once
		 */
		public void add(double blocksPerSecond, double smoothing) {
			if (!started || smoothing <= 0) {
				value = blocksPerSecond;
				started = true;
			} else {
				// An exponential average whose time constant is the smoothing.
				double keep = Math.exp(-1.0 / (smoothing * TICKS_PER_SECOND));
				value = blocksPerSecond + (value - blocksPerSecond) * keep;
				if (Math.abs(value) < 0.005) {
					value = 0;
				}
			}
			peak = Math.max(peak, Math.abs(value));
			if (history.length > 0) {
				history[head] = (float) Math.abs(value);
				head = (head + 1) % history.length;
				filled = Math.min(filled + 1, history.length);
			}
		}

		/** How many ticks the graph remembers. Changing it empties the graph. */
		public void remember(int ticks) {
			if (ticks != history.length) {
				history = new float[Math.max(0, ticks)];
				head = 0;
				filled = 0;
			}
		}

		public double value() {
			return value;
		}

		public double peak() {
			return peak;
		}

		public void resetPeak() {
			peak = Math.abs(value);
		}

		/** Forget everything: another world, or another thing being followed. */
		public void clear() {
			value = 0;
			peak = 0;
			started = false;
			head = 0;
			filled = 0;
		}

		/** How many ticks of history there are. */
		public int samples() {
			return filled;
		}

		/** The speed {@code index} ticks into the history, oldest first. */
		public float sample(int index) {
			return history[Math.floorMod(head - filled + index, history.length)];
		}

		/** The fastest speed in the history, for the graph's height. */
		public float highest() {
			float highest = 0;
			for (int i = 0; i < filled; i++) {
				highest = Math.max(highest, sample(i));
			}
			return highest;
		}
	}

	/** Blocks a second from how far something moved in one tick; nothing for a teleport. */
	public static double perSecond(double moved) {
		return Math.abs(moved) > TELEPORT ? 0 : moved * TICKS_PER_SECOND;
	}

	public static double horizontal(double dx, double dz) {
		return Math.sqrt(dx * dx + dz * dz);
	}

	public static double total(double dx, double dy, double dz) {
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}

	public static double kilometresPerHour(double blocksPerSecond) {
		return blocksPerSecond * 3.6;
	}

	/** The number as it would be written at this many decimals, as a whole number: comparing two tells whether the text changed. */
	public static long step(double value, int decimals) {
		long step = Math.round(value * pow10(decimals));
		return step;
	}

	/** A step as text: 561 at 2 decimals is 5.61. Never minus zero. */
	public static String number(long step, int decimals) {
		if (decimals <= 0) {
			return Long.toString(step);
		}
		long scale = pow10(decimals);
		long whole = Math.abs(step) / scale;
		String fraction = Long.toString(Math.abs(step) % scale);
		StringBuilder out = new StringBuilder(12);
		if (step < 0) {
			out.append('-');
		}
		out.append(whole).append('.');
		for (int i = fraction.length(); i < decimals; i++) {
			out.append('0');
		}
		return out.append(fraction).toString();
	}

	private static long pow10(int decimals) {
		long scale = 1;
		for (int i = 0; i < decimals; i++) {
			scale *= 10;
		}
		return scale;
	}

	// ------------------------------------------------------------- the TNT timer

	/** What a fuse is counted in. */
	public enum FuseUnit {
		SECONDS("Seconds", "s", 1.0 / TICKS_PER_SECOND),
		MILLISECONDS("Milliseconds", "ms", 1000.0 / TICKS_PER_SECOND),
		TICKS("Ticks", "t", 1.0);

		private final String label;
		public final String suffix;
		/** How many of the unit a tick is. */
		public final double perTick;

		FuseUnit(String label, String suffix, double perTick) {
			this.label = label;
			this.suffix = suffix;
			this.perTick = perTick;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	/**
	 * A fuse as a step of the text shown for it. Rounded up, so the last moment before the
	 * explosion still reads above nothing, and nothing is only shown at nothing.
	 */
	public static long fuseStep(double ticksLeft, FuseUnit unit, int decimals) {
		double value = Math.max(0, ticksLeft) * unit.perTick * pow10(decimals);
		return (long) Math.ceil(value - 1.0e-6);
	}

	public static String fuseText(long step, FuseUnit unit, int decimals, boolean suffix) {
		String number = number(step, decimals);
		return suffix ? number + unit.suffix : number;
	}

	/**
	 * The color of a fuse with this share of its time left: {@code full} at 1, {@code empty}
	 * at 0, going round the color wheel the short way between, so green to red passes yellow.
	 */
	public static int fuseColor(int full, int empty, float share) {
		float t = 1f - Math.clamp(share, 0f, 1f);
		float[] a = hsv(full);
		float[] b = hsv(empty);
		float turn = b[0] - a[0];
		if (turn > 0.5f) {
			turn -= 1f;
		} else if (turn < -0.5f) {
			turn += 1f;
		}
		// A gray has no hue of its own: take the other color's.
		float hue = a[1] == 0 ? b[0] : b[1] == 0 ? a[0] : a[0] + turn * t;
		hue -= (float) Math.floor(hue);
		int alpha = Math.round(((full >>> 24) + ((empty >>> 24) - (full >>> 24)) * t));
		return alpha << 24 | rgb(hue, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t);
	}

	private static float[] hsv(int argb) {
		float r = (argb >> 16 & 0xFF) / 255f;
		float g = (argb >> 8 & 0xFF) / 255f;
		float b = (argb & 0xFF) / 255f;
		float max = Math.max(r, Math.max(g, b));
		float min = Math.min(r, Math.min(g, b));
		float spread = max - min;
		float hue = 0;
		if (spread > 0) {
			if (max == r) {
				hue = (g - b) / spread % 6f;
			} else if (max == g) {
				hue = (b - r) / spread + 2f;
			} else {
				hue = (r - g) / spread + 4f;
			}
			hue /= 6f;
			if (hue < 0) {
				hue += 1f;
			}
		}
		return new float[] {hue, max == 0 ? 0 : spread / max, max};
	}

	private static int rgb(float hue, float saturation, float value) {
		float h = hue * 6f;
		int sector = (int) Math.floor(h) % 6;
		float f = h - (float) Math.floor(h);
		float p = value * (1 - saturation);
		float q = value * (1 - f * saturation);
		float t = value * (1 - (1 - f) * saturation);
		float r;
		float g;
		float b;
		switch (sector) {
			case 0 -> { r = value; g = t; b = p; }
			case 1 -> { r = q; g = value; b = p; }
			case 2 -> { r = p; g = value; b = t; }
			case 3 -> { r = p; g = q; b = value; }
			case 4 -> { r = t; g = p; b = value; }
			default -> { r = value; g = p; b = q; }
		}
		return Math.round(r * 255) << 16 | Math.round(g * 255) << 8 | Math.round(b * 255);
	}

	/**
	 * Ticks between two warning beeps for a fuse with this share of the warning time left:
	 * a second apart at the start, every other tick at the end.
	 */
	public static int beepGap(float share) {
		return Math.round(2 + 18 * Math.clamp(share, 0f, 1f));
	}
}
