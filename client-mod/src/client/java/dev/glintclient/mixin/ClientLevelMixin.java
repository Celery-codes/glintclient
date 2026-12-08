package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.glintclient.features.Particles;
import dev.glintclient.features.Weather;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The client side of the weather feature (what falls where, rain sounds and splashes)
 * and of the particles feature (no particles from breaking blocks).
 */
@Mixin(ClientLevel.class)
abstract class ClientLevelMixin {
	// Asked for every column of rain or snow in view, every frame.
	@ModifyReturnValue(method = "getPrecipitationAt", at = @At("RETURN"))
	private Biome.Precipitation glintclient$precipitation(Biome.Precipitation game) {
		Weather weather = Weather.get();
		return weather != null ? weather.precipitation(game) : game;
	}

	@Inject(method = "tickWeatherEffects", at = @At("HEAD"))
	private void glintclient$beginEffects(CallbackInfo ci) {
		Weather weather = Weather.get();
		if (weather != null) {
			weather.effects(true);
		}
	}

	@Inject(method = "tickWeatherEffects", at = @At("RETURN"))
	private void glintclient$endEffects(CallbackInfo ci) {
		Weather weather = Weather.get();
		if (weather != null) {
			weather.effects(false);
		}
	}

	@WrapOperation(
			method = "tickWeatherEffects",
			at = @At(
					value = "INVOKE",
					target = "Lnet/minecraft/client/multiplayer/ClientLevel;playLocalSound(Lnet/minecraft/core/BlockPos;Lnet/minecraft/sounds/SoundEvent;Lnet/minecraft/sounds/SoundSource;FFZ)V"))
	private void glintclient$rainSound(ClientLevel level, BlockPos pos, SoundEvent sound, SoundSource source, float volume, float pitch,
			boolean delayed, Operation<Void> original) {
		Weather weather = Weather.get();
		if (weather == null || !weather.silent()) {
			original.call(level, pos, sound, source, volume, pitch, delayed);
		}
	}

	@WrapOperation(
			method = "tickWeatherEffects",
			at = @At(
					value = "INVOKE",
					target = "Lnet/minecraft/client/multiplayer/ClientLevel;addParticle(Lnet/minecraft/core/particles/ParticleOptions;DDDDDD)V"))
	private void glintclient$rainSplash(ClientLevel level, ParticleOptions options, double x, double y, double z, double xd, double yd,
			double zd, Operation<Void> original) {
		Weather weather = Weather.get();
		if (weather == null || !weather.hidesSplashes()) {
			original.call(level, options, x, y, z, xd, yd, zd);
		}
	}

	@Inject(method = "addDestroyBlockEffect", at = @At("HEAD"), cancellable = true)
	private void glintclient$noDestroyParticles(BlockPos pos, BlockState state, CallbackInfo ci) {
		Particles particles = Particles.get();
		if (particles != null && particles.hidesBlockBreaking()) {
			ci.cancel();
		}
	}

	@Inject(method = "addBreakingBlockEffects", at = @At("HEAD"), cancellable = true)
	private void glintclient$noBreakingParticles(BlockPos pos, Direction direction, boolean flag, CallbackInfo ci) {
		Particles particles = Particles.get();
		if (particles != null && particles.hidesBlockBreaking()) {
			ci.cancel();
		}
	}
}
