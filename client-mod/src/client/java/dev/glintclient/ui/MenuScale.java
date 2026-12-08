package dev.glintclient.ui;

/**
 * How big the menu is drawn. The game's GUI scale decides how many screen pixels one
 * GUI pixel is; left alone, the menu would be tiny at scale 1 and not fit at scale 6.
 * So the menu follows the player's GUI scale only within the range where its layout
 * works, and draws itself at a whole number of screen pixels per pixel so text stays sharp.
 */
public final class MenuScale {
	/**
	 * The smallest canvas the layout is designed for, in menu pixels: the game's default
	 * 854 by 480 window at two screen pixels each.
	 */
	public static final int MIN_WIDTH = 420;
	public static final int MIN_HEIGHT = 236;
	/** Past this the menu would sit small in a sea of empty space. */
	public static final int MAX_WIDTH = 1280;
	public static final int MAX_HEIGHT = 720;

	private MenuScale() {
	}

	/**
	 * Screen pixels per menu pixel.
	 *
	 * @param windowWidth  the window's width in screen pixels
	 * @param windowHeight its height in screen pixels
	 * @param guiScale     the game's current GUI scale
	 */
	public static int pixels(int windowWidth, int windowHeight, int guiScale) {
		int largest = Math.max(1, Math.min(windowWidth / MIN_WIDTH, windowHeight / MIN_HEIGHT));
		int smallest = Math.max(ceilDiv(windowWidth, MAX_WIDTH), ceilDiv(windowHeight, MAX_HEIGHT));
		smallest = Math.clamp(smallest, 1, largest);
		return Math.clamp(guiScale, smallest, largest);
	}

	/**
	 * Screen pixels per menu pixel for the menu as a window over the game: sized so the
	 * panel takes up roughly two thirds of the window whatever the GUI scale is, and never
	 * so small that its text is a single screen pixel thick where there is room for two.
	 */
	public static int popout(int windowWidth, int windowHeight) {
		int fit = Math.round(Math.min(windowWidth / 848f, windowHeight / 485f));
		int largest = Math.max(1, Math.min(windowWidth / MIN_WIDTH, windowHeight / MIN_HEIGHT));
		return Math.clamp(fit, Math.min(2, largest), largest);
	}

	private static int ceilDiv(int value, int divisor) {
		return (value + divisor - 1) / divisor;
	}
}
