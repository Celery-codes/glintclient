package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.glintclient.features.TimeChanger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * The time feature: what a clock answers when the client reads it. The count the clock
 * keeps, which the server sets and the game advances, is not changed.
 */
@Mixin(targets = "net.minecraft.client.ClientClockManager$ClientClockInstance")
abstract class ClientClockInstanceMixin {
	// The game's answer is the count itself. Changed on its way out, which costs nothing
	// while the feature is off; stepping in at the start made a small object each time.
	@ModifyReturnValue(method = "totalTicks", at = @At("RETURN"))
	private long glintclient$shown(long totalTicks) {
		TimeChanger time = TimeChanger.get();
		return time != null && time.isEnabled() ? time.shown(totalTicks) : totalTicks;
	}
}
