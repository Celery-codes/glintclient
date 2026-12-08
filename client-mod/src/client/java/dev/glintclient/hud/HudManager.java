package dev.glintclient.hud;

import dev.glintclient.feature.FeatureRegistry;
import dev.glintclient.ui.MenuScreen;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.List;

/** Draws every enabled HUD element each frame. */
public final class HudManager {
	private final FeatureRegistry registry;

	public HudManager(FeatureRegistry registry) {
		this.registry = registry;
	}

	/**
	 * A left click at a point in GUI pixels while chat or an inventory is open. Returns
	 * true if a HUD element took it.
	 */
	public boolean click(double mouseX, double mouseY) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.player == null || minecraft.gui.hud.isHidden()) {
			return false;
		}
		int width = minecraft.getWindow().getGuiScaledWidth();
		int height = minecraft.getWindow().getGuiScaledHeight();
		List<HudElement> elements = registry.hudElements();
		// The last drawn is on top, so it gets the click first.
		for (int i = elements.size() - 1; i >= 0; i--) {
			HudElement element = elements.get(i);
			if (element.isEnabled() && element.covers(mouseX, mouseY, width, height) && element.click(minecraft)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Whether HUD elements should show sample content even in a world: the HUD editor or
	 * the first-time setup is showing them off, and an empty one would be nothing to look at.
	 */
	public static boolean showingOff(Minecraft minecraft) {
		net.minecraft.client.gui.screens.Screen screen = minecraft.gui.screen();
		return screen instanceof MenuScreen menu && menu.editingHud() || screen instanceof dev.glintclient.ui.SetupScreen;
	}

	public void extract(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
		Minecraft minecraft = Minecraft.getInstance();
		// F1 hides the HUD. The editor draws the elements itself, with handles.
		if (minecraft.gui.hud.isHidden() || (minecraft.gui.screen() instanceof MenuScreen menu && menu.editingHud())) {
			return;
		}
		List<HudElement> elements = registry.hudElements();
		// Indexed loop: a for-each would allocate an iterator every frame.
		for (int i = 0; i < elements.size(); i++) {
			HudElement element = elements.get(i);
			if (element.isEnabled()) {
				element.extract(graphics, minecraft);
			}
		}
	}
}
