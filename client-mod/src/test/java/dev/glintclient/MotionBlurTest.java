package dev.glintclient;

import dev.glintclient.features.MotionBlur;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MotionBlurTest {
	@Test
	void halfStrengthCoversOneFramesMovement() {
		float sixty = 1f / 60f;
		assertEquals(1f, MotionBlur.smear(0.5f, sixty, 60), 0.001f);
		assertEquals(2f, MotionBlur.smear(1f, sixty, 60), 0.001f);
		assertEquals(0.2f, MotionBlur.smear(0.1f, sixty, 60), 0.001f);
		// Slower than the screen: still one frame's movement, which is already longer.
		assertEquals(1f, MotionBlur.smear(0.5f, 1f / 30f, 60), 0.001f);
	}

	@Test
	void framesShorterThanARefreshAreLengthenedToOne() {
		// 240 frames a second on a 60 Hz screen: four frames' movement per refresh.
		assertEquals(4f, MotionBlur.smear(0.5f, 1f / 240f, 60), 0.01f);
		assertEquals(1f, MotionBlur.smear(0.5f, 1f / 240f, 240), 0.01f);
		// Never without end, and never from a time or rate that makes no sense.
		assertEquals(8f, MotionBlur.framesPerRefresh(1f / 5000f, 60), 0.001f);
		assertEquals(1f, MotionBlur.framesPerRefresh(0f, 60));
		assertEquals(1f, MotionBlur.framesPerRefresh(1f / 60f, 0));
	}

	/** Where a point relative to the camera lands on screen, as clip space divided through. */
	private static Vector4f onScreen(Matrix4f projection, Matrix4f view, float x, float y, float z) {
		Vector4f clip = new Matrix4f(projection).mul(view).transform(new Vector4f(x, y, z, 1f));
		return clip.div(clip.w);
	}

	@Test
	void reprojectionFindsWhereAPointWasLastFrame() {
		Matrix4f projection = new Matrix4f().perspective((float) Math.toRadians(70), 16f / 9f, 0.05f, 512f, true);
		Matrix4f lastView = new Matrix4f().rotateX(0.1f).rotateY(0.4f);
		Matrix4f view = new Matrix4f().rotateX(0.12f).rotateY(0.47f);
		// The camera moved by this much; the point is given relative to where it is now.
		float dx = 0.3f, dy = -0.05f, dz = 0.2f;
		float px = 2f, py = 1f, pz = -9f;
		Vector4f inPicture = new Vector4f(px, py, pz, 1f);
		view.invert(new Matrix4f()).transform(inPicture);

		Vector4f now = onScreen(projection, view, inPicture.x, inPicture.y, inPicture.z);
		Vector4f before = onScreen(projection, lastView, inPicture.x + dx, inPicture.y + dy, inPicture.z + dz);
		assertTrue(Math.abs(now.x) < 1f && Math.abs(now.y) < 1f, "the point is in the picture");

		Matrix4f reproject = MotionBlur.reprojection(new Matrix4f(), projection, view, projection, lastView, dx, dy, dz);
		Vector4f found = reproject.transform(new Vector4f(now.x, now.y, now.z, 1f));
		found.div(found.w);
		assertEquals(before.x, found.x, 0.0005f);
		assertEquals(before.y, found.y, 0.0005f);

		// Turning alone moves a point the same way whatever its depth.
		Matrix4f turn = MotionBlur.reprojection(new Matrix4f(), projection, view, projection, lastView, 0f, 0f, 0f);
		Vector4f near = turn.transform(new Vector4f(now.x, now.y, 0.9f, 1f));
		Vector4f far = turn.transform(new Vector4f(now.x, now.y, 0.1f, 1f));
		near.div(near.w);
		far.div(far.w);
		assertEquals(near.x, far.x, 0.0005f);
		assertEquals(near.y, far.y, 0.0005f);
		// A camera that hasn't moved leaves every point where it is.
		Matrix4f still = MotionBlur.reprojection(new Matrix4f(), projection, view, projection, view, 0f, 0f, 0f);
		Vector4f same = still.transform(new Vector4f(0.3f, -0.6f, 0.5f, 1f));
		same.div(same.w);
		assertEquals(0.3f, same.x, 0.0005f);
		assertEquals(-0.6f, same.y, 0.0005f);
	}
}
