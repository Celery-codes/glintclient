package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.glintclient.features.EnchantGlint;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.client.renderer.item.CuboidItemModelWrapper;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.item.SpecialModelWrapper;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Where the game decides whether an item drawn from its model glints, with the stack in
 * hand: the enchant glint can take the glint off a kind of item, and the layer the item
 * is drawn in is told which kind it is.
 */
@Mixin({CuboidItemModelWrapper.class, SpecialModelWrapper.class})
abstract class ItemModelWrapperMixin {
	@WrapOperation(method = "update", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;hasFoil()Z"))
	private boolean glintclient$foil(ItemStack stack, Operation<Boolean> original, @Local(argsOnly = true) ItemDisplayContext context) {
		return EnchantGlint.foil(stack, original.call(stack), context == ItemDisplayContext.GUI);
	}

	@WrapOperation(
			method = "update",
			at = @At(
					value = "INVOKE",
					target = "Lnet/minecraft/client/renderer/item/ItemStackRenderState$LayerRenderState;setFoilType(Lnet/minecraft/client/renderer/item/ItemStackRenderState$FoilType;)V"))
	private void glintclient$kind(ItemStackRenderState.LayerRenderState layer, ItemStackRenderState.FoilType type, Operation<Void> original) {
		((EnchantGlint.Carrier) layer).glintclient$glintKind(EnchantGlint.pending());
		original.call(layer, type);
	}
}
