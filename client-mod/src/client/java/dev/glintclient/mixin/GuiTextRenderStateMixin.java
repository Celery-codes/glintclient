package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.glintclient.perf.Tweaks;
import dev.glintclient.ui.title.ScreenSkin;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.state.gui.GuiTextRenderState;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Performance tweak for text drawn as a plain string. Before a line of text is drawn the
 * game lays it out: finds each letter's shape and works out where it goes. A HUD draws
 * the same strings in the same places every frame, so a string's layout is kept and
 * handed out again for as long as nothing about it has changed
 * ({@link Tweaks.TextOrder.Remembered}).
 *
 * <p>Only strings the other text tweak remembers take part, which leaves out all text
 * built from components (chat, names, tooltips) and anything with a formatting code.
 */
@Mixin(GuiTextRenderState.class)
abstract class GuiTextRenderStateMixin {
	@WrapOperation(
			method = "ensurePrepared",
			at = @At(
					value = "INVOKE",
					target = "Lnet/minecraft/client/gui/Font;prepareText(Lnet/minecraft/util/FormattedCharSequence;FFIZZI)Lnet/minecraft/client/gui/Font$PreparedText;"))
	private Font.PreparedText glintclient$laidOut(Font font, FormattedCharSequence text, float x, float y, int color, boolean shadow,
			boolean includeEmpty, int background, Operation<Font.PreparedText> original) {
		// On the screens Glint restyles the game's font stands in for another, by where it is
		// asked from: the same string is not the same letters there, so nothing is kept.
		if (!(text instanceof Tweaks.TextOrder.Remembered kept) || !Tweaks.on(Tweaks.Tweak.TEXT_PREPARED) || ScreenSkin.smoothFont()) {
			return original.call(font, text, x, y, color, shadow, includeEmpty, background);
		}
		Object ready = kept.laidOut(font, x, y, color, shadow, includeEmpty, background);
		if (ready != null) {
			return (Font.PreparedText) ready;
		}
		Font.PreparedText made = original.call(font, text, x, y, color, shadow, includeEmpty, background);
		kept.keep(made, font, x, y, color, shadow, includeEmpty, background);
		return made;
	}
}
