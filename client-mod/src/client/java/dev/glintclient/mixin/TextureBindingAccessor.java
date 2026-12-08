package dev.glintclient.mixin;

import com.mojang.renderpearl.api.textures.GpuSampler;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.function.Supplier;

/** A texture a render type binds: which, and how it is sampled. The class itself is not public. */
@Mixin(targets = "net.minecraft.client.renderer.rendertype.RenderSetup$TextureBinding")
public interface TextureBindingAccessor {
	@Accessor("location")
	Identifier glintclient$location();

	@Accessor("sampler")
	Supplier<GpuSampler> glintclient$sampler();
}
