package dev.glintclient;

import dev.glintclient.features.Speed;
import dev.glintclient.features.Speed.FuseUnit;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The arithmetic of the velocity HUD and the TNT timer. */
class SpeedTest {
	@Test
	void speedIsDistanceATickTimesTwenty() {
		assertEquals(4.32, Speed.perSecond(0.216), 1e-9, "walking");
		assertEquals(-20.0, Speed.perSecond(-1.0), 1e-9, "falling is below zero");
		assertEquals(0.0, Speed.perSecond(9.0), "a teleport is not movement");
		assertEquals(5.0, Speed.horizontal(3, 4), 1e-9);
		assertEquals(13.0, Speed.total(3, 12, 4), 1e-9);
		assertEquals(36.0, Speed.kilometresPerHour(10), 1e-9);
	}

	@Test
	void numbersAreWrittenFromTheirStep() {
		assertEquals("5.61", Speed.number(Speed.step(5.613, 2), 2));
		assertEquals("5.6", Speed.number(Speed.step(5.613, 1), 1));
		assertEquals("6", Speed.number(Speed.step(5.613, 0), 0));
		assertEquals("0.05", Speed.number(Speed.step(0.049, 2), 2));
		assertEquals("-3.9", Speed.number(Speed.step(-3.92, 1), 1));
		assertEquals("0.0", Speed.number(Speed.step(-0.01, 1), 1), "never minus zero");
		assertEquals(Speed.step(5.61, 1), Speed.step(5.64, 1), "the same text is the same step");
	}

	@Test
	void smoothingFollowsGraduallyAndNoneFollowsAtOnce() {
		Speed.Track sharp = new Speed.Track();
		sharp.add(0, 0);
		sharp.add(10, 0);
		assertEquals(10.0, sharp.value(), 1e-9);

		Speed.Track smooth = new Speed.Track();
		smooth.add(0, 0.5);
		smooth.add(10, 0.5);
		assertTrue(smooth.value() > 0.5 && smooth.value() < 2, "one tick in is a small part of the way, got " + smooth.value());
		for (int i = 0; i < 9; i++) {
			smooth.add(10, 0.5);
		}
		// After the smoothing time, 1 - 1/e of the way.
		assertEquals(10 * (1 - Math.exp(-1)), smooth.value(), 0.01);
		for (int i = 0; i < 200; i++) {
			smooth.add(10, 0.5);
		}
		assertEquals(10.0, smooth.value(), 0.001);
		for (int i = 0; i < 400; i++) {
			smooth.add(0, 0.5);
		}
		assertEquals(0.0, smooth.value(), "and settles on nothing exactly");
	}

	@Test
	void peakIsTheFastestUntilReset() {
		Speed.Track track = new Speed.Track();
		track.add(3, 0);
		track.add(8, 0);
		track.add(-12, 0);
		track.add(2, 0);
		assertEquals(12.0, track.peak(), "the peak of a speed below zero is its size");
		track.resetPeak();
		assertEquals(2.0, track.peak(), "reset starts from the speed now");
		track.clear();
		assertEquals(0.0, track.peak());
	}

	@Test
	void historyKeepsTheLastTicksOldestFirst() {
		Speed.Track track = new Speed.Track();
		track.remember(4);
		for (int i = 1; i <= 3; i++) {
			track.add(i, 0);
		}
		assertEquals(3, track.samples());
		assertEquals(1f, track.sample(0));
		assertEquals(3f, track.sample(2));
		for (int i = 4; i <= 6; i++) {
			track.add(i, 0);
		}
		assertEquals(4, track.samples());
		assertEquals(3f, track.sample(0));
		assertEquals(6f, track.sample(3));
		assertEquals(6f, track.highest());
		track.remember(8);
		assertEquals(0, track.samples(), "another length starts the graph again");
	}

	@Test
	void fuseTextRoundsUpInItsUnit() {
		assertEquals("4.0", Speed.fuseText(Speed.fuseStep(80, FuseUnit.SECONDS, 1), FuseUnit.SECONDS, 1, false));
		assertEquals("3.9", Speed.fuseText(Speed.fuseStep(77.2, FuseUnit.SECONDS, 1), FuseUnit.SECONDS, 1, false));
		assertEquals("0.1", Speed.fuseText(Speed.fuseStep(0.3, FuseUnit.SECONDS, 1), FuseUnit.SECONDS, 1, false), "not nothing until it is");
		assertEquals("0.0", Speed.fuseText(Speed.fuseStep(0, FuseUnit.SECONDS, 1), FuseUnit.SECONDS, 1, false));
		assertEquals("4", Speed.fuseText(Speed.fuseStep(61, FuseUnit.SECONDS, 0), FuseUnit.SECONDS, 0, false));
		assertEquals("3.05s", Speed.fuseText(Speed.fuseStep(61, FuseUnit.SECONDS, 2), FuseUnit.SECONDS, 2, true));
		assertEquals("3050ms", Speed.fuseText(Speed.fuseStep(61, FuseUnit.MILLISECONDS, 0), FuseUnit.MILLISECONDS, 0, true));
		assertEquals("61t", Speed.fuseText(Speed.fuseStep(61, FuseUnit.TICKS, 0), FuseUnit.TICKS, 0, true));
		assertEquals("60.5", Speed.fuseText(Speed.fuseStep(60.5, FuseUnit.TICKS, 1), FuseUnit.TICKS, 1, false));
	}

	@Test
	void fuseColorGoesFromOneToTheOtherThroughYellow() {
		int green = 0xFF55FF55;
		int red = 0xFFFF5555;
		assertEquals(green, Speed.fuseColor(green, red, 1f));
		assertEquals(red, Speed.fuseColor(green, red, 0f));
		int middle = Speed.fuseColor(green, red, 0.5f);
		assertTrue((middle >> 16 & 0xFF) > 0xF0 && (middle >> 8 & 0xFF) > 0xF0 && (middle & 0xFF) < 0x60,
				"half-way from green to red is yellow, got " + Integer.toHexString(middle));
		assertEquals(green, Speed.fuseColor(green, red, 3f), "more than full is full");
		assertEquals(0xFF808080, Speed.fuseColor(0xFFFFFFFF, 0xFF000000, 0.5f) & 0xFFFEFEFE | 0x00000000, "grays blend plainly");
	}

	@Test
	void warningTicksSpeedUp() {
		assertEquals(20, Speed.beepGap(1f));
		assertEquals(2, Speed.beepGap(0f));
		assertTrue(Speed.beepGap(0.5f) < Speed.beepGap(0.8f));
	}
}
