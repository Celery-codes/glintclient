package dev.glintclient.ui.title;

import com.mojang.blaze3d.platform.NativeImage;
import dev.glintclient.GlintClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * The picture behind Glint's title screen: one that comes with Glint, or any the player
 * has added in the launcher (Settings, Appearance). Added pictures are PNG files in the
 * folder the launcher shares with the game ({@code shared/backgrounds}), and which one
 * is chosen is a line of text beside them ({@code selected.txt}), so the launcher and
 * the game can both change it; the launcher's side is {@code glint-core/src/backgrounds.rs}.
 *
 * <p>One picture is loaded at a time, drawn to cover the screen whatever its shape, and
 * sampled smoothly, since it is always shown larger or smaller than it is.
 */
public final class Backgrounds {
	/** The name of the picture that comes with Glint. */
	public static final String DEFAULT = "default";
	private static final Identifier BUILT_IN = GlintClient.id("textures/title/default.png");
	private static final int LOOK_EVERY_FRAMES = 120;

	private static Path folder = find();
	/** The choice when there is no shared folder to keep it in (the game started without the launcher). */
	private static String remembered = DEFAULT;

	private static String loaded;
	private static Identifier texture;
	private static int width;
	private static int height;
	private static int loads;
	private static int framesToLook;

	private Backgrounds() {
	}

	private static Path find() {
		String shared = System.getProperty("glintclient.shared");
		return shared == null || shared.isBlank() ? null : Path.of(shared, "backgrounds");
	}

	/** Keep the pictures in this folder instead. For tests. */
	public static void use(Path path) {
		folder = path;
		remembered = DEFAULT;
		framesToLook = 0;
	}

	/** The pictures to choose from: Glint's own first, then the player's, by name. */
	public static List<String> names() {
		List<String> names = new ArrayList<>();
		names.add(DEFAULT);
		if (folder != null && Files.isDirectory(folder)) {
			try (Stream<Path> files = Files.list(folder)) {
				files.map(file -> file.getFileName().toString())
						.filter(name -> name.toLowerCase(java.util.Locale.ROOT).endsWith(".png"))
						.sorted(String.CASE_INSENSITIVE_ORDER)
						.forEach(names::add);
			} catch (IOException e) {
				// Only Glint's own, then.
			}
		}
		return names;
	}

	/** Which picture is chosen. One that is no longer there counts as Glint's own. */
	public static String selected() {
		String name = remembered;
		if (folder != null) {
			try {
				Path file = folder.resolve("selected.txt");
				if (Files.exists(file)) {
					name = Files.readString(file, StandardCharsets.UTF_8).strip();
				}
			} catch (IOException e) {
				// Keep what was chosen last.
			}
		}
		// A file name only: nothing that could point outside the folder.
		boolean plain = !name.isEmpty() && !name.contains("/") && !name.contains("\\") && !name.contains("..");
		return plain && (name.equals(DEFAULT) || (folder != null && Files.exists(folder.resolve(name)))) ? name : DEFAULT;
	}

	public static void select(String name) {
		remembered = name;
		framesToLook = 0;
		if (folder == null) {
			return;
		}
		try {
			Files.createDirectories(folder);
			Files.writeString(folder.resolve("selected.txt"), name, StandardCharsets.UTF_8);
		} catch (IOException e) {
			GlintClient.LOG.warn("Couldn't save the title screen background choice", e);
		}
	}

	/** Move on to the next picture, coming round to the first again. */
	public static void next() {
		List<String> names = names();
		select(names.get((names.indexOf(selected()) + 1) % names.size()));
	}

	/** How many times a picture has been loaded, for tests. */
	public static int loads() {
		return loads;
	}

	private static NativeImage read(String name) throws IOException {
		if (name.equals(DEFAULT)) {
			try (InputStream in = Minecraft.getInstance().getResourceManager().open(BUILT_IN)) {
				return NativeImage.read(in);
			}
		}
		try (InputStream in = Files.newInputStream(folder.resolve(name))) {
			return NativeImage.read(in);
		}
	}

	/** Make sure the chosen picture is the one loaded. Looks at the choice now and then, in case the launcher changed it. */
	private static void ensure() {
		if (loaded != null && --framesToLook > 0) {
			return;
		}
		framesToLook = LOOK_EVERY_FRAMES;
		String wanted = selected();
		if (wanted.equals(loaded)) {
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		NativeImage image;
		try {
			image = read(wanted);
		} catch (IOException | RuntimeException e) {
			GlintClient.LOG.warn("Couldn't load the title screen background {}", wanted, e);
			if (wanted.equals(DEFAULT)) {
				// Nothing to show: the screen draws its plain background.
				loaded = wanted;
				release(minecraft);
				return;
			}
			select(DEFAULT);
			return;
		}
		release(minecraft);
		width = image.getWidth();
		height = image.getHeight();
		texture = GlintClient.id("title/background_" + loads++);
		minecraft.getTextureManager().register(texture, new SmoothTexture("glint title background", image));
		loaded = wanted;
	}

	private static void release(Minecraft minecraft) {
		if (texture != null) {
			minecraft.getTextureManager().release(texture);
			texture = null;
		}
	}

	/**
	 * Draw the chosen picture over the whole screen, cropped to fill it.
	 *
	 * @param shiftX how far the picture has slid with the cursor, from -1 to 1
	 * @param tint   multiplied into the picture: white for as it is
	 * @return false if there is no picture to draw
	 */
	public static boolean draw(GuiGraphicsExtractor g, int screenWidth, int screenHeight, float shiftX, float shiftY, int tint) {
		ensure();
		if (texture == null) {
			return false;
		}
		// A little larger than the screen, so there is room to slide without showing an edge.
		float travel = Math.min(screenWidth, screenHeight) * 0.012f;
		float scale = Math.max((screenWidth + travel * 2f) / width, (screenHeight + travel * 2f) / height);
		g.pose().pushMatrix();
		g.pose().translate((screenWidth - width * scale) / 2f + shiftX * travel, (screenHeight - height * scale) / 2f + shiftY * travel);
		g.pose().scale(scale, scale);
		g.blit(RenderPipelines.GUI_TEXTURED, texture, 0, 0, 0f, 0f, width, height, width, height, tint);
		g.pose().popMatrix();
		return true;
	}
}
