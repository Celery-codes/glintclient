package dev.glintclient.ui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.config.RulesSetting;
import dev.glintclient.config.RulesSetting.Kind;
import dev.glintclient.config.RulesSetting.Rule;
import dev.glintclient.theme.Theme;
import net.minecraft.client.input.KeyEvent;

import java.util.List;

/**
 * The row for a {@link RulesSetting}: an entry per rule (how it matches, its text, a
 * second text and a name where the list has them, and a button to remove it) and a
 * button to add one. Click a text to type in it; Enter or clicking away keeps it, Escape
 * doesn't, Tab goes to the entry's next box.
 *
 * <p>A list without names is one line an entry. With names an entry is two lines: the
 * name and the second text, then how it matches and the text.
 */
final class RuleList extends Rows.Row {
	private static final int PAD = 8;
	private static final int LINE = 17;
	private static final int BOX_HEIGHT = 14;
	private static final int KIND_WIDTH = 74;
	private static final int REMOVE = 14;
	private static final int GAP = 4;
	private static final int ADD_WIDTH = 50;
	private static final int TEXT = 0;
	private static final int EXTRA = 1;
	private static final int NAME = 2;

	private final RowHost menu;
	private final RulesSetting setting;
	private final String[] kindLabels;
	private final boolean named;
	/** The rule and box being typed in, or -1. */
	private int editing = -1;
	private int column;
	private StringBuilder typing;

	RuleList(RowHost menu, RulesSetting setting) {
		super(setting);
		this.menu = menu;
		this.setting = setting;
		this.named = setting.hasNames();
		Kind[] kinds = Kind.values();
		this.kindLabels = new String[kinds.length];
		for (int i = 0; i < kinds.length; i++) {
			kindLabels[i] = kinds[i].label;
		}
	}

	@Override
	int controlWidth() {
		return 0;
	}

	// Geometry, relative to the row.
	private int entryHeight() {
		return named ? LINE * 2 + 3 : LINE;
	}

	private int entryY(int index) {
		return y + base + 2 + index * entryHeight();
	}

	private int removeX() {
		return right() - REMOVE;
	}

	private int kindY(int index) {
		return entryY(index) + (named ? LINE : 0);
	}

	/** The left edge of one of an entry's text boxes. */
	private int boxX(int which) {
		int left = x + PAD;
		if (named) {
			return switch (which) {
				case NAME -> left;
				case EXTRA -> left + boxWidth(NAME) + GAP;
				default -> left + (setting.hasKinds() ? KIND_WIDTH + GAP : 0);
			};
		}
		int text = left + (setting.hasKinds() ? KIND_WIDTH + GAP : 0);
		return which == EXTRA ? text + boxWidth(TEXT) + GAP : text;
	}

	private int boxWidth(int which) {
		if (named) {
			if (which == TEXT) {
				return right() - boxX(TEXT);
			}
			int space = removeX() - GAP - (x + PAD);
			return setting.hasExtra() ? (space - GAP) / 2 : space;
		}
		int space = removeX() - GAP - boxX(TEXT);
		return setting.hasExtra() ? (space - GAP) / 2 : space;
	}

	private int boxY(int index, int which) {
		return entryY(index) + (named && which == TEXT ? LINE : 0);
	}

	private boolean has(int which) {
		return which == TEXT || which == EXTRA && setting.hasExtra() || which == NAME && named;
	}

	private int addY() {
		return entryY(setting.rules().size()) + 1;
	}

	@Override
	void refresh(Canvas c) {
		// A rule removed from somewhere else while it was being typed in.
		if (editing >= setting.rules().size()) {
			stopTyping(false);
		}
		h = base + 2 + setting.rules().size() * entryHeight() + 1 + BOX_HEIGHT + 5;
	}

	@Override
	void control(Canvas c, boolean hovered) {
		List<Rule> rules = setting.rules();
		for (int i = 0; i < rules.size(); i++) {
			Rule rule = rules.get(i);
			if (named && i > 0) {
				c.rect(x + PAD, entryY(i) - 2, w - PAD * 2, 1, Theme.BORDER);
			}
			if (setting.hasKinds()) {
				int top = kindY(i);
				c.round(x + PAD, top, KIND_WIDTH, BOX_HEIGHT, 1, Theme.BG);
				c.outline(x + PAD, top, KIND_WIDTH, BOX_HEIGHT, 1, Theme.BORDER);
				c.text(rule.kind.label, x + PAD + 5, top + 3, Theme.TEXT);
				c.icon(Icon.DOWN, x + PAD + KIND_WIDTH - 14, top + 1, Theme.MUTED);
			}
			if (named) {
				box(c, i, NAME, rule.name, setting.nameHint(), false);
			}
			box(c, i, TEXT, rule.text, setting.textHint(), !rule.valid());
			if (setting.hasExtra()) {
				box(c, i, EXTRA, rule.extra, setting.extraHint(), false);
			}
			int removeX = removeX();
			int top = entryY(i);
			boolean over = hovered && inside(c.mouseX, c.mouseY, removeX, top, REMOVE, BOX_HEIGHT);
			c.round(removeX, top, REMOVE, BOX_HEIGHT, 1, over ? Theme.DANGER : Theme.RAISED);
			c.textCentered("x", removeX + REMOVE / 2 + 1, top + 3, over ? Theme.TEXT : Theme.MUTED);
		}
		int addY = addY();
		boolean full = setting.full();
		boolean over = !full && hovered && inside(c.mouseX, c.mouseY, x + PAD, addY, ADD_WIDTH, BOX_HEIGHT);
		c.round(x + PAD, addY, ADD_WIDTH, BOX_HEIGHT, 1, over ? Theme.BORDER : Theme.RAISED);
		c.outline(x + PAD, addY, ADD_WIDTH, BOX_HEIGHT, 1, Theme.BORDER);
		c.textCentered("+ Add", x + PAD + ADD_WIDTH / 2, addY + 3, full ? Theme.FAINT : Theme.TEXT);
		if (rules.isEmpty()) {
			c.text("Nothing yet.", x + PAD + ADD_WIDTH + 8, addY + 3, Theme.FAINT);
		}
	}

	private void box(Canvas c, int index, int which, String value, String hint, boolean bad) {
		int left = boxX(which);
		int top = boxY(index, which);
		int width = boxWidth(which);
		boolean typingHere = editing == index && column == which;
		c.round(left, top, width, BOX_HEIGHT, 1, Theme.BG);
		c.outline(left, top, width, BOX_HEIGHT, 1, typingHere ? Theme.ACCENT : bad ? Theme.DANGER : Theme.BORDER);
		if (typingHere) {
			// The end of what is typed stays in view, with a blinking caret after it.
			String text = typing.toString();
			while (c.font.width(text) > width - 16 && !text.isEmpty()) {
				text = text.substring(1);
			}
			c.text(text + (System.currentTimeMillis() / 400 % 2 == 0 ? "_" : ""), left + 5, top + 3, Theme.TEXT);
		} else if (value.isEmpty()) {
			c.text(Canvas.fit(c.font, hint, width - 10), left + 5, top + 3, Theme.FAINT);
		} else {
			c.text(Canvas.fit(c.font, value, width - 10), left + 5, top + 3, Theme.TEXT);
		}
	}

	private static String value(Rule rule, int which) {
		return switch (which) {
			case EXTRA -> rule.extra;
			case NAME -> rule.name;
			default -> rule.text;
		};
	}

	private void store(int index, int which, String text) {
		if (index >= setting.rules().size()) {
			return;
		}
		switch (which) {
			case EXTRA -> setting.setExtra(index, text);
			case NAME -> setting.setName(index, text);
			default -> setting.setText(index, text);
		}
	}

	private void startTyping(int index, int which) {
		stopTyping(true);
		editing = index;
		column = which;
		typing = new StringBuilder(value(setting.rules().get(index), which));
		menu.captureKeys(this);
	}

	private void stopTyping(boolean keep) {
		if (editing < 0) {
			return;
		}
		int index = editing;
		String text = typing.toString();
		editing = -1;
		typing = null;
		if (keep) {
			store(index, column, text);
		}
		menu.captureKeys(null);
	}

	/** The box after this one in an entry, in reading order. */
	private int nextColumn(int which) {
		int[] order = named ? new int[] {NAME, EXTRA, TEXT} : new int[] {TEXT, EXTRA};
		int at = 0;
		for (int i = 0; i < order.length; i++) {
			if (order[i] == which) {
				at = i;
			}
		}
		for (int step = 1; step <= order.length; step++) {
			int candidate = order[(at + step) % order.length];
			if (has(candidate)) {
				return candidate;
			}
		}
		return which;
	}

	@Override
	boolean mouseDown(double mouseX, double mouseY, int button) {
		int count = setting.rules().size();
		if (inside(mouseX, mouseY, x + PAD, addY(), ADD_WIDTH, BOX_HEIGHT)) {
			stopTyping(true);
			int added = setting.add();
			if (added >= 0) {
				startTyping(added, named ? NAME : TEXT);
				UiSounds.next(UiSounds.Effect.CONFIRM);
			}
			return true;
		}
		int index = (int) Math.floor((mouseY - entryY(0)) / entryHeight());
		if (mouseY < entryY(0) || index < 0 || index >= count) {
			stopTyping(true);
			return false;
		}
		if (inside(mouseX, mouseY, removeX(), entryY(index), REMOVE, BOX_HEIGHT)) {
			stopTyping(true);
			setting.remove(index);
			UiSounds.next(UiSounds.Effect.REMOVE);
			return true;
		}
		if (setting.hasKinds() && inside(mouseX, mouseY, x + PAD, kindY(index), KIND_WIDTH, BOX_HEIGHT)) {
			stopTyping(true);
			if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
				Kind[] kinds = Kind.values();
				setting.setKind(index, kinds[(setting.rules().get(index).kind.ordinal() + 1) % kinds.length]);
			} else {
				menu.openDropdown(this, x + PAD, kindY(index), KIND_WIDTH, BOX_HEIGHT, kindLabels, setting.rules().get(index).kind.ordinal(),
						picked -> {
							if (index < setting.rules().size()) {
								setting.setKind(index, Kind.values()[picked]);
							}
						});
			}
			return true;
		}
		for (int which = TEXT; which <= NAME; which++) {
			if (has(which) && inside(mouseX, mouseY, boxX(which), boxY(index, which), boxWidth(which), BOX_HEIGHT)) {
				startTyping(index, which);
				return true;
			}
		}
		stopTyping(true);
		return true;
	}

	@Override
	boolean keyDown(KeyEvent event) {
		if (editing < 0) {
			if (event.isSelection()) {
				// From the keyboard: edit the first rule, or make one.
				int index = setting.rules().isEmpty() ? setting.add() : 0;
				if (index >= 0) {
					startTyping(index, named ? NAME : TEXT);
				}
				return true;
			}
			return false;
		}
		if (event.isEscape()) {
			stopTyping(false);
		} else if (event.isConfirmation()) {
			stopTyping(true);
		} else if (event.input() == InputConstants.KEY_TAB) {
			startTyping(editing, nextColumn(column));
		} else if (event.input() == InputConstants.KEY_BACKSPACE) {
			if (typing.length() > 0) {
				typing.setLength(typing.length() - 1);
			}
		} else if (event.isPaste()) {
			typed(menu.clipboard().replaceAll("[\\r\\n]+", " "));
		}
		return true;
	}

	@Override
	void typed(String text) {
		if (typing != null && typing.length() + text.length() <= RulesSetting.MAX_TEXT) {
			typing.append(text);
		}
	}

	@Override
	void blur() {
		// Clicking away keeps what was typed, like leaving a field anywhere else.
		if (editing >= 0) {
			int index = editing;
			String text = typing.toString();
			editing = -1;
			typing = null;
			store(index, column, text);
		}
	}

	@Override
	int[] part(String name) {
		if (name.equals("add")) {
			return new int[] {x + PAD, addY(), ADD_WIDTH, BOX_HEIGHT};
		}
		int colon = name.indexOf(':');
		if (colon < 0) {
			return null;
		}
		int index;
		try {
			index = Integer.parseInt(name.substring(colon + 1));
		} catch (NumberFormatException e) {
			return null;
		}
		if (index < 0 || index >= setting.rules().size()) {
			return null;
		}
		return switch (name.substring(0, colon)) {
			case "kind" -> setting.hasKinds() ? new int[] {x + PAD, kindY(index), KIND_WIDTH, BOX_HEIGHT} : null;
			case "text" -> new int[] {boxX(TEXT), boxY(index, TEXT), boxWidth(TEXT), BOX_HEIGHT};
			case "extra" -> setting.hasExtra() ? new int[] {boxX(EXTRA), boxY(index, EXTRA), boxWidth(EXTRA), BOX_HEIGHT} : null;
			case "name" -> named ? new int[] {boxX(NAME), boxY(index, NAME), boxWidth(NAME), BOX_HEIGHT} : null;
			case "remove" -> new int[] {removeX(), entryY(index), REMOVE, BOX_HEIGHT};
			default -> null;
		};
	}
}
