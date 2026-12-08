package dev.glintclient.ui;

import net.minecraft.client.input.KeyEvent;

/**
 * One piece of the menu: a card, a settings row, a sidebar entry. The menu places it
 * (sets {@link #x}, {@link #y} and {@link #w}) every frame and then draws it, so what is
 * drawn and what a click hits are always the same rectangle.
 */
abstract class Widget {
	int x;
	int y;
	int w;
	int h;
	/** Distance from the top of the page's scrolling content, set when the page is laid out. */
	int offset;
	/** A stable name the in-game test finds this by, such as {@code card:fps}. */
	String key;
	/** Set by the page each frame: folded away under a collapsed heading, or not wanted right now. Not drawn, not clickable. */
	boolean hidden;
	/** 0 to 1, easing toward 1 while the cursor is over this. */
	protected float hover;

	/** True for cards, which are laid out in a grid; everything else takes a full row. */
	boolean cell() {
		return false;
	}

	/** Space left above this in a page. */
	int gapAbove() {
		return 3;
	}

	/** False while this has no business on the page (a setting that only matters with another one set a certain way). */
	boolean wanted() {
		return true;
	}

	/** Whether the keyboard can select this. */
	boolean focusable() {
		return false;
	}

	/** Advance animations that change this widget's size. Called before it is placed. */
	void update(Canvas c) {
	}

	abstract void draw(Canvas c, boolean hovered, boolean focused);

	/** A press on this widget. Returning true makes it receive the drag and release that follow. */
	boolean mouseDown(double mouseX, double mouseY, int button) {
		return false;
	}

	void mouseDrag(double mouseX, double mouseY) {
	}

	void mouseUp() {
	}

	/** A key pressed while this is selected, or while it has taken over the keyboard. */
	boolean keyDown(KeyEvent event) {
		return false;
	}

	/** A key let go while this has taken over the keyboard. */
	boolean keyUp(KeyEvent event) {
		return false;
	}

	/** Text typed while this has taken over the keyboard. */
	void typed(String text) {
	}

	/** The keyboard was taken away, or something else was clicked. */
	void blur() {
	}

	boolean contains(double mouseX, double mouseY) {
		return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
	}

	/** The rectangle of a named part (x, y, width, height), for the in-game test; null if there is none. */
	int[] part(String name) {
		return null;
	}

	protected final float hover(Canvas c, boolean hovered) {
		hover = c.approach(hover, hovered ? 1f : 0f, 20f);
		return hover;
	}

	static boolean inside(double mouseX, double mouseY, int x, int y, int w, int h) {
		return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
	}
}
