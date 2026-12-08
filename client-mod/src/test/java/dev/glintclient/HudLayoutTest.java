package dev.glintclient;

import dev.glintclient.hud.HudLayout;
import dev.glintclient.hud.HudPosition;
import dev.glintclient.hud.HudPosition.AnchorX;
import dev.glintclient.hud.HudPosition.AnchorY;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HudLayoutTest {
	private static final int W = 480;
	private static final int H = 270;

	@Test
	void anchorsResolveFromTheirEdge() {
		assertEquals(4, HudLayout.left(new HudPosition(AnchorX.LEFT, AnchorY.TOP, 4, 4, 1f), W, 50));
		assertEquals(W - 50 - 4, HudLayout.left(new HudPosition(AnchorX.RIGHT, AnchorY.TOP, 4, 4, 1f), W, 50));
		assertEquals((W - 50) / 2 + 10, HudLayout.left(new HudPosition(AnchorX.CENTER, AnchorY.TOP, 10, 4, 1f), W, 50));
		assertEquals(H - 20 - 6, HudLayout.top(new HudPosition(AnchorX.LEFT, AnchorY.BOTTOM, 0, 6, 1f), H, 20));
		assertEquals((H - 20) / 2, HudLayout.top(new HudPosition(AnchorX.LEFT, AnchorY.MIDDLE, 0, 0, 1f), H, 20));
	}

	@Test
	void elementsStayOnScreen() {
		// A saved offset that no longer fits (smaller window) is pulled back in.
		assertEquals(W - 50, HudLayout.left(new HudPosition(AnchorX.LEFT, AnchorY.TOP, 9999, 0, 1f), W, 50));
		assertEquals(0, HudLayout.left(new HudPosition(AnchorX.RIGHT, AnchorY.TOP, 9999, 0, 1f), W, 50));
		// Bigger than the screen: pinned to the start, never negative.
		assertEquals(0, HudLayout.clamp(-30, 600, W));
	}

	@Test
	void placingPicksTheNearestAnchorAndRoundTrips() {
		int[][] spots = {{3, 5}, {W - 60, 8}, {W / 2 - 25, H / 2 - 10}, {10, H - 30}, {W - 50, H - 20}};
		AnchorX[] expectedX = {AnchorX.LEFT, AnchorX.RIGHT, AnchorX.CENTER, AnchorX.LEFT, AnchorX.RIGHT};
		AnchorY[] expectedY = {AnchorY.TOP, AnchorY.TOP, AnchorY.MIDDLE, AnchorY.BOTTOM, AnchorY.BOTTOM};
		for (int i = 0; i < spots.length; i++) {
			HudPosition position = new HudPosition(AnchorX.LEFT, AnchorY.TOP, 0, 0, 1f);
			HudLayout.place(position, spots[i][0], spots[i][1], 50, 20, W, H);
			assertEquals(expectedX[i], position.anchorX, "anchor x of spot " + i);
			assertEquals(expectedY[i], position.anchorY, "anchor y of spot " + i);
			// Resolving the stored position gives back where it was dropped.
			assertEquals(spots[i][0], HudLayout.left(position, W, 50));
			assertEquals(spots[i][1], HudLayout.top(position, H, 20));
		}
	}

	@Test
	void rightAnchoredElementsFollowTheEdgeWhenTheWindowGrows() {
		HudPosition position = new HudPosition(AnchorX.LEFT, AnchorY.TOP, 0, 0, 1f);
		HudLayout.place(position, W - 54, 4, 50, 20, W, H);
		assertEquals(800 - 54, HudLayout.left(position, 800, 50));
	}

	@Test
	void snapsStartCenterAndEndToGuides() {
		int[] guides = {0, W / 2, W};
		// Start near the left edge.
		assertEquals(new HudLayout.Snap(0, 0), HudLayout.snap(3, 50, guides));
		// End near the right edge.
		assertEquals(new HudLayout.Snap(W - 50, W), HudLayout.snap(W - 52, 50, guides));
		// Center near the center line.
		assertEquals(new HudLayout.Snap(W / 2 - 25, W / 2), HudLayout.snap(W / 2 - 27, 50, guides));
		// Too far from everything: left alone.
		HudLayout.Snap free = HudLayout.snap(100, 50, guides);
		assertEquals(100, free.position());
		assertFalse(free.snapped());
		assertTrue(HudLayout.snap(HudLayout.SNAP_DISTANCE, 50, guides).snapped());
		assertFalse(HudLayout.snap(HudLayout.SNAP_DISTANCE + 1, 50, guides).snapped());
	}

	@Test
	void snapsToTheNearestOfSeveralGuides() {
		// 98 is 2 from 100 and 3 from 95: the closer one wins.
		assertEquals(100, HudLayout.snap(98, 10, new int[] {95, 100}).position());
	}

	@Test
	void scaleIsClampedAndRounded() {
		assertEquals(HudPosition.MIN_SCALE, HudPosition.clampScale(0.1f));
		assertEquals(HudPosition.MAX_SCALE, HudPosition.clampScale(9f));
		assertEquals(1.15f, HudPosition.clampScale(1.1500001f));
		assertEquals(75, HudLayout.scaled(50, 1.5f));
		assertEquals(1, HudLayout.scaled(0, 1f));
	}

	@Test
	void draggingACornerScalesToTheFurtherReach() {
		// A 40 by 10 element: reaching 80 across is 2x, whatever the height says.
		assertEquals(2f, HudLayout.scaleForReach(40, 10, 80, 5));
		// Reaching 15 down is 1.5x even if the cursor is hardly across at all.
		assertEquals(1.5f, HudLayout.scaleForReach(40, 10, 3, 15));
		// Sizes land on the editor's 5% steps and stay within the allowed range.
		assertEquals(1.25f, HudLayout.scaleForReach(40, 10, 49, 0));
		assertEquals(HudPosition.MIN_SCALE, HudLayout.scaleForReach(40, 10, -30, -30));
		assertEquals(HudPosition.MAX_SCALE, HudLayout.scaleForReach(40, 10, 4000, 0));
	}
}
