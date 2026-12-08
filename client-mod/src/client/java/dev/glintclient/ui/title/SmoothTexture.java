package dev.glintclient.ui.title;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.client.renderer.texture.DynamicTexture;

/**
 * A picture that blends between its pixels when drawn at another size, where the game's
 * own textures would show them as squares: for photographs (a background, a
 * screenshot), which are always shown larger or smaller than they are.
 */
public final class SmoothTexture extends DynamicTexture {
	public SmoothTexture(String label, NativeImage image) {
		super(() -> label, image);
		this.sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
	}
}
