package dev.glintclient.mixin;

import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** What a render type is made of, and the game's way of making one, for the enchant glint's copies. */
@Mixin(RenderType.class)
public interface RenderTypeAccessor {
	@Accessor("state")
	RenderSetup glintclient$state();

	@Accessor("name")
	String glintclient$name();

	@Invoker("create")
	static RenderType glintclient$create(String name, RenderSetup setup) {
		throw new AssertionError();
	}
}
