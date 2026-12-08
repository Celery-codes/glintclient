package dev.glintclient.mixin;

import dev.glintclient.features.MotionBlur;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Motion blur: the world's projection for the frame. Freecam and zoom: no hand, no bobbing. */
@Mixin(GameRenderer.class)
abstract class GameRendererMixin {
	/** Freecam: the camera is not at the player's eyes, so their hand is not drawn in front of it. */
	@Inject(method = "renderItemInHand", at = @At("HEAD"), cancellable = true)
	private void glintclient$noHand(CallbackInfo ci) {
		dev.glintclient.features.Zoom zoom = dev.glintclient.features.Zoom.get();
		if (dev.glintclient.features.Freecam.flying() || zoom != null && zoom.hidesHand()) {
			ci.cancel();
		}
	}

	/** Zoom: no view bobbing while zoomed, where it is magnified along with everything else. */
	@Inject(method = "bobView", at = @At("HEAD"), cancellable = true)
	private void glintclient$noBob(CallbackInfo ci) {
		dev.glintclient.features.Zoom zoom = dev.glintclient.features.Zoom.get();
		if (zoom != null && zoom.stopsBobbing()) {
			ci.cancel();
		}
	}

	/**
	 * Motion blur: the projection the world is drawn with this frame, as the game hands it
	 * to its shaders. Unlike the camera's own, it has the view bobbing and the hurt tilt in it.
	 */
	@ModifyArg(method = "renderLevel", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/ProjectionMatrixBuffer;getBuffer(Lorg/joml/Matrix4f;)Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;"))
	private Matrix4f glintclient$motionBlurProjection(Matrix4f projection) {
		MotionBlur blur = MotionBlur.get();
		if (blur != null) {
			blur.worldProjection(projection);
		}
		return projection;
	}
}
