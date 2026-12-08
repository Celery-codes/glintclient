package dev.glintclient.ui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.hud.HudElement;
import dev.glintclient.hud.HudLayout;
import dev.glintclient.hud.HudPosition;
import dev.glintclient.theme.Theme;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;

import java.util.List;

/**
 * The menu's HUD editor: the menu steps aside and the HUD elements can be dragged,
 * resized by a corner or the scroll wheel, and reset with a right-click. A dragged
 * element snaps to the screen's edges and center lines and to the other elements, and a
 * guide line shows what it lined up with.
 *
 * <p>Unlike the rest of the menu this works in the game's GUI pixels, because that is
 * what HUD positions are measured in.
 */
final class HudEditor {
	private static final float SCALE_STEP = 0.05f;
	/** How far from a corner a press still counts as grabbing its handle. */
	private static final int GRAB = 4;
	private static final int NO_CORNER = -1;
	private static final String[] HINTS = {
			"Drag to move. Drag a corner or scroll to resize.",
			"Right-click resets. Hold Shift to place freely.",
	};
	private static final String EMPTY = "No HUD elements are switched on.";
	private static final String EMPTY_HINT = "Switch some on in the menu first.";

	private final Minecraft minecraft;
	private final List<HudElement> elements;
	private final Runnable done;

	private int width;
	private int height;
	/** The element the keyboard acts on, and that keeps its handles showing. */
	private HudElement selected;
	private HudElement dragging;
	/** Which corner is being dragged (0 top-left, 1 top-right, 2 bottom-left, 3 bottom-right), or none. */
	private int corner = NO_CORNER;
	/** Where inside the element it was grabbed, so it doesn't jump to the cursor. */
	private int grabX;
	private int grabY;
	/** The corner that stays put while the opposite one is dragged. */
	private int fixedX;
	private int fixedY;
	/** Where the press that started this drag was, and whether the cursor has left that spot since. */
	private int pressX;
	private int pressY;
	private boolean moved;
	/** Whether the pressed element was already the selected one: then a press let go in place is a click on it. */
	private boolean wasSelected;

	// The guide lines for the current drag: where each is, and the stretch it covers.
	private int guideX = HudLayout.NO_GUIDE;
	private int guideXFrom;
	private int guideXTo;
	private int guideY = HudLayout.NO_GUIDE;
	private int guideYFrom;
	private int guideYTo;

	// The instructions panel, laid out each frame.
	private int panelX;
	private int panelY;
	private int panelW;
	private int panelH;
	private int doneX;
	private int doneY;
	private int doneW;
	private float shown;

	/**
	 * @param select an element to start with selected, or null
	 * @param done   called when the player is finished (the Done button, Enter)
	 */
	HudEditor(Minecraft minecraft, List<HudElement> elements, HudElement select, Runnable done) {
		this.minecraft = minecraft;
		this.elements = elements;
		this.done = done;
		this.selected = select != null && select.isEnabled() ? select : null;
	}

	// --------------------------------------------------------------- geometry

	private int left(HudElement element) {
		return HudLayout.left(element.position, width, element.scaledWidth());
	}

	private int top(HudElement element) {
		return HudLayout.top(element.position, height, element.scaledHeight());
	}

	private int cornerX(HudElement element, int which) {
		return left(element) + (which % 2 == 1 ? element.scaledWidth() : 0);
	}

	private int cornerY(HudElement element, int which) {
		return top(element) + (which >= 2 ? element.scaledHeight() : 0);
	}

	/** The topmost enabled element under the cursor, or null. */
	private HudElement elementAt(double mouseX, double mouseY) {
		for (int i = elements.size() - 1; i >= 0; i--) {
			HudElement element = elements.get(i);
			if (element.isEnabled() && Widget.inside(mouseX, mouseY, left(element), top(element), element.scaledWidth(), element.scaledHeight())) {
				return element;
			}
		}
		return null;
	}

	/** The corner of this element the cursor is on, or {@link #NO_CORNER}. */
	private int cornerAt(HudElement element, double mouseX, double mouseY) {
		for (int which = 0; which < 4; which++) {
			if (Math.abs(mouseX - cornerX(element, which)) <= GRAB && Math.abs(mouseY - cornerY(element, which)) <= GRAB) {
				return which;
			}
		}
		return NO_CORNER;
	}

	private boolean overDone(double mouseX, double mouseY) {
		return Widget.inside(mouseX, mouseY, doneX, doneY, doneW, 16);
	}

	private boolean anyEnabled() {
		for (int i = 0; i < elements.size(); i++) {
			if (elements.get(i).isEnabled()) {
				return true;
			}
		}
		return false;
	}

	private void layout(Canvas c, int screenWidth, int screenHeight) {
		width = screenWidth;
		height = screenHeight;
		boolean any = anyEnabled();
		int textWidth = Math.max(c.font.width(any ? HINTS[0] : EMPTY), c.font.width(any ? HINTS[1] : EMPTY_HINT));
		panelW = textWidth + 20;
		panelH = 54;
		panelX = (width - panelW) / 2;
		panelY = (height - panelH) / 2;
		doneW = c.font.width("Done") + 22;
		doneX = (width - doneW) / 2;
		doneY = panelY + panelH - 22;
	}

	// ---------------------------------------------------------------- drawing

	/** Draw the editor. The canvas must be unscaled: one unit is one GUI pixel. */
	void draw(Canvas c, int screenWidth, int screenHeight) {
		layout(c, screenWidth, screenHeight);
		shown = c.approach(shown, 1f, 16f);
		c.alpha = shown;

		// Faint center lines, so "centered" is visible before anything snaps to it.
		c.rect(width / 2, 0, 1, height, 0x18FFFFFF);
		c.rect(0, height / 2, width, 1, 0x18FFFFFF);

		boolean busy = dragging != null;
		HudElement hovered = busy ? dragging : elementAt(c.mouseX, c.mouseY);
		if (hovered == null && !busy) {
			// Over a handle that sticks out past the element's edge.
			for (int i = elements.size() - 1; i >= 0 && hovered == null; i--) {
				HudElement element = elements.get(i);
				if (element.isEnabled() && cornerAt(element, c.mouseX, c.mouseY) != NO_CORNER) {
					hovered = element;
				}
			}
		}

		for (int i = 0; i < elements.size(); i++) {
			HudElement element = elements.get(i);
			if (!element.isEnabled()) {
				continue;
			}
			c.alpha = 1f;
			element.extract(c.g, minecraft);
			c.alpha = shown;
			int x = left(element);
			int y = top(element);
			int w = element.scaledWidth();
			int h = element.scaledHeight();
			boolean active = element == hovered || element == selected;
			c.outline(x - 1, y - 1, w + 2, h + 2, 0, active ? Theme.ACCENT : 0x70FFFFFF);
			if (!active) {
				continue;
			}
			for (int which = 0; which < 4; which++) {
				int cx = cornerX(element, which) - (which % 2 == 1 ? 0 : 1);
				int cy = cornerY(element, which) - (which >= 2 ? 0 : 1);
				boolean held = dragging == element && corner == which;
				c.rect(cx - 2, cy - 2, 5, 5, Theme.BG);
				c.rect(cx - 1, cy - 1, 3, 3, held ? 0xFFFFFFFF : Theme.ACCENT);
			}
			if (element == hovered || element == dragging) {
				label(c, element, x, y, w);
			}
			if (element == selected && dragging == null && element.editHint() != null) {
				hint(c, element.editHint(), x, y, w, h);
			}
		}

		if (guideX != HudLayout.NO_GUIDE) {
			c.rect(guideX, guideXFrom, 1, guideXTo - guideXFrom, Theme.ACCENT);
		}
		if (guideY != HudLayout.NO_GUIDE) {
			c.rect(guideYFrom, guideY, guideYTo - guideYFrom, 1, Theme.ACCENT);
		}

		// Instructions and Done sit in the middle of the screen, away from the corners
		// where HUD elements usually live. Hidden while dragging so they aren't in the way.
		if (!busy) {
			boolean any = anyEnabled();
			c.round(panelX, panelY, panelW, panelH, 2, Theme.withAlpha(Theme.BG, 0xEA));
			c.outline(panelX, panelY, panelW, panelH, 2, Theme.BORDER);
			c.textCentered(any ? HINTS[0] : EMPTY, width / 2, panelY + 8, Theme.TEXT);
			c.textCentered(any ? HINTS[1] : EMPTY_HINT, width / 2, panelY + 19, Theme.MUTED);
			boolean over = overDone(c.mouseX, c.mouseY) && hovered == null;
			c.round(doneX, doneY, doneW, 16, 1, over ? Theme.ACCENT_HOVER : Theme.ACCENT);
			c.textCentered("Done", width / 2, doneY + 4, Theme.ON_ACCENT);
		}
		c.alpha = 1f;
	}

	/** The element's name and size, beside it where it can't cover a neighbor above or below. */
	private void label(Canvas c, HudElement element, int x, int y, int w) {
		String label = element.name + "  " + Math.round(element.position.scale * 100) + "%";
		int labelWidth = c.font.width(label) + 6;
		int labelY = Math.clamp(y - 1, 0, Math.max(0, height - 11));
		int labelX = x + w + 5 + labelWidth <= width ? x + w + 5 : Math.max(0, x - 5 - labelWidth);
		c.rect(labelX, labelY, labelWidth, 11, Theme.ACCENT);
		c.text(label, labelX + 3, labelY + 2, Theme.ON_ACCENT);
	}

	/** What a click on the selected element does, under it or above it where there is no room below. */
	private void hint(Canvas c, String hint, int x, int y, int w, int h) {
		int hintWidth = c.font.width(hint) + 6;
		int hintX = Math.clamp(x + w / 2 - hintWidth / 2, 0, Math.max(0, width - hintWidth));
		int hintY = y + h + 4 + 11 <= height ? y + h + 4 : Math.max(0, y - 15);
		c.rect(hintX, hintY, hintWidth, 11, Theme.withAlpha(Theme.BG, 0xEA));
		c.text(hint, hintX + 3, hintY + 2, Theme.TEXT);
	}

	// ------------------------------------------------------------------ mouse

	boolean mouseDown(double mouseX, double mouseY, int button) {
		HudElement element = elementAt(mouseX, mouseY);
		if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
			if (element != null) {
				element.resetPosition();
				selected = element;
			}
			return true;
		}
		if (button != InputConstants.MOUSE_BUTTON_LEFT) {
			return false;
		}
		// Corners first: a handle reaches a little outside its element. Where the handles
		// of neighboring elements overlap, the nearest corner wins, and the selected
		// element wins a tie.
		HudElement grabbed = null;
		int grabbedCorner = NO_CORNER;
		double nearest = Double.MAX_VALUE;
		for (int i = elements.size() - 1; i >= 0; i--) {
			HudElement candidate = elements.get(i);
			int which = candidate.isEnabled() ? cornerAt(candidate, mouseX, mouseY) : NO_CORNER;
			if (which == NO_CORNER) {
				continue;
			}
			double distance = Math.abs(mouseX - cornerX(candidate, which)) + Math.abs(mouseY - cornerY(candidate, which));
			if (distance < nearest || (distance == nearest && candidate == selected)) {
				nearest = distance;
				grabbed = candidate;
				grabbedCorner = which;
			}
		}
		if (grabbed != null) {
			selected = grabbed;
			dragging = grabbed;
			corner = grabbedCorner;
			// The opposite corner is the one that doesn't move.
			fixedX = cornerX(grabbed, 3 - grabbedCorner);
			fixedY = cornerY(grabbed, 3 - grabbedCorner);
			return true;
		}
		// Elements win over the Done button, so one parked in the middle can still be moved.
		if (element != null) {
			wasSelected = selected == element;
			selected = element;
			dragging = element;
			corner = NO_CORNER;
			grabX = (int) mouseX - left(element);
			grabY = (int) mouseY - top(element);
			pressX = (int) mouseX;
			pressY = (int) mouseY;
			moved = false;
			return true;
		}
		if (overDone(mouseX, mouseY)) {
			done.run();
			return true;
		}
		selected = null;
		return false;
	}

	void mouseDrag(double mouseX, double mouseY, boolean free) {
		if (dragging == null) {
			return;
		}
		if (corner != NO_CORNER) {
			resizeByCorner(mouseX, mouseY);
			return;
		}
		if (!moved && (int) mouseX == pressX && (int) mouseY == pressY) {
			return;
		}
		moved = true;
		int w = dragging.scaledWidth();
		int h = dragging.scaledHeight();
		int x = (int) mouseX - grabX;
		int y = (int) mouseY - grabY;
		guideX = HudLayout.NO_GUIDE;
		guideY = HudLayout.NO_GUIDE;
		if (!free) {
			HudLayout.Snap snapX = HudLayout.snap(x, w, guides(true));
			HudLayout.Snap snapY = HudLayout.snap(y, h, guides(false));
			x = snapX.position();
			y = snapY.position();
			guideX = snapX.guide();
			guideY = snapY.guide();
		}
		HudPosition moved = dragging.position.copy();
		HudLayout.place(moved, x, y, w, h, width, height);
		dragging.setPosition(moved);
		// Where the element ended up, for the guides to reach.
		measureGuides(left(dragging), top(dragging), w, h);
	}

	private void resizeByCorner(double mouseX, double mouseY) {
		boolean rightSide = corner % 2 == 1;
		boolean bottomSide = corner >= 2;
		int reachX = (int) (rightSide ? mouseX - fixedX : fixedX - mouseX);
		int reachY = (int) (bottomSide ? mouseY - fixedY : fixedY - mouseY);
		HudPosition resized = dragging.position.copy();
		resized.scale = HudLayout.scaleForReach(dragging.width(), dragging.height(), reachX, reachY);
		int w = HudLayout.scaled(dragging.width(), resized.scale);
		int h = HudLayout.scaled(dragging.height(), resized.scale);
		HudLayout.place(resized, rightSide ? fixedX : fixedX - w, bottomSide ? fixedY : fixedY - h, w, h, width, height);
		dragging.setPosition(resized);
	}

	/** Lines the dragged element can snap to along one axis. */
	private int[] guides(boolean horizontal) {
		int[] guides = new int[3 + elements.size() * 3];
		int count = 0;
		int screen = horizontal ? width : height;
		guides[count++] = 0;
		guides[count++] = screen / 2;
		guides[count++] = screen;
		for (HudElement other : elements) {
			if (other == dragging || !other.isEnabled()) {
				continue;
			}
			int start = horizontal ? left(other) : top(other);
			int size = horizontal ? other.scaledWidth() : other.scaledHeight();
			guides[count++] = start;
			guides[count++] = start + size / 2;
			guides[count++] = start + size;
		}
		return java.util.Arrays.copyOf(guides, count);
	}

	/**
	 * Work out how long each guide line should be: from the dragged element to whatever
	 * it lined up with, or the whole screen for the screen's own edges and center.
	 */
	private void measureGuides(int x, int y, int w, int h) {
		if (guideX != HudLayout.NO_GUIDE) {
			guideXFrom = y;
			guideXTo = y + h;
			if (guideX == 0 || guideX == width / 2 || guideX == width) {
				guideXFrom = 0;
				guideXTo = height;
			}
			for (HudElement other : elements) {
				if (other == dragging || !other.isEnabled()) {
					continue;
				}
				int start = left(other);
				int size = other.scaledWidth();
				if (guideX == start || guideX == start + size / 2 || guideX == start + size) {
					guideXFrom = Math.min(guideXFrom, top(other));
					guideXTo = Math.max(guideXTo, top(other) + other.scaledHeight());
				}
			}
			// The right edge of the screen is one past the last pixel.
			guideX = Math.min(guideX, width - 1);
		}
		if (guideY != HudLayout.NO_GUIDE) {
			guideYFrom = x;
			guideYTo = x + w;
			if (guideY == 0 || guideY == height / 2 || guideY == height) {
				guideYFrom = 0;
				guideYTo = width;
			}
			for (HudElement other : elements) {
				if (other == dragging || !other.isEnabled()) {
					continue;
				}
				int start = top(other);
				int size = other.scaledHeight();
				if (guideY == start || guideY == start + size / 2 || guideY == start + size) {
					guideYFrom = Math.min(guideYFrom, left(other));
					guideYTo = Math.max(guideYTo, left(other) + other.scaledWidth());
				}
			}
			guideY = Math.min(guideY, height - 1);
		}
	}

	void mouseUp() {
		// Pressed and let go in place on the selected element: a click on a piece of it.
		if (dragging != null && corner == NO_CORNER && !moved && wasSelected) {
			float scale = dragging.position.scale;
			dragging.editClick(Math.round((pressX - left(dragging)) / scale), Math.round((pressY - top(dragging)) / scale));
		}
		dragging = null;
		corner = NO_CORNER;
		guideX = HudLayout.NO_GUIDE;
		guideY = HudLayout.NO_GUIDE;
	}

	boolean mouseScrolled(double mouseX, double mouseY, double amount) {
		HudElement element = dragging != null ? dragging : elementAt(mouseX, mouseY);
		if (element == null || amount == 0) {
			return false;
		}
		selected = element;
		resize(element, amount > 0 ? SCALE_STEP : -SCALE_STEP);
		return true;
	}

	/** Change an element's size around its top-left corner, so it doesn't slide away. */
	private void resize(HudElement element, float by) {
		int x = left(element);
		int y = top(element);
		HudPosition resized = element.position.copy();
		resized.scale = HudPosition.clampScale(resized.scale + by);
		HudLayout.place(resized, x, y, HudLayout.scaled(element.width(), resized.scale),
				HudLayout.scaled(element.height(), resized.scale), width, height);
		element.setPosition(resized);
	}

	// --------------------------------------------------------------- keyboard

	/**
	 * Tab picks an element; the arrows nudge it a pixel (five with Shift); plus and minus
	 * resize it; Delete or Backspace resets it; Enter is Done. Escape is the menu's.
	 */
	boolean key(KeyEvent event) {
		if (event.isCycleFocus()) {
			selectNext(event.hasShiftDown() ? -1 : 1);
			return true;
		}
		if (event.isConfirmation()) {
			done.run();
			return true;
		}
		if (selected == null || !selected.isEnabled()) {
			return false;
		}
		int step = event.hasShiftDown() ? 5 : 1;
		int dx = event.isLeft() ? -step : event.isRight() ? step : 0;
		int dy = event.isUp() ? -step : event.isDown() ? step : 0;
		if (dx != 0 || dy != 0) {
			int w = selected.scaledWidth();
			int h = selected.scaledHeight();
			HudPosition moved = selected.position.copy();
			HudLayout.place(moved, left(selected) + dx, top(selected) + dy, w, h, width, height);
			selected.setPosition(moved);
			return true;
		}
		int input = event.input();
		if (input == InputConstants.KEY_EQUALS || input == InputConstants.KEY_ADD) {
			resize(selected, SCALE_STEP);
			return true;
		}
		if (input == InputConstants.KEY_MINUS) {
			resize(selected, -SCALE_STEP);
			return true;
		}
		if (input == InputConstants.KEY_DELETE || input == InputConstants.KEY_BACKSPACE) {
			selected.resetPosition();
			return true;
		}
		return false;
	}

	private void selectNext(int direction) {
		int count = elements.size();
		int from = selected == null ? (direction > 0 ? -1 : count) : elements.indexOf(selected);
		for (int i = 1; i <= count; i++) {
			HudElement candidate = elements.get(Math.floorMod(from + i * direction, count));
			if (candidate.isEnabled()) {
				selected = candidate;
				return;
			}
		}
	}

	// ------------------------------------------------------ for the game test

	/** {@code hud:<id>} or {@code hud:<id>#corner<0-3>} for an element, {@code editor#done} for the button. */
	int[] locate(String id, String part) {
		if (id.equals("editor")) {
			return "done".equals(part) ? new int[] {doneX, doneY, doneW, 16} : null;
		}
		for (HudElement element : elements) {
			if (element.isEnabled() && id.equals("hud:" + element.id)) {
				if (part != null && part.startsWith("corner")) {
					int which = part.charAt(part.length() - 1) - '0';
					return new int[] {cornerX(element, which), cornerY(element, which), 1, 1};
				}
				if (part != null) {
					// A piece of the element, from its own pixels to the screen's.
					int[] piece = element.part(part);
					float scale = element.position.scale;
					return piece == null ? null : new int[] {
							left(element) + Math.round(piece[0] * scale), top(element) + Math.round(piece[1] * scale),
							Math.max(1, Math.round(piece[2] * scale)), Math.max(1, Math.round(piece[3] * scale))};
				}
				return new int[] {left(element), top(element), element.scaledWidth(), element.scaledHeight()};
			}
		}
		return null;
	}

	String selectedId() {
		return selected == null ? null : selected.id;
	}
}
