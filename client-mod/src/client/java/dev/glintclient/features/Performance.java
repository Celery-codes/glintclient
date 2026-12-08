package dev.glintclient.features;

import dev.glintclient.feature.Category;
import dev.glintclient.feature.Feature;
import dev.glintclient.ui.Icon;

/**
 * One switch for Glint's performance tweaks ({@code perf.Tweaks}). They have no settings:
 * each does the same work as the game, less often, and changes nothing that is drawn.
 * Which ones exist is decided by measuring; see the README for the numbers.
 */
public final class Performance extends Feature {
	public Performance() {
		super("performance", "Performance", "Small fixes that make the game faster. Nothing to set, nothing looks different.", Category.QOL, true);
	}

	@Override
	public Icon icon() {
		return Icon.FPS;
	}
}
