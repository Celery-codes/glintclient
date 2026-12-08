package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.glintclient.perf.Tweaks;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * Performance tweak for text drawn as a plain string, which is most of the HUD. Each
 * time, the game runs the string through its right-to-left ordering to get what to draw.
 * The answer for a string never changes, so it is remembered ({@link Tweaks.TextOrder}).
 */
@Mixin(GuiGraphicsExtractor.class)
abstract class GuiGraphicsExtractorMixin {
	/**
	 * A rounded shape of Glint's menu, asked for as a plain picture over its whole area,
	 * is swapped for the shape as it is queued ({@link dev.glintclient.ui.Smooth#rounded}).
	 * For any other picture this is one field read.
	 */
	@ModifyArg(
			method = "innerBlit(Lcom/mojang/renderpearl/api/pipeline/RenderPipeline;Lcom/mojang/renderpearl/api/textures/GpuTextureView;"
					+ "Lcom/mojang/renderpearl/api/textures/GpuSampler;IIIIFFFFI)V",
			at = @At(
					value = "INVOKE",
					target = "Lnet/minecraft/client/renderer/state/gui/GuiRenderState;addGuiElement(Lnet/minecraft/client/renderer/state/gui/GuiElementRenderState;)V"))
	private GuiElementRenderState glintclient$rounded(GuiElementRenderState queued) {
		return dev.glintclient.ui.Smooth.rounded(queued);
	}

	@WrapOperation(
			method = "text(Lnet/minecraft/client/gui/Font;Ljava/lang/String;IIIZ)V",
			at = @At(
					value = "INVOKE",
					target = "Lnet/minecraft/locale/Language;getVisualOrder(Lnet/minecraft/network/chat/FormattedText;)Lnet/minecraft/util/FormattedCharSequence;"))
	private FormattedCharSequence glintclient$order(Language language, FormattedText text, Operation<FormattedCharSequence> original,
			@Local(argsOnly = true) String string) {
		// Keeping a string's laid-out letters (the other text tweak) needs somewhere to keep them: the same remembered string.
		if (!Tweaks.on(Tweaks.Tweak.TEXT_ORDER) && !Tweaks.on(Tweaks.Tweak.TEXT_PREPARED)) {
			return original.call(language, text);
		}
		return Tweaks.TextOrder.of(language, string, text);
	}
}
