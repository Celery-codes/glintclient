package dev.glintclient.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.glintclient.cosmetics.GlintBadge;
import dev.glintclient.features.Nametags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Name tags and distance: a name the game is about to draw is left out beyond the
 * nametag feature's limit, and told how faint to be on the way there. Also the Glint
 * badge in front of the names of players who use Glint.
 */
@Mixin(EntityRenderer.class)
abstract class EntityRendererMixin {
	private static final String SUBMIT =
			"submitNameDisplay(Lnet/minecraft/client/renderer/entity/state/EntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;"
					+ "Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;I)V";

	/** The Glint badge in front of the name of a player who plays with Glint (see {@link GlintBadge}). */
	@Inject(method = "extractRenderState(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/entity/state/EntityRenderState;F)V",
			at = @At("TAIL"))
	private void glintclient$badge(Entity entity, EntityRenderState state, float partialTick, CallbackInfo ci) {
		if (state.nameTag != null && entity instanceof Player player) {
			state.nameTag = GlintBadge.decorate(player.getUUID(), state.nameTag);
		}
	}

	@Inject(method = SUBMIT, at = @At("HEAD"), cancellable = true)
	private void glintclient$beginNameTag(EntityRenderState state, PoseStack pose, SubmitNodeCollector collector,
			CameraRenderState camera, int offset, CallbackInfo ci) {
		Nametags nametags = Nametags.get();
		if (nametags != null && !nametags.begin(state.distanceToCameraSq)) {
			ci.cancel();
		}
	}

	@Inject(method = SUBMIT, at = @At("RETURN"))
	private void glintclient$endNameTag(EntityRenderState state, PoseStack pose, SubmitNodeCollector collector,
			CameraRenderState camera, int offset, CallbackInfo ci) {
		Nametags nametags = Nametags.get();
		if (nametags != null) {
			nametags.end();
		}
	}
}
