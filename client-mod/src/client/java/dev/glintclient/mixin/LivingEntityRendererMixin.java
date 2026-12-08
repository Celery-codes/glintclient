package dev.glintclient.mixin;

import dev.glintclient.features.HitColor;
import dev.glintclient.features.HurtTint;
import dev.glintclient.features.Nametags;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The damage tint: once the game has decided whether a living thing is flashing, Glint's
 * hit color decides which color, and that is what the entity is drawn with.
 */
@Mixin(LivingEntityRenderer.class)
abstract class LivingEntityRendererMixin {
	@Inject(
			method = "extractRenderState(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;F)V",
			at = @At("TAIL"))
	private void glintclient$tint(LivingEntity entity, LivingEntityRenderState state, float partialTick, CallbackInfo ci) {
		HitColor hitColor = HitColor.get();
		if (hitColor != null) {
			hitColor.apply(entity, state, partialTick);
		}
	}

	/**
	 * The game never names the entity the camera is in. With "show your own" on, in third
	 * person, that one test is answered as if the camera were nowhere, and every other
	 * rule (hidden HUD, invisibility, teams, riders) still applies.
	 */
	@WrapOperation(
			method = "shouldShowName(Lnet/minecraft/world/entity/LivingEntity;D)Z",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;getCameraEntity()Lnet/minecraft/world/entity/Entity;"))
	private Entity glintclient$ownName(Minecraft minecraft, Operation<Entity> original) {
		Nametags nametags = Nametags.get();
		return nametags != null && nametags.showsOwn(minecraft) ? null : original.call(minecraft);
	}

	// Asked for every living thing drawn, every frame.
	@ModifyReturnValue(method = "getOverlayCoords", at = @At("RETURN"))
	private static int glintclient$tintCoords(int game, LivingEntityRenderState state, float whiteOverlay) {
		int overlay = ((HurtTint) state).glintclient$overlay();
		return overlay >= 0 && state.hasRedOverlay ? overlay : game;
	}
}
