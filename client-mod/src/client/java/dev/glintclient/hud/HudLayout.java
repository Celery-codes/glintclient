package dev.glintclient.hud;

import dev.glintclient.hud.HudPosition.AnchorX;
import dev.glintclient.hud.HudPosition.AnchorY;

/**
 * The arithmetic behind HUD placement and the editor's snapping. Kept free of game
 * classes so it can be unit-tested.
 */
public final class HudLayout {
	/** How close, in GUI pixels, an edge has to be to a guide before it snaps to it. */
	public static final int SNAP_DISTANCE = 4;
	public static final int NO_GUIDE = Integer.MIN_VALUE;

	private HudLayout() {
	}

	/** The on-screen size of an element of {@code size} unscaled pixels. */
	public static int scaled(int size, float scale) {
		return Math.max(1, Math.round(size * scale));
	}

	public static int left(HudPosition position, int screenWidth, int scaledWidth) {
		int x = switch (position.anchorX) {
			case LEFT -> position.offsetX;
			case CENTER -> (screenWidth - scaledWidth) / 2 + position.offsetX;
			case RIGHT -> screenWidth - scaledWidth - position.offsetX;
		};
		return clamp(x, scaledWidth, screenWidth);
	}

	public static int top(HudPosition position, int screenHeight, int scaledHeight) {
		int y = switch (position.anchorY) {
			case TOP -> position.offsetY;
			case MIDDLE -> (screenHeight - scaledHeight) / 2 + position.offsetY;
			case BOTTOM -> screenHeight - scaledHeight - position.offsetY;
		};
		return clamp(y, scaledHeight, screenHeight);
	}

	/** Keep an element fully on screen (or pinned to the start if it is larger than the screen). */
	public static int clamp(int start, int size, int screenSize) {
		return Math.max(0, Math.min(start, screenSize - size));
	}

	/**
	 * Store an on-screen rectangle as an anchored position. The anchor is whichever third
	 * of the screen the element's center is in, so something dragged to the right edge
	 * stays at the right edge when the window changes size.
	 */
	public static void place(HudPosition position, int x, int y, int scaledWidth, int scaledHeight, int screenWidth, int screenHeight) {
		x = clamp(x, scaledWidth, screenWidth);
		y = clamp(y, scaledHeight, screenHeight);
		int centerX = x + scaledWidth / 2;
		int centerY = y + scaledHeight / 2;

		if (centerX < screenWidth / 3) {
			position.anchorX = AnchorX.LEFT;
			position.offsetX = x;
		} else if (centerX > screenWidth * 2 / 3) {
			position.anchorX = AnchorX.RIGHT;
			position.offsetX = screenWidth - scaledWidth - x;
		} else {
			position.anchorX = AnchorX.CENTER;
			position.offsetX = x - (screenWidth - scaledWidth) / 2;
		}

		if (centerY < screenHeight / 3) {
			position.anchorY = AnchorY.TOP;
			position.offsetY = y;
		} else if (centerY > screenHeight * 2 / 3) {
			position.anchorY = AnchorY.BOTTOM;
			position.offsetY = screenHeight - scaledHeight - y;
		} else {
			position.anchorY = AnchorY.MIDDLE;
			position.offsetY = y - (screenHeight - scaledHeight) / 2;
		}
	}

	/**
	 * The scale for an element being resized by a corner. {@code reachX} and {@code reachY}
	 * are how far the cursor is from the corner that stays put, measured outwards. The
	 * element keeps its shape, so whichever direction asks for the larger size wins.
	 */
	public static float scaleForReach(int width, int height, int reachX, int reachY) {
		float byWidth = width <= 0 ? 0f : reachX / (float) width;
		float byHeight = height <= 0 ? 0f : reachY / (float) height;
		return HudPosition.clampScale(Math.max(byWidth, byHeight));
	}

	/** The result of snapping along one axis. */
	public record Snap(int position, int guide) {
		public boolean snapped() {
			return guide != NO_GUIDE;
		}
	}

	/**
	 * Snap an element's start, center or end to the nearest of {@code guides}, if one is
	 * within {@link #SNAP_DISTANCE}. Returns the adjusted start and the guide line used.
	 *
	 * @param start  proposed start (left or top) of the element
	 * @param size   its on-screen size along this axis
	 * @param guides coordinates to snap to: screen edges, the center line, other elements' edges
	 */
	public static Snap snap(int start, int size, int[] guides) {
		int best = SNAP_DISTANCE + 1;
		int bestStart = start;
		int bestGuide = NO_GUIDE;
		// Edge offsets within the element: start, center, end.
		int[] edges = {0, size / 2, size};
		for (int guide : guides) {
			for (int edge : edges) {
				int distance = Math.abs(start + edge - guide);
				if (distance < best) {
					best = distance;
					bestStart = guide - edge;
					bestGuide = guide;
				}
			}
		}
		return new Snap(bestStart, bestGuide);
	}
}
