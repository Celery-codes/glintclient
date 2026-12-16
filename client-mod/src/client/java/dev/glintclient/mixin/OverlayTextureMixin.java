package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.glintclient.features.HitColor;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The texture behind the game's hurt and flash overlays: Glint's copy of it while the hit color is on. */
@Mixin(OverlayTexture.class)
abstract class OverlayTextureMixin {
	@ModifyReturnValue(method = "getTextureView", at = @At("RETURN"))
	private GpuTextureView glintclient$overlay(GpuTextureView game) {
		HitColor hitColor = HitColor.get();
		return hitColor == null ? game : hitColor.overlay(game);
	}
}
