package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.glintclient.features.EnchantGlint;
import net.minecraft.client.renderer.feature.ItemFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Where the quads of an item get their glint render type: the one in the look of that kind of item. */
@Mixin(ItemFeatureRenderer.class)
abstract class ItemFeatureRendererMixin {
	@WrapOperation(
			method = "prepareMainSubmit",
			at = {
					@At(value = "INVOKE", target = "Lnet/minecraft/client/resources/model/geometry/BakedQuad$MaterialInfo;itemGlintRenderType()Lnet/minecraft/client/renderer/rendertype/RenderType;"),
					@At(value = "INVOKE", target = "Lnet/minecraft/client/resources/model/geometry/BakedQuad$MaterialInfo;itemGlintSpecialRenderType()Lnet/minecraft/client/renderer/rendertype/RenderType;")})
	private RenderType glintclient$restyle(BakedQuad.MaterialInfo material, Operation<RenderType> original, @Local(argsOnly = true) ItemFeatureRenderer.Submit submit) {
		return EnchantGlint.restyle(original.call(material), ((EnchantGlint.Carrier) (Object) submit).glintclient$glintKind());
	}
}
