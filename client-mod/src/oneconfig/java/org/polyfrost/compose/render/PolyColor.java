package org.polyfrost.compose.render;

/** A color, held as one ARGB number. */
public class PolyColor {
	/** Named colors and ways of making one, where Kotlin code looks for them. */
	public static final Companion Companion = new Companion();

	private final int argb;

	public PolyColor(int argb) {
		this.argb = argb;
	}

	public PolyColor(int red, int green, int blue, int alpha) {
		this((alpha & 0xFF) << 24 | (red & 0xFF) << 16 | (green & 0xFF) << 8 | (blue & 0xFF));
	}

	/** The same color with another transparency, from 0 (clear) to 255 (solid). */
	public PolyColor withAlpha(int alpha) {
		return new PolyColor(argb & 0x00FFFFFF | (alpha & 0xFF) << 24);
	}

	public PolyColor withAlpha(float alpha) {
		return withAlpha(Math.round(Math.clamp(alpha, 0f, 1f) * 255f));
	}

	public int getArgb() {
		return argb;
	}

	public int getRed() {
		return argb >> 16 & 0xFF;
	}

	public int getGreen() {
		return argb >> 8 & 0xFF;
	}

	public int getBlue() {
		return argb & 0xFF;
	}

	public int getAlpha() {
		return argb >>> 24;
	}

	public float getRedF() {
		return getRed() / 255f;
	}

	public float getGreenF() {
		return getGreen() / 255f;
	}

	public float getBlueF() {
		return getBlue() / 255f;
	}

	public float getAlphaF() {
		return getAlpha() / 255f;
	}

	public static final class Companion {
		private static final PolyColor BLACK = new PolyColor(0xFF000000);
		private static final PolyColor WHITE = new PolyColor(0xFFFFFFFF);
		private static final PolyColor TRANSPARENT = new PolyColor(0);

		private Companion() {
		}

		public PolyColor getBLACK() {
			return BLACK;
		}

		public PolyColor getWHITE() {
			return WHITE;
		}

		public PolyColor getTRANSPARENT() {
			return TRANSPARENT;
		}

		public PolyColor rgb(int red, int green, int blue) {
			return new PolyColor(red, green, blue, 255);
		}

		public PolyColor rgba(int red, int green, int blue, int alpha) {
			return new PolyColor(red, green, blue, alpha);
		}

		public PolyColor argb(int argb) {
			return new PolyColor(argb);
		}
	}

	@Override
	public boolean equals(Object other) {
		return other instanceof PolyColor color && color.argb == argb;
	}

	@Override
	public int hashCode() {
		return argb;
	}

	@Override
	public String toString() {
		return String.format("#%08X", argb);
	}
}
