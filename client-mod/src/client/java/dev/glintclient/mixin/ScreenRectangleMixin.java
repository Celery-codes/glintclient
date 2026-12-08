package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.util.Mth;
import org.joml.Matrix3x2fc;
import org.spongepowered.asm.mixin.Mixin;

/**
 * The game works out which part of the screen each thing it draws covers, to decide
 * what has to be drawn after what. It rounds the corner down and the size up, which is
 * not the same as covering the thing: a line three quarters of a GUI pixel thick that
 * starts at 10.9 is said to cover 10 to 11 when it reaches 11.65. Something drawn
 * smaller than a GUI pixel (Glint's menu draws in screen pixels, and its outlines are
 * that thin) can then be taken not to touch what is under it and be drawn first, so it
 * vanishes behind it: an outline with a side missing.
 *
 * <p>This makes the area the whole pixels the thing touches. It is never smaller than
 * what the game worked out, and the same for anything that sits on whole GUI pixels,
 * which is everything the game itself draws.
 *
 * <p>It runs for every rectangle, glyph run and item the game puts on screen, so it is
 * worked out here in plain numbers. The game's own version makes four vectors each
 * time; this makes none, and is the answer on its own instead of a second pass over
 * the game's.
 */
@Mixin(ScreenRectangle.class)
public abstract class ScreenRectangleMixin {
	@WrapMethod(method = "transformMaxBounds")
	private ScreenRectangle glint$coverWhatIsDrawn(Matrix3x2fc pose, Operation<ScreenRectangle> original) {
		ScreenRectangle self = (ScreenRectangle) (Object) this;
		float x0 = self.left();
		float y0 = self.top();
		float x1 = self.right();
		float y1 = self.bottom();
		float m00 = pose.m00();
		float m01 = pose.m01();
		float m10 = pose.m10();
		float m11 = pose.m11();
		float m20 = pose.m20();
		float m21 = pose.m21();
		// The four corners through the pose.
		float ax = m00 * x0 + m10 * y0 + m20;
		float ay = m01 * x0 + m11 * y0 + m21;
		float bx = m00 * x1 + m10 * y0 + m20;
		float by = m01 * x1 + m11 * y0 + m21;
		float cx = m00 * x0 + m10 * y1 + m20;
		float cy = m01 * x0 + m11 * y1 + m21;
		float dx = m00 * x1 + m10 * y1 + m20;
		float dy = m01 * x1 + m11 * y1 + m21;
		int left = Mth.floor(Math.min(Math.min(ax, bx), Math.min(cx, dx)));
		int top = Mth.floor(Math.min(Math.min(ay, by), Math.min(cy, dy)));
		int right = Mth.ceil(Math.max(Math.max(ax, bx), Math.max(cx, dx)));
		int bottom = Mth.ceil(Math.max(Math.max(ay, by), Math.max(cy, dy)));
		return new ScreenRectangle(left, top, right - left, bottom - top);
	}
}
