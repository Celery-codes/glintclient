package dev.glintclient.ui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.config.PoolSetting;
import dev.glintclient.config.PoolSetting.Preset;
import dev.glintclient.theme.Theme;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/**
 * The row for a {@link PoolSetting}: a line per hotbar slot (a switch for whether it is
 * in the pool, what the slot holds right now, and a bar for its weight), then the saved
 * pools, each with a name to click and retype, a Load button and one to delete it, and a
 * button that saves the pool as it is.
 */
final class PoolRow extends Rows.Row {
	private static final int PAD = 8;
	private static final int LINE = 17;
	private static final int BOX_HEIGHT = 14;
	private static final int TRACK = 90;
	private static final int VALUE_ROOM = 26;
	private static final int LOAD_WIDTH = 34;
	private static final int REMOVE = 14;
	private static final int GAP = 4;
	private static final int ADD_WIDTH = 74;
	private static final int SLOTS = PoolSetting.SLOTS;

	private final RowHost menu;
	private final PoolSetting setting;
	private final String[] holding = new String[SLOTS];
	private final ItemStack[] stacks = new ItemStack[SLOTS];
	/** The slot whose weight is being dragged, or -1. */
	private int dragging = -1;
	/** The preset whose name is being typed, or -1. */
	private int editing = -1;
	private StringBuilder typing;
	private int loaded = -1;
	private long loadedAt;

	PoolRow(RowHost menu, PoolSetting setting) {
		super(setting);
		this.menu = menu;
		this.setting = setting;
	}

	@Override
	int controlWidth() {
		return 0;
	}

	private int slotY(int slot) {
		return y + base + 2 + slot * LINE;
	}

	private int presetY(int row) {
		return slotY(SLOTS) + 6 + row * LINE;
	}

	private int addY() {
		return presetY(setting.presets().size()) + 1;
	}

	private int trackX() {
		return right() - TRACK;
	}

	private int nameWidth() {
		return Math.clamp(w / 3, 64, 140);
	}

	private int removeX() {
		return right() - REMOVE;
	}

	private int loadX() {
		return removeX() - GAP - LOAD_WIDTH;
	}

	@Override
	void refresh(Canvas c) {
		if (editing >= setting.presets().size()) {
			stopTyping(false);
		}
		Minecraft minecraft = Minecraft.getInstance();
		for (int slot = 0; slot < SLOTS; slot++) {
			ItemStack stack = minecraft.player == null ? ItemStack.EMPTY : minecraft.player.getInventory().getItem(slot);
			// The name is only looked up again when the slot holds something else.
			if (stacks[slot] == null || !ItemStack.isSameItemSameComponents(stacks[slot], stack)) {
				stacks[slot] = stack.copy();
				holding[slot] = stack.isEmpty() ? "" : stack.getHoverName().getString();
			}
		}
		h = base + 2 + SLOTS * LINE + 6 + setting.presets().size() * LINE + 1 + BOX_HEIGHT + 5;
	}

	@Override
	void control(Canvas c, boolean hovered) {
		int trackX = trackX();
		for (int slot = 0; slot < SLOTS; slot++) {
			int top = slotY(slot);
			boolean in = setting.in(slot);
			c.toggle(x + PAD, top + 2, in ? 1f : 0f, 0f);
			int textX = x + PAD + Canvas.TOGGLE_WIDTH + 8;
			String label = "Slot " + (slot + 1);
			c.text(label, textX, top + 3, in ? Theme.TEXT : Theme.FAINT);
			int holdX = textX + c.font.width("Slot 9") + 8;
			int room = trackX - VALUE_ROOM - 6 - holdX;
			if (!holding[slot].isEmpty() && room > 20) {
				c.text(Canvas.fit(c.font, holding[slot], room), holdX, top + 3, in ? Theme.MUTED : Theme.FAINT);
			}
			float fraction = setting.weight(slot) / (float) PoolSetting.MAX_WEIGHT;
			int trackY = top + BOX_HEIGHT / 2 - 1;
			c.rect(trackX, trackY, TRACK, 2, Theme.BORDER);
			c.rect(trackX, trackY, Math.round(fraction * TRACK), 2, in ? Theme.ACCENT : Theme.FAINT);
			c.round(Math.round(trackX + fraction * TRACK) - 3, trackY - 4, 6, 10, 1, dragging == slot ? Theme.ACCENT_HOVER : in ? Theme.TEXT : Theme.FAINT);
			c.textRight(Integer.toString(setting.weight(slot)), trackX - 9, top + 3, Theme.MUTED);
		}

		List<Preset> presets = setting.presets();
		for (int row = 0; row < presets.size(); row++) {
			int top = presetY(row);
			int left = x + PAD;
			boolean typingHere = editing == row;
			c.round(left, top, nameWidth(), BOX_HEIGHT, 1, Theme.BG);
			c.outline(left, top, nameWidth(), BOX_HEIGHT, 1, typingHere ? Theme.ACCENT : Theme.BORDER);
			if (typingHere) {
				String text = typing.toString();
				while (c.font.width(text) > nameWidth() - 16 && !text.isEmpty()) {
					text = text.substring(1);
				}
				c.text(text + (System.currentTimeMillis() / 400 % 2 == 0 ? "_" : ""), left + 5, top + 3, Theme.TEXT);
			} else {
				c.text(Canvas.fit(c.font, presets.get(row).name(), nameWidth() - 10), left + 5, top + 3, Theme.TEXT);
			}
			if (setting.matches(row)) {
				c.text("In use", left + nameWidth() + 8, top + 3, Theme.FAINT);
			}

			int loadX = loadX();
			boolean overLoad = hovered && inside(c.mouseX, c.mouseY, loadX, top, LOAD_WIDTH, BOX_HEIGHT);
			boolean justLoaded = loaded == row && System.currentTimeMillis() - loadedAt < 1200;
			c.round(loadX, top, LOAD_WIDTH, BOX_HEIGHT, 1, overLoad ? Theme.BORDER : Theme.RAISED);
			c.outline(loadX, top, LOAD_WIDTH, BOX_HEIGHT, 1, Theme.BORDER);
			c.textCentered(justLoaded ? "Done" : "Load", loadX + LOAD_WIDTH / 2, top + 3, justLoaded ? Theme.ACCENT : Theme.TEXT);

			int removeX = removeX();
			boolean overRemove = hovered && inside(c.mouseX, c.mouseY, removeX, top, REMOVE, BOX_HEIGHT);
			c.round(removeX, top, REMOVE, BOX_HEIGHT, 1, overRemove ? Theme.DANGER : Theme.RAISED);
			c.textCentered("x", removeX + REMOVE / 2 + 1, top + 3, overRemove ? Theme.TEXT : Theme.MUTED);
		}

		int addY = addY();
		boolean can = !setting.full();
		boolean over = can && hovered && inside(c.mouseX, c.mouseY, x + PAD, addY, ADD_WIDTH, BOX_HEIGHT);
		c.round(x + PAD, addY, ADD_WIDTH, BOX_HEIGHT, 1, over ? Theme.BORDER : Theme.RAISED);
		c.outline(x + PAD, addY, ADD_WIDTH, BOX_HEIGHT, 1, Theme.BORDER);
		c.textCentered("+ Save preset", x + PAD + ADD_WIDTH / 2, addY + 3, can ? Theme.TEXT : Theme.FAINT);
		String hint = setting.full() ? "The list is full." : presets.isEmpty() ? "Keeps the slots and weights above under a name." : null;
		if (hint != null) {
			c.text(Canvas.fit(c.font, hint, right() - (x + PAD + ADD_WIDTH + 8)), x + PAD + ADD_WIDTH + 8, addY + 3, Theme.FAINT);
		}
	}

	private void startTyping(int index, boolean fresh) {
		stopTyping(true);
		editing = index;
		// A preset just saved starts empty, so typing replaces the name it was given; leaving it empty keeps that name.
		typing = new StringBuilder(fresh ? "" : setting.presets().get(index).name());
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
		int added = setting.save(setting.freeName());
		if (added >= 0) {
			startTyping(added, true);
		}
	}

	private void weigh(int slot, double mouseX) {
		setting.setWeight(slot, (int) Math.round((mouseX - trackX()) / TRACK * PoolSetting.MAX_WEIGHT));
	}

	@Override
	boolean mouseDown(double mouseX, double mouseY, int button) {
		if (inside(mouseX, mouseY, x + PAD, addY(), ADD_WIDTH, BOX_HEIGHT)) {
			save();
			UiSounds.next(UiSounds.Effect.CONFIRM);
			return true;
		}
		if (mouseY >= slotY(0) && mouseY < slotY(SLOTS)) {
			stopTyping(true);
			int slot = (int) Math.floor((mouseY - slotY(0)) / LINE);
			if (mouseX >= trackX() - 6) {
				dragging = slot;
				weigh(slot, mouseX);
				UiSounds.next(UiSounds.Effect.SLIDE);
			} else if (mouseX < x + PAD + Canvas.TOGGLE_WIDTH + 8 + 60) {
				// The switch or the slot's name.
				setting.setIn(slot, !setting.in(slot));
				UiSounds.toggled(setting.in(slot));
			}
			return true;
		}
		int row = (int) Math.floor((mouseY - presetY(0)) / LINE);
		if (mouseY < presetY(0) || row < 0 || row >= setting.presets().size()) {
			stopTyping(true);
			return false;
		}
		int top = presetY(row);
		if (inside(mouseX, mouseY, removeX(), top, REMOVE, BOX_HEIGHT)) {
			stopTyping(true);
			setting.remove(row);
			loaded = -1;
			UiSounds.next(UiSounds.Effect.REMOVE);
			return true;
		}
		if (inside(mouseX, mouseY, loadX(), top, LOAD_WIDTH, BOX_HEIGHT)) {
			stopTyping(true);
			setting.load(row);
			loaded = row;
			loadedAt = System.currentTimeMillis();
			UiSounds.next(UiSounds.Effect.SELECT);
			return true;
		}
		if (inside(mouseX, mouseY, x + PAD, top, nameWidth(), BOX_HEIGHT)) {
			if (editing != row) {
				startTyping(row, false);
			}
			return true;
		}
		stopTyping(true);
		return true;
	}

	@Override
	void mouseDrag(double mouseX, double mouseY) {
		if (dragging >= 0) {
			weigh(dragging, mouseX);
		}
	}

	@Override
	void mouseUp() {
		dragging = -1;
	}

	@Override
	boolean keyDown(KeyEvent event) {
		if (editing < 0) {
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
		if (typing != null && typing.length() + text.length() <= PoolSetting.MAX_NAME) {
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
		int number;
		try {
			number = Integer.parseInt(name.substring(colon + 1));
		} catch (NumberFormatException e) {
			return null;
		}
		String kind = name.substring(0, colon);
		if (kind.equals("slot") || kind.equals("weight")) {
			if (number < 0 || number >= SLOTS) {
				return null;
			}
			return kind.equals("slot")
					? new int[] {x + PAD, slotY(number) + 2, Canvas.TOGGLE_WIDTH, Canvas.TOGGLE_HEIGHT}
					: new int[] {trackX(), slotY(number) + 2, TRACK, 10};
		}
		if (number < 0 || number >= setting.presets().size()) {
			return null;
		}
		return switch (kind) {
			case "name" -> new int[] {x + PAD, presetY(number), nameWidth(), BOX_HEIGHT};
			case "load" -> new int[] {loadX(), presetY(number), LOAD_WIDTH, BOX_HEIGHT};
			case "remove" -> new int[] {removeX(), presetY(number), REMOVE, BOX_HEIGHT};
			default -> null;
		};
	}
}
