package dev.glintclient.mixin;

import dev.glintclient.perf.Tweaks;
import net.minecraft.client.gui.font.FontManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * When the game rebuilds its fonts (resource packs reloaded, or a font option changed),
 * the letter shapes it made before are thrown away. The text tweak that keeps laid-out
 * letters is told, so it never hands out one of the old ones.
 */
@Mixin(FontManager.class)
abstract class FontManagerMixin {
	@Inject(method = {"apply", "updateOptions"}, at = @At("HEAD"))
	private void glintclient$fontsChanged(CallbackInfo ci) {
		Tweaks.TextOrder.fontsChanged();
	}
}
