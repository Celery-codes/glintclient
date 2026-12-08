package dev.glintclient.ui;

import dev.glintclient.GlintClient;
import dev.glintclient.theme.Theme;

/** Which of the menu's looks the player chose. */
public final class GlintLook {
	private GlintLook() {
	}

	public static Theme.Look current() {
		GlintClient glint = GlintClient.get();
		return glint == null ? Theme.Look.DARK : glint.settings().menuTheme.get();
	}
}
