package dev.glintclient.features;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ColorSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.feature.Category;
import dev.glintclient.feature.Feature;
import dev.glintclient.theme.Theme;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.BlockOutlineRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * The outline around the block being looked at, in the player's colors: any color and
 * thickness for the lines, a see-through fill over the block's faces, or a rainbow.
 *
 * <p>The game asks before it draws its own outline (Fabric's {@code BEFORE_BLOCK_OUTLINE});
 * with this on, Glint answers "don't" and draws the same shape itself, through the same
 * calls the game uses. So it follows a block's real shape (stairs, fences, a torch) and
 * costs what the game's outline does.
 */
public final class BlockOutline extends Feature {
	/** How far the fill stands off the block's faces, so the two don't flicker against each other. */
	private static final float STAND_OFF = 0.002f;
	/** Corners of a box as bits (x, y, z), four to a face. */
	private static final int[] FACES = {
			0, 1, 3, 2, 4, 6, 7, 5, 0, 4, 5, 1, 2, 3, 7, 6, 0, 2, 6, 4, 1, 5, 7, 3,
	};

	private static int drawn;

	private final BoolSetting lines;
	private final ColorSetting lineColor;
	private final FloatSetting thickness;
	private final BoolSetting fill;
	private final ColorSetting fillColor;
	private final BoolSetting rainbow;
	private final FloatSetting rainbowSeconds;

	public BlockOutline() {
		super("block-outline", "Block outline", "Recolor the outline of the block you are looking at, and fill it in.",
				Category.VISUAL, false);
		group("Outline");
		lines = setting(new BoolSetting("lines", "Show the outline", "", true));
		lineColor = setting(new ColorSetting("color", "Color", "Opacity (the checkered bar in the picker) sets how solid the lines are.",
				Theme.ACCENT, true));
		thickness = setting(new FloatSetting("thickness", "Thickness", "", 3f, 1f, 10f, 0.5f, " px"));
		group("Fill");
		fill = setting(new BoolSetting("fill", "Fill the block", "Lay a see-through color over the block's faces.", true));
		fillColor = setting(new ColorSetting("fill-color", "Color", "Opacity (the checkered bar in the picker) sets how much of the block shows through.",
				Theme.withAlpha(Theme.ACCENT, 0x40), true));
		group("Rainbow");
		rainbow = setting(new BoolSetting("rainbow", "Rainbow",
				"Run through the colors instead. The outline and fill keep their own opacity.", false));
		rainbowSeconds = setting(new FloatSetting("rainbow-seconds", "Time once round", "", 6f, 1f, 30f, 1f, " s"));
	}

	/** How many times Glint has drawn the outline, for tests. */
	public static int drawn() {
		return drawn;
	}

	/** The color to draw in now: the one chosen, or the rainbow's hue at that color's opacity. */
	private int tint(int argb) {
		if (!rainbow.get()) {
			return argb;
		}
		long period = (long) (rainbowSeconds.get() * 1000f);
		float hue = (System.currentTimeMillis() % period) / (float) period;
		return argb & 0xFF000000 | Mth.hsvToRgb(hue, 0.85f, 1f) & 0x00FFFFFF;
	}

	/**
	 * Called when the game is about to draw the outline of the block looked at. Returns
	 * whether the game should still draw its own.
	 */
	public boolean draw(LevelRenderContext context, BlockOutlineRenderState state) {
		if (!isEnabled()) {
			return true;
		}
		VoxelShape shape = state.shape();
		Vec3 camera = context.levelState().cameraRenderState.pos;
		BlockPos pos = state.pos();
		PoseStack pose = context.poseStack();
		pose.pushPose();
		pose.translate(pos.getX() - camera.x, pos.getY() - camera.y, pos.getZ() - camera.z);
		int fillArgb = tint(fillColor.get());
		if (fill.get() && fillArgb >>> 24 != 0) {
			context.submitNodeCollector().submitCustomGeometry(pose, RenderTypes.debugQuads(),
					(at, buffer) -> faces(shape, fillArgb, at, buffer));
		}
		int lineArgb = tint(lineColor.get());
		if (lines.get() && lineArgb >>> 24 != 0) {
			// The render type the game picks for its own outline.
			RenderType type = context.gameRenderer().useImprovedTransparency()
					? RenderTypes.linesTranslucentNoDepthWrite() : RenderTypes.linesTranslucent();
			context.submitNodeCollector().submitShapeOutline(pose, shape, type, lineArgb, thickness.get(), state.isTranslucent());
		}
		pose.popPose();
		drawn++;
		return false;
	}

	/** Every face of every box the shape is made of, a hair outside the block. */
	private static void faces(VoxelShape shape, int argb, PoseStack.Pose at, VertexConsumer buffer) {
		shape.forAllBoxes((x0, y0, z0, x1, y1, z1) -> {
			for (int i = 0; i < FACES.length; i++) {
				int corner = FACES[i];
				buffer.addVertex(at,
						(float) ((corner & 1) == 0 ? x0 - STAND_OFF : x1 + STAND_OFF),
						(float) ((corner & 2) == 0 ? y0 - STAND_OFF : y1 + STAND_OFF),
						(float) ((corner & 4) == 0 ? z0 - STAND_OFF : z1 + STAND_OFF)).setColor(argb);
			}
		});
	}
}
