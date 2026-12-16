package dev.glintclient.mixin;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.rendertype.LayeringTransform;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.TextureTransform;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;
import java.util.function.Function;

/** Everything a render type's setup holds, so the enchant glint can make the same setup with another glint texture. */
@Mixin(RenderSetup.class)
public interface RenderSetupAccessor {
	/** The pipeline for each stage of see-through drawing, and for none of them (null). */
	@Accessor("pipelineProvider")
	Function<OitStage, RenderPipeline> glintclient$pipelineProvider();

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
