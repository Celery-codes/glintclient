package dev.glintclient.mixin;

import dev.glintclient.features.EnchantGlint;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/**
 * Each of the game's glint render types keeps Glint's restyled copies of itself, one per
 * kind of item. They are asked for every time something glinting is drawn (every piece
 * of enchanted armor on every player in view), and kept on the type itself the answer
 * is one field read; a look-up table was the largest single cost Glint had in a crowd.
 */
@Mixin(RenderType.class)
abstract class RenderTypeMixin implements EnchantGlint.Copies {
	@Unique
	private RenderType[] glintclient$copies;

	@Override
	public RenderType[] glintclient$copies() {
		return glintclient$copies;
	}

	@Override
	public void glintclient$copies(RenderType[] copies) {
		glintclient$copies = copies;
	}
}
