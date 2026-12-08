package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.glintclient.perf.Tweaks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.client.renderer.state.level.WeatherRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockAndLightGetter;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Performance tweak for rain and snow. Every frame the game asks, for each of several
 * hundred columns around the camera, how high the ground is, whether rain or snow falls
 * there and how bright it is. None of that changes within a game tick while the camera
 * stays in one block, so the answers are kept ({@link Tweaks.Rain}) and only the falling
 * itself is worked out each frame.
 */
@Mixin(WeatherEffectRenderer.class)
abstract class WeatherEffectRendererMixin {
	@Inject(method = "extractRenderState", at = @At("HEAD"))
	private void glintclient$begin(ClientLevel level, float partialTicks, Vec3 cameraPos, WeatherRenderState renderState, CallbackInfo ci) {
		Tweaks.Rain.begin(level, Mth.floor(cameraPos.x), Mth.floor(cameraPos.y), Mth.floor(cameraPos.z),
				Minecraft.getInstance().options.weatherRadius().get());
	}

	@WrapOperation(
			method = "extractRenderState",
			at = @At(
					value = "INVOKE",
					target = "Lnet/minecraft/client/multiplayer/ClientLevel;getHeight(Lnet/minecraft/world/level/levelgen/Heightmap$Types;II)I"))
	private int glintclient$height(ClientLevel level, Heightmap.Types type, int x, int z, Operation<Integer> original) {
		int column = Tweaks.Rain.column(x, z);
		if (column < 0) {
			return original.call(level, type, x, z);
		}
		if (!Tweaks.Rain.hasHeight(column)) {
			Tweaks.Rain.height(column, original.call(level, type, x, z));
		}
		return Tweaks.Rain.height(column);
	}

	@WrapOperation(
			method = "extractRenderState",
			at = @At(
					value = "INVOKE",
					target = "Lnet/minecraft/client/multiplayer/ClientLevel;getPrecipitationAt(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/biome/Biome$Precipitation;"))
	private Biome.Precipitation glintclient$falls(ClientLevel level, BlockPos pos, Operation<Biome.Precipitation> original) {
		int column = Tweaks.Rain.column(pos);
		if (column < 0) {
			return original.call(level, pos);
		}
		if (!Tweaks.Rain.hasFalls(column)) {
			Tweaks.Rain.falls(column, original.call(level, pos));
		}
		return (Biome.Precipitation) Tweaks.Rain.falls(column);
	}

	@WrapOperation(
			method = "extractRenderState",
			at = @At(
					value = "INVOKE",
					target = "Lnet/minecraft/util/LightCoordsUtil;getLightCoords(Lnet/minecraft/world/level/BlockAndLightGetter;Lnet/minecraft/core/BlockPos;)I"))
	private int glintclient$light(BlockAndLightGetter level, BlockPos pos, Operation<Integer> original) {
		int column = Tweaks.Rain.column(pos);
		if (column < 0) {
			return original.call(level, pos);
		}
		if (!Tweaks.Rain.hasLight(column)) {
			Tweaks.Rain.light(column, original.call(level, pos));
		}
		return Tweaks.Rain.light(column);
	}
}
