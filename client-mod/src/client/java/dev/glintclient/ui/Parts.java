package dev.glintclient.ui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.theme.Theme;
import net.minecraft.client.gui.Font;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/** The menu's smaller components: headings, buttons, the sidebar entries and so on. */
final class Parts {
	private Parts() {
	}

	/** A page's title, with a quieter note after it ("3 features"). */
	static final class Heading extends Widget {
		private final String title;
		private final String note;

		Heading(String title, String note) {
			this.title = title;
			this.note = note;
			this.h = 12;
		}

		@Override
		void draw(Canvas c, boolean hovered, boolean focused) {
			c.wideText(title, x, y + 1, Theme.TEXT);
			c.text(note, x + c.wide().width(title) + 6, y + 1, Theme.FAINT);
		}
	}

	/**
	 * The name of a group of settings, with a rule running out to the right. One made with
	 * a fold key is a section that a click folds away and brings back: a small arrow after
	 * the name points up while the section is open and down while it is folded.
	 */
	static final class GroupLabel extends Widget {
		private final String label;
		/** What this section is remembered as folded under, or null for a heading that doesn't fold. */
		private final String fold;
		private final java.util.Set<String> folded;
		private final Runnable changed;

		GroupLabel(String label) {
			this(label, null, null, null);
		}

		/**
		 * @param fold    the name the section's state is kept under
		 * @param folded  the names of the sections that are folded
		 * @param changed called after a click changes that
		 */
		GroupLabel(String label, String fold, java.util.Set<String> folded, Runnable changed) {
			this.label = label;
			this.fold = fold;
			this.folded = folded;
			this.changed = changed;
			this.h = 10;
			if (fold != null) {
				this.key = "group:" + label;
			}
		}

		boolean collapsed() {
			return fold != null && folded.contains(fold);
		}

		private void toggle() {
			if (!folded.remove(fold)) {
				folded.add(fold);
			}
			changed.run();
		}

		@Override
		int gapAbove() {
			return 9;
		}

		@Override
		boolean focusable() {
			return fold != null;
		}

		@Override
		boolean mouseDown(double mouseX, double mouseY, int button) {
			if (fold == null || button != InputConstants.MOUSE_BUTTON_LEFT) {
				return false;
			}
			toggle();
			UiSounds.folded(folded.contains(fold));
			return true;
		}

		@Override
		boolean keyDown(KeyEvent event) {
			if (fold != null && event.isSelection()) {
				toggle();
				return true;
			}
			return false;
		}

		@Override
		int[] part(String name) {
			return "arrow".equals(name) && fold != null ? new int[] {x + labelWidth + 5, y, 9, 9} : null;
		}

		/** The label's width as last drawn. */
		private int labelWidth;

		@Override
		void draw(Canvas c, boolean hovered, boolean focused) {
			float lift = fold == null ? 0f : hover(c, hovered);
			int color = Canvas.mix(Theme.MUTED, Theme.TEXT, lift);
			c.text(label, x + 1, y, color);
			labelWidth = c.font.width(label);
			int ruleX = x + labelWidth + 8;
			if (fold != null) {
				// The arrow: a chevron seven pixels wide, drawn row by row.
				boolean down = collapsed();
				int left = x + labelWidth + 6;
				for (int row = 0; row < 4; row++) {
					int rowY = y + 2 + (down ? row : 3 - row);
					c.rect(left + row, rowY, 1, 2, color);
					c.rect(left + 6 - row, rowY, 1, 2, color);
				}
				ruleX += 12;
			}
			c.rect(ruleX, y + 4, x + w - ruleX, 1, Theme.BORDER);
			if (focused) {
				c.focusRing(x - 1, y - 2, w + 2, h + 4, 2);
			}
		}
	}

	/** Shown where a page has nothing to list. */
	static final class Empty extends Widget {
		private final Icon icon;
		private final String title;
		private final String text;

		private int wrappedWidth = -1;
		private List<String> lines = List.of();

		Empty(Icon icon, String title, String text) {
			this.icon = icon;
			this.title = title;
			this.text = text;
			this.h = 110;
		}

		@Override
		void update(Canvas c) {
			if (w > 0 && wrappedWidth != w) {
				wrappedWidth = w;
				lines = Canvas.wrap(c.font, text, w - 20);
				h = Math.max(110, 75 + lines.size() * 10 + 25);
			}
		}

		@Override
		void draw(Canvas c, boolean hovered, boolean focused) {
			int center = x + w / 2;
			c.round(center - 14, y + 24, 28, 28, 2, Theme.SURFACE);
			c.outline(center - 14, y + 24, 28, 28, 2, Theme.BORDER);
			c.icon(icon, center - 6, y + 32, Theme.MUTED);
			c.wideTextCentered(title, center, y + 62, Theme.TEXT);
			for (int i = 0; i < lines.size(); i++) {
				c.textCentered(lines.get(i), center, y + 75 + i * 10, Theme.FAINT);
			}
		}
	}

	/** A fact about something: what it is on the left, the value on the right. */
	static final class Info extends Widget {
		private final String label;
		private final String value;
		private int wrappedWidth = -1;
		private List<String> lines = List.of();

		Info(String label, String value) {
			this.label = label;
			this.value = value;
			this.h = 20;
		}

		@Override
		void update(Canvas c) {
			if (w > 0 && wrappedWidth != w) {
				wrappedWidth = w;
				// A long value (a list of authors) wraps onto more lines, each kept to the right.
				lines = Canvas.wrap(c.font, value, w - 24 - c.font.width(label));
				h = 10 + Math.max(1, lines.size()) * 10;
			}
		}

		@Override
		void draw(Canvas c, boolean hovered, boolean focused) {
			c.round(x, y, w, h, 2, Theme.SURFACE);
			c.text(label, x + 8, y + 6, Theme.MUTED);
			for (int i = 0; i < lines.size(); i++) {
				c.textRight(lines.get(i), x + w - 8, y + 6 + i * 10, Theme.TEXT);
			}
		}
	}

	/** A paragraph of quieter text, wrapped to the page. */
	static final class Note extends Widget {
		private final String text;
		private int wrappedWidth = -1;
		private List<FormattedCharSequence> lines = List.of();

		Note(String text) {
			this.text = text;
			this.h = 10;
		}

		@Override
		int gapAbove() {
			return 6;
		}

		@Override
		void update(Canvas c) {
			if (w > 0 && wrappedWidth != w) {
				wrappedWidth = w;
				lines = c.font.split(Component.literal(text), w - 4);
				h = lines.size() * 10;
			}
		}

		@Override
		void draw(Canvas c, boolean hovered, boolean focused) {
			for (int i = 0; i < lines.size(); i++) {
				c.text(lines.get(i), x + 1, y + i * 10, Theme.MUTED);
			}
		}
	}

	/** A row of text buttons. The keyboard selects the row, then picks a button with left and right. */
	static final class Buttons extends Widget {
		private record Button(String label, boolean primary, Runnable action, int width) {
		}

		private final Font font;
		private final List<Button> buttons = new ArrayList<>();
		private int chosen;

		Buttons(Font font) {
			this.font = font;
			this.h = 16;
		}

		Buttons add(String label, boolean primary, Runnable action) {
			buttons.add(new Button(label, primary, action, font.width(label) + 16));
			return this;
		}

		@Override
		boolean focusable() {
			return true;
		}

		private int buttonAt(double mouseX) {
			int left = x;
			for (int i = 0; i < buttons.size(); i++) {
				int width = buttons.get(i).width;
				if (mouseX >= left && mouseX < left + width) {
					return i;
				}
				left += width + 5;
			}
			return -1;
		}

		@Override
		boolean contains(double mouseX, double mouseY) {
			return mouseY >= y && mouseY < y + h && buttonAt(mouseX) >= 0;
		}

		@Override
		void draw(Canvas c, boolean hovered, boolean focused) {
			int over = hovered ? buttonAt(c.mouseX) : -1;
			int left = x;
			for (int i = 0; i < buttons.size(); i++) {
				Button button = buttons.get(i);
				boolean hot = i == over;
				int fill = button.primary ? (hot ? Theme.ACCENT_HOVER : Theme.ACCENT) : (hot ? Theme.BORDER : Theme.RAISED);
				c.round(left, y, button.width, h, 1, fill);
				c.textCentered(button.label, left + button.width / 2, y + 4, button.primary ? Theme.ON_ACCENT : Theme.TEXT);
				if (focused && i == chosen) {
					c.focusRing(left, y, button.width, h, 1);
				}
				left += button.width + 5;
			}
		}

		@Override
		boolean mouseDown(double mouseX, double mouseY, int button) {
			int index = buttonAt(mouseX);
			if (index < 0 || button != InputConstants.MOUSE_BUTTON_LEFT) {
				return false;
			}
			chosen = index;
			UiSounds.labelled(null, buttons.get(index).label);
			buttons.get(index).action.run();
			return true;
		}

		@Override
		boolean keyDown(KeyEvent event) {
			if (event.isLeft() && chosen > 0) {
				chosen--;
				return true;
			}
			if (event.isRight() && chosen < buttons.size() - 1) {
				chosen++;
				return true;
			}
			if (event.isSelection()) {
				buttons.get(chosen).action.run();
				return true;
			}
			return false;
		}

		@Override
		int[] part(String name) {
			int left = x;
			for (Button button : buttons) {
				if (button.label.equals(name) || name.equals("first")) {
					return new int[] {left, y, button.width, h};
				}
				left += button.width + 5;
			}
			return null;
		}
	}

	/** A setting found by search: where it lives, its name, and what it does. */
	static final class Result extends Widget {
		private final Icon icon;
		private final String owner;
		private final String name;
		private final String description;
		private final Runnable open;
		private int wrappedWidth = -1;
		/** The description on the same line as the name when it fits there, otherwise wrapped below it. */
		private boolean below;
		private List<String> lines = List.of();

		Result(Icon icon, String owner, String name, String description, Runnable open) {
			this.icon = icon;
			this.owner = owner;
			this.name = name;
			this.description = description;
			this.open = open;
			this.h = 22;
		}

		@Override
		boolean focusable() {
			return true;
		}

		/** Where the description starts when it shares the line, from the row's left edge. */
		private int besideX(Font font) {
			return 24 + font.width(owner) + 12 + font.width(name) + 8;
		}

		@Override
		void update(Canvas c) {
			if (w > 0 && wrappedWidth != w) {
				wrappedWidth = w;
				int beside = w - 22 - besideX(c.font);
				below = c.font.width(description) > beside;
				lines = below ? Canvas.wrap(c.font, description, w - 24 - 22) : List.of(description);
				h = below ? 22 + lines.size() * 10 : 22;
			}
		}

		@Override
		void draw(Canvas c, boolean hovered, boolean focused) {
			float lift = hover(c, hovered);
			c.round(x, y, w, h, 2, Canvas.mix(Theme.SURFACE, Theme.RAISED, lift));
			c.icon(icon, x + 6, y + 5, Theme.MUTED);
			int textX = x + 24;
			c.text(owner, textX, y + 7, Theme.MUTED);
			textX += c.font.width(owner) + 2;
			c.icon(Icon.FORWARD, textX - 2, y + 5, Theme.FAINT);
			textX += 10;
			c.text(name, textX, y + 7, Theme.TEXT);
			for (int i = 0; i < lines.size(); i++) {
				if (below) {
					c.text(lines.get(i), x + 24, y + 18 + i * 10, Theme.FAINT);
				} else {
					c.text(lines.get(i), x + besideX(c.font), y + 7, Theme.FAINT);
				}
			}
			c.icon(Icon.FORWARD, x + w - 17, y + 5, Canvas.mix(Theme.FAINT, Theme.ACCENT, lift));
			if (focused) {
				c.focusRing(x, y, w, h, 2);
			}
		}

		@Override
		boolean mouseDown(double mouseX, double mouseY, int button) {
			UiSounds.next(UiSounds.Effect.OPEN);
			open.run();
			return true;
		}

		@Override
		boolean keyDown(KeyEvent event) {
			if (event.isSelection()) {
				open.run();
				return true;
			}
			return false;
		}
	}

	/** The top of a settings page: a way back, what the page is for, and its master switch. */
	static final class PageHeader extends Widget {
		private static final int BACK = 18;
		private static final int TILE = 20;

		private final Picture picture;
		private final String title;
		private final String description;
		private final BooleanSupplier enabled;
		private final Runnable toggle;
		private final Runnable back;
		private float on = -1f;
		private float backHover;
		private int wrappedWidth = -1;
		private List<String> titleLines = List.of();
		private List<String> lines = List.of();

		PageHeader(Picture picture, String title, String description, BooleanSupplier enabled, Runnable toggle, Runnable back) {
			this.picture = picture;
			this.title = title;
			this.description = description;
			this.enabled = enabled;
			this.toggle = toggle;
			this.back = back;
			this.h = 22;
			this.key = "header";
		}

		/** Only the switch is worth selecting: Escape already goes back. */
		@Override
		boolean focusable() {
			return enabled != null;
		}

		private int toggleX() {
			return x + w - Canvas.TOGGLE_WIDTH - 2;
		}

		private boolean overBack(double mouseX, double mouseY) {
			return inside(mouseX, mouseY, x, y + 1, BACK + 2, BACK + 2);
		}

		private boolean overToggle(double mouseX) {
			return enabled != null && mouseX >= toggleX() - 6;
		}

		private int textX() {
			return x + BACK + 7 + TILE + 7;
		}

		@Override
		void update(Canvas c) {
			if (w > 0 && wrappedWidth != w) {
				wrappedWidth = w;
				int room = w - (BACK + 7 + TILE + 7) - (enabled != null ? Canvas.TOGGLE_WIDTH + 12 : 0);
				titleLines = Canvas.wrap(c.wide(), title, room);
				lines = Canvas.wrap(c.font, description, room);
				h = Math.max(22, 2 + (titleLines.size() + lines.size()) * 10);
			}
		}

		@Override
		void draw(Canvas c, boolean hovered, boolean focused) {
			backHover = c.approach(backHover, hovered && overBack(c.mouseX, c.mouseY) ? 1f : 0f, 20f);
			c.round(x, y + 2, BACK, BACK, 1, Canvas.mix(Theme.SURFACE, Theme.BORDER, backHover));
			c.icon(Icon.BACK, x + 2, y + 5, Canvas.mix(Theme.MUTED, Theme.TEXT, backHover));

			boolean isOn = enabled == null || enabled.getAsBoolean();
			on = on < 0f ? (isOn ? 1f : 0f) : c.approach(on, isOn ? 1f : 0f, 18f);
			float lit = enabled == null ? 1f : on;
			int tileX = x + BACK + 7;
			c.round(tileX, y + 1, TILE, TILE, 1, Canvas.mix(Theme.SURFACE, Theme.withAlpha(Theme.ACCENT, 0x30), lit));
			picture.draw(c, tileX, y + 1, TILE, Canvas.mix(Theme.MUTED, Theme.ACCENT, lit));

			int lineY = y + 2;
			for (String line : titleLines) {
				c.wideText(line, textX(), lineY, Theme.TEXT);
				lineY += 10;
			}
			for (String line : lines) {
				c.text(line, textX(), lineY, Theme.FAINT);
				lineY += 10;
			}

			if (enabled != null) {
				c.toggle(toggleX(), y + 6, on, hovered && overToggle(c.mouseX) ? 1f : 0f);
				if (focused) {
					c.focusRing(toggleX(), y + 6, Canvas.TOGGLE_WIDTH, Canvas.TOGGLE_HEIGHT, 1);
				}
			}
		}

		@Override
		boolean mouseDown(double mouseX, double mouseY, int button) {
			if (overBack(mouseX, mouseY)) {
				UiSounds.next(UiSounds.Effect.CLOSE);
				back.run();
				return true;
			}
			if (overToggle(mouseX)) {
				toggle.run();
				UiSounds.toggled(enabled.getAsBoolean());
				return true;
			}
			return false;
		}

		@Override
		boolean keyDown(KeyEvent event) {
			if (enabled != null && event.isSelection()) {
				toggle.run();
				return true;
			}
			return false;
		}

		@Override
		int[] part(String name) {
			return switch (name) {
				case "back" -> new int[] {x, y + 2, BACK, BACK};
				case "toggle" -> enabled == null ? null : new int[] {toggleX(), y + 6, Canvas.TOGGLE_WIDTH, Canvas.TOGGLE_HEIGHT};
				default -> null;
			};
		}
	}

	/** An entry in the sidebar. */
	static final class Nav extends Widget {
		private final Icon icon;
		private final String label;
		private final BooleanSupplier selected;
		private final Runnable action;
		/** Icon only, when the menu is too narrow for labels. */
		private final boolean compact;
		private float chosen;

		Nav(Icon icon, String label, boolean compact, BooleanSupplier selected, Runnable action) {
			this.icon = icon;
			this.label = label;
			this.compact = compact;
			this.selected = selected;
			this.action = action;
			this.h = 18;
		}

		boolean isSelected() {
			return selected.getAsBoolean();
		}

		@Override
		boolean focusable() {
			return true;
		}

		@Override
		void draw(Canvas c, boolean hovered, boolean focused) {
			float lift = hover(c, hovered);
			chosen = c.approach(chosen, isSelected() ? 1f : 0f, 18f);
			int fill = Canvas.mix(Canvas.mix(Theme.withAlpha(Theme.RAISED, 0), Theme.RAISED, lift), Theme.withAlpha(Theme.ACCENT, 0x2A), chosen);
			c.round(x, y, w, h, 2, fill);
			int tint = Canvas.mix(Canvas.mix(Theme.MUTED, Theme.TEXT, lift), Theme.ACCENT, chosen);
			c.icon(icon, x + (compact ? (w - Icon.SIZE) / 2 : 6), y + 3, tint);
			if (!compact) {
				c.text(label, x + 24, y + 5, tint);
			}
			if (focused) {
				c.focusRing(x, y, w, h, 2);
			}
		}

		@Override
		boolean mouseDown(double mouseX, double mouseY, int button) {
			action.run();
			return true;
		}

		@Override
		boolean keyDown(KeyEvent event) {
			if (event.isSelection()) {
				action.run();
				return true;
			}
			return false;
		}
	}

	/** The name of a group of sidebar entries. A click folds the group away and brings it back. */
	static final class NavGroup extends Widget {
		private final String label;
		private final boolean compact;
		private final BooleanSupplier folded;
		private final Runnable toggle;
		private float turn = -1f;

		NavGroup(String label, boolean compact, BooleanSupplier folded, Runnable toggle) {
			this.label = label;
			this.compact = compact;
			this.folded = folded;
			this.toggle = toggle;
			this.h = 13;
		}

		@Override
		boolean focusable() {
			return true;
		}

		@Override
		void draw(Canvas c, boolean hovered, boolean focused) {
			float lift = hover(c, hovered);
			boolean isFolded = folded.getAsBoolean();
			turn = turn < 0f ? (isFolded ? 1f : 0f) : c.approach(turn, isFolded ? 1f : 0f, 18f);
			int color = Canvas.mix(Theme.FAINT, Theme.TEXT, lift);
			if (compact) {
				c.rect(x + 4, y + 6, w - 8, 1, Canvas.mix(Theme.BORDER, Theme.FAINT, lift));
			} else {
				c.text(Canvas.fit(c.font, label, w - 24), x + 6, y + 3, color);
				// A small chevron at the right: down while open, pointing right once folded.
				int left = x + w - 13;
				boolean down = turn < 0.5f;
				for (int row = 0; row < 3; row++) {
					if (down) {
						c.rect(left + row, y + 4 + row, 1, 2, color);
						c.rect(left + 4 - row, y + 4 + row, 1, 2, color);
					} else {
						c.rect(left + 1 + row, y + 3 + row, 2, 1, color);
						c.rect(left + 1 + row, y + 7 - row, 2, 1, color);
					}
				}
			}
			if (focused) {
				c.focusRing(x, y, w, h, 1);
			}
		}

		@Override
		boolean mouseDown(double mouseX, double mouseY, int button) {
			toggle.run();
			UiSounds.folded(folded.getAsBoolean());
			return true;
		}

		@Override
		boolean keyDown(KeyEvent event) {
			if (event.isSelection()) {
				toggle.run();
				return true;
			}
			return false;
		}
	}

	/** A row of filters under a page's title: one is chosen, and a click chooses another. */
	static final class Chips extends Widget {
		private final String[] labels;
		private final java.util.function.IntSupplier chosen;
		private final java.util.function.IntConsumer pick;
		private final int[] lefts;
		private final int[] widths;
		private final float[] lit;
		private int marked;
		private boolean measured;

		Chips(String[] labels, java.util.function.IntSupplier chosen, java.util.function.IntConsumer pick) {
			this.labels = labels;
			this.chosen = chosen;
			this.pick = pick;
			this.lefts = new int[labels.length];
			this.widths = new int[labels.length];
			this.lit = new float[labels.length];
			this.h = 16;
			this.key = "chips";
			this.marked = chosen.getAsInt();
		}

		@Override
		boolean focusable() {
			return true;
		}

		@Override
		void update(Canvas c) {
			if (!measured) {
				measured = true;
				int left = 0;
				for (int i = 0; i < labels.length; i++) {
					widths[i] = c.font.width(labels[i]) + 16;
					lefts[i] = left;
					left += widths[i] + 4;
				}
			}
		}

		private int chipAt(double mouseX, double mouseY) {
			if (mouseY < y || mouseY >= y + h) {
				return -1;
			}
			for (int i = 0; i < labels.length; i++) {
				if (mouseX >= x + lefts[i] && mouseX < x + lefts[i] + widths[i]) {
					return i;
				}
			}
			return -1;
		}

		@Override
		boolean contains(double mouseX, double mouseY) {
			return chipAt(mouseX, mouseY) >= 0;
		}

		@Override
		void draw(Canvas c, boolean hovered, boolean focused) {
			int over = hovered ? chipAt(c.mouseX, c.mouseY) : -1;
			int current = chosen.getAsInt();
			for (int i = 0; i < labels.length; i++) {
				lit[i] = c.approach(lit[i], i == current ? 1f : 0f, 18f);
				int left = x + lefts[i];
				int fill = Canvas.mix(i == over ? Theme.RAISED : Theme.SURFACE, Theme.ACCENT, lit[i]);
				if (c.smooth) {
					Smooth.fill(c.g, left, y, widths[i], h, h / 2f, c.tint(fill), c.pixels);
					if (lit[i] < 0.5f) {
						Smooth.outline(c.g, left, y, widths[i], h, h / 2f, 1f, c.tint(Theme.BORDER), c.pixels);
					}
				} else {
					c.round(left, y, widths[i], h, 1, fill);
					c.outline(left, y, widths[i], h, 1, Canvas.mix(Theme.BORDER, Theme.ACCENT, lit[i]));
				}
				c.textCentered(labels[i], left + widths[i] / 2, y + 4, Canvas.mix(i == over ? Theme.TEXT : Theme.MUTED, Theme.ON_ACCENT, lit[i]));
				if (focused && i == marked) {
					c.focusRing(left, y, widths[i], h, 2);
				}
			}
		}

		@Override
		boolean mouseDown(double mouseX, double mouseY, int button) {
			int index = chipAt(mouseX, mouseY);
			if (index < 0 || button != InputConstants.MOUSE_BUTTON_LEFT) {
				return false;
			}
			marked = index;
			UiSounds.next(UiSounds.Effect.TAB);
			pick.accept(index);
			return true;
		}

		@Override
		boolean keyDown(KeyEvent event) {
			if (event.isLeft() && marked > 0) {
				marked--;
				return true;
			}
			if (event.isRight() && marked < labels.length - 1) {
				marked++;
				return true;
			}
			if (event.isSelection()) {
				pick.accept(marked);
				return true;
			}
			return false;
		}

		@Override
		int[] part(String name) {
			for (int i = 0; i < labels.length; i++) {
				if (labels[i].equalsIgnoreCase(name)) {
					return new int[] {x + lefts[i], y, widths[i], h};
				}
			}
			return null;
		}
	}

	/** Something in a list that can be switched to: its name, a line about it, and a button, or a mark where it is the one in use. */
	static final class Choice extends Widget {
		private final Icon icon;
		private final String name;
		private final String detail;
		private final BooleanSupplier current;
		private final String action;
		private final Runnable use;
		private float buttonHover;

		Choice(Icon icon, String name, String detail, BooleanSupplier current, String action, Runnable use) {
			this.icon = icon;
			this.name = name;
			this.detail = detail;
			this.current = current;
			this.action = action;
			this.use = use;
			this.h = 30;
		}

		@Override
		boolean focusable() {
			return true;
		}

		private int buttonWidth(Canvas c) {
			return c.font.width(action) + 16;
		}

		private int lastButtonWidth = 40;

		private boolean overButton(double mouseX, double mouseY) {
			return inside(mouseX, mouseY, x + w - 8 - lastButtonWidth, y + 7, lastButtonWidth, 16);
		}

		@Override
		void draw(Canvas c, boolean hovered, boolean focused) {
			float lift = hover(c, hovered);
			boolean inUse = current.getAsBoolean();
			c.round(x, y, w, h, 2, Canvas.mix(Theme.SURFACE, Theme.RAISED, lift * 0.6f));
			c.outline(x, y, w, h, 2, inUse ? Theme.ACCENT : Theme.BORDER);
			c.round(x + 6, y + 5, 20, 20, 1, inUse ? Theme.withAlpha(Theme.ACCENT, 0x30) : Theme.BG);
			c.icon(icon, x + 10, y + 9, inUse ? Theme.ACCENT : Theme.MUTED);
			lastButtonWidth = buttonWidth(c);
			int room = w - 34 - lastButtonWidth - 16;
			c.text(Canvas.fit(c.font, name, room), x + 32, y + 6, Theme.TEXT);
			c.text(Canvas.fit(c.font, inUse ? "In use \u00b7 " + detail : detail, room), x + 32, y + 16, inUse ? Theme.ACCENT : Theme.FAINT);
			buttonHover = c.approach(buttonHover, hovered && overButton(c.mouseX, c.mouseY) ? 1f : 0f, 20f);
			int left = x + w - 8 - lastButtonWidth;
			c.round(left, y + 7, lastButtonWidth, 16, 1, Canvas.mix(Theme.RAISED, Theme.BORDER, buttonHover));
			c.outline(left, y + 7, lastButtonWidth, 16, 1, Theme.BORDER);
			c.textCentered(action, left + lastButtonWidth / 2, y + 11, Theme.TEXT);
			if (focused) {
				c.focusRing(x, y, w, h, 2);
			}
		}

		@Override
		boolean mouseDown(double mouseX, double mouseY, int button) {
			if (button != InputConstants.MOUSE_BUTTON_LEFT || !overButton(mouseX, mouseY)) {
				return false;
			}
			UiSounds.labelled(null, action);
			use.run();
			return true;
		}

		@Override
		boolean keyDown(KeyEvent event) {
			if (event.isSelection()) {
				use.run();
				return true;
			}
			return false;
		}

		@Override
		int[] part(String part) {
			return "use".equals(part) ? new int[] {x + w - 8 - lastButtonWidth, y + 7, lastButtonWidth, 16} : null;
		}
	}

	/** The menu's looks side by side, each a small picture of the menu in its own colors. A click wears one. */
	static final class Looks extends Widget {
		private static final int GAP = 6;
		private final java.util.function.Supplier<Theme.Look> current;
		private final java.util.function.Consumer<Theme.Look> pick;
		private final Theme.Look[] looks = Theme.Look.values();
		private final float[] lit = new float[looks.length];
		private int marked;

		Looks(java.util.function.Supplier<Theme.Look> current, java.util.function.Consumer<Theme.Look> pick) {
			this.current = current;
			this.pick = pick;
			this.h = 62;
			this.key = "looks";
			this.marked = current.get().ordinal();
		}

		@Override
		boolean focusable() {
			return true;
		}

		private int tileWidth() {
			return (w - GAP * (looks.length - 1)) / looks.length;
		}

		private int tileAt(double mouseX, double mouseY) {
			if (mouseY < y || mouseY >= y + h) {
				return -1;
			}
			int tile = tileWidth();
			for (int i = 0; i < looks.length; i++) {
				int left = x + i * (tile + GAP);
				if (mouseX >= left && mouseX < left + tile) {
					return i;
				}
			}
			return -1;
		}

		@Override
		boolean contains(double mouseX, double mouseY) {
			return tileAt(mouseX, mouseY) >= 0;
		}

		@Override
		void draw(Canvas c, boolean hovered, boolean focused) {
			int tile = tileWidth();
			int over = hovered ? tileAt(c.mouseX, c.mouseY) : -1;
			Theme.Look worn = current.get();
			for (int i = 0; i < looks.length; i++) {
				Theme.Look look = looks[i];
				int[] colors = Theme.colors(look);
				lit[i] = c.approach(lit[i], look == worn ? 1f : 0f, 18f);
				int left = x + i * (tile + GAP);
				int pictureHeight = 44;
				// The picture: a panel, its sidebar, two cards and a switch, in the look's own colors.
				if (look == Theme.Look.GLASS) {
					// Something to see through to.
					c.round(left, y, tile, pictureHeight, 2, 0xFF3E6A8C);
					c.gradient(left + 2, y + 2, tile - 4, pictureHeight - 4, 0xFF6FA6C4, 0xFF35584A);
				}
				c.round(left, y, tile, pictureHeight, 2, colors[0]);
				c.rect(left + 4, y + 5, 12, 2, colors[4]);
				for (int row = 0; row < 4; row++) {
					c.rect(left + 4, y + 12 + row * 6, 14, 3, row == 0 ? Theme.pickedAccent() : colors[6]);
				}
				c.rect(left + 23, y + 3, 1, pictureHeight - 6, colors[3]);
				int cardWidth = Math.max(8, (tile - 28 - 8) / 2);
				for (int card = 0; card < 2; card++) {
					int cardX = left + 28 + card * (cardWidth + 4);
					c.round(cardX, y + 6, cardWidth, 16, 1, colors[1]);
					c.rect(cardX + 3, y + 10, Math.max(2, cardWidth - 12), 2, colors[4]);
					c.rect(cardX + 3, y + 15, Math.max(2, cardWidth - 8), 2, colors[6]);
					c.round(cardX, y + 25, cardWidth, 14, 1, colors[1]);
					c.rect(cardX + 3, y + 29, Math.max(2, cardWidth - 10), 2, colors[5]);
				}
				c.outline(left, y, tile, pictureHeight, 2,
						Canvas.mix(i == over ? Theme.FAINT : Theme.BORDER, Theme.ACCENT, lit[i]));
				c.textCentered(look.toString(), left + tile / 2, y + pictureHeight + 6, Canvas.mix(i == over ? Theme.TEXT : Theme.MUTED, Theme.ACCENT, lit[i]));
				if (focused && i == marked) {
					c.focusRing(left, y, tile, pictureHeight, 2);
				}
			}
		}

		@Override
		boolean mouseDown(double mouseX, double mouseY, int button) {
			int index = tileAt(mouseX, mouseY);
			if (index < 0 || button != InputConstants.MOUSE_BUTTON_LEFT) {
				return false;
			}
			marked = index;
			UiSounds.next(UiSounds.Effect.SELECT);
			pick.accept(looks[index]);
			return true;
		}

		@Override
		boolean keyDown(KeyEvent event) {
			if (event.isLeft() && marked > 0) {
				marked--;
				return true;
			}
			if (event.isRight() && marked < looks.length - 1) {
				marked++;
				return true;
			}
			if (event.isSelection()) {
				pick.accept(looks[marked]);
				return true;
			}
			return false;
		}

		@Override
		int[] part(String name) {
			int tile = tileWidth();
			for (int i = 0; i < looks.length; i++) {
				if (looks[i].name().equalsIgnoreCase(name)) {
					return new int[] {x + i * (tile + GAP), y, tile, 44};
				}
			}
			return null;
		}
	}
}
