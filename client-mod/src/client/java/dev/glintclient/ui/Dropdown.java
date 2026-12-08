package dev.glintclient.ui;

import dev.glintclient.theme.Theme;
import net.minecraft.client.gui.Font;
import net.minecraft.client.input.KeyEvent;

import java.util.function.IntConsumer;

/**
 * The list that drops from a choice box. The menu draws it above everything else and,
 * while it is open, gives it every click and key.
 */
final class Dropdown {
	private static final int ITEM = 14;

	/** The row that opened this, so the row can show itself as open. */
	final Widget owner;
	private final int x;
	private final int y;
	private final int w;
	private final String[] labels;
	private final int current;
	private final IntConsumer pick;
	/** The option the cursor or arrow keys are on. */
	private int marked;
	private float open;

	/**
	 * @param boxY   top of the box it drops from
	 * @param boxH   that box's height
	 * @param left   leftmost point it may reach
	 * @param right  rightmost point it may reach
	 * @param bottom lowest point it may reach; it opens upwards if it wouldn't fit below
	 */
	Dropdown(Widget owner, Font font, int boxX, int boxY, int boxW, int boxH, int left, int right, int bottom, String[] labels, int current, IntConsumer pick) {
		this.owner = owner;
		this.current = current;
		this.marked = current;
		this.pick = pick;
		// As wide as the longest option, so every option is shown in full. A list wider
		// than its box keeps the box's right edge and grows to the left, staying on screen.
		int widest = 0;
		for (String label : labels) {
			widest = Math.max(widest, font.width(label));
		}
		int room = Math.max(boxW, right - left);
		this.w = Math.min(Math.max(boxW, widest + 12), room);
		this.x = Math.max(left, Math.min(boxX, boxX + boxW - w));
		// Only a list wider than the whole panel still has to shorten anything.
		this.labels = new String[labels.length];
		for (int i = 0; i < labels.length; i++) {
			this.labels[i] = Canvas.fit(font, labels[i], w - 12);
		}
		int height = height();
		this.y = boxY + boxH + 2 + height <= bottom ? boxY + boxH + 2 : boxY - 2 - height;
	}

	private int height() {
		return labels.length * ITEM + 4;
	}

	boolean contains(double mouseX, double mouseY) {
		return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + height();
	}

	private int itemAt(double mouseY) {
		int index = (int) Math.floor((mouseY - y - 2) / ITEM);
		return index >= 0 && index < labels.length ? index : -1;
	}

	void draw(Canvas c) {
		open = c.approach(open, 1f, 26f);
		float before = c.alpha;
		c.alpha = before * open;
		int height = height();
		// Solid under any look: a list that the page showed through could not be read.
		c.round(x, y, w, height, 1, Theme.backdrop(GlintLook.current()));
		c.round(x, y, w, height, 1, Theme.RAISED);
		c.outline(x, y, w, height, 1, Theme.BORDER);
		if (contains(c.mouseX, c.mouseY)) {
			int over = itemAt(c.mouseY);
			if (over >= 0) {
				marked = over;
			}
		}
		for (int i = 0; i < labels.length; i++) {
			int itemY = y + 2 + i * ITEM;
			if (i == marked) {
				c.round(x + 2, itemY, w - 4, ITEM, 1, Theme.BORDER);
			}
			c.text(labels[i], x + 6, itemY + 3, i == current ? Theme.ACCENT : Theme.TEXT);
		}
		c.alpha = before;
	}

	/** A click inside the list. Returns true once an option has been chosen. */
	boolean click(double mouseY) {
		int index = itemAt(mouseY);
		if (index < 0) {
			return false;
		}
		pick.accept(index);
		return true;
	}

	/** Returns true when the key closes the list (a choice was made, or it was dismissed). */
	boolean key(KeyEvent event) {
		if (event.isUp()) {
			marked = Math.floorMod(marked - 1, labels.length);
		} else if (event.isDown()) {
			marked = Math.floorMod(marked + 1, labels.length);
		} else if (event.isSelection()) {
			pick.accept(marked);
			return true;
		} else if (event.isEscape() || event.isCycleFocus()) {
			return true;
		}
		return false;
	}

	/** The rectangle of an option, for the in-game test. */
	int[] item(int index) {
		return new int[] {x + 2, y + 2 + index * ITEM, w - 4, ITEM};
	}
}
