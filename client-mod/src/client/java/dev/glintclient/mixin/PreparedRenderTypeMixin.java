package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import dev.glintclient.features.EnchantGlint;
import net.minecraft.client.renderer.StagedVertexBuffer;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/**
 * While one of the enchant glint's render types is being drawn, the enchant glint knows
 * which kind of item it is for. The game has no use for that: it has the glint texture
 * from the render type already. A shader pack's program (Iris) asks the texture manager
 * for the game's glint texture by name as it is bound, and that question is answered
 * with the kind's own texture ({@code TextureManagerMixin}).
 */
@Mixin(PreparedRenderType.class)
abstract class PreparedRenderTypeMixin {
	@Shadow
	@Final
	private String name;

	@WrapMethod(method = "draw")
	private void glintclient$drawing(StagedVertexBuffer.ExecuteInfo info, RenderPass pass, RenderPipeline pipeline, Operation<Void> original) {
		int kind = EnchantGlint.kindOfType(name);
		if (kind < 0) {
			original.call(info, pass, pipeline);
			return;
		}
		int before = EnchantGlint.draw(kind);
		try {
			original.call(info, pass, pipeline);
		} finally {
			EnchantGlint.draw(before);
		}
	}
}
