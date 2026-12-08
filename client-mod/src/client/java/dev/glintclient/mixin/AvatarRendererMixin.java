package dev.glintclient.mixin;

import dev.glintclient.cosmetics.GlintCapes;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.entity.Avatar;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * After the game has worked out how to draw a player, swap in their Glint cape. The
 * cape layer reads the texture from the render state, so nothing in the layer itself
 * needs changing.
 */
@Mixin(AvatarRenderer.class)
abstract class AvatarRendererMixin {
	@Inject(
			method = "extractRenderState(Lnet/minecraft/world/entity/Avatar;Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;F)V",
			at = @At("TAIL"))
	private void glintclient$applyCape(Avatar entity, AvatarRenderState state, float partialTick, CallbackInfo ci) {
		// The player's own skin, if they changed it since the game started; before the cape, which builds on it.
		dev.glintclient.cosmetics.Skins.apply(entity, state);
		GlintCapes capes = GlintCapes.get();
		if (capes != null) {
			capes.apply(entity, state);
		}
	}
}
