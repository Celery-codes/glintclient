package dev.glintclient.mixin;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import net.minecraft.client.renderer.PostPass;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

/** Motion blur: a post pass's uniform blocks, by name. The game fills them once from the effect's file. */
@Mixin(PostPass.class)
public interface PostPassAccessor {
	@Accessor("customUniforms")
	Map<String, GpuBuffer> glintclient$customUniforms();
}
