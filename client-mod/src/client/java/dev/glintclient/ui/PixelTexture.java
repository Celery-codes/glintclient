package dev.glintclient.ui;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureHandle;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * A picture made by Glint rather than read from a resource pack, which keeps its pixels
 * so they can be changed and sent to the graphics card again.
 *
 * <p>The game's texture manager only borrows a texture handed to it like this: it keeps
 * it through a change of resource packs, and never frees it. So Glint frees its own, when
 * another takes its name or when it is released. Render thread only.
 */
public class PixelTexture implements TextureHandle {
	private static final Map<Identifier, PixelTexture> REGISTERED = new HashMap<>();

	private final NativeImage pixels;
	private final TextureResources resources;

	/** Takes the image over: it is freed with the texture. */
	public PixelTexture(Supplier<String> label, NativeImage image) {
		this(label, image, RenderSystem.getSamplerCache().getRepeat(FilterMode.NEAREST));
	}

	protected PixelTexture(Supplier<String> label, NativeImage image, GpuSampler sampler) {
		pixels = image;
		resources = TextureResources.from2dImage(label, image, sampler);
	}

	/** Give a texture a name to be drawn by. One already under that name is freed. */
	public static void register(Identifier id, PixelTexture texture) {
		Minecraft.getInstance().getTextureManager().registerProvider(id, new ExternalTextureProvider(texture, texture.resources::dumpContents));
		PixelTexture before = REGISTERED.put(id, texture);
		if (before != null && before != texture) {
			before.close();
		}
	}

	/** Take a texture's name away and free it. */
	public static void release(Identifier id) {
		Minecraft.getInstance().getTextureManager().release(id);
		PixelTexture texture = REGISTERED.remove(id);
		if (texture != null) {
			texture.close();
		}
	}

	/** The texture registered under a name, or null if it is not one of Glint's. */
	public static PixelTexture registered(Identifier id) {
		return REGISTERED.get(id);
	}

	public NativeImage getPixels() {
		return pixels;
	}

	/** Send the pixels to the graphics card, after changing them. */
	public void upload() {
		pixels.writeToGpuTexture(RenderSystem.getDevice().createCommandEncoder(), resources.texture());
	}

	@Override
	public GpuTextureView textureView() {
		return resources.textureView();
	}

	@Override
	public GpuSampler sampler() {
		return resources.sampler();
	}

	private void close() {
		resources.close();
		pixels.close();
	}
}
