package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import dev.glintclient.features.EnchantGlint;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;

/** The drawing of an inventory screen's items, for the enchant glint. */
@Mixin(AbstractContainerScreen.class)
abstract class AbstractContainerScreenMixin {
	/**
	 * While this screen draws its slots and the item on the cursor, those are items in an
	 * inventory: the enchant glint can leave them plain. These two and not the screen's
	 * whole drawing, which screens with a recipe book do their own way.
	 */
	@WrapMethod(method = {"extractSlots", "extractCarriedItem"})
	private void glintclient$inInventory(GuiGraphicsExtractor graphics, Operation<Void> original) {
		boolean before = EnchantGlint.inventory(true);
		try {
			original.call(graphics);
		} finally {
			EnchantGlint.inventory(before);
		}
	}
}
