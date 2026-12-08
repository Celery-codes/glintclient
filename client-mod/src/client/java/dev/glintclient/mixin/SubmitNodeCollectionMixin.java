package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.glintclient.features.Nametags;
import net.minecraft.client.renderer.SubmitNodeCollection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * The look of a name tag, changed where the game builds it: its size, the color of the
 * plate behind it, how see-through it is, and whether the text has a shadow.
 */
@Mixin(SubmitNodeCollection.class)
abstract class SubmitNodeCollectionMixin {
	private static final String SUBMIT = "submitNameTag";

	@WrapOperation(method = SUBMIT, at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;scale(FFF)V"))
	private void glintclient$scale(PoseStack pose, float x, float y, float z, Operation<Void> original) {
		Nametags nametags = Nametags.get();
		float scale = nametags == null ? 1f : nametags.scale();
		original.call(pose, x * scale, y * scale, z * scale);
	}

	@WrapOperation(method = SUBMIT, at = @At(value = "INVOKE", target = "Lnet/minecraft/util/ARGB;color(FI)I", ordinal = 0))
	private int glintclient$background(float alpha, int color, Operation<Integer> original) {
		int vanilla = original.call(alpha, color);
		Nametags nametags = Nametags.get();
		return nametags == null ? vanilla : nametags.background(vanilla);
	}

	@WrapOperation(method = SUBMIT, at = @At(value = "INVOKE", target = "Lnet/minecraft/util/ARGB;color(FI)I", ordinal = 1))
	private int glintclient$text(float alpha, int color, Operation<Integer> original) {
		int vanilla = original.call(alpha, color);
		Nametags nametags = Nametags.get();
		return nametags == null ? vanilla : nametags.text(vanilla);
	}

	/** The quads of an item being queued are of the kind of item that is submitting itself right now; the enchant glint reads it back when they are drawn. */
	@com.llamalad7.mixinextras.injector.ModifyExpressionValue(
			method = "submitItem",
			at = @At(value = "NEW", target = "net/minecraft/client/renderer/feature/ItemFeatureRenderer$Submit"))
	private net.minecraft.client.renderer.feature.ItemFeatureRenderer.Submit glintclient$glintKind(net.minecraft.client.renderer.feature.ItemFeatureRenderer.Submit submit) {
		((dev.glintclient.features.EnchantGlint.Carrier) (Object) submit).glintclient$glintKind(dev.glintclient.features.EnchantGlint.current());
		return submit;
	}

	@ModifyArg(
			method = "nameTag",
			at = @At(
					value = "INVOKE",
					target = "Lnet/minecraft/client/renderer/feature/TextFeatureRenderer$Content$Text;<init>(FFLnet/minecraft/util/FormattedCharSequence;ZIII)V"),
			index = 3)
	private static boolean glintclient$shadow(boolean dropShadow) {
		Nametags nametags = Nametags.get();
		return nametags == null ? dropShadow : nametags.shadow(dropShadow);
	}
}
