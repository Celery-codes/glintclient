package dev.glintclient.mixin;

import dev.glintclient.ui.title.GlintTitle;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hands the title screen's drawing to Glint ({@link GlintTitle}). The screen itself,
 * its buttons and everything else about it stay the game's.
 */
@Mixin(TitleScreen.class)
public abstract class TitleScreenMixin {
	/** The screen is rebuilding its buttons (first shown, resized, come back to): start the arrangement again. */
	@Inject(method = "init", at = @At("HEAD"))
	private void glint$rebuilt(CallbackInfo ci) {
		GlintTitle.forget();
	}

	@Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true)
	private void glint$draw(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
		if (GlintTitle.draw((Screen) (Object) this, graphics, mouseX, mouseY, partialTick)) {
			ci.cancel();
		}
	}
}
