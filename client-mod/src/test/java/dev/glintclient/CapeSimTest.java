package dev.glintclient;

import dev.glintclient.cosmetics.CapeSim;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The wavy cape's simulation, without the game: it must settle, stay off the body and stay sane. */
class CapeSimTest {
	private static final float SPRINT_LEAN = 85f;

	private static CapeSim.Feel feel(float flow, float wind, float wave) {
		CapeSim.Feel feel = new CapeSim.Feel();
		feel.flow = flow;
		feel.wind = wind;
		feel.wave = wave;
		return feel;
	}

	private static CapeSim.Motion moving(float lean, float flap, float side, float turn, float speed) {
		CapeSim.Motion motion = new CapeSim.Motion();
		motion.lean = lean;
		motion.flap = flap;
		motion.side = side;
		motion.turn = turn;
		motion.speed = speed;
		return motion;
	}

	private static final CapeSim.Motion STILL = moving(0, 0, 0, 0, 0);

	private static void run(CapeSim sim, CapeSim.Motion motion, CapeSim.Feel feel, int ticks) {
		for (int i = 0; i < ticks; i++) {
			sim.tick(motion, feel);
			assertSane(sim);
		}
	}

	/** Every row is a real number, off the body, below the one above it, and one segment further along. */
	private static void assertSane(CapeSim sim) {
		float segment = 16f / CapeSim.SEGMENTS;
		for (float alpha : new float[] {0f, 0.5f, 1f}) {
			for (int i = 0; i <= CapeSim.SEGMENTS; i++) {
				float x = sim.x(i, alpha);
				float y = sim.y(i, alpha);
				float z = sim.z(i, alpha);
				assertTrue(Float.isFinite(x) && Float.isFinite(y) && Float.isFinite(z), "row " + i + " is a number");
				assertTrue(z >= 0f, "row " + i + " is not inside the body (z=" + z + ")");
				if (i > 0) {
					assertTrue(z >= sim.z(i - 1, alpha), "the cape only ever leans away from the back");
					double dx = x - sim.x(i - 1, alpha);
					double dy = y - sim.y(i - 1, alpha);
					double dz = z - sim.z(i - 1, alpha);
					double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
					// Blending two ticks can shorten a segment a little, never stretch it.
					assertTrue(length <= segment + 1e-3 && length > segment * 0.7, "segment " + i + " keeps its length, got " + length);
				}
			}
		}
	}

	@Test
	void hangsAtRestJustOffTheBack() {
		CapeSim sim = new CapeSim();
		run(sim, STILL, feel(0.6f, 0f, 0f), 40);
		assertEquals(0f, sim.restlessness(), 1e-4f, "with no wind or waves a still cape is still");
		float hem = sim.z(CapeSim.SEGMENTS, 1f);
		assertTrue(hem > 0.5f && hem < 4f, "the hem hangs a little off the back, got " + hem);
		assertEquals(0f, sim.x(CapeSim.SEGMENTS, 1f), 1e-4f, "and straight down");
	}

	@Test
	void streamsOutWhenSprintingAndSettlesAfterStopping() {
		for (float flow : new float[] {0f, 0.6f, 1f}) {
			CapeSim sim = new CapeSim();
			CapeSim.Feel feel = feel(flow, 0f, 0f);
			run(sim, STILL, feel, 10);
			float rest = sim.z(CapeSim.SEGMENTS, 1f);
			run(sim, moving(SPRINT_LEAN, 0, 0, 0, 0.28f), feel, 60);
			float streaming = sim.z(CapeSim.SEGMENTS, 1f);
			assertTrue(streaming > rest + 6f, "sprinting lifts the hem well out behind (flow " + flow + "): " + streaming);
			// The hem trails the shoulders: the cape curves, it isn't a board.
			float top = sim.z(1, 1f);
			assertTrue(streaming / CapeSim.SEGMENTS > top * 1.2f, "the cape curves outward toward the hem");

			run(sim, STILL, feel, 80);
			assertTrue(sim.restlessness() < 2e-3f, "four seconds after stopping the cape has settled (flow " + flow + "): " + sim.restlessness());
			assertEquals(rest, sim.z(CapeSim.SEGMENTS, 1f), 0.05f, "back where it hangs at rest");
		}
	}

	@Test
	void looserClothTakesLongerToSettle() {
		CapeSim stiff = new CapeSim();
		CapeSim loose = new CapeSim();
		CapeSim.Motion sprint = moving(SPRINT_LEAN, 0, 0, 0, 0.28f);
		run(stiff, sprint, feel(0f, 0f, 0f), 40);
		run(loose, sprint, feel(1f, 0f, 0f), 40);
		run(stiff, STILL, feel(0f, 0f, 0f), 15);
		run(loose, STILL, feel(1f, 0f, 0f), 15);
		// A swinging cape passes through moments of no speed, so compare a stretch of ticks.
		float stiffMotion = 0f;
		float looseMotion = 0f;
		for (int i = 0; i < 20; i++) {
			stiff.tick(STILL, feel(0f, 0f, 0f));
			loose.tick(STILL, feel(1f, 0f, 0f));
			stiffMotion += stiff.restlessness();
			looseMotion += loose.restlessness();
		}
		assertTrue(looseMotion > stiffMotion * 2f,
				"loose cloth is still swinging when stiff cloth has stopped: " + looseMotion + " against " + stiffMotion);
	}

	@Test
	void swingsToTheSideItTrailsAndAwayFromATurn() {
		CapeSim sim = new CapeSim();
		CapeSim.Feel feel = feel(0.6f, 0f, 0f);
		run(sim, STILL, feel, 5);
		run(sim, moving(0, 0, 30f, 0, 0.2f), feel, 30);
		assertTrue(sim.x(CapeSim.SEGMENTS, 1f) > 1f, "trailing to the right swings the hem right");
		run(sim, STILL, feel, 80);
		assertEquals(0f, sim.x(CapeSim.SEGMENTS, 1f), 0.05f);
		// Turning clockwise throws the hem the other way, to the player's left.
		run(sim, moving(0, 0, 0, 20f, 0), feel, 6);
		assertTrue(sim.x(CapeSim.SEGMENTS, 1f) < -1f, "a clockwise turn swings the hem left");
	}

	@Test
	void jumpingPressesTheCapeDownAndFallingLiftsIt() {
		CapeSim sim = new CapeSim();
		CapeSim.Feel feel = feel(0.6f, 0f, 0f);
		run(sim, STILL, feel, 10);
		float rest = sim.z(CapeSim.SEGMENTS, 1f);
		run(sim, moving(0, -6f, 0, 0, 0), feel, 10);
		assertTrue(sim.z(CapeSim.SEGMENTS, 1f) < rest, "rising presses the cape toward the back");
		run(sim, moving(0, 30f, 0, 0, 0), feel, 20);
		assertTrue(sim.z(CapeSim.SEGMENTS, 1f) > rest + 4f, "falling lifts it");
	}

	@Test
	void staysSaneUnderTheWildestInput() {
		CapeSim sim = new CapeSim();
		CapeSim.Feel feel = feel(1f, 1f, 1f);
		java.util.Random random = new java.util.Random(7);
		for (int i = 0; i < 4000; i++) {
			CapeSim.Motion motion = moving(random.nextFloat() * 150f, random.nextFloat() * 90f - 40f,
					random.nextFloat() * 80f - 40f, random.nextFloat() * 360f - 180f, random.nextFloat() * 2f);
			motion.gust = random.nextFloat();
			sim.tick(motion, feel);
			assertSane(sim);
			assertTrue(sim.restlessness() < 1.5f, "no segment ever whips round faster than it could");
		}
		// And calms down again afterwards.
		run(sim, STILL, feel(0.6f, 0f, 0f), 120);
		assertTrue(sim.restlessness() < 1e-3f);
	}

	@Test
	void windAndWavesKeepAStillCapeAliveButGentle() {
		CapeSim sim = new CapeSim();
		CapeSim.Feel feel = feel(0.6f, 1f, 1f);
		run(sim, STILL, feel, 100);
		float least = Float.MAX_VALUE;
		float most = 0f;
		for (int i = 0; i < 200; i++) {
			sim.tick(STILL, feel);
			least = Math.min(least, sim.z(CapeSim.SEGMENTS, 1f));
			most = Math.max(most, sim.z(CapeSim.SEGMENTS, 1f));
		}
		assertTrue(most - least > 0.2f, "the hem moves in the breeze");
		assertTrue(most - least < 4f, "but only stirs: " + (most - least));
	}

	@Test
	void aCapeThatComesBackIntoViewStartsWhereItShouldBe() {
		CapeSim sim = new CapeSim();
		CapeSim.Feel feel = feel(0.6f, 0f, 0f);
		run(sim, moving(SPRINT_LEAN, 0, 0, 0, 0.28f), feel, 1);
		// The first tick places it for the movement outright, at both ends of the blend.
		assertTrue(sim.z(CapeSim.SEGMENTS, 0f) > 6f, "no swing up from rest on the first frame");
		assertEquals(sim.z(CapeSim.SEGMENTS, 0f), sim.z(CapeSim.SEGMENTS, 1f), 1e-5f);
		sim.reset();
		assertTrue(sim.z(CapeSim.SEGMENTS, 1f) < 4f);
	}
}
