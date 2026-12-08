package dev.glintclient.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.glintclient.cosmetics.GlintCapes;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.layers.CapeLayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * When a player's Glint cape is to move like cloth, draw the cloth in place of the
 * game's stiff cape model. Everything else about the layer (whether a cape shows at
 * all, the chestplate offset, the texture) is the game's own.
 */
@Mixin(CapeLayer.class)
abstract class CapeLayerMixin {
	@Redirect(
			method = "submit(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;ILnet/minecraft/client/renderer/entity/state/AvatarRenderState;FF)V",
			at = @At(
					value = "INVOKE",
					target = "Lnet/minecraft/client/renderer/SubmitNodeCollector;submitModel(Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/rendertype/RenderType;III)V"))
	private void glintclient$submitCloth(SubmitNodeCollector collector, Model<?> model, Object state, PoseStack poseStack,
			RenderType renderType, int light, int overlay, int outlineColor) {
		GlintCapes capes = GlintCapes.get();
		if (capes != null && state instanceof AvatarRenderState avatar && capes.submitCloth(collector, avatar, poseStack, renderType, light)) {
			return;
		}
		collector.submitModel(cast(model), state, poseStack, renderType, light, overlay, outlineColor);
	}

	@SuppressWarnings("unchecked")
	private static Model<Object> cast(Model<?> model) {
		return (Model<Object>) model;
	}
}
