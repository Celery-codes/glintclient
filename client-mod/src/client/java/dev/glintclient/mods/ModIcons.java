package dev.glintclient.mods;

import com.mojang.blaze3d.platform.NativeImage;
import dev.glintclient.GlintClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.io.InputStream;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

/**
 * Mod icons as textures. An icon is read from its mod's jar the first time a card
 * showing it is drawn, shrunk to a small square, and kept. Reading is rationed to one
 * icon per frame so a page full of new cards can't cause a stutter.
 */
public final class ModIcons {
	/** Icons are stored at this size; cards draw them smaller still. */
	public static final int SIZE = 64;

	/** Mod id to its texture; a null value means the mod has no usable icon. */
	private static final Map<String, Identifier> textures = new HashMap<>();
	private static boolean loadedThisFrame;

	private ModIcons() {
	}

	/** Call once per frame before drawing: allows one more icon to be read. */
	public static void newFrame() {
		loadedThisFrame = false;
	}

	/** The mod's icon, or null if it has none or it hasn't been read yet. Render thread only. */
	public static Identifier get(ModInfo mod) {
		if (textures.containsKey(mod.id)) {
			return textures.get(mod.id);
		}
		if (mod.iconFile == null) {
			textures.put(mod.id, null);
			return null;
		}
		if (loadedThisFrame) {
			return null;
		}
		loadedThisFrame = true;
		Identifier texture = null;
		try (InputStream in = Files.newInputStream(mod.iconFile)) {
			texture = register(mod.id, NativeImage.read(in));
		} catch (Exception e) {
			GlintClient.LOG.debug("Couldn't read the icon of {}: {}", mod.id, e.toString());
		}
		textures.put(mod.id, texture);
		return texture;
	}

	private static Identifier register(String modId, NativeImage image) {
		NativeImage square = image;
		if (image.getWidth() != SIZE || image.getHeight() != SIZE) {
			square = new NativeImage(SIZE, SIZE, true);
			image.resizeSubRectTo(0, 0, image.getWidth(), image.getHeight(), square);
			image.close();
		}
		Identifier id = GlintClient.id("mod_icons/" + modId.replaceAll("[^a-z0-9_.-]", "_"));
		Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(() -> "icon of " + modId, square));
		return id;
	}
}
