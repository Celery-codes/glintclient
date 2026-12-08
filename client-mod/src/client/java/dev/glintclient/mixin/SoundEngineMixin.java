package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.glintclient.features.SoundController;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Sound controller: a sound's own volume setting, multiplied in after the game has worked
 * out its volume from the sound and its category. In two places: as a sound starts (where
 * a volume of nothing means it isn't played at all), and wherever the volume of one
 * already playing is worked out again.
 */
@Mixin(SoundEngine.class)
abstract class SoundEngineMixin {
	@ModifyExpressionValue(
			method = "play",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/sounds/SoundEngine;calculateVolume(FLnet/minecraft/sounds/SoundSource;)F"))
	private float glintclient$startVolume(float volume, SoundInstance instance) {
		SoundController controller = SoundController.get();
		return controller == null ? volume : volume * controller.factor(instance.getIdentifier());
	}

	@ModifyReturnValue(
			method = "calculateVolume(Lnet/minecraft/client/resources/sounds/SoundInstance;)F",
			at = @At("RETURN"))
	private float glintclient$volume(float volume, SoundInstance instance) {
		SoundController controller = SoundController.get();
		return controller == null ? volume : volume * controller.factor(instance.getIdentifier());
	}
}
