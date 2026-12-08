package dev.glintclient.hud;

import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ColorSetting;
import dev.glintclient.feature.Category;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * A HUD element made of one or more lines of text on an optional backdrop.
 *
 * <p>Subclasses call {@link #setLine} from {@link #update}. Passing the same
 * {@code String} object as last frame costs one comparison, so they should keep the
 * string they built and only make a new one when its value changes.
 */
public abstract class TextHudElement extends HudElement {
	protected static final int PADDING = 3;
	protected static final int LINE_GAP = 1;
	protected static final int BACKDROP = 0x90000000;

	{
		group("Appearance");
	}

	public final BoolSetting background = setting(new BoolSetting(
			"background", "Background", "Draw a dark backdrop behind the text.", true));
	public final ColorSetting textColor = setting(new ColorSetting(
			"text_color", "Text color", "", 0xFFFFFFFF));
	public final BoolSetting textShadow = setting(new BoolSetting(
			"text_shadow", "Text shadow", "", false));

	private final String[] lines;
	private final int[] widths;
	private int lineCount;
	private int contentWidth;

	protected TextHudElement(String id, String name, String description, Category category, boolean enabledByDefault, HudPosition defaultPosition, int maxLines) {
		super(id, name, description, category, enabledByDefault, defaultPosition);
		this.lines = new String[maxLines];
		this.widths = new int[maxLines];
	}

	protected final void setLineCount(int count) {
		if (count != lineCount) {
			lineCount = count;
			measure();
		}
	}

	protected final void setLine(int index, String text) {
		// Identity check on purpose: it is free, and callers reuse the same String
		// until the value changes.
		if (lines[index] != text) {
			lines[index] = text;
			widths[index] = Minecraft.getInstance().font.width(text);
			measure();
		}
	}

	private void measure() {
		int widest = 0;
		for (int i = 0; i < lineCount; i++) {
			widest = Math.max(widest, widths[i]);
		}
		contentWidth = widest;
	}

	@Override
	public int width() {
		return contentWidth + PADDING * 2;
	}

	@Override
	public int height() {
		int lineHeight = Minecraft.getInstance().font.lineHeight;
		return lineCount * lineHeight + Math.max(0, lineCount - 1) * LINE_GAP + PADDING * 2 - 1;
	}

	@Override
	protected void draw(GuiGraphicsExtractor graphics, Font font) {
		if (background.get()) {
			graphics.fill(0, 0, width(), height(), BACKDROP);
		}
		int color = textColor.get();
		boolean shadow = textShadow.get();
		int y = PADDING;
		for (int i = 0; i < lineCount; i++) {
			if (lines[i] != null) {
				graphics.text(font, lines[i], PADDING, y, color, shadow);
			}
			y += font.lineHeight + LINE_GAP;
		}
	}
}
