package dev.glintclient.features;

import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ColorSetting;
import dev.glintclient.feature.Category;
import dev.glintclient.hud.HudElement;
import dev.glintclient.hud.HudPosition;
import dev.glintclient.hud.HudPosition.AnchorX;
import dev.glintclient.hud.HudPosition.AnchorY;
import dev.glintclient.theme.Theme;
import dev.glintclient.ui.Icon;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.Locale;

/** Shows the movement keys, and optionally mouse buttons and jump, lighting up while held. */
public final class KeystrokesHud extends HudElement {
	private static final int KEY = 18;
	private static final int GAP = 2;
	private static final int WIDTH = KEY * 3 + GAP * 2;
	private static final int BAR_HEIGHT = 10;
	private static final int IDLE = 0x90000000;
	private static final int LABEL_REFRESH_TICKS = 40;

	{
		group("Keys");
	}

	private final BoolSetting mouse = setting(new BoolSetting(
			"mouse", "Mouse buttons", "Show the attack and use buttons.", true));
	private final BoolSetting jump = setting(new BoolSetting(
			"jump", "Jump bar", "Show the jump key.", true));
	{
		group("Colors");
	}

	private final ColorSetting pressedColor = setting(new ColorSetting(
			"pressed_color", "Pressed color", "", Theme.ACCENT));
	private final ColorSetting textColor = setting(new ColorSetting(
			"text_color", "Text color", "", 0xFFFFFFFF));

	// Labels follow the player's key bindings. Looking them up builds strings, so it
	// happens on a timer in tick(), never while drawing.
	private String forward = "W";
	private String left = "A";
	private String back = "S";
	private String right = "D";
	private int forwardWidth;
	private int leftWidth;
	private int backWidth;
	private int rightWidth;
	private int lmbWidth;
	private int rmbWidth;
	private boolean measured;
	private int ticksUntilRefresh;

	public KeystrokesHud() {
		super("keystrokes", "Keystrokes", "Shows which movement keys and buttons you are pressing.", Category.PVP, false,
				new HudPosition(AnchorX.LEFT, AnchorY.BOTTOM, 4, 4, 1f));
	}

	@Override
	public Icon icon() {
		return Icon.KEYS;
	}

	@Override
	public void tick(Minecraft minecraft) {
		if (--ticksUntilRefresh <= 0) {
			ticksUntilRefresh = LABEL_REFRESH_TICKS;
			refreshLabels(minecraft);
		}
	}

	private void refreshLabels(Minecraft minecraft) {
		Options options = minecraft.options;
		forward = label(options.keyUp);
		left = label(options.keyLeft);
		back = label(options.keyDown);
		right = label(options.keyRight);
		Font font = minecraft.font;
		forwardWidth = font.width(forward);
		leftWidth = font.width(left);
		backWidth = font.width(back);
		rightWidth = font.width(right);
		lmbWidth = font.width("LMB");
		rmbWidth = font.width("RMB");
		measured = true;
	}

	private static String label(KeyMapping mapping) {
		String name = mapping.getTranslatedKeyMessage().getString().toUpperCase(Locale.ROOT);
		return name.length() > 3 ? name.substring(0, 3) : name;
	}

	@Override
	protected void update(Minecraft minecraft) {
		if (!measured) {
			refreshLabels(minecraft);
		}
	}

	@Override
	public int width() {
		return WIDTH;
	}

	@Override
	public int height() {
		int height = KEY * 2 + GAP;
		if (mouse.get()) {
			height += GAP + KEY;
		}
		if (jump.get()) {
			height += GAP + BAR_HEIGHT;
		}
		return height;
	}

	@Override
	protected void draw(GuiGraphicsExtractor graphics, Font font) {
		Options options = Minecraft.getInstance().options;
		int step = KEY + GAP;
		key(graphics, font, step, 0, KEY, KEY, forward, forwardWidth, options.keyUp.isDown());
		key(graphics, font, 0, step, KEY, KEY, left, leftWidth, options.keyLeft.isDown());
		key(graphics, font, step, step, KEY, KEY, back, backWidth, options.keyDown.isDown());
		key(graphics, font, step * 2, step, KEY, KEY, right, rightWidth, options.keyRight.isDown());

		int y = step * 2;
		if (mouse.get()) {
			int half = (WIDTH - GAP) / 2;
			key(graphics, font, 0, y, half, KEY, "LMB", lmbWidth, options.keyAttack.isDown());
			key(graphics, font, half + GAP, y, WIDTH - half - GAP, KEY, "RMB", rmbWidth, options.keyUse.isDown());
			y += step;
		}
		if (jump.get()) {
			boolean down = options.keyJump.isDown();
			graphics.fill(0, y, WIDTH, y + BAR_HEIGHT, down ? pressedColor.get() : IDLE);
			int line = down ? Theme.ON_ACCENT : textColor.get();
			graphics.fill(WIDTH / 2 - 10, y + BAR_HEIGHT / 2 - 1, WIDTH / 2 + 10, y + BAR_HEIGHT / 2, line);
		}
	}

	private void key(GuiGraphicsExtractor graphics, Font font, int x, int y, int width, int height, String label, int labelWidth, boolean down) {
		graphics.fill(x, y, x + width, y + height, down ? pressedColor.get() : IDLE);
		int color = down ? Theme.ON_ACCENT : textColor.get();
		graphics.text(font, label, x + (width - labelWidth) / 2 + 1, y + (height - font.lineHeight) / 2 + 1, color, false);
	}
}
