package dev.glintclient.ui;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.state.gui.BlitRenderState;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import org.joml.Matrix3x2fc;

/**
 * A whole rounded rectangle (or its outline) as one thing for the game to draw: the
 * four corners and the straight parts between them, all cut from the one corner
 * picture ({@link Smooth}).
 *
 * <p>It used to be seven or eight separate pictures and rectangles, and the game does
 * its bookkeeping (a copy of the pose, the area covered, where it sits among everything
 * else on screen) once for each. The menu is made of little else, so that bookkeeping
 * was most of what the menu cost.
 *
 * <p>The corner picture is a circle {@code 2 * radius} across with one more row under
 * it that is solid white, which is what the straight parts are painted from.
 */
final class RoundRect implements GuiElementRenderState {
	private final RenderPipeline pipeline;
	private final TextureSetup textureSetup;
	private final Matrix3x2fc pose;
	private final int left;
	private final int top;
	private final int right;
	private final int bottom;
	private final int radius;
	/** The outline's thickness, or 0 for a filled shape. */
	private final int line;
	private final int color;
	private final ScreenRectangle scissor;
	private final ScreenRectangle bounds;

	/** From the plain picture the game was about to draw over the same area, which has worked out everything but the shape. */
	RoundRect(BlitRenderState whole, int radius, int line) {
		this.pipeline = whole.pipeline();
		this.textureSetup = whole.textureSetup();
		this.pose = whole.pose();
		this.left = whole.x0();
		this.top = whole.y0();
		this.right = whole.x1();
		this.bottom = whole.y1();
		this.radius = radius;
		this.line = line;
		this.color = whole.color();
		this.scissor = whole.scissorArea();
		this.bounds = whole.bounds();
	}

	@Override
	public void buildVertices(VertexConsumer out) {
		int r = radius;
		float rows = r * 2 + 1;
		// The corner picture's middle, across and down, and the bottom of the circle.
		float half = 0.5f;
		float vHalf = r / rows;
		float vEnd = r * 2 / rows;
		quad(out, left, top, left + r, top + r, 0f, 0f, half, vHalf);
		quad(out, right - r, top, right, top + r, half, 0f, 1f, vHalf);
		quad(out, left, bottom - r, left + r, bottom, 0f, vHalf, half, vEnd);
		quad(out, right - r, bottom - r, right, bottom, half, vHalf, 1f, vEnd);
		if (line == 0) {
			solid(out, left + r, top, right - r, top + r);
			solid(out, left, top + r, right, bottom - r);
			solid(out, left + r, bottom - r, right - r, bottom);
		} else {
			solid(out, left + r, top, right - r, top + line);
			solid(out, left + r, bottom - line, right - r, bottom);
			solid(out, left, top + r, left + line, bottom - r);
			solid(out, right - line, top + r, right, bottom - r);
		}
	}

	/** A plain rectangle, painted from the middle of one pixel of the solid row. */
	private void solid(VertexConsumer out, int x0, int y0, int x1, int y1) {
		if (x1 <= x0 || y1 <= y0) {
			return;
		}
		float u = 0.5f / (radius * 2);
		float v = (radius * 2 + 0.5f) / (radius * 2 + 1);
		quad(out, x0, y0, x1, y1, u, v, u, v);
	}

	private void quad(VertexConsumer out, int x0, int y0, int x1, int y1, float u0, float v0, float u1, float v1) {
		out.addVertexWith2DPose(pose, x0, y0).setUv(u0, v0).setColor(color);
		out.addVertexWith2DPose(pose, x0, y1).setUv(u0, v1).setColor(color);
		out.addVertexWith2DPose(pose, x1, y1).setUv(u1, v1).setColor(color);
		out.addVertexWith2DPose(pose, x1, y0).setUv(u1, v0).setColor(color);
	}

	@Override
	public RenderPipeline pipeline() {
		return pipeline;
	}

	@Override
	public TextureSetup textureSetup() {
		return textureSetup;
	}

	@Override
	public ScreenRectangle scissorArea() {
		return scissor;
	}

	@Override
	public ScreenRectangle bounds() {
		return bounds;
	}
}
