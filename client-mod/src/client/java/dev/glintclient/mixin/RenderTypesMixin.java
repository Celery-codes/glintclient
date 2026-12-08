package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.glintclient.features.EnchantGlint;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The glint render types the game picks on the spot, for worn armor and for the models
 * of shields and tridents: handed out in the look of whatever kind of item is being
 * submitted at that moment. With nothing of a known kind being submitted they are the
 * game's own.
 */
@Mixin(RenderTypes.class)
abstract class RenderTypesMixin {
	@ModifyReturnValue(
			method = {"armorCutoutNoCullGlint", "entitySolidGlint", "patternedShieldGlint", "trimmedArmorGlint"},
			at = @At("RETURN"))
	private static RenderType glintclient$restyle(RenderType original) {
		return EnchantGlint.restyle(original, EnchantGlint.current());
	}
}
