package dev.glintclient.ui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.config.ActionSetting;
import dev.glintclient.theme.Theme;
import net.minecraft.client.input.KeyEvent;

/** The row for an {@link ActionSetting}: its name on the left, its buttons on the right. */
final class ActionRow extends Rows.Row {
	private static final int HEIGHT = 14;
	private static final int GAP = 4;

	private final ActionSetting setting;
	private final String[] labels;
	private final int[] widths;
	private int total = -1;
	/** The button the keyboard is on. */
	private int chosen;

	ActionRow(ActionSetting setting) {
		super(setting);
		this.setting = setting;
		this.labels = setting.labels();
		this.widths = new int[labels.length];
	}

	@Override
	int controlWidth() {
		return Math.max(total, 0);
	}

	@Override
	void refresh(Canvas c) {
		if (total < 0) {
			total = -GAP;
			for (int i = 0; i < labels.length; i++) {
				widths[i] = c.font.width(labels[i]) + 12;
				total += widths[i] + GAP;
			}
		}
	}

	private int buttonX(int index) {
		int left = right() - total;
		for (int i = 0; i < index; i++) {
			left += widths[i] + GAP;
		}
		return left;
	}

	@Override
	void control(Canvas c, boolean hovered) {
		int top = centered(HEIGHT);
		for (int i = 0; i < labels.length; i++) {
			int left = buttonX(i);
			boolean over = hovered && inside(c.mouseX, c.mouseY, left, top, widths[i], HEIGHT);
			c.round(left, top, widths[i], HEIGHT, 1, over ? Theme.BORDER : Theme.RAISED);
			c.outline(left, top, widths[i], HEIGHT, 1, Theme.BORDER);
			c.textCentered(labels[i], left + widths[i] / 2, top + 3, Theme.TEXT);
		}
	}

	@Override
	boolean mouseDown(double mouseX, double mouseY, int button) {
		if (button != InputConstants.MOUSE_BUTTON_LEFT) {
			return false;
		}
		int top = centered(HEIGHT);
		for (int i = 0; i < labels.length; i++) {
			if (inside(mouseX, mouseY, buttonX(i), top, widths[i], HEIGHT)) {
				chosen = i;
				UiSounds.labelled(null, labels[i]);
				setting.press(i);
				return true;
			}
		}
		return false;
	}

	@Override
	boolean keyDown(KeyEvent event) {
		if (event.isLeft() && chosen > 0) {
			chosen--;
			return true;
		}
		if (event.isRight() && chosen < labels.length - 1) {
			chosen++;
			return true;
		}
		if (event.isSelection()) {
			setting.press(chosen);
			return true;
		}
		return false;
	}

	@Override
	int[] part(String name) {
		for (int i = 0; i < labels.length; i++) {
			if (labels[i].equals(name)) {
				return new int[] {buttonX(i), centered(HEIGHT), widths[i], HEIGHT};
			}
		}
		return null;
	}
}
