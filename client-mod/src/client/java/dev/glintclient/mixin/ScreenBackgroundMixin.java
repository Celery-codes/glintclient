package dev.glintclient.mixin;

import dev.glintclient.ui.title.GlintLoading;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.ProgressScreen;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Glint's backdrop behind the loading screens that use the game's ordinary background:
 * connecting to a server, and the plain progress screen. The two with a background of
 * their own have a mixin each.
 */
@Mixin(Screen.class)
public abstract class ScreenBackgroundMixin {
	@Inject(method = "extractBackground", at = @At("HEAD"), cancellable = true)
	private void glint$loadingBackdrop(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
		Object self = this;
		if ((self instanceof ConnectScreen || self instanceof ProgressScreen) && GlintLoading.backdrop(graphics, mouseX, mouseY)) {
			ci.cancel();
		}
	}

	/** Glint's background on the screens it restyles: the pause menu's is in a mixin of its own. */
	@Inject(method = "extractBackground", at = @At("HEAD"), cancellable = true)
	private void glint$skinBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
		if (dev.glintclient.ui.title.ScreenSkin.background((Screen) (Object) this, graphics)) {
			ci.cancel();
		}
	}

	/** Before a restyled screen draws its widgets: Glint's buttons stand in for the game's, and panels go behind the lists. */
	@Inject(method = "extractRenderState", at = @At("HEAD"))
	private void glint$skinWidgets(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
		dev.glintclient.ui.title.ScreenSkin.before((Screen) (Object) this, graphics, mouseX, mouseY);
	}

	@org.spongepowered.asm.mixin.Unique
	private boolean glint$inScope;

	/** While a restyled list screen is drawn or built, its text is in Glint's typeface. */
	@Inject(method = "extractRenderStateWithTooltipAndSubtitles", at = @At("HEAD"))
	private void glint$drawStarts(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
		glint$inScope = dev.glintclient.ui.title.ScreenSkin.enter((Screen) (Object) this);
	}

	@Inject(method = "extractRenderStateWithTooltipAndSubtitles", at = @At("RETURN"))
	private void glint$drawEnds(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, CallbackInfo ci) {
		if (glint$inScope) {
			glint$inScope = false;
			dev.glintclient.ui.title.ScreenSkin.leave();
		}
	}

	@org.spongepowered.asm.mixin.Unique
	private boolean glint$initScope;

	@Inject(method = "init(II)V", at = @At("HEAD"))
	private void glint$buildStarts(int width, int height, CallbackInfo ci) {
		glint$initScope = dev.glintclient.ui.title.ScreenSkin.enter((Screen) (Object) this);
	}

	@Inject(method = "init(II)V", at = @At("RETURN"))
	private void glint$buildEnds(int width, int height, CallbackInfo ci) {
		if (glint$initScope) {
			glint$initScope = false;
			dev.glintclient.ui.title.ScreenSkin.leave();
		}
	}
}
