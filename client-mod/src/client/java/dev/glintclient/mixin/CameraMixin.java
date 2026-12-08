package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.glintclient.features.Freecam;
import dev.glintclient.features.Zoom;
import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Freecam: once the game has put the camera at the player, it is moved to where the
 * free camera is. Marking it as detached is what makes the game draw the player.
 * Zoom: the world's field of view is divided by the zoom; the hand's is a separate one.
 */
@Mixin(Camera.class)
abstract class CameraMixin {
	@Shadow
	private boolean detached;

	@Shadow
	protected abstract void setRotation(float yRot, float xRot);

	@Shadow
	protected abstract void setPosition(double x, double y, double z);

	/** Called once a frame, which is also what moves the zoom's glide along. */
	@ModifyReturnValue(method = "calculateFov", at = @At("RETURN"))
	private float glintclient$zoom(float fov) {
		Zoom zoom = Zoom.get();
		if (zoom == null) {
			return fov;
		}
		float by = zoom.frame(net.minecraft.client.Minecraft.getInstance());
		return by > 1f ? fov / by : fov;
	}

	@Inject(method = "alignWithEntity", at = @At("TAIL"))
	private void glintclient$freecam(float partialTicks, CallbackInfo ci) {
		if (!Freecam.flying()) {
			return;
		}
		Freecam freecam = Freecam.get();
		setRotation(freecam.yaw(), freecam.pitch());
		setPosition(freecam.cameraX(partialTicks), freecam.cameraY(partialTicks), freecam.cameraZ(partialTicks));
		detached = freecam.showsPlayer();
	}
}
