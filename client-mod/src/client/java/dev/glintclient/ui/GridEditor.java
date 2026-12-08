package dev.glintclient.ui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.config.GridCode;
import dev.glintclient.config.GridSetting;
import dev.glintclient.theme.Theme;
import net.minecraft.client.input.KeyEvent;

import java.util.List;

/**
 * The row for a {@link GridSetting}: a pixel grid to draw on, the ready-made drawings to
 * start from, and buttons to copy the drawing as a code, paste one, or clear it.
 *
 * <p>With the mouse, click or drag to draw and right-click to erase. With the keyboard,
 * Enter starts editing: the arrows move a cursor, Space flips the cell, Escape finishes.
 */
final class GridEditor extends Rows.Row {
	private static final int CELL = 6;
	private static final int PAD = 8;
	private static final int THUMB_GAP = 3;
	private static final int BUTTON_HEIGHT = 16;
	private static final String[] BUTTONS = {"Copy code", "Paste code", "Clear"};
	private static final int NOTE_MILLIS = 2500;

	private final RowHost menu;
	private final GridSetting setting;
	private final int size;
	private final int gridPixels;
	private final int thumb;
	private final boolean[][] presets;
	private final int[] buttonWidths = new int[BUTTONS.length];
	/** Where each button sits beside the grid: its offset from the left, and which line it is on. */
	private final int[] buttonLefts = new int[BUTTONS.length];
	private final int[] buttonLines = new int[BUTTONS.length];
	private int buttonLineCount = 1;
	private int sideWidth;
	private List<String> noteLines = List.of();

	private int perRow = 1;
	private int measuredWidth = -1;
	/** Whether a drag is drawing or erasing; meaningless when not dragging. */
	private boolean painting;
	private boolean paintValue;
	/** True while the keyboard is editing the grid. */
	private boolean editing;
	private int cursorX;
	private int cursorY;
	private String note = "";
	private boolean noteBad;
	private long noteAt;

	GridEditor(RowHost menu, GridSetting setting) {
		super(setting);
		this.menu = menu;
		this.setting = setting;
		this.size = setting.size();
		this.gridPixels = size * CELL;
		this.thumb = size + 4;
		this.cursorX = size / 2;
		this.cursorY = size / 2;
		GridSetting.Preset[] ready = setting.presets();
		this.presets = new boolean[ready.length][];
		for (int i = 0; i < ready.length; i++) {
			presets[i] = GridCode.decode(ready[i].code(), size * size);
		}
	}

	@Override
	int controlWidth() {
		return 0;
	}

	// Geometry, all relative to the row.
	private int gridX() {
		return x + PAD + 1;
	}

	private int gridY() {
		return y + base + 3;
	}

	private int sideX() {
		return gridX() + gridPixels + 13;
	}

	private int presetX(int index) {
		return sideX() + (index % perRow) * (thumb + THUMB_GAP);
	}

	private int presetY(int index) {
		return gridY() + 11 + (index / perRow) * (thumb + THUMB_GAP);
	}

	private int presetRows() {
		return (presets.length + perRow - 1) / perRow;
	}

	private int buttonsY() {
		return presetY(0) + presetRows() * (thumb + THUMB_GAP) + 3;
	}

	private int buttonX(int index) {
		return sideX() + buttonLefts[index];
	}

	private int buttonY(int index) {
		return buttonsY() + buttonLines[index] * (BUTTON_HEIGHT + 3);
	}

	private int noteY() {
		return buttonsY() + buttonLineCount * (BUTTON_HEIGHT + 3) + 1;
	}

	@Override
	void refresh(Canvas c) {
		if (measuredWidth != w) {
			measuredWidth = w;
			for (int i = 0; i < BUTTONS.length; i++) {
				buttonWidths[i] = c.font.width(BUTTONS[i]) + 14;
			}
			// Measured from the width alone: the row is positioned after this.
			int room = w - PAD - (PAD + 1 + gridPixels + 13);
			sideWidth = room;
			perRow = Math.max(1, (room + THUMB_GAP) / (thumb + THUMB_GAP));
			// The buttons run on to another line where the menu is narrow.
			int left = 0;
			int line = 0;
			for (int i = 0; i < BUTTONS.length; i++) {
				if (left > 0 && left + buttonWidths[i] > room) {
					left = 0;
					line++;
				}
				buttonLefts[i] = left;
				buttonLines[i] = line;
				left += buttonWidths[i] + 5;
			}
			buttonLineCount = line + 1;
		}
		// A note (such as a share code that was refused) wraps onto as many lines as it needs.
		noteLines = note.isEmpty() ? List.of() : Canvas.wrap(c.font, note, sideWidth);
		int side = 11 + presetRows() * (thumb + THUMB_GAP) + 3 + buttonLineCount * (BUTTON_HEIGHT + 3) + Math.max(1, noteLines.size()) * 10;
		h = base + 3 + Math.max(gridPixels + 2, side) + 5;
	}

	@Override
	void control(Canvas c, boolean hovered) {
		int gridX = gridX();
		int gridY = gridY();
		c.rect(gridX - 1, gridY - 1, gridPixels + 2, gridPixels + 2, Theme.BORDER);
		c.rect(gridX, gridY, gridPixels, gridPixels, Theme.BG);
		// The middle row and column, to draw around.
		int middle = size / 2 * CELL;
		c.rect(gridX + middle, gridY, CELL, gridPixels, Theme.SURFACE);
		c.rect(gridX, gridY + middle, gridPixels, CELL, Theme.SURFACE);
		boolean[] cells = setting.cells();
		for (int cy = 0; cy < size; cy++) {
			for (int cx = 0; cx < size; cx++) {
				if (cells[cy * size + cx]) {
					c.rect(gridX + cx * CELL, gridY + cy * CELL, CELL, CELL, Theme.TEXT);
				}
			}
		}
		if (editing) {
			c.outline(gridX + cursorX * CELL - 1, gridY + cursorY * CELL - 1, CELL + 2, CELL + 2, 0, Theme.ACCENT);
		} else if (hovered && inside(c.mouseX, c.mouseY, gridX, gridY, gridPixels, gridPixels)) {
			int cx = (c.mouseX - gridX) / CELL;
			int cy = (c.mouseY - gridY) / CELL;
			c.outline(gridX + cx * CELL - 1, gridY + cy * CELL - 1, CELL + 2, CELL + 2, 0, Theme.FAINT);
		}

		int sideX = sideX();
		c.text("Presets", sideX, gridY, Theme.MUTED);
		for (int i = 0; i < presets.length; i++) {
			int left = presetX(i);
			int top = presetY(i);
			boolean over = hovered && inside(c.mouseX, c.mouseY, left, top, thumb, thumb);
			boolean chosen = setting.presets()[i].code().equals(setting.get());
			c.rect(left, top, thumb, thumb, over ? Theme.RAISED : Theme.BG);
			c.outline(left, top, thumb, thumb, 0, chosen ? Theme.ACCENT : over ? Theme.FAINT : Theme.BORDER);
			boolean[] preset = presets[i];
			for (int cy = 0; cy < size; cy++) {
				for (int cx = 0; cx < size; cx++) {
					if (preset[cy * size + cx]) {
						c.rect(left + 2 + cx, top + 2 + cy, 1, 1, Theme.TEXT);
					}
				}
			}
		}

		for (int i = 0; i < BUTTONS.length; i++) {
			int left = buttonX(i);
			int top = buttonY(i);
			boolean over = hovered && inside(c.mouseX, c.mouseY, left, top, buttonWidths[i], BUTTON_HEIGHT);
			c.round(left, top, buttonWidths[i], BUTTON_HEIGHT, 1, over ? Theme.BORDER : Theme.RAISED);
			c.textCentered(BUTTONS[i], left + buttonWidths[i] / 2, top + 4, Theme.TEXT);
		}
		if (!note.isEmpty()) {
			if (System.currentTimeMillis() - noteAt > NOTE_MILLIS) {
				note = "";
			} else {
				for (int i = 0; i < noteLines.size(); i++) {
					c.text(noteLines.get(i), sideX, noteY() + i * 10, noteBad ? Theme.DANGER : Theme.MUTED);
				}
			}
		}
	}

	private void say(String text, boolean bad) {
		note = text;
		noteBad = bad;
		noteAt = System.currentTimeMillis();
	}

	private void press(int button) {
		switch (button) {
			case 0 -> {
				menu.copy(setting.get());
				say("Copied.", false);
			}
			case 1 -> {
				if (setting.offer(menu.clipboard())) {
					say("Pasted.", false);
				} else {
					say("That isn't a code.", true);
				}
			}
			default -> setting.clear();
		}
	}

	private void paintAt(double mouseX, double mouseY) {
		int cx = (int) Math.floor((mouseX - gridX()) / CELL);
		int cy = (int) Math.floor((mouseY - gridY()) / CELL);
		setting.paint(cx, cy, paintValue);
	}

	private void stopEditing() {
		if (editing) {
			editing = false;
			menu.captureKeys(null);
		}
	}

	@Override
	boolean mouseDown(double mouseX, double mouseY, int button) {
		stopEditing();
		if (inside(mouseX, mouseY, gridX(), gridY(), gridPixels, gridPixels)) {
			int cx = (int) ((mouseX - gridX()) / CELL);
			int cy = (int) ((mouseY - gridY()) / CELL);
			// A left press flips the cell it lands on, and the drag carries that on.
			paintValue = button == InputConstants.MOUSE_BUTTON_LEFT && !setting.cell(cx, cy);
			painting = true;
			paintAt(mouseX, mouseY);
			return true;
		}
		if (button != InputConstants.MOUSE_BUTTON_LEFT) {
			return false;
		}
		for (int i = 0; i < presets.length; i++) {
			if (inside(mouseX, mouseY, presetX(i), presetY(i), thumb, thumb)) {
				setting.set(setting.presets()[i].code());
				return true;
			}
		}
		for (int i = 0; i < BUTTONS.length; i++) {
			if (inside(mouseX, mouseY, buttonX(i), buttonY(i), buttonWidths[i], BUTTON_HEIGHT)) {
				press(i);
				return true;
			}
		}
		return false;
	}

	@Override
	void mouseDrag(double mouseX, double mouseY) {
		if (painting) {
			paintAt(mouseX, mouseY);
		}
	}

	@Override
	void mouseUp() {
		painting = false;
	}

	@Override
	boolean keyDown(KeyEvent event) {
		if (!editing) {
			if (event.isSelection()) {
				editing = true;
				menu.captureKeys(this);
				return true;
			}
			return false;
		}
		if (event.isEscape()) {
			stopEditing();
		} else if (event.isLeft()) {
			cursorX = Math.max(0, cursorX - 1);
		} else if (event.isRight()) {
			cursorX = Math.min(size - 1, cursorX + 1);
		} else if (event.isUp()) {
			cursorY = Math.max(0, cursorY - 1);
		} else if (event.isDown()) {
			cursorY = Math.min(size - 1, cursorY + 1);
		} else if (event.isSelection()) {
			setting.paint(cursorX, cursorY, !setting.cell(cursorX, cursorY));
		} else if (event.isCopy()) {
			press(0);
		} else if (event.isPaste()) {
			press(1);
		}
		return true;
	}

	@Override
	void blur() {
		editing = false;
	}

	@Override
	int[] part(String name) {
		if (name.equals("grid")) {
			return new int[] {gridX(), gridY(), gridPixels, gridPixels};
		}
		if (name.startsWith("cell:")) {
			String[] at = name.substring(5).split(",");
			return new int[] {gridX() + Integer.parseInt(at[0]) * CELL, gridY() + Integer.parseInt(at[1]) * CELL, CELL, CELL};
		}
		if (name.startsWith("preset:")) {
			int index = Integer.parseInt(name.substring(7));
			return index < presets.length ? new int[] {presetX(index), presetY(index), thumb, thumb} : null;
		}
		for (int i = 0; i < BUTTONS.length; i++) {
			if (BUTTONS[i].equals(name)) {
				return new int[] {buttonX(i), buttonY(i), buttonWidths[i], BUTTON_HEIGHT};
			}
		}
		return null;
	}
}
