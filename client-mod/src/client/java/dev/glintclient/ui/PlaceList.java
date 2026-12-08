package dev.glintclient.ui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.config.PlacesSetting;
import dev.glintclient.config.PlacesSetting.Place;
import dev.glintclient.features.Coords;
import dev.glintclient.theme.Theme;
import net.minecraft.client.input.KeyEvent;

import java.util.List;

/**
 * The row for a {@link PlacesSetting}: a line per saved position (its name, where it is,
 * a button to copy it and one to delete it) and a button that saves where the player is.
 * The places in the world being played come first; the rest say which world they are in.
 * Click a name to type a new one; Enter or clicking away keeps it, Escape doesn't.
 */
final class PlaceList extends Rows.Row {
	private static final int PAD = 8;
	private static final int LINE = 17;
	private static final int BOX_HEIGHT = 14;
	private static final int COPY_WIDTH = 34;
	private static final int REMOVE = 14;
	private static final int GAP = 4;
	private static final int ADD_WIDTH = 62;

	private final RowHost menu;
	private final PlacesSetting setting;
	/** The listed order, as indexes into the setting's places. */
	private int[] order = new int[0];
	private String world;
	/** The place (an index into the setting's places) whose name is being typed, or -1. */
	private int editing = -1;
	private StringBuilder typing;
	/** The place last copied and when, for its button to say so for a moment. */
	private int copied = -1;
	private long copiedAt;

	PlaceList(RowHost menu, PlacesSetting setting) {
		super(setting);
		this.menu = menu;
		this.setting = setting;
	}

	@Override
	int controlWidth() {
		return 0;
	}

	/** The name box: a quarter of the row, within limits, so a narrow menu still has room for the position. */
	private int nameWidth() {
		return Math.clamp(w / 4, 64, 110);
	}

	private int entryY(int row) {
		return y + base + 2 + row * LINE;
	}

	private int removeX() {
		return right() - REMOVE;
	}

	private int copyX() {
		return removeX() - GAP - COPY_WIDTH;
	}

	private int addY() {
		return entryY(order.length) + 1;
	}

	@Override
	void refresh(Canvas c) {
		world = setting.currentWorld();
		order = setting.order(world);
		// A place removed from somewhere else while it was being renamed.
		if (editing >= setting.places().size()) {
			stopTyping(false);
		}
		h = base + 2 + order.length * LINE + 1 + BOX_HEIGHT + 5;
	}

	private String details(Place place) {
		String where = Coords.dimensionName(place.dimension()) + "  " + place.x() + ", " + place.y() + ", " + place.z();
		return place.world().equals(world) || place.world().isEmpty() ? where : place.world() + " - " + where;
	}

	@Override
	void control(Canvas c, boolean hovered) {
		List<Place> places = setting.places();
		for (int row = 0; row < order.length; row++) {
			int index = order[row];
			Place place = places.get(index);
			boolean local = place.world().equals(world);
			int top = entryY(row);
			int left = x + PAD;

			boolean typingHere = editing == index;
			c.round(left, top, nameWidth(), BOX_HEIGHT, 1, Theme.BG);
			c.outline(left, top, nameWidth(), BOX_HEIGHT, 1, typingHere ? Theme.ACCENT : Theme.BORDER);
			if (typingHere) {
				// The end of what is typed stays in view, with a blinking caret after it.
				String text = typing.toString();
				while (c.font.width(text) > nameWidth() - 16 && !text.isEmpty()) {
					text = text.substring(1);
				}
				c.text(text + (System.currentTimeMillis() / 400 % 2 == 0 ? "_" : ""), left + 5, top + 3, Theme.TEXT);
			} else {
				c.text(Canvas.fit(c.font, place.name(), nameWidth() - 10), left + 5, top + 3, local ? Theme.TEXT : Theme.MUTED);
			}

			int textX = left + nameWidth() + 8;
			int copyX = copyX();
			c.text(Canvas.fit(c.font, details(place), copyX - GAP - textX), textX, top + 3, local ? Theme.MUTED : Theme.FAINT);

			boolean overCopy = hovered && inside(c.mouseX, c.mouseY, copyX, top, COPY_WIDTH, BOX_HEIGHT);
			boolean justCopied = copied == index && System.currentTimeMillis() - copiedAt < 1200;
			c.round(copyX, top, COPY_WIDTH, BOX_HEIGHT, 1, overCopy ? Theme.BORDER : Theme.RAISED);
			c.outline(copyX, top, COPY_WIDTH, BOX_HEIGHT, 1, Theme.BORDER);
			c.textCentered(justCopied ? "Done" : "Copy", copyX + COPY_WIDTH / 2, top + 3, justCopied ? Theme.ACCENT : Theme.TEXT);

			int removeX = removeX();
			boolean overRemove = hovered && inside(c.mouseX, c.mouseY, removeX, top, REMOVE, BOX_HEIGHT);
			c.round(removeX, top, REMOVE, BOX_HEIGHT, 1, overRemove ? Theme.DANGER : Theme.RAISED);
			c.textCentered("x", removeX + REMOVE / 2 + 1, top + 3, overRemove ? Theme.TEXT : Theme.MUTED);
		}

		int addY = addY();
		boolean can = setting.canSave();
		boolean over = can && hovered && inside(c.mouseX, c.mouseY, x + PAD, addY, ADD_WIDTH, BOX_HEIGHT);
		c.round(x + PAD, addY, ADD_WIDTH, BOX_HEIGHT, 1, over ? Theme.BORDER : Theme.RAISED);
		c.outline(x + PAD, addY, ADD_WIDTH, BOX_HEIGHT, 1, Theme.BORDER);
		c.textCentered("+ Save here", x + PAD + ADD_WIDTH / 2, addY + 3, can ? Theme.TEXT : Theme.FAINT);
		String hint = setting.full() ? "The list is full."
				: world == null ? "Join a world to save where you are."
				: order.length == 0 ? "Nothing saved yet." : null;
		if (hint != null) {
			c.text(hint, x + PAD + ADD_WIDTH + 8, addY + 3, Theme.FAINT);
		}
	}

	private void startTyping(int index, boolean fresh) {
		stopTyping(true);
		editing = index;
		// A place just saved starts empty, so typing replaces the name it was given; leaving it empty keeps that name.
		typing = new StringBuilder(fresh ? "" : setting.places().get(index).name());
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
			setting.rename(index, text);
		}
		menu.captureKeys(null);
	}

	private void save() {
		stopTyping(true);
		int added = setting.saveHere();
		if (added >= 0) {
			startTyping(added, true);
		}
	}

	private void copy(int index) {
		menu.copy(setting.copyText(index));
		copied = index;
		copiedAt = System.currentTimeMillis();
	}

	@Override
	boolean mouseDown(double mouseX, double mouseY, int button) {
		if (inside(mouseX, mouseY, x + PAD, addY(), ADD_WIDTH, BOX_HEIGHT)) {
			save();
			UiSounds.next(UiSounds.Effect.CONFIRM);
			return true;
		}
		int row = (int) Math.floor((mouseY - entryY(0)) / LINE);
		if (mouseY < entryY(0) || row < 0 || row >= order.length) {
			stopTyping(true);
			return false;
		}
		int index = order[row];
		int top = entryY(row);
		if (inside(mouseX, mouseY, removeX(), top, REMOVE, BOX_HEIGHT)) {
			stopTyping(true);
			setting.remove(index);
			copied = -1;
			UiSounds.next(UiSounds.Effect.REMOVE);
			return true;
		}
		if (inside(mouseX, mouseY, copyX(), top, COPY_WIDTH, BOX_HEIGHT)) {
			stopTyping(true);
			copy(index);
			UiSounds.next(UiSounds.Effect.CONFIRM);
			return true;
		}
		if (inside(mouseX, mouseY, x + PAD, top, nameWidth(), BOX_HEIGHT)) {
			if (editing != index) {
				startTyping(index, false);
			}
			return true;
		}
		stopTyping(true);
		return true;
	}

	@Override
	boolean keyDown(KeyEvent event) {
		if (editing < 0) {
			if (event.isSelection()) {
				// From the keyboard: save where the player is.
				save();
				return true;
			}
			return false;
		}
		if (event.isEscape()) {
			stopTyping(false);
		} else if (event.isConfirmation()) {
			stopTyping(true);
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
		if (typing != null && typing.length() + text.length() <= PlacesSetting.MAX_NAME) {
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
			setting.rename(index, text);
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
		int row;
		try {
			row = Integer.parseInt(name.substring(colon + 1));
		} catch (NumberFormatException e) {
			return null;
		}
		if (row < 0 || row >= order.length) {
			return null;
		}
		return switch (name.substring(0, colon)) {
			case "name" -> new int[] {x + PAD, entryY(row), nameWidth(), BOX_HEIGHT};
			case "copy" -> new int[] {copyX(), entryY(row), COPY_WIDTH, BOX_HEIGHT};
			case "remove" -> new int[] {removeX(), entryY(row), REMOVE, BOX_HEIGHT};
			default -> null;
		};
	}
}
