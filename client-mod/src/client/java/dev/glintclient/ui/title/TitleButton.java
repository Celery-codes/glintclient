package dev.glintclient.ui.title;

import dev.glintclient.theme.Theme;
import dev.glintclient.ui.Canvas;
import dev.glintclient.ui.Icon;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.PlayerSkin;

import java.util.function.Supplier;

/**
 * A button on Glint's title screen. It is a real game button (focus, the keyboard,
 * narration and the click sound all work as they do anywhere), drawn Glint's way. Some
 * stand in for one of the game's own: pressing one presses that, so whatever the game
 * made its button do still happens.
 */
public final class TitleButton extends Button {
	public enum Style {
		/** The one thing most people came to do: filled with the accent. */
		PRIMARY,
		/** Dark glass over the picture, icon and words from the left. */
		PLAIN,
		/** A square with only an icon; its name is the tooltip. */
		ICON,
		/** The player's face and name. */
		ACCOUNT,
		/** Draws nothing itself: an area of the screen that can be clicked and focused, shown by whoever placed it. */
		UNSEEN,
	}

	/** A stable name for the in-game test, such as {@code singleplayer}. */
	public final String key;
	private final Style style;
	private final Icon icon;
	/** The game's button this one presses, or null for one of Glint's own. */
	private final AbstractButton target;
	private Supplier<PlayerSkin> face;
	private float hover;
	private boolean pointedAt;
	/** What a press sounds like, where that is more than a click. */
	private dev.glintclient.ui.UiSounds.Effect sound;
	/** One of the game's own small pictures, shown in place of a Glint icon: the button this stands for had it. */
	private net.minecraft.client.gui.components.WidgetSprites sprites;
	private int spriteWidth;
	private int spriteHeight;

	TitleButton(String key, Component label, Style style, Icon icon, AbstractButton target, OnPress own) {
		super(0, 0, 10, 10, label, own, DEFAULT_NARRATION);
		this.key = key;
		this.style = style;
		this.icon = icon;
		this.target = target;
		if (style == Style.ICON) {
			setTooltip(Tooltip.create(label));
		}
	}

	/** Whose face an account button shows. */
	TitleButton face(Supplier<PlayerSkin> skin) {
		this.face = skin;
		return this;
	}

	private boolean centered;

	/** Put the words in the middle, as the game's buttons have them. */
	TitleButton centered() {
		this.centered = true;
		return this;
	}

	private boolean narrow;

	/** Write the name in bold at the ordinary width, not the wide face: one of a row of buttons too narrow for it. */
	void narrow(boolean narrow) {
		this.narrow = narrow;
	}

	/** Whether the name fits this button in the wide face. */
	boolean fitsWide(Canvas c) {
		int room = grouped && icon != null ? getWidth() - 16 - Icon.SIZE - 6 : getWidth() - 8;
		return style == Style.ICON || style == Style.UNSEEN || c.wide().width(getMessage().getString()) <= room;
	}

	private boolean bare;

	/** Leave the icon out and put the words in the middle: for a button among others side by side. */
	void bare(boolean bare) {
		this.bare = bare;
	}

	private boolean grouped;

	/** Put the icon and the words in the middle together, as one. */
	void grouped(boolean grouped) {
		this.grouped = grouped;
	}

	private boolean quiet;

	/** A lesser button: fainter until pointed at, its name in the ordinary face. */
	void quiet(boolean quiet) {
		this.quiet = quiet;
	}

	/** How wide a quiet button is to hold its name. */
	int quietWidth(Canvas c) {
		return c.font.width(getMessage().getString()) + 12;
	}

	/** Give a press its own sound. */
	TitleButton sound(dev.glintclient.ui.UiSounds.Effect effect) {
		this.sound = effect;
		return this;
	}

	/** Show one of the game's pictures in the middle, as the button this stands for does. */
	TitleButton sprite(net.minecraft.client.gui.components.WidgetSprites sprite, int width, int height) {
		this.sprites = sprite;
		this.spriteWidth = width;
		this.spriteHeight = height;
		return this;
	}

	private Supplier<Icon> liveIcon;

	/** Show whichever icon this gives each frame: a button whose picture says what state something is in. */
	TitleButton icon(Supplier<Icon> icon) {
		this.liveIcon = icon;
		return this;
	}

	private java.util.function.IntConsumer wheel;

	/** Told of the mouse wheel turned over the button: 1 for a notch up, -1 for one down. */
	TitleButton wheel(java.util.function.IntConsumer wheel) {
		this.wheel = wheel;
		return this;
	}

	private String tip;

	/** Change the tooltip's words. Does nothing while they are the same, so it can be called each frame. */
	void tip(String words) {
		if (!words.equals(tip)) {
			tip = words;
			setTooltip(Tooltip.create(Component.literal(words)));
		}
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (wheel == null || !active || !visible || scrollY == 0 || !isMouseOver(mouseX, mouseY)) {
			return false;
		}
		wheel.accept(scrollY > 0 ? 1 : -1);
		return true;
	}

	/** The game's button this presses, or null. */
	AbstractButton target() {
		return target;
	}

	@Override
	public void playDownSound(net.minecraft.client.sounds.SoundManager soundManager) {
		if (sound != null) {
			dev.glintclient.ui.UiSounds.next(sound);
		} else if (key.startsWith("tab-")) {
			dev.glintclient.ui.UiSounds.next(dev.glintclient.ui.UiSounds.Effect.TAB);
		} else if (!key.startsWith("pin:")) {
			// What it is called says what it does: Back, Delete, Options.
			dev.glintclient.ui.UiSounds.labelled(key, getMessage().getString());
		}
		dev.glintclient.ui.UiSounds.click();
	}

	@Override
	public void onPress(InputWithModifiers input) {
		if (target != null) {
			target.onPress(input);
		} else {
			super.onPress(input);
		}
	}

	@Override
	protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		// Greyed out exactly when the button it stands for is (Multiplayer, for a banned account).
		active = target == null || target.active;
		boolean pointed = active && isHovered();
		if (pointed && !pointedAt && style != Style.UNSEEN) {
			dev.glintclient.ui.UiSounds.hover();
		}
		pointedAt = pointed;
		if (style == Style.UNSEEN) {
			return;
		}
		Canvas c = GlintTitle.canvas(graphics);
		hover = c.approach(hover, active && isHoveredOrFocused() ? 1f : 0f, 18f);
		int x = getX();
		int y = getY();
		int w = getWidth();
		int h = getHeight();
		int text;
		if (style == Style.PRIMARY) {
			c.round(x, y, w, h, 2, active ? Canvas.mix(Theme.ACCENT, Theme.ACCENT_HOVER, hover) : Theme.RAISED);
			text = active ? Theme.ON_ACCENT : Theme.FAINT;
		} else {
			c.round(x, y, w, h, 2, Canvas.mix(Theme.withAlpha(Theme.BG, quiet ? 0x66 : 0xA6), Theme.withAlpha(Theme.RAISED, 0xEC), hover));
			c.outline(x, y, w, h, 2, Canvas.mix(Theme.withAlpha(0xFFFFFFFF, quiet ? 0x12 : 0x1E), Theme.withAlpha(0xFFFFFFFF, 0x50), hover));
			text = active ? Canvas.mix(Theme.withAlpha(Theme.TEXT, quiet ? 0xA6 : 0xE6), Theme.TEXT, hover) : Theme.FAINT;
		}
		if (isFocused()) {
			c.focusRing(x, y, w, h, 2);
		}
		int middle = y + (h - 8) / 2;
		switch (style) {
			case ICON -> {
				if (sprites != null) {
					graphics.blitSprite(net.minecraft.client.renderer.RenderPipelines.GUI_TEXTURED, sprites.get(active, isHoveredOrFocused()),
							x + (w - spriteWidth) / 2, y + (h - spriteHeight) / 2, spriteWidth, spriteHeight);
				} else {
					c.icon(liveIcon != null ? liveIcon.get() : icon, x + (w - Icon.SIZE) / 2, y + (h - Icon.SIZE) / 2, text);
				}
			}
			case ACCOUNT -> {
				int size = 12;
				int left = x + 6;
				PlayerSkin skin = face == null ? null : face.get();
				if (skin != null) {
					PlayerFaceExtractor.extractRenderState(graphics, skin, left, y + (h - size) / 2, size, 0xFFFFFFFF);
				} else {
					c.icon(icon, left, y + (h - Icon.SIZE) / 2, text);
				}
				c.text(Canvas.fit(c.font, getMessage().getString(), w - size - 18), left + size + 6, middle, text);
			}
			default -> {
				int left = x + 10;
				Icon icon = bare || quiet ? null : this.icon;
				boolean centered = this.centered || bare || quiet;
				if (quiet) {
					String words = Canvas.fit(c.font, getMessage().getString(), w - 6);
					c.text(words, x + (w - c.font.width(words)) / 2, middle, text);
					break;
				}
				if (grouped && icon != null) {
					// Icon and words side by side, the pair in the middle of the button.
					String label = getMessage().getString();
					int room = w - 16 - Icon.SIZE - 6;
					net.minecraft.client.gui.Font usual = c.font;
					net.minecraft.client.gui.Font wide = narrow ? c.bold() : c.wide();
					c.font = wide.width(label) <= room ? wide : usual;
					String words = Canvas.fit(c.font, label, room);
					int start = x + (w - Icon.SIZE - 6 - c.font.width(words)) / 2;
					c.icon(icon, start, y + (h - Icon.SIZE) / 2, style == Style.PRIMARY ? text : Canvas.mix(Theme.MUTED, Theme.ACCENT, hover));
					c.text(words, start + Icon.SIZE + 6, middle, text);
					c.font = usual;
					break;
				}
				if (icon != null) {
					c.icon(icon, left, y + (h - Icon.SIZE) / 2, style == Style.PRIMARY ? text : Canvas.mix(Theme.MUTED, Theme.ACCENT, hover));
					left += Icon.SIZE + 7;
				}
				// The heading face, as the launcher's buttons have. A name too long for it is in
				// the ordinary face, which is narrower, before anything is cut off.
				String label = getMessage().getString();
				// Words in the middle have the whole button but a small margin either side.
				int room = centered && icon == null ? w - 8 : x + w - 8 - left;
				net.minecraft.client.gui.Font usual = c.font;
				net.minecraft.client.gui.Font wide = narrow ? c.bold() : c.wide();
				c.font = wide.width(label) <= room ? wide : usual;
				String words = Canvas.fit(c.font, label, room);
				c.text(words, centered && icon == null ? x + (w - c.font.width(words)) / 2 : left, middle, text);
				c.font = usual;
			}
		}
	}
}
