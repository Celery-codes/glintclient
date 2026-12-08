package dev.glintclient;

import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ChoiceSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.features.Fullbright;
import dev.glintclient.features.Zoom;
import dev.glintclient.features.Zoom.Easing;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The parts of zoom and fullbright that can be worked out without the game. */
class ViewFeaturesTest {
	private static final double TINY = 1e-9;

	@Test
	void easingsStartAtNothingAndEndAtAll() {
		for (Easing easing : new Easing[] {Easing.LINEAR, Easing.EASE_OUT, Easing.EASE_IN_OUT}) {
			assertEquals(0.0, Zoom.ease(easing, 0), TINY, easing + " starts at 0");
			assertEquals(1.0, Zoom.ease(easing, 1), TINY, easing + " ends at 1");
			assertEquals(1.0, Zoom.ease(easing, 5), TINY, easing + " stays there");
			double last = 0;
			for (int i = 1; i <= 20; i++) {
				double now = Zoom.ease(easing, i / 20.0);
				assertTrue(now >= last, easing + " never goes backwards");
				last = now;
			}
		}
		assertEquals(1.0, Zoom.ease(Easing.INSTANT, 0), TINY);
		assertEquals(0.5, Zoom.ease(Easing.LINEAR, 0.5), TINY);
		assertTrue(Zoom.ease(Easing.EASE_OUT, 0.5) > 0.5, "ease out is ahead half-way");
		assertEquals(0.5, Zoom.ease(Easing.EASE_IN_OUT, 0.5), TINY);
		assertTrue(Zoom.ease(Easing.EASE_IN_OUT, 0.25) < 0.25, "ease in and out starts slowly");
	}

	@Test
	void zoomGlidesByRatio() {
		assertEquals(1.0, Zoom.between(1, 4, 0), TINY);
		assertEquals(2.0, Zoom.between(1, 4, 0.5), TINY, "half-way from 1x to 4x is 2x");
		assertEquals(4.0, Zoom.between(1, 4, 1), TINY);
		assertEquals(2.0, Zoom.between(4, 1, 0.5), TINY, "and the same coming back");
	}

	@Test
	void scrollingStaysBetweenTheLimits() {
		assertEquals(4 * 1.5, Zoom.scrolled(4, 1, 1.5, 1.5, 30), TINY);
		assertEquals(4 / 1.5, Zoom.scrolled(4, -1, 1.5, 1.5, 30), TINY);
		assertEquals(4 * 1.2 * 1.2, Zoom.scrolled(4, 2, 1.2, 1.5, 30), TINY);
		assertEquals(30.0, Zoom.scrolled(4, 100, 1.5, 1.5, 30), TINY);
		assertEquals(1.5, Zoom.scrolled(4, -100, 1.5, 1.5, 30), TINY);
		assertEquals(5.0, Zoom.scrolled(4, 100, 1.5, 5, 2), TINY, "limits set the wrong way round still work");
		assertEquals(2.0, Zoom.scrolled(1, 0, 1.5, 2, 5), TINY, "a zoom outside the limits is brought inside");
	}

	@SuppressWarnings("unchecked")
	@Test
	void zoomGoesInAndOutOverItsDuration() {
		Zoom zoom = new Zoom();
		((ChoiceSetting<Easing>) zoom.find("easing")).set(Easing.LINEAR);
		((FloatSetting) zoom.find("duration")).set(0.2f);
		assertEquals(1.0, zoom.advance(false, 0.016), TINY);
		assertFalse(zoom.zooming());

		assertEquals(2.0, zoom.advance(true, 0.1), 1e-6, "half the duration in, half-way by ratio");
		assertTrue(zoom.zooming());
		assertEquals(0.5, zoom.mouseScale(), 1e-6, "the mouse slows by as much");
		assertEquals(4.0, zoom.advance(true, 0.1), 1e-6);
		assertEquals(4.0, zoom.advance(true, 5), TINY, "and stays");

		assertTrue(zoom.scroll(1));
		assertEquals(4 * Zoom.SCROLL_STEP, zoom.wanted(), 1e-6);
		assertTrue(zoom.scroll(0.2), "a part of a notch counts as one");
		assertTrue(zoom.scroll(-1));
		assertEquals(4 * Zoom.SCROLL_STEP, zoom.advance(true, 1), 1e-6, "the wheel zooms further");

		zoom.advance(false, 0.1);
		assertFalse(zoom.zooming());
		assertTrue(zoom.current() > 1 && zoom.current() < 4 * Zoom.SCROLL_STEP, "gliding back out");
		assertFalse(zoom.scroll(1), "the wheel is the hotbar's again as soon as the key is let go");
		assertEquals(1.0, zoom.advance(false, 1), TINY);
		assertEquals(1.0, zoom.mouseScale(), TINY);

		assertEquals(4.0, zoom.advance(true, 1), 1e-6, "the next zoom starts at the zoom level again");
		zoom.scroll(2);
		zoom.advance(false, 1);
		((BoolSetting) zoom.find("keep-level")).set(true);
		zoom.advance(true, 1);
		zoom.scroll(2);
		double kept = zoom.wanted();
		zoom.advance(false, 1);
		assertEquals(kept, zoom.advance(true, 1), 1e-6, "unless the scrolled level is remembered");

		((BoolSetting) zoom.find("slow-mouse")).set(false);
		assertEquals(1.0, zoom.mouseScale(), TINY);
	}

	@SuppressWarnings("unchecked")
	@Test
	void instantZoomHasNoGlide() {
		Zoom zoom = new Zoom();
		((ChoiceSetting<Easing>) zoom.find("easing")).set(Easing.INSTANT);
		assertEquals(4.0, zoom.advance(true, 0), TINY);
		assertEquals(1.0, zoom.advance(false, 0), TINY);
	}

	@Test
	void exponentialCurvesMirrorEachOtherAndInvert() {
		assertEquals(0.0, Zoom.expOut(0), TINY);
		assertEquals(1.0, Zoom.expOut(1), TINY);
		assertEquals(0.0, Zoom.expIn(0), TINY);
		assertEquals(1.0, Zoom.expIn(1), TINY);
		assertEquals(1024.0 / 1023.0 / 2.0, Zoom.expOut(0.1), TINY, "half-way after a tenth of the time");
		for (double t = 0; t <= 1.0; t += 0.05) {
			assertEquals(1.0 - Zoom.expOut(1.0 - t), Zoom.expIn(t), 1e-9, "one is the other turned round");
			assertEquals(t, Zoom.expOutInverse(Zoom.expOut(t)), 1e-6);
			assertEquals(t, Zoom.expInInverse(Zoom.expIn(t)), 1e-6);
		}
	}

	@Test
	void zoomifyGlideIsTheDefaultAndMovesTheFieldOfView() {
		Zoom zoom = new Zoom();
		// A tenth of a second in: the curve is half-way, so the view is half-way from whole to a quarter.
		double half = 1024.0 / 1023.0 / 2.0;
		assertEquals(1.0 / (1.0 - 0.75 * half), zoom.advance(true, 0.1), 1e-9);
		assertTrue(zoom.advance(true, 0.1) > 2.2, "over half the zoom is done in a fifth of a second");
		assertTrue(zoom.advance(true, 0.3) < 4.0, "and it is still settling at half a second");
		assertEquals(4.0, zoom.advance(true, 0.5), 1e-9, "there after one second");

		// Out takes half a second on the mirror curve: fast first, a soft landing.
		double out = zoom.advance(false, 0.05);
		assertEquals(1.0 / (1.0 - 0.75 * Zoom.expIn(0.9)), out, 1e-9);
		assertTrue(out < 1.61, "half the view is back after a tenth of the way out");
		assertEquals(1.0, zoom.advance(false, 0.45), 1e-9, "out after half a second");
	}

	@Test
	void zoomifyTurnsRoundWithoutAJump() {
		Zoom zoom = new Zoom();
		zoom.advance(true, 0.05);
		double before = zoom.advance(true, 0.05);
		double after = zoom.advance(false, 0.0);
		assertEquals(before, after, 1e-6, "letting go part-way carries on from the same zoom");
		double again = zoom.advance(true, 0.0);
		assertEquals(after, again, 1e-6, "and pressing again too");
	}

	@Test
	void zoomifyFollowsTheWheelAndComesBackFromWhereItWas() {
		Zoom zoom = new Zoom();
		zoom.advance(true, 1.0);
		assertTrue(zoom.scroll(1));
		assertEquals(6.0, zoom.wanted(), 1e-9, "a notch is half as much again");
		double first = zoom.advance(true, 0.05);
		assertEquals(4.0 * Math.pow(1.5, 0.37), first, 1e-9, "the wheel's zoom is followed 37% of the way each twentieth of a second");
		for (int i = 0; i < 100; i++) {
			zoom.advance(true, 0.05);
		}
		assertEquals(6.0, zoom.current(), 1e-6);

		double out = zoom.advance(false, 0.05);
		assertEquals(1.0 / (1.0 + (1.0 / 6.0 - 1.0) * Zoom.expIn(0.9)), out, 1e-6, "the way out starts from the scrolled zoom");
		assertEquals(1.0, zoom.advance(false, 1.0), 1e-9);
		assertEquals(4.0, zoom.advance(true, 1.0), 1e-9, "and the next zoom starts at the zoom level again");
		assertTrue(zoom.scroll(-100));
		assertEquals(1.0, zoom.wanted(), 1e-9, "the wheel stops at no zoom");
	}

	@Test
	void zoomOptionsOnlyCountWhileZoomed() {
		Zoom zoom = new Zoom();
		((BoolSetting) zoom.find("hide-hand")).set(true);
		((BoolSetting) zoom.find("spyglass")).set(true);
		((BoolSetting) zoom.find("cinematic")).set(true);
		assertFalse(zoom.hidesHand() || zoom.spyglass() || zoom.cinematic() || zoom.stopsBobbing());
		zoom.advance(true, 0.01);
		assertTrue(zoom.hidesHand() && zoom.spyglass() && zoom.cinematic() && zoom.stopsBobbing());
	}

	@Test
	void gammaKeepsTheDarknessEffect() {
		assertEquals(10f, Fullbright.brightness(10f, 0f));
		assertEquals(9.5f, Fullbright.brightness(10f, 0.5f));
		assertEquals(0f, Fullbright.brightness(1f, 3f), "never below nothing");
	}
}
