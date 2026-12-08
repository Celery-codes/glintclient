package dev.glintclient.cosmetics;

import com.mojang.blaze3d.platform.NativeImage;
import dev.glintclient.GlintClient;
import dev.glintclient.cosmetics.CapeService.Cape;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Cape textures, downloaded once and registered with the game as one texture per
 * frame. The texture of an animated cape is a vertical strip of frames; the game can
 * only draw a whole texture on the cape, so each frame becomes its own texture and the
 * caller picks the one for the current moment.
 */
public final class CapeTextures {
	private final CapeService service;
	/** Cape id → registered frame identifiers, in order. */
	private final Map<String, Identifier[]> frames = new HashMap<>();
	private final Set<String> loading = new HashSet<>();

	public CapeTextures(CapeService service) {
		this.service = service;
	}

	/**
	 * The cape's frames, each a registered texture, or null while they are still being
	 * fetched (the player simply has no Glint cape until then). Downloaded and handed to
	 * the graphics card once; after that this is a map look-up.
	 */
	public Identifier[] frames(Cape cape) {
		Identifier[] registered = frames.get(cape.id());
		if (registered == null) {
			ensureLoading(cape);
		}
		return registered;
	}

	private void ensureLoading(Cape cape) {
		if (!loading.add(cape.id())) {
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		service.download(cape.url()).whenComplete((bytes, error) -> minecraft.execute(() -> {
			if (error != null) {
				GlintClient.LOG.warn("Couldn't download the {} cape: {}", cape.id(), error.getMessage());
				// Allow another attempt later rather than giving up for the session.
				loading.remove(cape.id());
				return;
			}
			try {
				frames.put(cape.id(), register(cape, bytes));
			} catch (IOException | IllegalArgumentException e) {
				GlintClient.LOG.warn("The {} cape texture is unusable: {}", cape.id(), e.getMessage());
			}
		}));
	}

	/** Split the strip into frames and hand each to the texture manager. Render thread only. */
	private static Identifier[] register(Cape cape, byte[] bytes) throws IOException {
		try (NativeImage strip = NativeImage.read(bytes)) {
			int width = strip.getWidth();
			int frameHeight = width / 2;
			if (frameHeight == 0 || strip.getHeight() % frameHeight != 0) {
				throw new IllegalArgumentException("cape texture is " + width + "x" + strip.getHeight()
						+ ", expected frames of " + width + "x" + frameHeight);
			}
			int count = Math.min(cape.frames(), strip.getHeight() / frameHeight);
			Identifier[] ids = new Identifier[count];
			for (int i = 0; i < count; i++) {
				final int index = i;
				NativeImage frame = new NativeImage(width, frameHeight, true);
				strip.copyRect(frame, 0, index * frameHeight, 0, 0, width, frameHeight, false, false);
				Identifier id = GlintClient.id("capes/" + cape.id() + "/" + index);
				Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(() -> "glint cape " + cape.id() + " frame " + index, frame));
				ids[index] = id;
			}
			return ids;
		}
	}
}
