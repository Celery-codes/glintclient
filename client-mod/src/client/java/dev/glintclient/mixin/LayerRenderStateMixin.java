package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.glintclient.features.EnchantGlint;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/**
 * A layer of an item being drawn remembers which kind of item it is for, and says so
 * while it submits itself, which is when its glint is chosen or its quads are queued.
 */
@Mixin(ItemStackRenderState.LayerRenderState.class)
abstract class LayerRenderStateMixin implements EnchantGlint.Carrier {
	@Shadow
	private ItemStackRenderState.FoilType foilType;

	@Unique
	private int glintclient$kind = EnchantGlint.UNKNOWN;

	@Override
	public int glintclient$glintKind() {
		return glintclient$kind;
	}

	@Override
	public void glintclient$glintKind(int kind) {
		glintclient$kind = kind;
	}

	@WrapMethod(method = "submit")
	private void glintclient$submitting(PoseStack pose, SubmitNodeCollector collector, int light, int overlay, int outline, Operation<Void> original) {
		if (foilType == ItemStackRenderState.FoilType.NONE) {
			original.call(pose, collector, light, overlay, outline);
			return;
		}
		int before = EnchantGlint.enter(glintclient$kind);
		try {
			original.call(pose, collector, light, overlay, outline);
		} finally {
			EnchantGlint.leave(before);
		}
	}
}
