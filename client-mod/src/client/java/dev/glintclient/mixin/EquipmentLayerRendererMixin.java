package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.glintclient.features.EnchantGlint;
import net.minecraft.client.renderer.entity.layers.EquipmentLayerRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Worn equipment glints as armor does, or not at all if armor is set to have no glint. */
@Mixin(EquipmentLayerRenderer.class)
abstract class EquipmentLayerRendererMixin {
	private static final String RENDER = "renderLayers(Lnet/minecraft/client/resources/model/EquipmentClientInfo$LayerType;Lnet/minecraft/resources/ResourceKey;Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lnet/minecraft/world/item/ItemStack;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;ILnet/minecraft/resources/Identifier;II)V";

	@WrapOperation(method = RENDER, at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;hasFoil()Z"))
	private boolean glintclient$foil(ItemStack stack, Operation<Boolean> original) {
		return EnchantGlint.wornFoil(original.call(stack));
	}

	@WrapOperation(
			method = RENDER,
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/rendertype/RenderTypes;armorCutoutNoCullGlint(Lnet/minecraft/resources/Identifier;)Lnet/minecraft/client/renderer/rendertype/RenderType;"))
	private RenderType glintclient$armor(Identifier texture, Operation<RenderType> original) {
		int before = EnchantGlint.enter(EnchantGlint.Kind.ARMOR.ordinal());
		try {
			return original.call(texture);
		} finally {
			EnchantGlint.leave(before);
		}
	}

	@WrapOperation(
			method = RENDER,
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/rendertype/RenderTypes;trimmedArmorGlint()Lnet/minecraft/client/renderer/rendertype/RenderType;"))
	private RenderType glintclient$trim(Operation<RenderType> original) {
		int before = EnchantGlint.enter(EnchantGlint.Kind.ARMOR.ordinal());
		try {
			return original.call();
		} finally {
			EnchantGlint.leave(before);
		}
	}
}
