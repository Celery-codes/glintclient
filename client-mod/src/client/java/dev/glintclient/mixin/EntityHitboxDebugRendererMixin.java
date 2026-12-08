package dev.glintclient.mixin;

import dev.glintclient.features.Hitboxes;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.debug.EntityHitboxDebugRenderer;
import net.minecraft.util.debug.DebugValueAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** While Glint's hitboxes are on they are drawn by Glint, so the game's own are skipped. */
@Mixin(EntityHitboxDebugRenderer.class)
abstract class EntityHitboxDebugRendererMixin {
	@Inject(method = "emitGizmos", at = @At("HEAD"), cancellable = true)
	private void glintclient$replace(double cameraX, double cameraY, double cameraZ, DebugValueAccess values, Frustum frustum,
			float partialTick, CallbackInfo ci) {
		Hitboxes hitboxes = Hitboxes.get();
		if (hitboxes != null && hitboxes.replacesVanilla()) {
			ci.cancel();
		}
	}
}
