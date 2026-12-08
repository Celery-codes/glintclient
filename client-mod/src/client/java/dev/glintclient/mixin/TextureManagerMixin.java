package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.glintclient.features.EnchantGlint;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Asked for the game's glint texture by name while one of the enchant glint's render
 * types is being drawn, the texture manager hands over that kind's texture. Only a
 * shader pack's program asks then; see {@code PreparedRenderTypeMixin}.
 */
@Mixin(TextureManager.class)
abstract class TextureManagerMixin {
	// Every picture the game draws is asked for here, so the usual case (no glint render
	// type being drawn) has to cost nothing: one field read, and the game's own answer.
	@ModifyReturnValue(method = "getTexture", at = @At("RETURN"))
	private AbstractTexture glintclient$glintOfKind(AbstractTexture game, Identifier id) {
		if (!EnchantGlint.drawingGlint()) {
			return game;
		}
		AbstractTexture texture = EnchantGlint.whileDrawing(id);
		return texture != null ? texture : game;
	}
}
