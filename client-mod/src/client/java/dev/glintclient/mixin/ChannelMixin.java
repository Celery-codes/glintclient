package dev.glintclient.mixin;

import com.mojang.blaze3d.audio.Channel;
import dev.glintclient.features.SoundController;
import org.lwjgl.openal.AL10;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Sound controller: a sound turned up past 100% needs the audio source's own ceiling
 * raised first, which otherwise holds every source to full volume. The first time, what
 * the audio system then reports is checked, so Glint knows whether it took it.
 */
@Mixin(Channel.class)
abstract class ChannelMixin {
	@Shadow
	@Final
	private int source;

	@Unique
	private static boolean glintclient$checked;

	@Inject(method = "setVolume", at = @At("HEAD"))
	private void glintclient$raiseCeiling(float volume, CallbackInfo ci) {
		if (volume > 1f) {
			AL10.alSourcef(source, AL10.AL_MAX_GAIN, volume);
		}
	}

	@Inject(method = "setVolume", at = @At("TAIL"))
	private void glintclient$check(float volume, CallbackInfo ci) {
		if (volume > 1f && !glintclient$checked) {
			glintclient$checked = true;
			boolean failed = AL10.alGetError() != AL10.AL_NO_ERROR;
			float now = AL10.alGetSourcef(source, AL10.AL_GAIN);
			SoundController.boostTaken(!failed && Math.abs(now - volume) < 0.001f);
		}
	}
}
