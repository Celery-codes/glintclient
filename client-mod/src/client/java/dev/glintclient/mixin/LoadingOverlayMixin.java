package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import dev.glintclient.ui.title.GlintLoading;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.LoadingOverlay;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The screen shown while the game starts and while resources reload, drawn Glint's way
 * ({@link GlintLoading}). The game keeps deciding when it shows, how it fades and when
 * it is done; only the three things it draws are swapped: the background color, the
 * logo and the progress bar.
 */
@Mixin(LoadingOverlay.class)
public abstract class LoadingOverlayMixin {
	@Shadow
	private float currentProgress;

	/** The game draws its logo as two halves; Glint's mark is drawn once, in place of the first. */
	@Unique
	private boolean glint$firstHalfDrawn;

	@ModifyExpressionValue(method = "extractRenderState",
			at = @At(value = "INVOKE", target = "Ljava/util/function/IntSupplier;getAsInt()I"))
	private int glint$background(int original) {
		return GlintLoading.on() ? GlintLoading.background() : original;
	}

	@WrapOperation(method = "extractRenderState", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blit(Lcom/mojang/renderpearl/api/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIFFIIIIIII)V"))
	private void glint$logo(GuiGraphicsExtractor graphics, RenderPipeline pipeline, Identifier texture, int x, int y, float u, float v,
			int width, int height, int regionWidth, int regionHeight, int textureWidth, int textureHeight, int color, Operation<Void> original) {
		if (!GlintLoading.on()) {
			original.call(graphics, pipeline, texture, x, y, u, v, width, height, regionWidth, regionHeight, textureWidth, textureHeight, color);
			return;
		}
		glint$firstHalfDrawn = !glint$firstHalfDrawn;
		if (glint$firstHalfDrawn) {
			// The logo's color carries how far the screen has faded.
			GlintLoading.startup(graphics, (color >>> 24) / 255f);
		}
	}

	@Inject(method = "extractProgressBar", at = @At("HEAD"), cancellable = true)
	private void glint$bar(GuiGraphicsExtractor graphics, int left, int top, int right, int bottom, float alpha, CallbackInfo ci) {
		if (GlintLoading.on()) {
			GlintLoading.bar(graphics, left, top, right, bottom, currentProgress, alpha);
			ci.cancel();
		}
	}
}
