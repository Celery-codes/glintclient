package dev.glintclient.mixin;

import dev.glintclient.ui.Smooth;
import dev.glintclient.ui.title.ScreenSkin;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.FontDescription;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * On the game's screens that Glint restyles (the lists of worlds, servers and resource
 * packs), the game's own text is drawn and measured in Glint's typeface: asked for its
 * default font, the game is handed Glint's instead. Text that names a font of its own is
 * left alone.
 */
@Mixin(Font.class)
public abstract class FontMixin {
	@ModifyVariable(method = "getGlyphSource", at = @At("HEAD"), argsOnly = true)
	private FontDescription glint$smoothOnGlintScreens(FontDescription description) {
		// Only the game's own font. Glint's fonts already say which face they mean (the wide
		// one on buttons, say) by what they make of "the default".
		if ((Object) this != net.minecraft.client.Minecraft.getInstance().font) {
			return description;
		}
		return FontDescription.DEFAULT.equals(description) && ScreenSkin.smoothFont() ? Smooth.description() : description;
	}
}
