package dev.glintclient.mixin;

import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import net.minecraft.client.renderer.oit.OitPipelineSet;
import net.minecraft.client.renderer.rendertype.LayeringTransform;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.TextureTransform;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

/** Everything a render type's setup holds, so the enchant glint can make the same setup with another glint texture. */
@Mixin(RenderSetup.class)
public interface RenderSetupAccessor {
	@Accessor("pipeline")
	RenderPipeline glintclient$pipeline();

	@Accessor("oitPipelineSet")
	OitPipelineSet glintclient$oitPipelineSet();

	/** By sampler name. The values are the game's texture bindings, see {@link TextureBindingAccessor}. */
	@Accessor("textures")
	Map<String, ?> glintclient$textures();

	@Accessor("textureTransform")
	TextureTransform glintclient$textureTransform();

	@Accessor("outlineProperty")
	RenderSetup.OutlineProperty glintclient$outlineProperty();

	@Accessor("outlineTextureName")
	String glintclient$outlineTextureName();

	@Accessor("useLightmap")
	boolean glintclient$useLightmap();

	@Accessor("useOverlay")
	boolean glintclient$useOverlay();

	@Accessor("affectsCrumbling")
	boolean glintclient$affectsCrumbling();

	@Accessor("sortOnUpload")
	boolean glintclient$sortOnUpload();

	@Accessor("layeringTransform")
	LayeringTransform glintclient$layeringTransform();

	@Accessor("forceSolidModelPhase")
	boolean glintclient$forceSolidModelPhase();
}
