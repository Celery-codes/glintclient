package dev.glintclient.ui;

import dev.glintclient.theme.Theme;

import java.util.ArrayList;
import java.util.List;

/**
 * What fills the menu's main area: an optional fixed header and a scrolling column of
 * widgets below it. Cards flow into a grid; everything else takes a full row.
 */
final class Page {
	private static final int CARD_GAP = 8;
	private static final int MIN_CARD_WIDTH = 126;
	/** Room above the first item, so a keyboard focus ring on it isn't clipped. */
	private static final int TOP_PAD = 2;
	private static final int BOTTOM_PAD = 10;
	/** How far one notch of the wheel moves the page, in menu pixels. */
	static final float WHEEL_STEP = 36f;
	/** How quickly the page closes on where it was scrolled to: most of the way in about a tenth of a second. */
	private static final float GLIDE = 30f;

	/** Stays put above the scrolling part. May be null. */
	Widget header;
	final List<Widget> items = new ArrayList<>();

	private int x;
	private int w;
	private int clipTop;
	private int clipBottom;
	private int contentHeight;
	private float scroll;
	private float scrollTarget;
	/** This frame's leftover scroll, under one menu pixel, applied when drawing. */
	private float glide;

	/** Place the header and every item for this frame. */
	void layout(Canvas c, int left, int top, int width, int height) {
		x = left;
		w = width;
		clipTop = top;
		clipBottom = top + height;
		if (header != null) {
			header.x = left;
			header.y = top;
			header.w = width;
			header.update(c);
			clipTop += header.h + 8;
		}
		scroll = c.approach(scroll, scrollTarget, GLIDE);
		int base = clipTop + TOP_PAD - Math.round(scroll);
		// Items sit on whole menu pixels, and a menu pixel is two or three of the screen's.
		// The part of the scroll that is less than one is made up when drawing, in whole
		// screen pixels, so a glide moves one screen pixel at a time and not in jumps.
		float pixels = Math.max(1f, c.pixels);
		lastPixels = pixels;
		glide = Math.round((Math.round(scroll) - scroll) * pixels) / pixels;

		int columns = Math.max(1, (width + CARD_GAP) / (MIN_CARD_WIDTH + CARD_GAP));
		int cardWidth = (width - CARD_GAP * (columns - 1)) / columns;
		int cursor = 0;
		int column = 0;
		int rowTop = 0;
		int rowHeight = 0;
		int rowStart = 0;
		boolean folded = false;
		boolean first = true;
		for (int i = 0; i < items.size(); i++) {
			Widget item = items.get(i);
			if (item instanceof Parts.GroupLabel label) {
				// A heading stays; what is under it, up to the next heading, folds away with it.
				folded = label.collapsed();
				item.hidden = false;
			} else {
				item.hidden = folded || !item.wanted();
			}
			if (item.hidden) {
				continue;
			}
			boolean leading = first;
			first = false;
			// Width first: a widget whose height depends on it (wrapped text) can then size itself.
			item.w = item.cell() ? cardWidth : width;
			item.update(c);
			if (item.cell()) {
				if (column == 0) {
					evenRow(rowStart, i, rowHeight);
					rowStart = i;
					rowTop = cursor + (leading ? 0 : CARD_GAP);
					rowHeight = 0;
				}
				item.x = left + column * (cardWidth + CARD_GAP);
				item.offset = rowTop;
				rowHeight = Math.max(rowHeight, item.h);
				cursor = rowTop + rowHeight;
				column = (column + 1) % columns;
			} else {
				if (column != 0) {
					evenRow(rowStart, i, rowHeight);
				}
				column = 0;
				cursor += leading ? 0 : item.gapAbove();
				item.x = left;
				item.offset = cursor;
				cursor += item.h;
			}
			item.y = base + item.offset;
		}
		evenRow(rowStart, items.size(), rowHeight);
		contentHeight = TOP_PAD + cursor + BOTTOM_PAD;
		float limit = maxScroll();
		if (scrollTarget > limit) {
			scrollTarget = limit;
			scroll = Math.min(scroll, limit);
		}
	}

	/** Give the cards of one grid row, items {@code from} up to {@code to}, the row's height, so their bottoms line up. */
	private void evenRow(int from, int to, int height) {
		for (int i = from; i < to; i++) {
			Widget item = items.get(i);
			if (item.cell() && !item.hidden) {
				item.h = Math.max(item.h, height);
			}
		}
	}

	private float lastPixels = 1f;

	private float pixels() {
		return lastPixels;
	}

	private float maxScroll() {
		return Math.max(0, contentHeight - (clipBottom - clipTop));
	}

	void scrollBy(float amount) {
		scrollTarget = Math.clamp(scrollTarget + amount, 0f, maxScroll());
	}

	/** Start where another page was scrolled to: this page replaces it in place. */
	void scrollLike(Page other) {
		scroll = other.scroll;
		scrollTarget = other.scrollTarget;
	}

	/** Scroll just far enough to bring an item fully into view. */
	void reveal(Widget item) {
		int view = clipBottom - clipTop;
		int top = TOP_PAD + item.offset;
		if (top - 6 < scrollTarget) {
			scrollTarget = top - 6;
		} else if (top + item.h + 6 > scrollTarget + view) {
			// Something taller than the view (a long list) shows its top, not its end.
			scrollTarget = Math.min(top - 6, top + item.h + 6 - view);
		}
		scrollTarget = Math.clamp(scrollTarget, 0f, maxScroll());
	}

	/** Like {@link #reveal} but without the glide: used when a page opens at a setting. */
	void jumpTo(Widget item) {
		reveal(item);
		scroll = scrollTarget;
	}

	/** Scroll just far enough to bring a piece of an item into view: {@code inner} is how far down the item it starts. */
	void jumpToPiece(Widget item, int inner, int height) {
		int view = clipBottom - clipTop;
		int top = TOP_PAD + item.offset + inner;
		if (top - 6 < scrollTarget) {
			scrollTarget = top - 6;
		} else if (top + height + 6 > scrollTarget + view) {
			scrollTarget = top + height + 6 - view;
		}
		scrollTarget = Math.clamp(scrollTarget, 0f, maxScroll());
		scroll = scrollTarget;
	}

	/** Whether any part of an item is inside the visible area. */
	boolean visible(Widget item) {
		return !item.hidden && item.y + item.h > clipTop && item.y < clipBottom;
	}

	void draw(Canvas c, Widget hovered, Widget focused) {
		if (header != null) {
			header.draw(c, header == hovered, header == focused);
		}
		// A little wider than the column, so focus rings and hover borders aren't cut off.
		c.g.enableScissor(x - 2, clipTop, x + w + 2, clipBottom);
		c.clipTop = clipTop;
		c.clipBottom = clipBottom;
		c.g.pose().pushMatrix();
		c.g.pose().translate(0f, glide);
		for (int i = 0; i < items.size(); i++) {
			Widget item = items.get(i);
			if (visible(item)) {
				item.draw(c, item == hovered, item == focused);
			}
		}
		c.g.pose().popMatrix();
		c.clipTop = -1_000_000;
		c.clipBottom = 1_000_000;
		c.g.disableScissor();

		float limit = maxScroll();
		if (limit > 0) {
			int view = clipBottom - clipTop;
			int bar = Math.max(14, view * view / contentHeight);
			float barAt = (view - bar) * (scroll / limit);
			int barY = clipTop + (int) Math.floor(barAt);
			c.g.pose().pushMatrix();
			c.g.pose().translate(0f, Math.round((barAt - (float) Math.floor(barAt)) * pixels()) / pixels());
			c.round(x + w + 5, barY, 2, bar, 0, Theme.BORDER);
			c.g.pose().popMatrix();
		}
	}

	/** The header or visible item under the cursor, or null. */
	Widget pick(double mouseX, double mouseY) {
		if (header != null && header.contains(mouseX, mouseY)) {
			return header;
		}
		if (mouseY < clipTop || mouseY >= clipBottom) {
			return null;
		}
		for (int i = items.size() - 1; i >= 0; i--) {
			Widget item = items.get(i);
			if (!item.hidden && item.contains(mouseX, mouseY)) {
				return item;
			}
		}
		return null;
	}

	Widget find(String key) {
		if (header != null && key.equals(header.key)) {
			return header;
		}
		for (Widget item : items) {
			if (key.equals(item.key)) {
				return item;
			}
		}
		return null;
	}
}
