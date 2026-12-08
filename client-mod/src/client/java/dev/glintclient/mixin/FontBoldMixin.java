package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.font.GlyphInfo;
import dev.glintclient.ui.Smooth;
import net.minecraft.client.gui.Font;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Bold text in Glint's typeface. The game has no bold letters: it draws each letter
 * twice, the second a whole GUI pixel to the right, which thickens its own chunky font.
 * The smooth fonts' strokes are thinner than a GUI pixel, so the two copies stand apart with a
 * gap between them and the text looks doubled (a server's name, the headings of the
 * resource pack lists). In Glint's fonts the second copy is drawn close enough to
 * overlap the first. How much room a bold letter takes is unchanged.
 */
@Mixin(targets = "net.minecraft.client.gui.Font$PreparedTextBuilder")
public abstract class FontBoldMixin {
	@Shadow
	@Final
	Font this$0;

	@WrapOperation(method = "accept(ILnet/minecraft/network/chat/Style;Lnet/minecraft/client/gui/font/glyphs/BakedGlyph;)Z",
			at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/font/GlyphInfo;getBoldOffset()F"))
	private float glint$closerBold(GlyphInfo info, Operation<Float> original) {
		float offset = original.call(info);
		// Only letters that come from a smooth font: those of the game's own font keep the game's bold.
		float smooth = Smooth.boldOffset(this$0);
		return smooth > 0f && info.getClass().isHidden() ? Math.min(offset, smooth) : offset;
	}
}
