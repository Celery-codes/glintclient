package dev.glintclient.ui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.theme.Theme;
import net.minecraft.client.gui.Font;
import net.minecraft.client.input.KeyEvent;

import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * A feature or mod in the grid: icon, name, a line saying what kind of thing it is, a
 * short description, an on/off switch and a settings button. Clicking anywhere but the
 * switch opens its settings.
 */
final class Card extends Widget {
	static final int HEIGHT = 64;
	private static final int PAD = 8;
	private static final int TILE = 20;
	private static final int GEAR = 14;

	private final Picture picture;
	private final String title;
	private final String subtitle;
	private final String description;
	/** Null for something with no switch. */
	private final BooleanSupplier enabled;
	private final Runnable toggle;
	private final Runnable open;
	/** What the settings button does, where that differs from clicking the card. */
	private Runnable settings;
	/** A short label in the bottom-left corner, or null. With one, the description gets a single line. */
	private String badge;
	private boolean badgeAccent;

	/** Whether this is pinned for quick access, and the way to change that; null for a card that can't be. */
	private BooleanSupplier pinned;
	private Runnable pin;
	private float pinHover;

	private float on = -1f;
	private float gearHover;
	// Text wrapped to the card's width; redone only when that width changes.
	private int fittedWidth = -1;
	private List<String> titleLines = List.of();
	private List<String> subtitleLines = List.of();
	private List<String> descriptionLines = List.of();
	/** Height of the part beside the icon: the title and subtitle, or the icon if taller. */
	private int headHeight = TILE;
	/** The height the text needs; the page may make the card taller to match its row. */
	private int natural = HEIGHT;

	Card(Picture picture, String title, String subtitle, String description, BooleanSupplier enabled, Runnable toggle, Runnable open) {
		this.picture = picture;
		this.title = title;
		this.subtitle = subtitle;
		this.description = description;
		this.enabled = enabled;
		this.toggle = toggle;
		this.open = open;
		this.h = HEIGHT;
	}

	/** Label the card, for instance with how its settings are reached. */
	Card badge(String text, boolean accent) {
		this.badge = text;
		this.badgeAccent = accent;
		return this;
	}

	/** Make the settings button do something other than what clicking the card does. */
	Card settings(Runnable action) {
		this.settings = action;
		return this;
	}

	/** Give the card a pin button, beside the settings button. */
	Card pin(BooleanSupplier pinned, Runnable toggle) {
		this.pinned = pinned;
		this.pin = toggle;
		return this;
	}

	private int pinX() {
		return gearX() - GEAR - 2;
	}

	private boolean overPin(double mouseX, double mouseY) {
		return pin != null && inside(mouseX, mouseY, pinX() - 1, gearY() - 2, GEAR + 2, GEAR + 4);
	}

	@Override
	boolean cell() {
		return true;
	}

	@Override
	boolean focusable() {
		return true;
	}

	/** Wrap everything to the card's width and work out how tall that makes it. Nothing is cut. */
	private void fit(Font font) {
		fittedWidth = w;
		int beside = w - PAD * 2 - TILE - 6 - (enabled != null ? Canvas.TOGGLE_WIDTH + 6 : 0);
		titleLines = Canvas.wrap(font, title, beside);
		subtitleLines = Canvas.wrap(font, subtitle, beside);
		headHeight = Math.max(TILE, (titleLines.size() + subtitleLines.size()) * 10);
		// Narrow enough to stay clear of the settings button in the bottom-right corner.
		descriptionLines = Canvas.wrap(font, description, w - PAD * 2 - GEAR - 4 - (pin != null ? GEAR + 2 : 0));
		int text = PAD + headHeight + 6 + descriptionLines.size() * 10 + (badge != null ? 13 : 0) + PAD - 2;
		natural = Math.max(HEIGHT, text);
	}

	@Override
	void update(Canvas c) {
		if (w > 0 && fittedWidth != w) {
			fit(c.font);
		}
		h = natural;
	}

	private int toggleX() {
		return x + w - PAD - Canvas.TOGGLE_WIDTH;
	}

	private boolean overToggle(double mouseX, double mouseY) {
		// A generous target: the whole top-right corner of the card.
		return enabled != null && mouseX >= toggleX() - 5 && mouseY < y + PAD + Canvas.TOGGLE_HEIGHT + 6;
	}

	private int gearX() {
		return x + w - PAD - GEAR;
	}

	private int gearY() {
		return y + h - PAD - GEAR;
	}

	@Override
	void draw(Canvas c, boolean hovered, boolean focused) {
		if (fittedWidth != w) {
			fit(c.font);
		}
		boolean isOn = enabled == null || enabled.getAsBoolean();
		// The first frame shows the real state straight away instead of sliding to it.
		on = on < 0f ? (isOn ? 1f : 0f) : c.approach(on, isOn ? 1f : 0f, 18f);
		float lift = hover(c, hovered);
		float lit = enabled == null ? 0f : on;

		c.round(x, y, w, h, 2, Canvas.mix(Theme.SURFACE, Theme.RAISED, lift));
		c.outline(x, y, w, h, 2, Canvas.mix(Canvas.mix(Theme.BORDER, Theme.FAINT, lift * 0.6f), Theme.ACCENT, lit * 0.75f));

		c.round(x + PAD, y + PAD, TILE, TILE, 1, Canvas.mix(Theme.BG, Theme.withAlpha(Theme.ACCENT, 0x30), lit));
		picture.draw(c, x + PAD, y + PAD, TILE, Canvas.mix(Theme.MUTED, Theme.ACCENT, lit));

		int textX = x + PAD + TILE + 6;
		int lineY = y + PAD + 1;
		for (String line : titleLines) {
			c.text(line, textX, lineY, Theme.TEXT);
			lineY += 10;
		}
		for (String line : subtitleLines) {
			c.text(line, textX, lineY, Theme.FAINT);
			lineY += 10;
		}
		lineY = y + PAD + headHeight + 6;
		for (String line : descriptionLines) {
			c.text(line, x + PAD, lineY, Theme.MUTED);
			lineY += 10;
		}

		if (badge != null) {
			int badgeWidth = c.font.width(badge) + 8;
			int badgeY = y + h - PAD - 11;
			c.round(x + PAD, badgeY, badgeWidth, 11, 1, badgeAccent ? Theme.withAlpha(Theme.ACCENT, 0x30) : Theme.BG);
			c.text(badge, x + PAD + 4, badgeY + 2, badgeAccent ? Theme.ACCENT : Theme.FAINT);
		}
		if (enabled != null) {
			boolean over = hovered && overToggle(c.mouseX, c.mouseY);
			c.toggle(toggleX(), y + PAD + 1, on, over ? 1f : 0f);
		}
		boolean overGear = hovered && inside(c.mouseX, c.mouseY, gearX() - 2, gearY() - 2, GEAR + 4, GEAR + 4);
		gearHover = c.approach(gearHover, overGear ? 1f : 0f, 20f);
		c.round(gearX(), gearY(), GEAR, GEAR, 1, Canvas.mix(Theme.withAlpha(Theme.BORDER, 0), Theme.BORDER, gearHover));
		// A card that says it has no settings shows an arrow to its page instead of a cog.
		Icon corner = badge != null && settings == null ? Icon.FORWARD : Icon.SETTINGS;
		c.icon(corner, gearX() + 1, gearY() + 1, Canvas.mix(Theme.FAINT, Theme.TEXT, Math.max(gearHover, lift * 0.5f)));

		if (pin != null) {
			// The pin shows while the card is pinned, and otherwise only as the pointer comes to the card.
			boolean isPinned = pinned.getAsBoolean();
			boolean overPin = hovered && overPin(c.mouseX, c.mouseY);
			pinHover = c.approach(pinHover, overPin ? 1f : 0f, 20f);
			float shown = isPinned ? 1f : Math.max(lift, focused ? 1f : 0f);
			if (shown > 0.02f) {
				c.round(pinX(), gearY(), GEAR, GEAR, 1, Canvas.mix(Theme.withAlpha(Theme.BORDER, 0), Theme.BORDER, pinHover));
				int tint = isPinned ? Theme.ACCENT : Canvas.mix(Theme.FAINT, Theme.TEXT, pinHover);
				c.icon(Icon.PIN, pinX() + 1, gearY() + 1, Theme.withAlpha(tint, Math.round(255 * shown)));
			}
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
		if (overToggle(mouseX, mouseY)) {
			toggle.run();
			UiSounds.toggled(enabled.getAsBoolean());
		} else if (overPin(mouseX, mouseY)) {
			pin.run();
			UiSounds.next(UiSounds.Effect.SELECT);
		} else if (settings != null && inside(mouseX, mouseY, gearX() - 2, gearY() - 2, GEAR + 4, GEAR + 4)) {
			UiSounds.next(UiSounds.Effect.OPEN);
			settings.run();
		} else {
			UiSounds.next(UiSounds.Effect.OPEN);
			open.run();
		}
		return true;
	}

	/** The badge's text, for the in-game test. */
	String badge() {
		return badge;
	}

	@Override
	boolean keyDown(KeyEvent event) {
		if (event.input() == InputConstants.KEY_SPACE && enabled != null) {
			toggle.run();
			return true;
		}
		if (event.input() == InputConstants.KEY_P && pin != null) {
			pin.run();
			return true;
		}
		if (event.isSelection()) {
			open.run();
			return true;
		}
		return false;
	}

	@Override
	int[] part(String name) {
		return switch (name) {
			case "toggle" -> new int[] {toggleX(), y + PAD + 1, Canvas.TOGGLE_WIDTH, Canvas.TOGGLE_HEIGHT};
			case "settings" -> new int[] {gearX(), gearY(), GEAR, GEAR};
			case "pin" -> pin == null ? null : new int[] {pinX(), gearY(), GEAR, GEAR};
			// Clear of the switch and the settings button.
			case "body" -> new int[] {x + PAD, y + PAD + TILE + 4, w / 2, 16};
			default -> null;
		};
	}
}
