package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.glintclient.features.SprintSneak;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The sprint feature's creative flight boost: how fast the player flies level. */
@Mixin(Player.class)
abstract class PlayerMixin {
	@ModifyReturnValue(method = "getFlyingSpeed", at = @At("RETURN"))
	private float glintclient$flyBoost(float speed) {
		SprintSneak sprint = SprintSneak.get();
		// Only the player at this keyboard: other players, and the server's copy of this
		// one in a singleplayer world, are also Players.
		return sprint != null && (Object) this instanceof LocalPlayer local ? speed * sprint.flyFactor(local) : speed;
	}
}
