package dev.glintclient.mixin;

import dev.glintclient.features.Freecam;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Freecam: the movement keys steer the camera, and the player is given none of them,
 * so they stand still and nothing about moving is sent.
 */
@Mixin(KeyboardInput.class)
abstract class KeyboardInputMixin extends ClientInput {
	@Inject(method = "tick", at = @At("TAIL"))
	private void glintclient$freecam(CallbackInfo ci) {
		if (!Freecam.flying()) {
			return;
		}
		Freecam.get().steer(moveVector.y, moveVector.x, keyPresses.jump(), keyPresses.shift(), keyPresses.sprint());
		keyPresses = Input.EMPTY;
		moveVector = Vec2.ZERO;
	}
}
