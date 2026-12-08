package dev.glintclient.cosmetics;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Draws one wavy cape: the game's cape box, bent along {@link CapeSim}'s rows into one
 * connected sheet with the same texture layout, so any cape texture fits it.
 *
 * <p>The game collects everything to draw first and draws it later in the frame, so
 * {@link #capture} copies the rows for this frame and {@link #render} draws from that
 * copy. Each wearer owns one of these and nothing is allocated per frame.
 *
 * <p>Drawn in the body part's space, in pixels: x toward the player's left, y down,
 * z toward the back; the cape hangs from (0, 0, 2), where the game's own does.
 */
final class CapeMesh implements SubmitNodeCollector.CustomGeometryRenderer {
	private static final int ROWS = CapeSim.SEGMENTS + 1;
	private static final float HALF_WIDTH = 5f;
	private static final float THICKNESS = 1f;
	/** The back of the body, where the cape's inner face starts. */
	private static final float BACK = 2f;
	private static final float PIXEL = 1f / 16f;
	// The cape box's faces in a 64x32 texture: sides one pixel wide either side of the
	// outer face, then the inner face; the top and bottom edges above them.
	private static final float U_SIDE_A = 0f / 64f;
	private static final float U_OUTER_A = 1f / 64f;
	private static final float U_OUTER_B = 11f / 64f;
	private static final float U_SIDE_B = 12f / 64f;
	private static final float U_INNER_B = 22f / 64f;
	private static final float U_BOTTOM_B = 21f / 64f;
	private static final float V_EDGE_TOP = 0f / 32f;
	private static final float V_FACE_TOP = 1f / 32f;
	private static final float V_FACE_HEIGHT = 16f / 32f;

	// This frame's rows, already through the pose: the inner and outer face, at the
	// player's left (L) and right (R) edge. Filled by render() from the captured rows.
	private final float[] rowX = new float[ROWS];
	private final float[] rowY = new float[ROWS];
	private final float[] rowZ = new float[ROWS];
	private final float[] rowNormalY = new float[ROWS];
	private final float[] rowNormalZ = new float[ROWS];
	private final float[][] corner = new float[4][ROWS * 3];
	private final float[] normal = new float[ROWS * 3];
	private final Vector3f scratch = new Vector3f();
	private int light;
	/** Every row is drawn (1), or every other one (2) on a cape too far away for the difference to show. */
	private int step = 1;

	private static final int INNER_L = 0;
	private static final int INNER_R = 1;
	private static final int OUTER_L = 2;
	private static final int OUTER_R = 3;

	/**
	 * Copy the cape as it is {@code alpha} of the way through the current tick.
	 *
	 * @param coarse draw it from every other row: half the work, for a cape far enough
	 *               away that its bend is the same to the eye either way
	 */
	void capture(CapeSim sim, float alpha, int lightCoords, boolean coarse) {
		step = coarse ? 2 : 1;
		for (int i = 0; i < ROWS; i += step) {
			rowX[i] = sim.x(i, alpha);
			rowY[i] = sim.y(i, alpha);
			rowZ[i] = sim.z(i, alpha);
			rowNormalY[i] = sim.normalY(i, alpha);
			rowNormalZ[i] = sim.normalZ(i, alpha);
		}
		light = lightCoords;
	}

	@Override
	public void render(PoseStack.Pose pose, VertexConsumer buffer) {
		CapeProfiler.enter();
		draw(pose, buffer);
		CapeProfiler.exit();
	}

	private void draw(PoseStack.Pose pose, VertexConsumer buffer) {
		Matrix4f matrix = pose.pose();
		int step = this.step;
		for (int i = 0; i < ROWS; i += step) {
			// Cape space has x toward the player's right; the body part's x is their left.
			float center = -rowX[i];
			float y = rowY[i];
			float z = BACK + rowZ[i];
			float outY = y + rowNormalY[i] * THICKNESS;
			float outZ = z + rowNormalZ[i] * THICKNESS;
			place(matrix, INNER_L, i, center + HALF_WIDTH, y, z);
			place(matrix, INNER_R, i, center - HALF_WIDTH, y, z);
			place(matrix, OUTER_L, i, center + HALF_WIDTH, outY, outZ);
			place(matrix, OUTER_R, i, center - HALF_WIDTH, outY, outZ);
			pose.transformNormal(0f, rowNormalY[i], rowNormalZ[i], scratch);
			normal[i * 3] = scratch.x;
			normal[i * 3 + 1] = scratch.y;
			normal[i * 3 + 2] = scratch.z;
		}
		pose.transformNormal(1f, 0f, 0f, scratch);
		float leftX = scratch.x;
		float leftY = scratch.y;
		float leftZ = scratch.z;
		pose.transformNormal(0f, 1f, 0f, scratch);
		float downX = scratch.x;
		float downY = scratch.y;
		float downZ = scratch.z;

		for (int i = 0; i < ROWS - 1; i += step) {
			int j = i + step;
			float v0 = V_FACE_TOP + V_FACE_HEIGHT * i / (ROWS - 1);
			float v1 = V_FACE_TOP + V_FACE_HEIGHT * j / (ROWS - 1);
			// Outer face, the side everyone sees.
			vertex(buffer, OUTER_R, i, U_OUTER_B, v0, normal[i * 3], normal[i * 3 + 1], normal[i * 3 + 2]);
			vertex(buffer, OUTER_L, i, U_OUTER_A, v0, normal[i * 3], normal[i * 3 + 1], normal[i * 3 + 2]);
			vertex(buffer, OUTER_L, j, U_OUTER_A, v1, normal[j * 3], normal[j * 3 + 1], normal[j * 3 + 2]);
			vertex(buffer, OUTER_R, j, U_OUTER_B, v1, normal[j * 3], normal[j * 3 + 1], normal[j * 3 + 2]);
			// Inner face, against the back.
			vertex(buffer, INNER_L, i, U_INNER_B, v0, -normal[i * 3], -normal[i * 3 + 1], -normal[i * 3 + 2]);
			vertex(buffer, INNER_R, i, U_SIDE_B, v0, -normal[i * 3], -normal[i * 3 + 1], -normal[i * 3 + 2]);
			vertex(buffer, INNER_R, j, U_SIDE_B, v1, -normal[j * 3], -normal[j * 3 + 1], -normal[j * 3 + 2]);
			vertex(buffer, INNER_L, j, U_INNER_B, v1, -normal[j * 3], -normal[j * 3 + 1], -normal[j * 3 + 2]);
			// The two one-pixel edges.
			vertex(buffer, OUTER_L, i, U_OUTER_A, v0, leftX, leftY, leftZ);
			vertex(buffer, INNER_L, i, U_SIDE_A, v0, leftX, leftY, leftZ);
			vertex(buffer, INNER_L, j, U_SIDE_A, v1, leftX, leftY, leftZ);
			vertex(buffer, OUTER_L, j, U_OUTER_A, v1, leftX, leftY, leftZ);
			vertex(buffer, INNER_R, i, U_SIDE_B, v0, -leftX, -leftY, -leftZ);
			vertex(buffer, OUTER_R, i, U_OUTER_B, v0, -leftX, -leftY, -leftZ);
			vertex(buffer, OUTER_R, j, U_OUTER_B, v1, -leftX, -leftY, -leftZ);
			vertex(buffer, INNER_R, j, U_SIDE_B, v1, -leftX, -leftY, -leftZ);
		}
		// The shoulder edge and the hem.
		vertex(buffer, INNER_R, 0, U_OUTER_B, V_EDGE_TOP, -downX, -downY, -downZ);
		vertex(buffer, INNER_L, 0, U_OUTER_A, V_EDGE_TOP, -downX, -downY, -downZ);
		vertex(buffer, OUTER_L, 0, U_OUTER_A, V_FACE_TOP, -downX, -downY, -downZ);
		vertex(buffer, OUTER_R, 0, U_OUTER_B, V_FACE_TOP, -downX, -downY, -downZ);
		int hem = ROWS - 1;
		vertex(buffer, OUTER_R, hem, U_BOTTOM_B, V_FACE_TOP, downX, downY, downZ);
		vertex(buffer, OUTER_L, hem, U_OUTER_B, V_FACE_TOP, downX, downY, downZ);
		vertex(buffer, INNER_L, hem, U_OUTER_B, V_EDGE_TOP, downX, downY, downZ);
		vertex(buffer, INNER_R, hem, U_BOTTOM_B, V_EDGE_TOP, downX, downY, downZ);
	}

	private void place(Matrix4f matrix, int which, int row, float x, float y, float z) {
		matrix.transformPosition(x * PIXEL, y * PIXEL, z * PIXEL, scratch);
		float[] points = corner[which];
		points[row * 3] = scratch.x;
		points[row * 3 + 1] = scratch.y;
		points[row * 3 + 2] = scratch.z;
	}

	private void vertex(VertexConsumer buffer, int which, int row, float u, float v, float nx, float ny, float nz) {
		float[] points = corner[which];
		buffer.addVertex(points[row * 3], points[row * 3 + 1], points[row * 3 + 2], -1, u, v,
				OverlayTexture.NO_OVERLAY, light, nx, ny, nz);
	}
}
