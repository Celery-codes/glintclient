package dev.glintclient.mixin;

import dev.glintclient.features.HurtTint;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Room in a living entity's render state for where its damage tint comes from. */
@Mixin(LivingEntityRenderState.class)
abstract class LivingEntityRenderStateMixin implements HurtTint {
	@Unique
	private int glintclient$overlay = -1;

	@Override
	public int glintclient$overlay() {
		return glintclient$overlay;
	}

	@Override
	public void glintclient$overlay(int packed) {
		glintclient$overlay = packed;
	}
}
