package dev.glintclient.mixin;

import dev.glintclient.features.Fullbright;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightmapRenderStateExtractor;
import net.minecraft.client.renderer.state.LightmapRenderState;
import net.minecraft.world.effect.MobEffects;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Fullbright: what the game worked out for its light texture is changed before the
 * texture is drawn. The game works it out once a tick; a change to fullbright asks for
 * it straight away, so the menu shows the difference even while the game is paused.
 */
@Mixin(LightmapRenderStateExtractor.class)
abstract class LightmapRenderStateExtractorMixin {
	@Shadow
	private boolean needsUpdate;

	@Shadow
	@Final
	private Minecraft minecraft;

	@Inject(method = "extract", at = @At("HEAD"))
	private void glintclient$redraw(LightmapRenderState state, float partialTicks, CallbackInfo ci) {
		Fullbright fullbright = Fullbright.get();
		if (fullbright != null && fullbright.takeDirty()) {
			needsUpdate = true;
		}
	}

	@Inject(method = "extract", at = @At("TAIL"))
	private void glintclient$fullbright(LightmapRenderState state, float partialTicks, CallbackInfo ci) {
		Fullbright fullbright = Fullbright.get();
		if (fullbright == null || !state.needsUpdate || minecraft.player == null || minecraft.level == null) {
			return;
		}
		float darkness = minecraft.player.getEffectBlendFactor(MobEffects.DARKNESS, partialTicks)
				* minecraft.options.darknessEffectScale().get().floatValue();
		fullbright.apply(state, darkness);
	}
}
