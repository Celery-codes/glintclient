package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.glintclient.features.SprintSneak;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Abilities;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The sprint feature's creative flight boost: how fast the player rises and sinks. */
@Mixin(LocalPlayer.class)
abstract class LocalPlayerMixin {
	@WrapOperation(
			method = "aiStep",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Abilities;getFlyingSpeed()F"))
	private float glintclient$flyBoost(Abilities abilities, Operation<Float> original) {
		SprintSneak sprint = SprintSneak.get();
		float speed = original.call(abilities);
		return sprint == null ? speed : speed * sprint.flyFactor((LocalPlayer) (Object) this);
	}
}
