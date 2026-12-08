package dev.glintclient.ui;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.config.ActionSetting;
import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.Choices;
import dev.glintclient.config.ColorSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.GridSetting;
import dev.glintclient.config.KeySetting;
import dev.glintclient.config.KeyedSetting;
import dev.glintclient.config.PlacesSetting;
import dev.glintclient.config.RulesSetting;
import dev.glintclient.config.Setting;
import dev.glintclient.config.SoundsSetting;
import dev.glintclient.config.TextSetting;
import dev.glintclient.theme.Theme;
import net.minecraft.client.input.KeyEvent;

import java.util.List;
import java.util.Locale;

/**
 * The rows of a settings page, one kind per kind of setting. They share one look: the
 * setting's name and description on the left, its control on the right.
 */
final class Rows {
	private Rows() {
	}

	/** The row for a setting, or null if there is no control for its type. */
	static Row forSetting(RowHost menu, Setting<?> setting) {
		return switch (setting) {
			case BoolSetting bool -> new Toggle(bool);
			case FloatSetting number -> new Slider(number);
			case TextSetting text -> new Text(menu, text);
			case ColorSetting color -> new Color(menu, color);
			case KeySetting key -> new Key(menu, key);
			case GridSetting grid -> new GridEditor(menu, grid);
			case KeyedSetting keyed -> new KeyedList(menu, keyed);
			case RulesSetting rules -> new RuleList(menu, rules);
			case PlacesSetting places -> new PlaceList(menu, places);
			case dev.glintclient.config.PoolSetting pool -> new PoolRow(menu, pool);
			case SoundsSetting sounds -> new SoundList(menu, sounds);
			case ActionSetting action -> new ActionRow(action);
			case dev.glintclient.config.ItemPreviewSetting preview -> new ItemPreview(preview);
			// An enum of Glint's own, or a plain list of names from another mod.
			default -> setting instanceof Choices choices ? new Choice(menu, setting, choices) : null;
		};
	}

	abstract static class Row extends Widget {
		private static final int PAD = 8;

		private static final int LINE = 10;

		private final Setting<?> setting;
		/**
		 * The row's height before anything it unfolds, such as the color picker: enough for
		 * the name and description, wrapped beside the control.
		 */
		protected int base;
		/** 1 right after search jumped here, fading to 0: an outline that points the setting out. */
		private float flash;
		// The name and description wrapped to the room beside the control; redone when that room changes.
		private int wrappedRoom = -1;
		private List<String> nameLines = List.of();
		private List<String> descriptionLines = List.of();

		Row(Setting<?> setting) {
			this.setting = setting;
			this.base = setting.description().isEmpty() ? 22 : 31;
			this.h = base;
			this.key = "row:" + setting.id();
		}

		/** The width the name and description may take: the row, less the control beside them. */
		private int textRoom() {
			int control = controlWidth();
			return w - PAD * 2 - (control > 0 ? control + 10 : 0);
		}

		@Override
		final void update(Canvas c) {
			int room = textRoom();
			if (w > 0 && room != wrappedRoom) {
				wrappedRoom = room;
				nameLines = Canvas.wrap(c.font, setting.name(), room);
				descriptionLines = Canvas.wrap(c.font, setting.description(), room);
				int lines = Math.max(1, nameLines.size()) + descriptionLines.size();
				// One line is 22 high, a name and a description 31, and each line more adds 10.
				base = descriptionLines.isEmpty() ? 12 + lines * LINE : 11 + lines * LINE;
			}
			h = base;
			refresh(c);
		}

		/** Advance what this row adds below its text (an unfolding picker, a list). Runs after the text is measured. */
		void refresh(Canvas c) {
		}

		void flash() {
			flash = 1f;
		}

		@Override
		boolean focusable() {
			return true;
		}

		@Override
		boolean wanted() {
			return setting.shown();
		}

		/** The right edge controls are aligned to. */
		protected final int right() {
			return x + w - PAD;
		}

		/** The top of a control of this height, centered in the row. */
		protected final int centered(int height) {
			return y + (base - height) / 2;
		}

		/** How much width the control takes, so the description can stop short of it. */
		abstract int controlWidth();

		abstract void control(Canvas c, boolean hovered);

		@Override
		void draw(Canvas c, boolean hovered, boolean focused) {
			float lift = hover(c, hovered);
			c.round(x, y, w, h, 2, Canvas.mix(Theme.SURFACE, Theme.RAISED, lift * 0.6f));
			if (flash > 0f) {
				c.outline(x, y, w, h, 2, Theme.withAlpha(Theme.ACCENT, (int) (255 * Math.min(1f, flash * 2f))));
				// Held for a moment, then faded. With animations off it simply stays.
				flash = c.animate ? Math.max(0f, flash - c.dt / 3f) : flash;
			}
			int lineY = y + (descriptionLines.isEmpty() ? 7 : 6);
			for (String line : nameLines) {
				c.text(line, x + PAD, lineY, Theme.TEXT);
				lineY += LINE;
			}
			lineY += 1;
			for (String line : descriptionLines) {
				c.text(line, x + PAD, lineY, Theme.FAINT);
				lineY += LINE;
			}
			control(c, hovered);
			if (focused) {
				c.focusRing(x, y, w, h, 2);
			}
		}
	}

	/** A look at an item as the game draws it now, a few times its size: what the settings beside it come to. */
	static final class ItemPreview extends Row {
		private static final int SCALE = 3;
		private static final int BOX = 16 * SCALE + 6;
		private final dev.glintclient.config.ItemPreviewSetting setting;

		ItemPreview(dev.glintclient.config.ItemPreviewSetting setting) {
			super(setting);
			this.setting = setting;
		}

		@Override
		boolean focusable() {
			return false;
		}

		@Override
		int controlWidth() {
			return BOX;
		}

		@Override
		void refresh(Canvas c) {
			base = Math.max(base, BOX + 8);
			h = base;
		}

		@Override
		void control(Canvas c, boolean hovered) {
			int left = right() - BOX;
			int top = centered(BOX);
			c.round(left, top, BOX, BOX, 2, Theme.BG);
			c.outline(left, top, BOX, BOX, 2, Theme.BORDER);
			// The item itself, through the game's own drawing, so it is exactly what an inventory would show.
			if (c.alpha > 0.5f) {
				c.g.pose().pushMatrix();
				c.g.pose().translate(left + 3, top + 3);
				c.g.pose().scale(SCALE, SCALE);
				c.g.item(setting.stack(), 0, 0);
				c.g.pose().popMatrix();
				drawn++;
			}
		}

		/** How many times the item has been drawn, for the in-game test. */
		static int drawn;

		@Override
		int[] part(String name) {
			return "control".equals(name) ? new int[] {right() - BOX, centered(BOX), BOX, BOX} : null;
		}
	}

	static final class Toggle extends Row {
		private final BoolSetting setting;
		private float on = -1f;

		Toggle(BoolSetting setting) {
			super(setting);
			this.setting = setting;
		}

		@Override
		int controlWidth() {
			return Canvas.TOGGLE_WIDTH;
		}

		@Override
		void control(Canvas c, boolean hovered) {
			on = on < 0f ? (setting.get() ? 1f : 0f) : c.approach(on, setting.get() ? 1f : 0f, 18f);
			c.toggle(right() - Canvas.TOGGLE_WIDTH, centered(Canvas.TOGGLE_HEIGHT), on, hover);
		}

		@Override
		boolean mouseDown(double mouseX, double mouseY, int button) {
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
			return "control".equals(name)
					? new int[] {right() - Canvas.TOGGLE_WIDTH, centered(Canvas.TOGGLE_HEIGHT), Canvas.TOGGLE_WIDTH, Canvas.TOGGLE_HEIGHT}
					: null;
		}
	}

	static final class Slider extends Row {
		private static final int TRACK = 90;
		private final FloatSetting setting;
		private float shown = -1f;
		private boolean dragging;

		Slider(FloatSetting setting) {
			super(setting);
			this.setting = setting;
		}

		@Override
		int controlWidth() {
			return TRACK + 40;
		}

		private int trackX() {
			return right() - TRACK;
		}

		@Override
		void control(Canvas c, boolean hovered) {
			// The knob glides to the value, which moves in steps.
			shown = shown < 0f ? setting.fraction() : c.approach(shown, setting.fraction(), 30f);
			int trackX = trackX();
			int trackY = y + base / 2 - 1;
			c.rect(trackX, trackY, TRACK, 2, Theme.BORDER);
			c.rect(trackX, trackY, Math.round(shown * TRACK), 2, Theme.ACCENT);
			c.g.pose().pushMatrix();
			c.g.pose().translate(trackX + shown * TRACK - 3f, trackY - 4f);
			c.round(0, 0, 6, 10, 1, dragging ? Theme.ACCENT_HOVER : Canvas.mix(Theme.TEXT, 0xFFFFFFFF, hover));
			c.g.pose().popMatrix();
			c.textRight(setting.display(), trackX - 9, centered(8), Theme.MUTED);
		}

		@Override
		boolean mouseDown(double mouseX, double mouseY, int button) {
			if (mouseX < trackX() - 6) {
				return false;
			}
			dragging = true;
			UiSounds.next(UiSounds.Effect.SLIDE);
			mouseDrag(mouseX, mouseY);
			return true;
		}

		@Override
		void mouseDrag(double mouseX, double mouseY) {
			if (dragging) {
				float before = setting.get();
				setting.setFraction((float) ((mouseX - trackX()) / TRACK));
				if (setting.get() != before) {
					UiSounds.slide(setting.fraction());
				}
			}
		}

		@Override
		void mouseUp() {
			dragging = false;
		}

		@Override
		boolean keyDown(KeyEvent event) {
			if (event.isLeft() || event.isRight()) {
				setting.nudge(event.isRight() ? 1 : -1);
				return true;
			}
			return false;
		}

		@Override
		int[] part(String name) {
			return "control".equals(name) ? new int[] {trackX(), y + base / 2 - 5, TRACK, 10} : null;
		}
	}

	static final class Choice extends Row {
		private static final int BOX = 92;
		private static final int BOX_HEIGHT = 14;
		private final RowHost menu;
		private final Choices setting;
		private int fittedIndex = -1;
		private String fittedLabel = "";

		Choice(RowHost menu, Setting<?> setting, Choices choices) {
			super(setting);
			this.menu = menu;
			this.setting = choices;
		}

		@Override
		int controlWidth() {
			return BOX;
		}

		private int boxX() {
			return right() - BOX;
		}

		@Override
		void control(Canvas c, boolean hovered) {
			int boxX = boxX();
			int boxY = centered(BOX_HEIGHT);
			boolean open = menu.dropdownOwner() == this;
			c.round(boxX, boxY, BOX, BOX_HEIGHT, 1, Theme.BG);
			c.outline(boxX, boxY, BOX, BOX_HEIGHT, 1, open ? Theme.ACCENT : Canvas.mix(Theme.BORDER, Theme.FAINT, hover));
			if (fittedIndex != setting.index()) {
				fittedIndex = setting.index();
				fittedLabel = Canvas.fit(c.font, setting.labels()[fittedIndex], BOX - 22);
			}
			c.text(fittedLabel, boxX + 6, boxY + 3, Theme.TEXT);
			c.icon(Icon.DOWN, boxX + BOX - 14, boxY + 1, open ? Theme.ACCENT : Theme.MUTED);
		}

		private void open() {
			menu.openDropdown(this, boxX(), centered(BOX_HEIGHT), BOX, BOX_HEIGHT, setting.labels(), setting.index(), setting::select);
		}

		@Override
		boolean mouseDown(double mouseX, double mouseY, int button) {
			if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
				setting.cycle(1);
				UiSounds.next(UiSounds.Effect.SELECT);
			} else {
				open();
				UiSounds.next(UiSounds.Effect.OPEN);
			}
			return true;
		}

		@Override
		boolean keyDown(KeyEvent event) {
			if (event.isSelection()) {
				open();
				return true;
			}
			if (event.isLeft() || event.isRight()) {
				setting.cycle(event.isRight() ? 1 : -1);
				return true;
			}
			return false;
		}

		@Override
		int[] part(String name) {
			return "control".equals(name) ? new int[] {boxX(), centered(BOX_HEIGHT), BOX, BOX_HEIGHT} : null;
		}
	}

	/**
	 * A color: a swatch that unfolds into a picker with a saturation and brightness
	 * square, a hue bar, an opacity bar where the setting allows it, a hex field and a
	 * few ready-made colors.
	 */
	static final class Color extends Row {
		private static final int SWATCH_WIDTH = 22;
		private static final int SWATCH_HEIGHT = 12;
		private static final int PICKER = 68;
		private static final int SQUARE_WIDTH = 100;
		private static final int SQUARE_HEIGHT = 56;
		private static final int BAR = 8;
		private static final int HEX_WIDTH = 62;
		private static final int HEX_HEIGHT = 14;
		private static final int PRESET = 10;
		private static final int NONE = 0;
		private static final int SQUARE = 1;
		private static final int HUE = 2;
		private static final int ALPHA = 3;

		private final RowHost menu;
		private final ColorSetting setting;
		private final int[] presets = {
				0xFFFFFFFF, Theme.ACCENT, 0xFFF87171, 0xFFFB923C, 0xFF4ADE80, 0xFF22D3EE, 0xFF60A5FA, 0xFF15171C,
		};

		private boolean expanded;
		private float open;
		// The picker works in hue, saturation and value. They are kept here, not re-derived
		// from the color each frame, so the hue survives a trip through gray or black.
		private final float[] hsv = new float[3];
		private float alpha = 1f;
		private int synced;
		private boolean everSynced;
		private int dragging = NONE;
		/** Null unless the hex field is being typed into. */
		private StringBuilder typing;
		private String hexText = "";
		private int hexOf;

		Color(RowHost menu, ColorSetting setting) {
			super(setting);
			this.menu = menu;
			this.setting = setting;
		}

		@Override
		int controlWidth() {
			return SWATCH_WIDTH + 60;
		}

		@Override
		void refresh(Canvas c) {
			open = c.approach(open, expanded ? 1f : 0f, 20f);
			h = base + Math.round(PICKER * open);
			int value = setting.get();
			if (!everSynced || value != synced) {
				// Changed from outside the picker (a preset, the hex field, a reset).
				everSynced = true;
				synced = value;
				Canvas.toHsv(value, hsv);
				alpha = (value >>> 24) / 255f;
			}
		}

		private void commit() {
			int a = setting.hasAlpha() ? Math.round(alpha * 255f) : 255;
			setting.set(a << 24 | Canvas.hsv(hsv[0], hsv[1], hsv[2]) & 0x00FFFFFF);
			synced = setting.get();
		}

		private String hex() {
			int value = setting.get();
			if (hexText.isEmpty() || hexOf != value) {
				hexOf = value;
				hexText = setting.hasAlpha()
						? String.format(Locale.ROOT, "#%08X", value)
						: String.format(Locale.ROOT, "#%06X", value & 0x00FFFFFF);
			}
			return hexText;
		}

		// Picker geometry, all relative to the row.
		private int squareX() {
			return x + 8;
		}

		private int pickerY() {
			return y + base + 2;
		}

		private int hueX() {
			return squareX() + SQUARE_WIDTH + 8;
		}

		private int alphaX() {
			return hueX() + BAR + 6;
		}

		private int sideX() {
			return (setting.hasAlpha() ? alphaX() : hueX()) + BAR + 10;
		}

		private int presetX(int index) {
			return sideX() + (index % 4) * (PRESET + 3);
		}

		private int presetY(int index) {
			return pickerY() + HEX_HEIGHT + 7 + (index / 4) * (PRESET + 3);
		}

		@Override
		void control(Canvas c, boolean hovered) {
			int swatchX = right() - SWATCH_WIDTH;
			int swatchY = centered(SWATCH_HEIGHT);
			c.round(swatchX, swatchY, SWATCH_WIDTH, SWATCH_HEIGHT, 1, setting.get());
			c.outline(swatchX, swatchY, SWATCH_WIDTH, SWATCH_HEIGHT, 1, expanded ? Theme.ACCENT : Canvas.mix(Theme.BORDER, Theme.FAINT, hover));
			c.textRight(hex(), swatchX - 7, centered(8), Theme.MUTED);
			if (open <= 0.01f) {
				return;
			}

			// The picker is drawn at full size and clipped to the row as it unfolds.
			c.g.enableScissor(x, y, x + w, y + h);
			int top = pickerY();
			int squareX = squareX();
			// Saturation runs left to right, brightness top to bottom: thin columns, each a
			// gradient from the full color down to black.
			for (int i = 0; i < SQUARE_WIDTH / 2; i++) {
				float saturation = (i + 0.5f) / (SQUARE_WIDTH / 2f);
				c.gradient(squareX + i * 2, top, 2, SQUARE_HEIGHT, Canvas.hsv(hsv[0], saturation, 1f), 0xFF000000);
			}
			int dotX = squareX + Math.round(hsv[1] * (SQUARE_WIDTH - 1));
			int dotY = top + Math.round((1f - hsv[2]) * (SQUARE_HEIGHT - 1));
			c.outline(dotX - 3, dotY - 3, 7, 7, 1, 0xFF000000);
			c.outline(dotX - 2, dotY - 2, 5, 5, 0, 0xFFFFFFFF);

			int hueX = hueX();
			for (int i = 0; i < 6; i++) {
				int from = Math.round(i * SQUARE_HEIGHT / 6f);
				int to = Math.round((i + 1) * SQUARE_HEIGHT / 6f);
				c.gradient(hueX, top + from, BAR, to - from, Canvas.hsv(i / 6f, 1f, 1f), Canvas.hsv((i + 1) / 6f, 1f, 1f));
			}
			marker(c, hueX, top + Math.round(hsv[0] * (SQUARE_HEIGHT - 1)));

			if (setting.hasAlpha()) {
				int alphaX = alphaX();
				int solid = Canvas.hsv(hsv[0], hsv[1], hsv[2]);
				// Checkered behind, the usual sign for "see-through", so the bar reads as opacity.
				for (int row = 0; row * 4 < SQUARE_HEIGHT; row++) {
					for (int column = 0; column < 2; column++) {
						c.rect(alphaX + column * 4, top + row * 4, 4, Math.min(4, SQUARE_HEIGHT - row * 4),
								(row + column) % 2 == 0 ? 0xFF9AA0AA : 0xFF5A606A);
					}
				}
				c.gradient(alphaX, top, BAR, SQUARE_HEIGHT, solid, solid & 0x00FFFFFF);
				c.outline(alphaX - 1, top - 1, BAR + 2, SQUARE_HEIGHT + 2, 0, Theme.BORDER);
				marker(c, alphaX, top + Math.round((1f - alpha) * (SQUARE_HEIGHT - 1)));
			}

			int sideX = sideX();
			boolean editing = typing != null;
			c.round(sideX, top, HEX_WIDTH, HEX_HEIGHT, 1, Theme.BG);
			c.outline(sideX, top, HEX_WIDTH, HEX_HEIGHT, 1, editing ? Theme.ACCENT : Theme.BORDER);
			// A blinking caret while typing.
			String shown = editing ? "#" + typing + (System.currentTimeMillis() / 400 % 2 == 0 ? "_" : "") : hex();
			c.text(shown, sideX + 5, top + 3, editing ? Theme.TEXT : Theme.MUTED);
			for (int i = 0; i < presets.length; i++) {
				int presetX = presetX(i);
				int presetY = presetY(i);
				c.round(presetX, presetY, PRESET, PRESET, 1, presets[i]);
				if ((presets[i] | 0xFF000000) == (setting.get() | 0xFF000000)) {
					c.outline(presetX - 1, presetY - 1, PRESET + 2, PRESET + 2, 1, Theme.TEXT);
				}
			}
			if (setting.hasAlpha()) {
				int labelY = presetY(presets.length - 1) + PRESET + 6;
				c.text("Opacity " + Math.round(alpha * 100f) + "%", sideX, labelY, Theme.MUTED);
			}
			c.g.disableScissor();
		}

		private static void marker(Canvas c, int barX, int at) {
			c.outline(barX - 2, at - 2, BAR + 4, 5, 0, 0xFF000000);
			c.outline(barX - 1, at - 1, BAR + 2, 3, 0, 0xFFFFFFFF);
		}

		private void pick(double mouseX, double mouseY) {
			float across = (float) Math.clamp((mouseX - squareX()) / (SQUARE_WIDTH - 1), 0.0, 1.0);
			float down = (float) Math.clamp((mouseY - pickerY()) / (SQUARE_HEIGHT - 1), 0.0, 1.0);
			switch (dragging) {
				case SQUARE -> {
					hsv[1] = across;
					hsv[2] = 1f - down;
				}
				// Just short of 1, which is the same red as 0 and would snap the marker to the top.
				case HUE -> hsv[0] = down * 0.999f;
				case ALPHA -> alpha = 1f - down;
				default -> {
					return;
				}
			}
			commit();
		}

		@Override
		boolean mouseDown(double mouseX, double mouseY, int button) {
			stopTyping();
			if (mouseY < y + base) {
				expanded = !expanded;
				UiSounds.folded(!expanded);
				return true;
			}
			int top = pickerY();
			if (inside(mouseX, mouseY, squareX() - 2, top - 2, SQUARE_WIDTH + 4, SQUARE_HEIGHT + 4)) {
				dragging = SQUARE;
			} else if (inside(mouseX, mouseY, hueX() - 3, top - 2, BAR + 6, SQUARE_HEIGHT + 4)) {
				dragging = HUE;
			} else if (setting.hasAlpha() && inside(mouseX, mouseY, alphaX() - 3, top - 2, BAR + 6, SQUARE_HEIGHT + 4)) {
				dragging = ALPHA;
			} else if (inside(mouseX, mouseY, sideX(), top, HEX_WIDTH, HEX_HEIGHT)) {
				typing = new StringBuilder();
				menu.captureKeys(this);
				return true;
			} else {
				for (int i = 0; i < presets.length; i++) {
					if (inside(mouseX, mouseY, presetX(i) - 1, presetY(i) - 1, PRESET + 2, PRESET + 2)) {
						int a = setting.hasAlpha() ? setting.get() & 0xFF000000 : 0xFF000000;
						setting.set(a | presets[i] & 0x00FFFFFF);
						UiSounds.next(UiSounds.Effect.SELECT);
						return true;
					}
				}
				return false;
			}
			UiSounds.next(UiSounds.Effect.SLIDE);
			pick(mouseX, mouseY);
			return true;
		}

		@Override
		void mouseDrag(double mouseX, double mouseY) {
			pick(mouseX, mouseY);
		}

		@Override
		void mouseUp() {
			dragging = NONE;
		}

		private int hexLength() {
			return setting.hasAlpha() ? 8 : 6;
		}

		private void appendHex(String text) {
			for (int i = 0; i < text.length() && typing.length() < hexLength(); i++) {
				char ch = Character.toUpperCase(text.charAt(i));
				if (ch >= '0' && ch <= '9' || ch >= 'A' && ch <= 'F') {
					typing.append(ch);
				}
			}
		}

		private void stopTyping() {
			if (typing != null) {
				typing = null;
				menu.captureKeys(null);
			}
		}

		@Override
		boolean keyDown(KeyEvent event) {
			if (typing == null) {
				if (event.isSelection()) {
					expanded = !expanded;
					return true;
				}
				return false;
			}
			if (event.isEscape()) {
				stopTyping();
			} else if (event.isConfirmation()) {
				// A full color, or six digits where eight are allowed (kept fully opaque).
				Integer parsed = typing.length() == 6 || typing.length() == 8 ? Theme.parseHex(typing.toString()) : null;
				if (parsed != null) {
					setting.set(parsed);
				}
				stopTyping();
			} else if (event.input() == InputConstants.KEY_BACKSPACE) {
				if (typing.length() > 0) {
					typing.setLength(typing.length() - 1);
				}
			} else if (event.isPaste()) {
				appendHex(menu.clipboard());
			}
			return true;
		}

		@Override
		void typed(String text) {
			if (typing != null) {
				appendHex(text);
			}
		}

		@Override
		void blur() {
			typing = null;
		}

		@Override
		int[] part(String name) {
			return switch (name) {
				case "control" -> new int[] {right() - SWATCH_WIDTH, centered(SWATCH_HEIGHT), SWATCH_WIDTH, SWATCH_HEIGHT};
				case "square" -> new int[] {squareX(), pickerY(), SQUARE_WIDTH, SQUARE_HEIGHT};
				case "hue" -> new int[] {hueX(), pickerY(), BAR, SQUARE_HEIGHT};
				case "alpha" -> setting.hasAlpha() ? new int[] {alphaX(), pickerY(), BAR, SQUARE_HEIGHT} : null;
				case "hex" -> new int[] {sideX(), pickerY(), HEX_WIDTH, HEX_HEIGHT};
				default -> null;
			};
		}
	}

	/**
	 * A line of text or a typed number. Click to edit; Enter keeps what was typed if the
	 * setting accepts it, Escape puts the old value back.
	 */
	static final class Text extends Row {
		private static final int BOX = 92;
		private static final int BOX_HEIGHT = 14;
		private static final int LIMIT = 64;
		private final RowHost menu;
		private final TextSetting setting;
		/** What is being typed, or null when not editing. */
		private StringBuilder typing;
		private String shownFor;
		private String shown = "";

		Text(RowHost menu, TextSetting setting) {
			super(setting);
			this.menu = menu;
			this.setting = setting;
		}

		@Override
		int controlWidth() {
			return BOX;
		}

		private int boxX() {
			return right() - BOX;
		}

		@Override
		void control(Canvas c, boolean hovered) {
			int boxX = boxX();
			int boxY = centered(BOX_HEIGHT);
			boolean editing = typing != null;
			boolean bad = editing && !setting.accepts(typing.toString());
			c.round(boxX, boxY, BOX, BOX_HEIGHT, 1, Theme.BG);
			c.outline(boxX, boxY, BOX, BOX_HEIGHT, 1,
					bad ? Theme.DANGER : editing ? Theme.ACCENT : Canvas.mix(Theme.BORDER, Theme.FAINT, hover));
			if (editing) {
				// The end of what is typed stays in view, with a blinking caret after it.
				String text = typing.toString();
				while (c.font.width(text) > BOX - 16 && !text.isEmpty()) {
					text = text.substring(1);
				}
				c.text(text + (System.currentTimeMillis() / 400 % 2 == 0 ? "_" : ""), boxX + 5, boxY + 3, Theme.TEXT);
			} else {
				if (!setting.get().equals(shownFor)) {
					shownFor = setting.get();
					shown = Canvas.fit(c.font, shownFor, BOX - 10);
				}
				c.text(shown, boxX + 5, boxY + 3, Theme.TEXT);
			}
		}

		private void edit(boolean on) {
			typing = on ? new StringBuilder(setting.get()) : null;
			menu.captureKeys(on ? this : null);
		}

		@Override
		boolean mouseDown(double mouseX, double mouseY, int button) {
			if (typing == null) {
				edit(true);
			}
			return true;
		}

		@Override
		boolean keyDown(KeyEvent event) {
			if (typing == null) {
				if (event.isSelection()) {
					edit(true);
					return true;
				}
				return false;
			}
			if (event.isEscape()) {
				edit(false);
			} else if (event.isConfirmation()) {
				// A value the setting refuses stays in the box, outlined, to be corrected.
				if (setting.offer(typing.toString())) {
					edit(false);
				}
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
			if (typing != null && typing.length() + text.length() <= LIMIT) {
				typing.append(text);
			}
		}

		@Override
		void blur() {
			// Clicking away keeps a valid value, like leaving a field anywhere else.
			if (typing != null) {
				setting.offer(typing.toString());
				typing = null;
			}
		}

		@Override
		int[] part(String name) {
			return "control".equals(name) ? new int[] {boxX(), centered(BOX_HEIGHT), BOX, BOX_HEIGHT} : null;
		}
	}

	/**
	 * A key binding: click, then press the key or mouse button to use, with Ctrl, Shift or
	 * Alt held for a combination ("Alt + Left Button"). A modifier pressed and let go on
	 * its own is bound by itself. Escape unbinds it ("Not Bound"); clicking somewhere
	 * else leaves it as it was. The box grows to show the whole binding.
	 */
	static final class Key extends Row {
		private static final int BOX = 92;
		private static final int MAX_BOX = 200;
		private static final int BOX_HEIGHT = 14;
		private static final String LISTENING = "Press a key";
		private final RowHost menu;
		private final KeySetting setting;
		private boolean listening;
		/** A modifier key pressed while listening, bound by itself if it is let go before any other key. */
		private String lone;
		/** Modifier keys pressed since listening began and not let go yet. */
		private final java.util.Set<KeySetting.Modifier> down = java.util.EnumSet.noneOf(KeySetting.Modifier.class);
		private String shownFor;
		private String shown = "Not Bound";
		private int boxWidth = BOX;

		Key(RowHost menu, KeySetting setting) {
			super(setting);
			this.menu = menu;
			this.setting = setting;
		}

		@Override
		int controlWidth() {
			return boxWidth;
		}

		private int boxX() {
			return right() - boxWidth;
		}

		private static String keyName(String key) {
			try {
				return InputConstants.getKey(key).getDisplayName().getString();
			} catch (RuntimeException e) {
				// A key name the game doesn't know.
				return key;
			}
		}

		@Override
		void refresh(Canvas c) {
			String value = setting.get();
			if (!value.equals(shownFor)) {
				shownFor = value;
				shown = setting.describe(Key::keyName);
			}
			// Wide enough for the binding, and while listening for the modifiers held so far.
			int widest = Math.max(c.font.width(shown), listening ? c.font.width(prompt()) : 0);
			boxWidth = Math.min(MAX_BOX, Math.max(BOX, widest + 12));
		}

		/** While listening: the modifiers held so far ("Alt + ..."), or the prompt. */
		private String prompt() {
			StringBuilder held = new StringBuilder();
			for (KeySetting.Modifier modifier : KeySetting.Modifier.values()) {
				if (modifier.held()) {
					held.append(modifier.label()).append(" + ");
				}
			}
			return held.isEmpty() ? LISTENING : held + "...";
		}

		@Override
		void control(Canvas c, boolean hovered) {
			int boxX = boxX();
			int boxY = centered(BOX_HEIGHT);
			c.round(boxX, boxY, boxWidth, BOX_HEIGHT, 1, Theme.BG);
			c.outline(boxX, boxY, boxWidth, BOX_HEIGHT, 1, listening ? Theme.ACCENT : Canvas.mix(Theme.BORDER, Theme.FAINT, hover));
			String text = listening ? prompt() : shown;
			// Only a binding wider than the widest box (three modifiers and a long key name) is shortened.
			c.textCentered(Canvas.fit(c.font, text, boxWidth - 8), boxX + boxWidth / 2, boxY + 3, listening ? Theme.ACCENT : Theme.TEXT);
		}

		private void listen(boolean on) {
			listening = on;
			lone = null;
			down.clear();
			menu.captureKeys(on ? this : null);
		}

		/** The modifiers held now, for a mouse button: a click carries no list of its own here. */
		private static java.util.Set<KeySetting.Modifier> heldModifiers() {
			java.util.Set<KeySetting.Modifier> held = java.util.EnumSet.noneOf(KeySetting.Modifier.class);
			for (KeySetting.Modifier modifier : KeySetting.Modifier.values()) {
				if (modifier.held()) {
					held.add(modifier);
				}
			}
			return held;
		}

		/**
		 * The modifiers held with a key: those the press says it came with, those down
		 * now, and those pressed since listening began and not yet let go.
		 */
		private java.util.Set<KeySetting.Modifier> modifiersOf(KeyEvent event) {
			java.util.Set<KeySetting.Modifier> held = heldModifiers();
			held.addAll(down);
			if (event.hasControlDown()) {
				held.add(KeySetting.Modifier.CTRL);
			}
			if (event.hasShiftDown()) {
				held.add(KeySetting.Modifier.SHIFT);
			}
			if (event.hasAltDown()) {
				held.add(KeySetting.Modifier.ALT);
			}
			return held;
		}

		@Override
		boolean mouseDown(double mouseX, double mouseY, int button) {
			if (!listening) {
				listen(true);
				return true;
			}
			// A mouse button can be the binding too, as in the game's own Controls, with modifiers held.
			java.util.Set<KeySetting.Modifier> held = heldModifiers();
			held.addAll(down);
			setting.set(KeySetting.combine(held, InputConstants.Type.MOUSE.getOrCreate(button).getName()));
			listen(false);
			UiSounds.next(UiSounds.Effect.CONFIRM);
			return true;
		}

		@Override
		boolean keyDown(KeyEvent event) {
			if (!listening) {
				if (event.isSelection()) {
					listen(true);
					return true;
				}
				return false;
			}
			if (event.isEscape()) {
				// Escape is no key at all: the binding is cleared.
				setting.set(KeySetting.NONE);
				listen(false);
				UiSounds.play(UiSounds.Effect.REMOVE);
				return true;
			}
			String name = InputConstants.getKey(event).getName();
			KeySetting.Modifier modifier = KeySetting.Modifier.of(event.input());
			if (modifier != null) {
				// Perhaps the start of a combination: wait for the next key, or for this one to be let go.
				down.add(modifier);
				lone = name;
				return true;
			}
			setting.set(KeySetting.combine(modifiersOf(event), name));
			listen(false);
			return true;
		}

		@Override
		boolean keyUp(KeyEvent event) {
			KeySetting.Modifier modifier = KeySetting.Modifier.of(event.input());
			if (modifier != null) {
				down.remove(modifier);
			}
			if (listening && lone != null && modifier != null) {
				// A modifier pressed and let go with nothing else: it is the binding, as Right Shift opens this menu.
				setting.set(lone);
				listen(false);
				return true;
			}
			return false;
		}

		@Override
		void blur() {
			listening = false;
			lone = null;
			down.clear();
		}

		@Override
		int[] part(String name) {
			return "control".equals(name) ? new int[] {boxX(), centered(BOX_HEIGHT), boxWidth, BOX_HEIGHT} : null;
		}
	}
}
