package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import dev.glintclient.features.EnchantGlint;
import dev.glintclient.features.MapPreviews;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Where the game draws the item in a slot: a filled map can be drawn as its picture
 * there. The count and anything else the game puts over the item still go on top. And
 * the drawing of an inventory screen's items, for the enchant glint.
 */
@Mixin(AbstractContainerScreen.class)
abstract class AbstractContainerScreenMixin {
	@WrapOperation(
			method = "extractSlot",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;item(Lnet/minecraft/world/item/ItemStack;III)V"))
	private void glintclient$mapInSlot(GuiGraphicsExtractor graphics, ItemStack stack, int x, int y, int seed, Operation<Void> original) {
		MapPreviews previews = MapPreviews.get();
		if (previews == null || !previews.drawSlot(graphics, stack, x, y, false)) {
			original.call(graphics, stack, x, y, seed);
		}
	}

	/**
	 * While this screen draws its slots and the item on the cursor, those are items in an
	 * inventory: the enchant glint can leave them plain. These two and not the screen's
	 * whole drawing, which screens with a recipe book do their own way.
	 */
	@WrapMethod(method = {"extractSlots", "extractCarriedItem"})
	private void glintclient$inInventory(GuiGraphicsExtractor graphics, int mouseX, int mouseY, Operation<Void> original) {
		boolean before = EnchantGlint.inventory(true);
		try {
			original.call(graphics, mouseX, mouseY);
		} finally {
			EnchantGlint.inventory(before);
		}
	}
}
