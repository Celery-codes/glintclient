package dev.glintclient.ui.title;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.mojang.renderpearl.api.textures.FilterMode;
import dev.glintclient.GlintClient;
import dev.glintclient.mixin.GuiGraphicsExtractorAccessor;
import dev.glintclient.mixin.PictureInPictureRendererAccessor;
import dev.glintclient.mixin.SkinTextureDownloaderInvoker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.gui.render.pip.PictureInPictureRenderer;
import net.minecraft.client.model.Model;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.gui.BlitRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.client.renderer.state.gui.pip.PictureInPictureRenderState;
import dev.glintclient.ui.PixelTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Unit;
import org.joml.Matrix3x2f;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * An outline around the player figure, following its real shape (the head as it is
 * turned, the hat and sleeves a skin has or doesn't).
 *
 * <p>The figure is drawn once more into a picture of its own, as a flat shape in one
 * color: with a copy of the skin that is plain white wherever the skin is opaque, drawn
 * unlit. That picture is then placed a little off in every direction, and the real
 * figure, drawn afterwards on top, leaves only the rim showing.
 */
public final class Silhouette {
	/** How many copies of the shape make the rim. Enough that corners stay round. */
	private static final int COPIES = 12;

	/** For each skin seen, the white copy of it; null in the map for one that couldn't be read. */
	private static final Map<Identifier, Identifier> SHAPES = new HashMap<>();
	/** Where the game keeps each skin it has downloaded. Told from its download threads. */
	private static final Map<Identifier, Path> FILES = new ConcurrentHashMap<>();
	private static int made;

	private Silhouette() {
	}

	/** A skin is being loaded through this file ({@code SkinTextureDownloaderMixin}). */
	public static void downloaded(Identifier skin, Path file) {
		FILES.put(skin, file);
	}

	/**
	 * A skin's shape: white where the skin has anything, clear where it has nothing. The
	 * pixels come from the texture itself for one of Glint's saved skins, from the file the
	 * game keeps a downloaded one in, and from the game's files for a built-in skin.
	 */
	private static Identifier shape(Identifier skin) {
		if (SHAPES.containsKey(skin)) {
			return SHAPES.get(skin);
		}
		Minecraft minecraft = Minecraft.getInstance();
		Identifier id = null;
		NativeImage read = null;
		try {
			NativeImage pixels;
			PixelTexture held = PixelTexture.registered(skin);
			Path file = FILES.get(skin);
			if (held != null) {
				pixels = held.getPixels();
			} else if (file != null && Files.isRegularFile(file)) {
				// Cleaned up as the game does before drawing it; that may hand back another image and free this one.
				read = SkinTextureDownloaderInvoker.glint$process(NativeImage.read(Files.readAllBytes(file)), skin.toString());
				pixels = read;
			} else {
				try (InputStream in = minecraft.getResourceManager().open(skin)) {
					read = NativeImage.read(in);
				}
				pixels = read;
			}
			NativeImage shape = new NativeImage(pixels.getWidth(), pixels.getHeight(), true);
			for (int y = 0; y < pixels.getHeight(); y++) {
				for (int x = 0; x < pixels.getWidth(); x++) {
					// The game draws a skin's pixel when it is more than a tenth opaque.
					shape.setPixel(x, y, (pixels.getPixel(x, y) >>> 24) > 25 ? 0xFFFFFFFF : 0);
				}
			}
			id = GlintClient.id("skin_shapes/" + made++);
			PixelTexture.register(id, new PixelTexture(() -> "glint skin shape", shape));
		} catch (IOException | RuntimeException e) {
			GlintClient.LOG.warn("Couldn't read the skin {} to outline it", skin, e);
		} finally {
			if (read != null) {
				read.close();
			}
		}
		SHAPES.put(skin, id);
		return id;
	}

	/** Whether a skin's shape can be read, for tests. Client thread only. */
	public static boolean readable(Identifier skin) {
		return shape(skin) != null;
	}

	/**
	 * Draw the rim. Takes what {@code GuiGraphicsExtractor.skin} takes, so it lines up with a
	 * figure drawn by it. {@code width} is the rim's thickness in GUI pixels; {@code alpha} fades it.
	 */
	public static void draw(GuiGraphicsExtractor graphics, Model.Simple model, Identifier texture, float scale, float rotationX, float rotationY,
			float pivotY, int x0, int y0, int x1, int y1, int color, float width, float alpha) {
		Identifier shape = alpha <= 0.01f ? null : shape(texture);
		if (shape == null) {
			return;
		}
		((GuiGraphicsExtractorAccessor) graphics).glint$guiRenderState().addPicturesInPictureState(
				new State(model, shape, rotationX, rotationY, pivotY, x0, y0, x1, y1, scale, new Matrix3x2f(graphics.pose()),
						color | 0xFF000000, width, Math.min(1f, alpha)));
	}

	record State(Model.Simple model, Identifier texture, float rotationX, float rotationY, float pivotY, int x0, int y0, int x1, int y1,
			float scale, Matrix3x2f pose, int color, float width, float alpha) implements PictureInPictureRenderState {
		@Override
		public ScreenRectangle scissorArea() {
			return null;
		}

		@Override
		public ScreenRectangle bounds() {
			int reach = (int) Math.ceil(width);
			return PictureInPictureRenderState.getBounds(x0 - reach, y0 - reach, x1 + reach, y1 + reach, pose, null);
		}
	}

	/** Registered with the game once; see {@code GlintClient}. */
	public static final class Renderer extends PictureInPictureRenderer<State> {
		@Override
		public Class<State> getRenderStateClass() {
			return State.class;
		}

		@Override
		protected String getTextureLabel() {
			return "glint skin outline";
		}

		/** The same placement as the game's own skin figure, so the two coincide. */
		@Override
		protected void renderToTexture(State state, PoseStack pose, SubmitNodeCollector collector) {
			int guiScale = Minecraft.getInstance().gameRenderer.gameRenderState().windowRenderState.guiScale;
			float scale = state.scale() * guiScale;
			RenderSystem.getModelViewStack().rotateAround(Axis.XP.rotationDegrees(state.rotationX()), 0f, scale * -state.pivotY(), 0f);
			pose.rotateDegrees(Axis.YP, -state.rotationY());
			pose.translate(0f, -1.6010001f, 0f);
			collector.submitModel(state.model(), Unit.INSTANCE, pose, RenderTypes.entityTranslucentEmissive(state.texture()), 15728880,
					OverlayTexture.NO_OVERLAY, state.color(), null, 0);
		}

		@Override
		protected void blitTexture(State state, GuiRenderState gui) {
			TextureSetup texture = TextureSetup.singleTexture(((PictureInPictureRendererAccessor) (Object) this).glint$textureView(),
					RenderSystem.getSamplerCache().getRepeat(FilterMode.NEAREST));
			// The picture's colors are already multiplied by its alpha, so fading it scales all four.
			int level = Math.round(state.alpha() * 255f);
			int tint = level << 24 | level << 16 | level << 8 | level;
			for (int i = 0; i < COPIES; i++) {
				double angle = Math.PI * 2 * i / COPIES;
				Matrix3x2f pose = new Matrix3x2f(state.pose()).translate((float) Math.cos(angle) * state.width(), (float) Math.sin(angle) * state.width());
				gui.addBlitToCurrentLayer(new BlitRenderState(GuiPipeline.TEXTURED_PREMULTIPLIED_ALPHA, texture, pose,
						state.x0(), state.y0(), state.x1(), state.y1(), 0f, 1f, 1f, 0f, tint, null, null));
			}
		}
	}
}
