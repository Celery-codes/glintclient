package dev.glintclient.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.renderer.texture.SkinTextureDownloader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** The game's own clean-up of a skin picture (old 64x32 layout, stray transparency), for skins read from disk. */
@Mixin(SkinTextureDownloader.class)
public interface SkinTextureDownloaderInvoker {
	@Invoker("processLegacySkin")
	static NativeImage glint$process(NativeImage image, String name) {
		throw new AssertionError();
	}
}
