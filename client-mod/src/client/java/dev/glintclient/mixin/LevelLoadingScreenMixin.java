package dev.glintclient.mixin;

import dev.glintclient.ui.title.GlintLoading;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.GenericMessageScreen;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Glint's backdrop behind the two loading screens that draw a background of their own:
 * loading a world, and a bare message such as "Saving world".
 */
@Mixin({LevelLoadingScreen.class, GenericMessageScreen.class})
public abstract class LevelLoadingScreenMixin {
	@Inject(method = "extractBackground", at = @At("HEAD"), cancellable = true)
	private void glint$loadingBackdrop(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
		if (GlintLoading.backdrop(graphics, mouseX, mouseY)) {
			ci.cancel();
		}
	}
}
