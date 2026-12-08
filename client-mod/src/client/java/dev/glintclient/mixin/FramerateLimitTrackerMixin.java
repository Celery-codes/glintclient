package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.mojang.blaze3d.platform.FramerateLimitTracker;
import dev.glintclient.ui.MenuScreen;
import dev.glintclient.ui.title.CosmeticsScreen;
import dev.glintclient.ui.title.GlintTitle;
import dev.glintclient.ui.title.ScreenshotsScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The game holds itself to 60 frames a second on menus outside a world. Glint's screens
 * have things that follow the cursor and glide (the player's head, a scrolling page),
 * and at 60 on a faster display they visibly trail and stutter. While one of Glint's
 * screens is showing, the menu limit is lifted and the player's own frame rate setting
 * applies, as it does in a world.
 */
@Mixin(FramerateLimitTracker.class)
public abstract class FramerateLimitTrackerMixin {
	@ModifyReturnValue(method = "getThrottleReason", at = @At("RETURN"))
	private FramerateLimitTracker.FramerateThrottleReason glint$glintScreensRunFreely(FramerateLimitTracker.FramerateThrottleReason reason) {
		return reason == FramerateLimitTracker.FramerateThrottleReason.OUT_OF_LEVEL_MENU && glint$ownScreen()
				? FramerateLimitTracker.FramerateThrottleReason.NONE : reason;
	}

	private static boolean glint$ownScreen() {
		if (GlintTitle.shown()) {
			return true;
		}
		Screen screen = Minecraft.getInstance().gui.screen();
		return screen instanceof MenuScreen || screen instanceof dev.glintclient.ui.SetupScreen || screen instanceof CosmeticsScreen || screen instanceof ScreenshotsScreen
				|| dev.glintclient.ui.title.ScreenSkin.kind(screen) != null;
	}
}
