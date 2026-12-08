package dev.glintclient.mixin;

import dev.glintclient.features.Particles;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The particles feature: crit and sharpness particles on every hit the player lands. */
@Mixin(MultiPlayerGameMode.class)
abstract class MultiPlayerGameModeMixin {
	@Inject(method = "attack", at = @At("TAIL"))
	private void glintclient$hit(Player player, Entity target, CallbackInfo ci) {
		Particles particles = Particles.get();
		if (particles != null) {
			particles.attacked(Minecraft.getInstance(), target);
		}
	}
}
