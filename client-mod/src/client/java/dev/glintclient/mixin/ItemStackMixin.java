package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.glintclient.features.MapPreviews;
import net.minecraft.world.inventory.tooltip.TooltipComponent;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Optional;

/** A filled map's tooltip gets a picture of the map, where the game has no picture of its own for the item. */
@Mixin(ItemStack.class)
abstract class ItemStackMixin {
	@ModifyReturnValue(method = "getTooltipImage", at = @At("RETURN"))
	private Optional<TooltipComponent> glintclient$mapPreview(Optional<TooltipComponent> original) {
		MapPreviews previews = MapPreviews.get();
		if (previews == null || original.isPresent()) {
			return original;
		}
		return previews.tooltipFor((ItemStack) (Object) this);
	}
}
