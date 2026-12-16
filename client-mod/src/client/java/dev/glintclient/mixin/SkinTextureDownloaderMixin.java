package dev.glintclient.mixin;

import dev.glintclient.ui.title.Silhouette;
import net.minecraft.client.renderer.texture.SkinTextureDownloader;
import net.minecraft.core.ClientAsset;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

/** Remembers which file a downloaded skin is kept in: the game no longer holds its pixels, and the title screen's outline needs them. */
@Mixin(SkinTextureDownloader.class)
abstract class SkinTextureDownloaderMixin {
	@Inject(method = "downloadAndRegisterSkin", at = @At("HEAD"))
	private void glint$remember(Identifier id, Path file, String url, boolean processLegacySkin,
			CallbackInfoReturnable<CompletableFuture<ClientAsset.Texture>> cir) {
		Silhouette.downloaded(id, file);
	}
}
