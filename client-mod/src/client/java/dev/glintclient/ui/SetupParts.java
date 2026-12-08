package dev.glintclient.ui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.feature.Feature;
import dev.glintclient.theme.Theme;
import net.minecraft.client.input.KeyEvent;

import java.util.List;
import java.util.function.BooleanSupplier;

/** The pieces the first-time setup's slides are made of. */
final class SetupParts {
	private SetupParts() {
	}

	/** A slide's title in the middle, with a quieter paragraph under it. */
	static final class Title extends Widget {
		private final String title;
		private final String text;
		private int wrappedWidth = -1;
		private List<String> lines = List.of();
		/** Leave the paragraph out: there is no room for it. */
		boolean brief;

		Title(String title, String text) {
			this.title = title;
			this.text = text;
		}

		@Override
		void update(Canvas c) {
			if (w > 0 && wrappedWidth != w) {
				wrappedWidth = w;
				lines = Canvas.wrap(c.font, text, Math.min(w, 380));
			}
			h = 16 + (lines.isEmpty() || brief ? 0 : 5 + lines.size() * 10);
		}

		@Override
		void draw(Canvas c, boolean hovered, boolean focused) {
			int center = x + w / 2;
			c.heading(title, center - c.headingWidth(title) / 2, y, Theme.TEXT);
			for (int i = 0; i < lines.size() && !brief; i++) {
				c.textCentered(lines.get(i), center, y + 21 + i * 10, Theme.MUTED);
			}
		}
	}

	/** A paragraph in the middle of the slide. */
	static final class Words extends Widget {
		private String text;
		private final boolean faint;
		private int wrappedWidth = -1;
		private List<String> lines = List.of();

		Words(String text, boolean faint) {
			this.text = text;
			this.faint = faint;
		}

		void say(String words) {
			if (!words.equals(text)) {
				text = words;
				wrappedWidth = -1;
			}
		}

		@Override
		void update(Canvas c) {
			if (w > 0 && wrappedWidth != w) {
				wrappedWidth = w;
				lines = Canvas.wrap(c.font, text, w);
			}
			h = lines.size() * 10;
		}

		@Override
		void draw(Canvas c, boolean hovered, boolean focused) {
			for (int i = 0; i < lines.size(); i++) {
				c.textCentered(lines.get(i), x + w / 2, y + i * 10, faint ? Theme.FAINT : Theme.MUTED);
			}
		}
	}

	/**
	 * One of a few ways to go on: a picture, a name, what it does, and a line of small
	 * print. Where one of them can be the chosen one, that one is ringed in the accent.
	 */
	static final class Option extends Widget {
		private static final int PAD = 9;
		private static final int TILE = 20;

		private final Icon icon;
		private final String title;
		private final String text;
		/** What it does in one line, for the flat shape. */
		private final String brief;
		private final String smallPrint;
		/** Laid out as a row (picture, name, one line, the small print at the end) where there is no room for a card. */
		boolean flat;
		/** Drawn filled with the accent: the one most people should take. */
		private final boolean leading;
		private final BooleanSupplier chosen;
		private final Runnable action;
		private int wrappedWidth = -1;
		private List<String> lines = List.of();
		private float ring;
		/** The height the words need. */
		int natural;
		/** At least this tall, so a row of them lines up. */
		int atLeast;

		Option(String key, Icon icon, String title, String text, String brief, String smallPrint, boolean leading, BooleanSupplier chosen, Runnable action) {
			this.key = key;
			this.icon = icon;
			this.title = title;
			this.text = text;
			this.brief = brief == null ? text : brief;
			this.smallPrint = smallPrint;
			this.leading = leading;
			this.chosen = chosen;
			this.action = action;
		}

		@Override
		boolean focusable() {
			return true;
		}

		@Override
		void update(Canvas c) {
			if (w > 0 && wrappedWidth != w) {
				wrappedWidth = w;
				lines = Canvas.wrap(c.font, text, w - PAD * 2);
			}
			natural = flat ? 32 : PAD + TILE + 7 + lines.size() * 10 + (smallPrint == null ? 0 : 14) + PAD - 1;
			h = Math.max(natural, atLeast);
		}

		@Override
		void draw(Canvas c, boolean hovered, boolean focused) {
			float lift = hover(c, hovered);
			boolean on = chosen != null && chosen.getAsBoolean();
			ring = c.approach(ring, on ? 1f : 0f, 18f);
			c.round(x, y, w, h, 2, Canvas.mix(Theme.withAlpha(Theme.SURFACE, 0xE8), Theme.RAISED, lift * 0.8f));
			c.outline(x, y, w, h, 2, Canvas.mix(Canvas.mix(Theme.BORDER, Theme.FAINT, lift), Theme.ACCENT, ring));
			boolean filled = leading || on;
			if (flat) {
				c.round(x + 7, y + 6, TILE, TILE, 2, filled ? Canvas.mix(Theme.ACCENT, Theme.ACCENT_HOVER, lift) : Theme.RAISED);
				c.icon(icon, x + 7 + (TILE - Icon.SIZE) / 2, y + 6 + (TILE - Icon.SIZE) / 2, filled ? Theme.ON_ACCENT : Theme.ACCENT);
				int room = w - 34 - 8;
				int small = smallPrint == null ? 0 : c.font.width(smallPrint) + 8;
				c.wideText(Canvas.fit(c.wide(), title, room - small), x + 34, y + 6, Theme.TEXT);
				if (smallPrint != null) {
					c.textRight(smallPrint, x + w - 8, y + 6, on ? Theme.ACCENT : Theme.FAINT);
				}
				c.text(Canvas.fit(c.font, brief, room), x + 34, y + 18, Theme.MUTED);
				if (focused) {
					c.focusRing(x, y, w, h, 2);
				}
				return;
			}
			c.round(x + PAD, y + PAD, TILE, TILE, 2, filled ? Canvas.mix(Theme.ACCENT, Theme.ACCENT_HOVER, lift) : Theme.RAISED);
			c.icon(icon, x + PAD + (TILE - Icon.SIZE) / 2, y + PAD + (TILE - Icon.SIZE) / 2, filled ? Theme.ON_ACCENT : Theme.ACCENT);
			c.wideText(Canvas.fit(c.wide(), title, w - PAD * 2 - TILE - 7), x + PAD + TILE + 7, y + PAD + 6, Theme.TEXT);
			for (int i = 0; i < lines.size(); i++) {
				c.text(lines.get(i), x + PAD, y + PAD + TILE + 7 + i * 10, Theme.MUTED);
			}
			if (smallPrint != null) {
				c.text(Canvas.fit(c.font, smallPrint, w - PAD * 2), x + PAD, y + h - PAD - 8, on ? Theme.ACCENT : Theme.FAINT);
			}
			if (focused) {
				c.focusRing(x, y, w, h, 2);
			}
		}

		@Override
		boolean mouseDown(double mouseX, double mouseY, int button) {
			if (button != InputConstants.MOUSE_BUTTON_LEFT) {
				return false;
			}
			UiSounds.next(UiSounds.Effect.SELECT);
			action.run();
			return true;
		}

		@Override
		boolean keyDown(KeyEvent event) {
			if (event.isSelection()) {
				UiSounds.play(UiSounds.Effect.SELECT);
				action.run();
				return true;
			}
			return false;
		}
	}

	/** A button along the bottom of a slide. */
	static final class Button extends Widget {
		private final String label;
		private final boolean primary;
		private final BooleanSupplier usable;
		private final Runnable action;
		private final UiSounds.Effect sound;

		Button(String key, String label, boolean primary, UiSounds.Effect sound, BooleanSupplier usable, Runnable action) {
			this.key = key;
			this.label = label;
			this.primary = primary;
			this.sound = sound;
			this.usable = usable;
			this.action = action;
			this.h = 20;
		}

		/** How wide the button wants to be for its words. */
		int natural(Canvas c) {
			return c.wide().width(label) + 28;
		}

		private boolean usable() {
			return usable == null || usable.getAsBoolean();
		}

		@Override
		boolean focusable() {
			return usable();
		}

		@Override
		void draw(Canvas c, boolean hovered, boolean focused) {
			boolean live = usable();
			float lift = hover(c, hovered && live);
			float before = c.alpha;
			if (!live) {
				c.alpha = before * 0.45f;
			}
			if (primary) {
				c.round(x, y, w, h, 2, Canvas.mix(Theme.ACCENT, Theme.ACCENT_HOVER, lift));
				c.wideTextCentered(label, x + w / 2, y + 6, Theme.ON_ACCENT);
			} else {
				c.round(x, y, w, h, 2, Canvas.mix(Theme.withAlpha(Theme.SURFACE, 0xE8), Theme.RAISED, lift));
				c.outline(x, y, w, h, 2, Canvas.mix(Theme.BORDER, Theme.FAINT, lift));
				c.wideTextCentered(label, x + w / 2, y + 6, Theme.TEXT);
			}
			c.alpha = before;
			if (focused) {
				c.focusRing(x, y, w, h, 2);
			}
		}

		@Override
		boolean mouseDown(double mouseX, double mouseY, int button) {
			if (button != InputConstants.MOUSE_BUTTON_LEFT || !usable()) {
				return false;
			}
			UiSounds.next(sound);
			action.run();
			return true;
		}

		@Override
		boolean keyDown(KeyEvent event) {
			if (event.isSelection() && usable()) {
				UiSounds.play(sound);
				action.run();
				return true;
			}
			return false;
		}
	}

	/** Words that can be clicked: the quiet way out of the setup. */
	static final class Link extends Widget {
		private final String label;
		private final Runnable action;

		Link(String key, String label, Runnable action) {
			this.key = key;
			this.label = label;
			this.action = action;
			this.h = 13;
		}

		int natural(Canvas c) {
			return c.font.width(label) + 8;
		}

		@Override
		boolean focusable() {
			return true;
		}

		@Override
		void draw(Canvas c, boolean hovered, boolean focused) {
			float lift = hover(c, hovered);
			int color = Canvas.mix(Theme.MUTED, Theme.TEXT, lift);
			c.text(label, x + 4, y + 2, color);
			c.rect(x + 4, y + 11, w - 8, 1, Theme.withAlpha(color, (int) (0x50 + 0x90 * lift)));
			if (focused) {
				c.focusRing(x, y - 1, w, h + 1, 1);
			}
		}

		@Override
		boolean mouseDown(double mouseX, double mouseY, int button) {
			if (button != InputConstants.MOUSE_BUTTON_LEFT) {
				return false;
			}
			UiSounds.next(UiSounds.Effect.CLOSE);
			action.run();
			return true;
		}

		@Override
		boolean keyDown(KeyEvent event) {
			if (event.isSelection()) {
				UiSounds.play(UiSounds.Effect.CLOSE);
				action.run();
				return true;
			}
			return false;
		}
	}

	/** A switch with its meaning beside it, on one line and no wider than it needs: the small print of a slide. */
	static final class Check extends Widget {
		private final dev.glintclient.config.BoolSetting setting;
		private final String label;
		private float on = -1f;

		Check(String key, dev.glintclient.config.BoolSetting setting, String label) {
			this.key = key;
			this.setting = setting;
			this.label = label;
			this.h = 14;
		}

		int natural(Canvas c) {
			return c.font.width(label) + 8 + Canvas.TOGGLE_WIDTH + 8;
		}

		@Override
		boolean focusable() {
			return true;
		}

		@Override
		void draw(Canvas c, boolean hovered, boolean focused) {
			float lift = hover(c, hovered);
			on = on < 0f ? (setting.get() ? 1f : 0f) : c.approach(on, setting.get() ? 1f : 0f, 18f);
			c.text(label, x + 4, y + 3, Canvas.mix(Theme.MUTED, Theme.TEXT, lift));
			c.toggle(x + w - 4 - Canvas.TOGGLE_WIDTH, y + 2, on, lift);
			if (focused) {
				c.focusRing(x, y, w, h, 2);
			}
		}

		@Override
		boolean mouseDown(double mouseX, double mouseY, int button) {
			if (button != InputConstants.MOUSE_BUTTON_LEFT) {
				return false;
			}
			setting.toggle();
			UiSounds.toggled(setting.get());
			return true;
		}

		@Override
		boolean keyDown(KeyEvent event) {
			if (event.isSelection()) {
				setting.toggle();
				return true;
			}
			return false;
		}

		@Override
		int[] part(String name) {
			return "toggle".equals(name) ? new int[] {x + w - 4 - Canvas.TOGGLE_WIDTH, y + 2, Canvas.TOGGLE_WIDTH, Canvas.TOGGLE_HEIGHT} : null;
		}
	}

	/** One mod in the list of what to turn on: its picture, its name, a line about it, and its switch. A click anywhere switches it. */
	static final class ModSwitch extends Widget {
		private static final int PAD = 7;
		private final Feature feature;
		private final Runnable changed;
		private float on = -1f;

		ModSwitch(Feature feature, Runnable changed) {
			this.feature = feature;
			this.changed = changed;
			this.key = "mod:" + feature.id;
			this.h = 32;
		}

		@Override
		boolean cell() {
			return true;
		}

		@Override
		boolean focusable() {
			return true;
		}

		private void flip() {
			feature.enabled.toggle();
			changed.run();
		}

		@Override
		void draw(Canvas c, boolean hovered, boolean focused) {
			float lift = hover(c, hovered);
			boolean enabled = feature.isEnabled();
			on = on < 0f ? (enabled ? 1f : 0f) : c.approach(on, enabled ? 1f : 0f, 18f);
			c.round(x, y, w, h, 2, Canvas.mix(Theme.withAlpha(Theme.SURFACE, 0xE8), Theme.RAISED, lift * 0.8f));
			c.outline(x, y, w, h, 2, Canvas.mix(Canvas.mix(Theme.withAlpha(Theme.BORDER, 0x90), Theme.FAINT, lift * 0.6f), Theme.ACCENT, on * 0.75f));
			c.icon(feature.icon(), x + PAD, y + 6, Canvas.mix(Theme.MUTED, Theme.ACCENT, on));
			int room = w - PAD * 2 - Icon.SIZE - 6 - Canvas.TOGGLE_WIDTH - 6;
			c.text(Canvas.fit(c.font, feature.name, room), x + PAD + Icon.SIZE + 6, y + 6, Theme.TEXT);
			c.text(Canvas.fit(c.font, feature.description, w - PAD * 2), x + PAD, y + 19, Theme.FAINT);
			c.toggle(x + w - PAD - Canvas.TOGGLE_WIDTH, y + 5, on, hover);
			if (focused) {
				c.focusRing(x, y, w, h, 2);
			}
		}

		@Override
		boolean mouseDown(double mouseX, double mouseY, int button) {
			if (button != InputConstants.MOUSE_BUTTON_LEFT) {
				return false;
			}
			flip();
			UiSounds.toggled(feature.isEnabled());
			return true;
		}

		@Override
		boolean keyDown(KeyEvent event) {
			if (event.isSelection()) {
				flip();
				UiSounds.toggled(feature.isEnabled());
				return true;
			}
			return false;
		}

		@Override
		int[] part(String name) {
			return "toggle".equals(name) ? new int[] {x + w - PAD - Canvas.TOGGLE_WIDTH, y + 5, Canvas.TOGGLE_WIDTH, Canvas.TOGGLE_HEIGHT} : null;
		}
	}

	/** The top of a mod's slide: its picture, its name, and what it is for. */
	static final class ModHeader extends Widget {
		private static final int TILE = 22;
		private final Feature feature;
		private int wrappedWidth = -1;
		private List<String> lines = List.of();

		ModHeader(Feature feature) {
			this.feature = feature;
			this.key = "header";
		}

		@Override
		void update(Canvas c) {
			if (w > 0 && wrappedWidth != w) {
				wrappedWidth = w;
				lines = Canvas.wrap(c.font, feature.description, w - TILE - 8);
			}
			h = Math.max(TILE, 15 + lines.size() * 10);
		}

		@Override
		void draw(Canvas c, boolean hovered, boolean focused) {
			c.round(x, y, TILE, TILE, 2, Theme.ACCENT);
			c.icon(feature.icon(), x + (TILE - Icon.SIZE) / 2, y + (TILE - Icon.SIZE) / 2, Theme.ON_ACCENT);
			c.heading(Canvas.fit(c.wide(), feature.name, w - TILE - 8), x + TILE + 8, y, Theme.TEXT);
			for (int i = 0; i < lines.size(); i++) {
				c.text(lines.get(i), x + TILE + 8, y + 16 + i * 10, Theme.MUTED);
			}
		}
	}

	/** Under a slide's few settings: brings out the rest of them, or puts them away again. */
	static final class More extends Widget {
		private final BooleanSupplier open;
		private final int hiddenCount;
		private final Runnable action;

		More(BooleanSupplier open, int hiddenCount, Runnable action) {
			this.open = open;
			this.hiddenCount = hiddenCount;
			this.action = action;
			this.key = "more";
			this.h = 18;
		}

		@Override
		int gapAbove() {
			return 6;
		}

		@Override
		boolean focusable() {
			return true;
		}

		private String label() {
			return open.getAsBoolean() ? "Fewer settings" : "All settings (" + hiddenCount + " more)";
		}

		@Override
		void draw(Canvas c, boolean hovered, boolean focused) {
			float lift = hover(c, hovered);
			String label = label();
			int width = c.font.width(label) + 28;
			int left = x + (w - width) / 2;
			c.rect(x, y + h / 2, left - x - 6, 1, Theme.BORDER);
			c.rect(left + width + 6, y + h / 2, x + w - left - width - 6, 1, Theme.BORDER);
			c.round(left, y, width, h, 2, Canvas.mix(Theme.withAlpha(Theme.SURFACE, 0xE8), Theme.RAISED, lift));
			c.outline(left, y, width, h, 2, Canvas.mix(Theme.BORDER, Theme.FAINT, lift));
			int color = Canvas.mix(Theme.MUTED, Theme.TEXT, lift);
			c.text(label, left + 8, y + 5, color);
			// A small arrow: down to bring more out, up to put it away.
			boolean up = open.getAsBoolean();
			int arrowX = left + width - 15;
			for (int row = 0; row < 4; row++) {
				int rowY = y + 6 + (up ? 3 - row : row);
				c.rect(arrowX + row, rowY, 1, 2, color);
				c.rect(arrowX + 6 - row, rowY, 1, 2, color);
			}
			if (focused) {
				c.focusRing(left, y, width, h, 2);
			}
		}

		@Override
		boolean mouseDown(double mouseX, double mouseY, int button) {
			if (button != InputConstants.MOUSE_BUTTON_LEFT) {
				return false;
			}
			UiSounds.folded(open.getAsBoolean());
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
}
