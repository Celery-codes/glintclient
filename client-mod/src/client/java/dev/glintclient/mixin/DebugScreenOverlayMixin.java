package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.glintclient.perf.DebugLines;
import dev.glintclient.perf.Tweaks;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import net.minecraft.client.gui.components.debug.DebugScreenDisplayer;
import net.minecraft.client.gui.components.debug.DebugScreenEntry;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Performance tweak for the F3 screen. Every frame the game asks each entry on it to
 * write its lines again, which is most of what the screen costs. With the tweak, what an
 * entry wrote is kept for the rest of the game tick and written again from memory on the
 * frames between, so the numbers move twenty times a second instead of every frame.
 */
@Mixin(DebugScreenOverlay.class)
abstract class DebugScreenOverlayMixin {
	@Unique
	private final Map<DebugScreenEntry, DebugLines> glintclient$written = new IdentityHashMap<>();

	@WrapOperation(
			method = "extractRenderState",
			at = @At(
					value = "INVOKE",
					target = "Lnet/minecraft/client/gui/components/debug/DebugScreenEntry;display(Lnet/minecraft/client/gui/components/debug/DebugScreenDisplayer;Lnet/minecraft/world/level/Level;Lnet/minecraft/world/level/chunk/LevelChunk;Lnet/minecraft/world/level/chunk/LevelChunk;)V"))
	private void glintclient$display(DebugScreenEntry entry, DebugScreenDisplayer displayer, Level level, LevelChunk clientChunk,
			LevelChunk serverChunk, Operation<Void> original) {
		if (!Tweaks.on(Tweaks.Tweak.DEBUG_SCREEN)) {
			original.call(entry, displayer, level, clientChunk, serverChunk);
			return;
		}
		DebugLines written = glintclient$written.computeIfAbsent(entry, key -> new DebugLines());
		if (written.tick == Tweaks.tick) {
			written.again(displayer);
			return;
		}
		written.what.clear();
		written.to = displayer;
		try {
			original.call(entry, written, level, clientChunk, serverChunk);
			written.tick = Tweaks.tick;
		} finally {
			written.to = null;
		}
	}
}
