package dev.glintclient.mixin;

import dev.glintclient.ui.title.ScreenSkin;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Glint's background behind the pause menu, which has a background method of its own. */
@Mixin(PauseScreen.class)
public abstract class PauseScreenMixin {
	@Inject(method = "extractBackground", at = @At("HEAD"), cancellable = true)
	private void glint$background(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
		if (ScreenSkin.background((Screen) (Object) this, graphics)) {
			ci.cancel();
		}
	}
}
