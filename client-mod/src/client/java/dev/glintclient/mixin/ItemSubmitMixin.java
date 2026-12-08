package dev.glintclient.mixin;

import dev.glintclient.features.EnchantGlint;
import net.minecraft.client.renderer.feature.ItemFeatureRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** The queued quads of an item carry which kind of item they are of, until they are drawn and their glint is chosen. */
@Mixin(ItemFeatureRenderer.Submit.class)
abstract class ItemSubmitMixin implements EnchantGlint.Carrier {
	@Unique
	private int glintclient$kind = EnchantGlint.UNKNOWN;

	@Override
	public int glintclient$glintKind() {
		return glintclient$kind;
	}

	@Override
	public void glintclient$glintKind(int kind) {
		glintclient$kind = kind;
	}
}
