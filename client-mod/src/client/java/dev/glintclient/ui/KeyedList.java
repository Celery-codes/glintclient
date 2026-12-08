package dev.glintclient.ui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.config.KeyedSetting;
import dev.glintclient.theme.Theme;
import net.minecraft.client.input.KeyEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The row for a {@link KeyedSetting}: a search box, buttons for the whole list, and a
 * line per entry with its scale (minus, value, plus) and its switch. The lines are part
 * of the page, which does the scrolling.
 */
final class KeyedList extends Rows.Row {
	private static final int PAD = 8;
	private static final int LINE = 15;
	private static final int SEARCH_HEIGHT = 14;
	private static final int SEARCH_WIDTH = 120;
	private static final int STEP = 11;
	private static final int VALUE = 34;
	private static final String[] BUTTONS = {"All on", "All off", "Reset"};
	private static final int LIMIT = 40;

	private final RowHost menu;
	private final KeyedSetting setting;
	private final List<String> shown = new ArrayList<>();
	private final List<String> labels = new ArrayList<>();
	private final int[] buttonWidths = new int[BUTTONS.length];
	private String filter = "";
	/** What is being typed in the search box, or null when it doesn't have the keyboard. */
	private StringBuilder typing;
	private boolean listed;

	KeyedList(RowHost menu, KeyedSetting setting) {
		super(setting);
		this.menu = menu;
		this.setting = setting;
	}

	@Override
	int controlWidth() {
		return 0;
	}

	private void relist() {
		listed = true;
		shown.clear();
		labels.clear();
		String wanted = filter.toLowerCase(Locale.ROOT).strip();
		for (String key : setting.keys()) {
			String label = KeyedSetting.label(key);
			if (wanted.isEmpty() || label.toLowerCase(Locale.ROOT).contains(wanted) || key.contains(wanted)) {
				shown.add(key);
				labels.add(label);
			}
		}
	}

	// Geometry, relative to the row.
	private int barY() {
		return y + base + 2;
	}

	private int buttonX(int index) {
		int left = x + PAD + SEARCH_WIDTH + 8;
		for (int i = 0; i < index; i++) {
			left += buttonWidths[i] + 4;
		}
		return left;
	}

	private int lineY(int index) {
		return barY() + SEARCH_HEIGHT + 6 + index * LINE;
	}

	private int toggleX() {
		return right() - Canvas.TOGGLE_WIDTH;
	}

	private int plusX() {
		return toggleX() - 12 - STEP;
	}

	private int minusX() {
		return plusX() - VALUE - STEP;
	}

	@Override
	void refresh(Canvas c) {
		if (!listed) {
			relist();
			for (int i = 0; i < BUTTONS.length; i++) {
				buttonWidths[i] = c.font.width(BUTTONS[i]) + 12;
			}
		}
		h = base + 2 + SEARCH_HEIGHT + 6 + Math.max(1, shown.size()) * LINE + 4;
	}

	@Override
	void control(Canvas c, boolean hovered) {
		int barY = barY();
		boolean editing = typing != null;
		c.round(x + PAD, barY, SEARCH_WIDTH, SEARCH_HEIGHT, 1, Theme.BG);
		c.outline(x + PAD, barY, SEARCH_WIDTH, SEARCH_HEIGHT, 1, editing ? Theme.ACCENT : Theme.BORDER);
		if (filter.isEmpty() && !editing) {
			c.text("Search", x + PAD + 5, barY + 3, Theme.FAINT);
		} else {
			String caret = editing && System.currentTimeMillis() / 400 % 2 == 0 ? "_" : "";
			c.text(Canvas.fit(c.font, filter, SEARCH_WIDTH - 16) + caret, x + PAD + 5, barY + 3, Theme.TEXT);
		}
		for (int i = 0; i < BUTTONS.length; i++) {
			int left = buttonX(i);
			boolean over = hovered && inside(c.mouseX, c.mouseY, left, barY, buttonWidths[i], SEARCH_HEIGHT);
			c.round(left, barY, buttonWidths[i], SEARCH_HEIGHT, 1, over ? Theme.BORDER : Theme.RAISED);
			c.textCentered(BUTTONS[i], left + buttonWidths[i] / 2, barY + 3, Theme.TEXT);
		}
		if (shown.isEmpty()) {
			c.text("Nothing matches.", x + PAD, lineY(0) + 3, Theme.FAINT);
			return;
		}
		int toggleX = toggleX();
		int plusX = plusX();
		int minusX = minusX();
		for (int i = 0; i < shown.size(); i++) {
			int top = lineY(i);
			String key = shown.get(i);
			boolean on = setting.on(key);
			boolean over = hovered && c.mouseY >= top && c.mouseY < top + LINE;
			if (over) {
				c.rect(x + 3, top, w - 6, LINE, Theme.RAISED);
			}
			c.text(labels.get(i), x + PAD, top + 4, on ? Theme.TEXT : Theme.FAINT);
			float scale = setting.scale(key);
			c.round(minusX, top + 2, STEP, STEP, 1, Theme.BG);
			c.textCentered("-", minusX + STEP / 2 + 1, top + 4, Theme.MUTED);
			c.textCentered(String.format(Locale.ROOT, "%.2fx", scale), minusX + STEP + VALUE / 2, top + 4,
					scale == 1f ? Theme.MUTED : Theme.ACCENT);
			c.round(plusX, top + 2, STEP, STEP, 1, Theme.BG);
			c.textCentered("+", plusX + STEP / 2 + 1, top + 4, Theme.MUTED);
			c.toggle(toggleX, top + 3, on ? 1f : 0f, over ? 1f : 0f);
		}
	}

	private void stopTyping() {
		if (typing != null) {
			typing = null;
			menu.captureKeys(null);
		}
	}

	private void setFilter(String text) {
		filter = text;
		relist();
	}

	@Override
	boolean mouseDown(double mouseX, double mouseY, int button) {
		int barY = barY();
		if (inside(mouseX, mouseY, x + PAD, barY, SEARCH_WIDTH, SEARCH_HEIGHT)) {
			if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
				setFilter("");
			}
			typing = new StringBuilder(filter);
			menu.captureKeys(this);
			return true;
		}
		stopTyping();
		for (int i = 0; i < BUTTONS.length; i++) {
			if (inside(mouseX, mouseY, buttonX(i), barY, buttonWidths[i], SEARCH_HEIGHT)) {
				switch (i) {
					case 0 -> setting.setAll(true);
					case 1 -> setting.setAll(false);
					default -> setting.reset();
				}
				UiSounds.next(i == 0 ? UiSounds.Effect.TOGGLE_ON : i == 1 ? UiSounds.Effect.TOGGLE_OFF : UiSounds.Effect.REMOVE);
				return true;
			}
		}
		int index = (int) Math.floor((mouseY - lineY(0)) / LINE);
		if (mouseY < lineY(0) || index < 0 || index >= shown.size()) {
			return false;
		}
		String key = shown.get(index);
		if (mouseX >= minusX() - 2 && mouseX < minusX() + STEP + 2) {
			setting.setScale(key, setting.scale(key) - KeyedSetting.SCALE_STEP);
			UiSounds.next(UiSounds.Effect.SLIDE);
		} else if (mouseX >= plusX() - 2 && mouseX < plusX() + STEP + 2) {
			setting.setScale(key, setting.scale(key) + KeyedSetting.SCALE_STEP);
			UiSounds.next(UiSounds.Effect.SLIDE);
		} else if (mouseX >= minusX() + STEP + 2 && mouseX < plusX() - 2) {
			// The number itself: back to normal size.
			setting.setScale(key, 1f);
			UiSounds.next(UiSounds.Effect.REMOVE);
		} else {
			setting.setOn(key, !setting.on(key));
			UiSounds.toggled(setting.on(key));
		}
		return true;
	}

	@Override
	boolean keyDown(KeyEvent event) {
		if (typing == null) {
			if (event.isSelection()) {
				typing = new StringBuilder(filter);
				menu.captureKeys(this);
				return true;
			}
			return false;
		}
		if (event.isEscape() || event.isConfirmation()) {
			stopTyping();
		} else if (event.input() == InputConstants.KEY_BACKSPACE) {
			if (typing.length() > 0) {
				typing.setLength(typing.length() - 1);
				setFilter(typing.toString());
			}
		}
		return true;
	}

	@Override
	void typed(String text) {
		if (typing != null && typing.length() + text.length() <= LIMIT) {
			typing.append(text);
			setFilter(typing.toString());
		}
	}

	@Override
	void blur() {
		typing = null;
	}

	@Override
	int[] part(String name) {
		if (name.equals("search")) {
			return new int[] {x + PAD, barY(), SEARCH_WIDTH, SEARCH_HEIGHT};
		}
		for (int i = 0; i < BUTTONS.length; i++) {
			if (BUTTONS[i].equals(name)) {
				return new int[] {buttonX(i), barY(), buttonWidths[i], SEARCH_HEIGHT};
			}
		}
		int colon = name.indexOf(':');
		int index = colon < 0 ? -1 : shown.indexOf(name.substring(colon + 1));
		if (index < 0) {
			return null;
		}
		int top = lineY(index);
		return switch (name.substring(0, colon)) {
			case "toggle" -> new int[] {toggleX(), top + 3, Canvas.TOGGLE_WIDTH, Canvas.TOGGLE_HEIGHT};
			case "plus" -> new int[] {plusX(), top + 2, STEP, STEP};
			case "minus" -> new int[] {minusX(), top + 2, STEP, STEP};
			case "line" -> new int[] {x, top, w, LINE};
			default -> null;
		};
	}

	/** How many entries the search leaves, for tests. */
	int shownCount() {
		return shown.size();
	}
}
