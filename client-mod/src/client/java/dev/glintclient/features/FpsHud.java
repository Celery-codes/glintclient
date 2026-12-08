package dev.glintclient.features;

import dev.glintclient.config.BoolSetting;
import dev.glintclient.feature.Category;
import dev.glintclient.hud.HudPosition;
import dev.glintclient.hud.HudPosition.AnchorX;
import dev.glintclient.hud.HudPosition.AnchorY;
import dev.glintclient.hud.TextHudElement;
import dev.glintclient.ui.Icon;
import net.minecraft.client.Minecraft;

public final class FpsHud extends TextHudElement {
	{
		group("Display");
	}

	private final BoolSetting label = setting(new BoolSetting(
			"label", "Show label", "Show \"FPS\" after the number.", true));

	private int lastFps = -1;
	private boolean lastLabel;
	private String text = "";

	public FpsHud() {
		super("fps", "FPS", "Shows your frame rate.", Category.HUD, true,
				new HudPosition(AnchorX.LEFT, AnchorY.TOP, 4, 4, 1f), 1);
		setLineCount(1);
	}

	@Override
	public Icon icon() {
		return Icon.FPS;
	}

	@Override
	protected void update(Minecraft minecraft) {
		int fps = minecraft.getFps();
		boolean showLabel = label.get();
		// The game recomputes FPS once a second, so this builds a string about that often.
		if (fps != lastFps || showLabel != lastLabel) {
			lastFps = fps;
			lastLabel = showLabel;
			text = showLabel ? fps + " FPS" : Integer.toString(fps);
		}
		setLine(0, text);
	}
}
