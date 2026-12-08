package dev.glintclient.mixin;

import dev.glintclient.features.PotionHud;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.EffectsInInventory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Potion status: the effect list the game draws beside the inventory can be left out. */
@Mixin(EffectsInInventory.class)
abstract class EffectsInInventoryMixin {
	@Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true)
	private void glintclient$hide(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo ci) {
		PotionHud potions = PotionHud.get();
		if (potions != null && potions.hidesVanillaInventory()) {
			ci.cancel();
		}
	}
}
