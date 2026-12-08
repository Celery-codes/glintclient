package dev.glintclient;

import dev.glintclient.features.Performance;
import dev.glintclient.perf.FrameMeter;
import dev.glintclient.perf.Tweaks;
import dev.glintclient.perf.Tweaks.Rain;
import dev.glintclient.perf.Tweaks.Tweak;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The parts of the performance tweaks that can be worked out without the game. */
class TweaksTest {
	@AfterEach
	void putBack() {
		Tweaks.all();
		Tweaks.master = false;
	}

	@Test
	void oneSwitchForAllAndOneEachForTheBenchmark() {
		Tweaks.master = false;
		assertFalse(Tweaks.on(Tweak.PARTICLE_LIGHT), "the player's switch is off");
		Tweaks.master = true;
		for (Tweak tweak : Tweak.values()) {
			assertTrue(Tweaks.on(tweak));
		}
		Tweaks.only(Tweak.RAIN_COLUMNS);
		assertTrue(Tweaks.on(Tweak.RAIN_COLUMNS));
		assertFalse(Tweaks.on(Tweak.PARTICLE_LIGHT));
		Tweaks.only(null);
		assertFalse(Tweaks.on(Tweak.RAIN_COLUMNS));
		Tweaks.all();
		assertTrue(Tweaks.on(Tweak.PARTICLE_LIGHT));

		Performance performance = new Performance();
		assertTrue(performance.isEnabled(), "on unless turned off");
		assertTrue(performance.settings().isEmpty(), "nothing to set");
	}

	@Test
	void rainColumnsAreKeptForOneTickInOneBlock() {
		Tweaks.master = true;
		Object level = new Object();
		Tweaks.tick = 100;
		Rain.begin(level, 10, 64, -5, 2);
		int corner = Rain.column(8, -7);
		int middle = Rain.column(10, -5);
		assertEquals(0, corner, "the first column is the lowest x and z");
		assertEquals(12, middle, "five columns a side");
		assertEquals(24, Rain.column(12, -3));
		assertEquals(-1, Rain.column(13, -5), "outside the square");
		assertEquals(-1, Rain.column(10, -8));

		assertFalse(Rain.hasHeight(middle));
		Rain.height(middle, 70);
		Rain.falls(middle, "rain");
		assertTrue(Rain.hasHeight(middle) && Rain.hasFalls(middle));
		assertFalse(Rain.hasLight(middle), "each answer is kept by itself");
		Rain.light(middle, 15);
		assertFalse(Rain.hasHeight(corner), "and each column by itself");

		// The next frame of the same tick, from the same block: still known.
		Rain.begin(level, 10, 64, -5, 2);
		assertTrue(Rain.hasHeight(middle));
		assertEquals(70, Rain.height(middle));
		assertEquals("rain", Rain.falls(middle));
		assertEquals(15, Rain.light(middle));

		// A new tick, a step to the side, another world, another radius: all forgotten.
		Tweaks.tick = 101;
		Rain.begin(level, 10, 64, -5, 2);
		assertFalse(Rain.hasHeight(middle), "a new tick");
		Rain.height(middle, 70);
		Rain.begin(level, 11, 64, -5, 2);
		assertFalse(Rain.hasHeight(Rain.column(11, -5)), "the camera moved a block");
		Rain.height(Rain.column(11, -5), 70);
		Rain.begin(new Object(), 11, 64, -5, 2);
		assertFalse(Rain.hasHeight(Rain.column(11, -5)), "another world");
		Rain.begin(level, 11, 64, -5, 3);
		assertEquals(24, Rain.column(11, -5), "seven columns a side now");
		assertFalse(Rain.hasHeight(24));
	}

	@Test
	void rainIsLeftToTheGameWhenTheTweakIsOff() {
		Tweaks.master = true;
		Tweaks.only(Tweak.PARTICLE_LIGHT);
		Rain.begin(new Object(), 0, 0, 0, 5);
		assertEquals(-1, Rain.column(0, 0));
		Tweaks.all();
		Rain.begin(new Object(), 0, 0, 0, 0);
		assertEquals(-1, Rain.column(0, 0), "no radius, no columns");
	}

	@Test
	void theFrameMeterAveragesAndFindsTheSlowFrames() throws InterruptedException {
		FrameMeter.enable(true);
		for (int i = 0; i < 20; i++) {
			FrameMeter.frame();
			Thread.sleep(i == 10 ? 30 : 2);
		}
		FrameMeter.frame();
		assertEquals(20, FrameMeter.frames(), "the first call only starts the clock");
		assertTrue(FrameMeter.averageMs() >= 2.0 && FrameMeter.averageMs() < 30.0, "got " + FrameMeter.averageMs());
		assertTrue(FrameMeter.onePercentMs() >= 25.0, "the slow frame is the one in a hundred, got " + FrameMeter.onePercentMs());
		FrameMeter.enable(false);
		FrameMeter.frame();
		assertEquals(20, FrameMeter.frames(), "off, nothing is counted");
	}
}
