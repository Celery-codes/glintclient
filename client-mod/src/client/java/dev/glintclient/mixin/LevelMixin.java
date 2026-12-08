package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.glintclient.features.Weather;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The weather feature: what the client level answers when asked how much it is raining
 * or thundering. The two questions the game asks to decide things that matter, "is it
 * raining" and "is it thundering", are still answered from the real weather. Server
 * levels (in single player they are in the same game) are never touched.
 */
@Mixin(Level.class)
abstract class LevelMixin {
	@Shadow
	public abstract boolean isClientSide();

	@Shadow
	public abstract boolean canHaveWeather();

	// Changes the answer on its way out instead of stepping in at the start: stepping in
	// makes a small object every time the game asks, and it asks many times a frame
	// whether or not the feature is on.
	@ModifyReturnValue(method = "getRainLevel", at = @At("RETURN"))
	private float glintclient$rain(float game) {
		Weather weather;
		if (isClientSide() && (weather = Weather.get()) != null) {
			float level = weather.rain();
			if (level >= 0f && canHaveWeather()) {
				return level;
			}
		}
		return game;
	}

	@ModifyReturnValue(method = "getThunderLevel", at = @At("RETURN"))
	private float glintclient$thunder(float game) {
		Weather weather;
		if (isClientSide() && (weather = Weather.get()) != null) {
			float level = weather.thunder();
			if (level >= 0f && canHaveWeather()) {
				return level;
			}
		}
		return game;
	}

	@WrapOperation(method = "isRaining", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getRainLevel(F)F"))
	private float glintclient$realRain(Level level, float partialTick, Operation<Float> original) {
		return glintclient$real(level, partialTick, original);
	}

	@WrapOperation(method = "isThundering", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getThunderLevel(F)F"))
	private float glintclient$realThunder(Level level, float partialTick, Operation<Float> original) {
		return glintclient$real(level, partialTick, original);
	}

	@Unique
	private float glintclient$real(Level level, float partialTick, Operation<Float> original) {
		Weather weather = isClientSide() ? Weather.get() : null;
		if (weather == null) {
			return original.call(level, partialTick);
		}
		weather.beginReal();
		try {
			return original.call(level, partialTick);
		} finally {
			weather.endReal();
		}
	}
}
