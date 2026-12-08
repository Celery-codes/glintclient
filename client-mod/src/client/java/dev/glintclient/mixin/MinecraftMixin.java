package dev.glintclient.mixin;

import dev.glintclient.features.Freecam;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Freecam: while the camera is away the player does nothing. Attacking, breaking, using,
 * picking, dropping, swapping hands and changing slot are all swallowed here, where the
 * game would act on them, and the crosshair is made to point at nothing.
 */
@Mixin(Minecraft.class)
abstract class MinecraftMixin {
	@Shadow
	@Final
	public Options options;

	@Shadow
	public HitResult hitResult;

	@Shadow
	public Entity crosshairPickEntity;

	@Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
	private void glintclient$noAttack(CallbackInfoReturnable<Boolean> cir) {
		if (Freecam.flying()) {
			cir.setReturnValue(false);
		}
	}

	@Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
	private void glintclient$noBreaking(boolean down, CallbackInfo ci) {
		if (Freecam.flying()) {
			ci.cancel();
		}
	}

	@Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
	private void glintclient$noUse(CallbackInfo ci) {
		if (Freecam.flying()) {
			ci.cancel();
		}
	}

	/** The Texture Builder picks the slot a block comes from the moment before the game handles the click. */
	@Inject(method = "startUseItem", at = @At("HEAD"))
	private void glintclient$pickTexture(CallbackInfo ci) {
		dev.glintclient.features.TextureBuilder builder = dev.glintclient.features.TextureBuilder.get();
		if (builder != null && !Freecam.flying()) {
			builder.beforeUse((Minecraft) (Object) this);
		}
	}

	@com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation(
			method = "startUseItem",
			at = @At(
					value = "INVOKE",
					target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;useItemOn(Lnet/minecraft/client/player/LocalPlayer;Lnet/minecraft/world/InteractionHand;Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;"))
	private net.minecraft.world.InteractionResult glintclient$texturePlaced(
			net.minecraft.client.multiplayer.MultiPlayerGameMode gameMode, net.minecraft.client.player.LocalPlayer player,
			net.minecraft.world.InteractionHand hand, BlockHitResult hit,
			com.llamalad7.mixinextras.injector.wrapoperation.Operation<net.minecraft.world.InteractionResult> original) {
		net.minecraft.world.InteractionResult result = original.call(gameMode, player, hand, hit);
		dev.glintclient.features.TextureBuilder builder = dev.glintclient.features.TextureBuilder.get();
		if (builder != null) {
			builder.afterUse((Minecraft) (Object) this, hand, result);
		}
		return result;
	}

	@Inject(method = "pickBlockOrEntity", at = @At("HEAD"), cancellable = true)
	private void glintclient$noPick(CallbackInfo ci) {
		if (Freecam.flying()) {
			ci.cancel();
		}
	}

	/** Presses that would drop, swap hands or change slot are used up before the game looks at them. */
	@Inject(method = "handleKeybinds", at = @At("HEAD"))
	private void glintclient$swallowKeys(CallbackInfo ci) {
		if (!Freecam.flying()) {
			return;
		}
		glintclient$drain(options.keyDrop);
		glintclient$drain(options.keySwapOffhand);
		for (KeyMapping slot : options.keyHotbarSlots) {
			glintclient$drain(slot);
		}
	}

	@Unique
	private static void glintclient$drain(KeyMapping key) {
		while (key.consumeClick()) {
			// Used up.
		}
	}

	@Inject(method = "pick", at = @At("TAIL"))
	private void glintclient$aimAtNothing(float partialTicks, CallbackInfo ci) {
		if (Freecam.flying() && hitResult != null) {
			hitResult = BlockHitResult.miss(hitResult.getLocation(), Direction.UP, BlockPos.containing(hitResult.getLocation()));
			crosshairPickEntity = null;
		}
	}

	/**
	 * Before a world is entered Glint plays its own quiet track (UiSounds), so the game's
	 * menu music is not wanted then.
	 */
	@Inject(method = "getSituationalMusic", at = @At("RETURN"), cancellable = true)
	private void glint$titleMusic(CallbackInfoReturnable<net.minecraft.sounds.Music> cir) {
		if (cir.getReturnValue() == net.minecraft.sounds.Musics.MENU && dev.glintclient.ui.UiSounds.holdsMenuMusic()) {
			cir.setReturnValue(null);
		}
	}
}
