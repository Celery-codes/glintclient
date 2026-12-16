package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import dev.glintclient.features.MotionBlur;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LevelTargetBundle;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.OptionsRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Motion blur runs at two points of the world's frame: once the terrain is drawn and
 * before anything else is (so entities are not smeared by the player's own movement),
 * and at the end, before the hand.
 *
 * <p>The first point is in the middle of the game's main pass, which draws terrain,
 * entities and everything see-through in one go. A post effect can't run inside a
 * pass, so while motion blur wants that point the pass is ended after the terrain and
 * the rest is drawn in passes opened here, onto the same picture and depth.
 */
@Mixin(LevelRenderer.class)
abstract class LevelRendererMixin {
	@Shadow
	@Final
	private LevelTargetBundle targets;

	@Shadow
	@Final
	private OptionsRenderState optionsRenderState;

	@Shadow
	protected abstract boolean shouldRenderSky();

	@Shadow
	protected abstract void blitSky(RenderPass pass, GpuSampler sampler);

	/** The game's main pass, once it has been ended early this frame. */
	@Unique
	private RenderPass glintclient$ended;

	@Inject(method = "render", at = @At("HEAD"))
	private void glintclient$motionBlurStart(GraphicsResourceAllocator allocator, boolean renderOutline, CameraRenderState camera,
			GpuBufferSlice fog, boolean consistentDepthRequired, CallbackInfo ci) {
		glintclient$ended = null;
		MotionBlur blur = MotionBlur.get();
		if (blur != null) {
			blur.startFrame(allocator, camera);
		}
	}

	@WrapOperation(method = "executeSolid", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;executeSolid(Lcom/mojang/renderpearl/api/commands/RenderPass;)V"))
	private void glintclient$motionBlurAfterTerrain(FeatureRenderDispatcher.PreparedFrame frame, RenderPass pass, Operation<Void> original) {
		MotionBlur blur = MotionBlur.get();
		if (blur == null || !blur.wantsTerrainAlone()) {
			original.call(frame, pass);
			return;
		}
		// With improved fog the game draws the sky into this pass after everything solid. The
		// pass ends here, and the blur needs the sky behind the terrain, so it is drawn now.
		if (optionsRenderState.improvedFog && shouldRenderSky()) {
			blitSky(pass, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
		}
		glintclient$ended = pass;
		pass.close();
		RenderTarget main = targets.main.get();
		blur.afterTerrain(main);
		try (RenderPass rest = glintclient$resume(main, "Glint / solid features after motion blur")) {
			original.call(frame, rest);
		}
	}

	/** The sky was drawn before the pass ended, above. */
	@WrapMethod(method = "blitSky")
	private void glintclient$skyOnce(RenderPass pass, GpuSampler sampler, Operation<Void> original) {
		if (glintclient$ended == null || pass != glintclient$ended) {
			original.call(pass, sampler);
		}
	}

	/** The see-through part of the main pass was handed the pass ended above: give it one that is open. */
	@WrapMethod(method = "executeClassicTransparency")
	private void glintclient$transparencyAfterMotionBlur(ChunkSectionsToRender sections, ChunkSectionsToRender.ImprovedFogTextures fogTextures,
			FeatureRenderDispatcher.PreparedFrame frame, RenderPass pass, boolean hasWaterMask, Operation<Void> original) {
		if (glintclient$ended == null || pass != glintclient$ended) {
			original.call(sections, fogTextures, frame, pass, hasWaterMask);
			return;
		}
		glintclient$ended = null;
		try (RenderPass rest = glintclient$resume(targets.main.get(), "Glint / transparency after motion blur")) {
			original.call(sections, fogTextures, frame, rest, hasWaterMask);
		}
	}

	/** A pass that carries on drawing onto the frame as it is: nothing cleared. */
	@Unique
	private RenderPass glintclient$resume(RenderTarget main, String name) {
		RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
				() -> name, RenderPassLayouts.COLOR_DEPTH, main.getColorTextureView(), Optional.empty(), main.getDepthTextureView(), OptionalDouble.empty());
		RenderSystem.bindDefaultUniforms(pass);
		pass.setUniform("WaterMaskSampler", targets.waterMask.get().getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
		return pass;
	}

	@Inject(method = "render", at = @At("TAIL"))
	private void glintclient$motionBlurEnd(GraphicsResourceAllocator allocator, boolean renderOutline, CameraRenderState camera,
			GpuBufferSlice fog, boolean consistentDepthRequired, CallbackInfo ci) {
		glintclient$ended = null;
		MotionBlur blur = MotionBlur.get();
		if (blur != null) {
			blur.endFrame();
		}
	}
}
