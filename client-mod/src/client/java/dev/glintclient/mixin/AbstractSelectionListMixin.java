package dev.glintclient.mixin;

import dev.glintclient.ui.title.ScreenSkin;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSelectionList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The lists on the screens Glint restyles: no dark band or ruled lines of the game's
 * (they sit on Glint's panel), and a rounded highlight on the chosen row.
 */
@Mixin(AbstractSelectionList.class)
public abstract class AbstractSelectionListMixin {
	@Inject(method = "extractListBackground", at = @At("HEAD"), cancellable = true)
	private void glint$noBand(GuiGraphicsExtractor graphics, CallbackInfo ci) {
		if (ScreenSkin.plainLists()) {
			ci.cancel();
		}
	}

	@Inject(method = "extractListSeparators", at = @At("HEAD"), cancellable = true)
	private void glint$noLines(GuiGraphicsExtractor graphics, CallbackInfo ci) {
		if (ScreenSkin.plainLists()) {
			ci.cancel();
		}
	}

	@Inject(method = "extractSelection", at = @At("HEAD"), cancellable = true)
	private void glint$highlight(GuiGraphicsExtractor graphics, @org.spongepowered.asm.mixin.injection.Coerce net.minecraft.client.gui.layouts.LayoutElement entry, int outlineColor, CallbackInfo ci) {
		if (ScreenSkin.selection(graphics, entry.getX(), entry.getY(), entry.getWidth(), entry.getHeight(), outlineColor == -1)) {
			ci.cancel();
		}
	}
}
