package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.glintclient.features.MapPreviews;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.inventory.SlotWidget;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Where the game draws the item in a slot: a filled map can be drawn as its picture
 * there. The count and anything else the game puts over the item still go on top.
 */
@Mixin(SlotWidget.class)
abstract class SlotWidgetMixin {
	@WrapOperation(
			method = "extractWidgetRenderState",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;item(Lnet/minecraft/world/item/ItemStack;III)V"))
	private void glintclient$mapInSlot(GuiGraphicsExtractor graphics, ItemStack stack, int x, int y, int seed, Operation<Void> original) {
		MapPreviews previews = MapPreviews.get();
		if (previews == null || !previews.drawSlot(graphics, stack, x, y, false)) {
			original.call(graphics, stack, x, y, seed);
		}
	}
}
