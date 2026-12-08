package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import dev.glintclient.features.MotionBlur;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LevelTargetBundle;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Vector4f;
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

	/** The game's main pass, once it has been ended early this frame. */
	@Unique
	private RenderPass glintclient$ended;

	@Inject(method = "render", at = @At("HEAD"))
	private void glintclient$motionBlurStart(GraphicsResourceAllocator allocator, boolean renderOutline, CameraRenderState camera,
			GpuBufferSlice terrainFog, Vector4f fogColor, boolean shouldRenderSky, boolean consistentDepthRequired, CallbackInfo ci) {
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
		glintclient$ended = pass;
		pass.close();
		RenderTarget main = targets.main.get();
		blur.afterTerrain(main);
		try (RenderPass rest = glintclient$resume(main, "Glint / solid features after motion blur")) {
			original.call(frame, rest);
		}
	}

	/** The see-through part of the main pass was handed the pass ended above: give it one that is open. */
	@WrapMethod(method = "executeClassicTransparency")
	private void glintclient$transparencyAfterMotionBlur(ChunkSectionsToRender sections, FeatureRenderDispatcher.PreparedFrame frame,
			RenderPass pass, Operation<Void> original) {
		if (glintclient$ended == null || pass != glintclient$ended) {
			original.call(sections, frame, pass);
			return;
		}
		glintclient$ended = null;
		try (RenderPass rest = glintclient$resume(targets.main.get(), "Glint / transparency after motion blur")) {
			original.call(sections, frame, rest);
		}
	}

	/** A pass that carries on drawing onto the frame as it is: nothing cleared. */
	@Unique
	private static RenderPass glintclient$resume(RenderTarget main, String name) {
		RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
				() -> name, main.getColorTextureView(), Optional.empty(), main.getDepthTextureView(), OptionalDouble.empty());
		RenderSystem.bindDefaultUniforms(pass);
		return pass;
	}

	@Inject(method = "render", at = @At("TAIL"))
	private void glintclient$motionBlurEnd(GraphicsResourceAllocator allocator, boolean renderOutline, CameraRenderState camera,
			GpuBufferSlice terrainFog, Vector4f fogColor, boolean shouldRenderSky, boolean consistentDepthRequired, CallbackInfo ci) {
		glintclient$ended = null;
		MotionBlur blur = MotionBlur.get();
		if (blur != null) {
			blur.endFrame();
		}
	}
}
