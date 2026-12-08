package dev.glintclient;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import dev.glintclient.config.PoolSetting;
import dev.glintclient.features.TexturePool;
import dev.glintclient.features.TexturePool.End;
import dev.glintclient.features.TexturePool.Mode;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Which slot the Texture Builder places from, and the pool setting with its presets. */
class TexturePoolTest {
	private static boolean[] all() {
		boolean[] usable = new boolean[PoolSetting.SLOTS];
		Arrays.fill(usable, true);
		return usable;
	}

	private static PoolSetting pool(int... slots) {
		PoolSetting pool = new PoolSetting("pool", "Pool", "");
		for (int slot = 0; slot < PoolSetting.SLOTS; slot++) {
			pool.setIn(slot, false);
		}
		for (int slot : slots) {
			pool.setIn(slot, true);
		}
		return pool;
	}

	@Test
	void randomFollowsTheWeights() {
		PoolSetting pool = pool(0, 1, 2);
		pool.setWeight(0, 60);
		pool.setWeight(1, 30);
		pool.setWeight(2, 10);
		TexturePool state = new TexturePool();
		Random random = new Random(7);
		int[] counts = new int[PoolSetting.SLOTS];
		for (int i = 0; i < 20000; i++) {
			counts[state.pick(Mode.RANDOM, pool, all(), 32, End.STAY, random::nextDouble)]++;
		}
		assertEquals(0.6, counts[0] / 20000.0, 0.02);
		assertEquals(0.3, counts[1] / 20000.0, 0.02);
		assertEquals(0.1, counts[2] / 20000.0, 0.02);
		assertEquals(0, counts[3], "a slot out of the pool is never picked");
	}

	@Test
	void randomLeavesOutNoWeightEmptySlotsAndSlotsOutOfThePool() {
		PoolSetting pool = pool(0, 1, 2);
		pool.setWeight(1, 0);
		boolean[] usable = all();
		usable[2] = false;
		TexturePool state = new TexturePool();
		Random random = new Random(1);
		for (int i = 0; i < 200; i++) {
			assertEquals(0, state.pick(Mode.RANDOM, pool, usable, 32, End.STAY, random::nextDouble));
		}
		usable[0] = false;
		assertEquals(-1, state.pick(Mode.RANDOM, pool, usable, 32, End.STAY, random::nextDouble), "nothing to pick is no pick");
	}

	@Test
	void cycleGoesRoundThePoolInOrder() {
		PoolSetting pool = pool(1, 4, 6);
		TexturePool state = new TexturePool();
		int[] expected = {1, 4, 6, 1, 4, 6, 1};
		for (int want : expected) {
			int slot = state.pick(Mode.CYCLE, pool, all(), 32, End.STAY, () -> 0);
			assertEquals(want, slot);
			state.placed(slot);
		}
		// A click that placed nothing doesn't move it on.
		assertEquals(4, state.pick(Mode.CYCLE, pool, all(), 32, End.STAY, () -> 0));
		assertEquals(4, state.pick(Mode.CYCLE, pool, all(), 32, End.STAY, () -> 0));
		boolean[] usable = all();
		usable[4] = false;
		assertEquals(6, state.pick(Mode.CYCLE, pool, usable, 32, End.STAY, () -> 0), "an emptied slot is skipped");
		state.restart();
		assertEquals(1, state.pick(Mode.CYCLE, pool, all(), 32, End.STAY, () -> 0), "starting over begins at the first");
	}

	@Test
	void gradientShiftsFromTheFirstSlotToTheLast() {
		PoolSetting pool = pool(0, 3, 8);
		TexturePool state = new TexturePool();
		Random random = new Random(3);
		int length = 300;
		int[][] thirds = new int[3][PoolSetting.SLOTS];
		for (int i = 0; i < length; i++) {
			int slot = state.pick(Mode.GRADIENT, pool, all(), length, End.STAY, random::nextDouble);
			thirds[i * 3 / length][slot]++;
			state.placed(slot);
		}
		assertTrue(thirds[0][0] > thirds[0][3] && thirds[0][8] == 0, "the first third is mostly the first slot: " + Arrays.toString(thirds[0]));
		assertTrue(thirds[1][3] > thirds[1][0] && thirds[1][3] > thirds[1][8], "the middle mostly the middle slot: " + Arrays.toString(thirds[1]));
		assertTrue(thirds[2][8] > thirds[2][3] && thirds[2][0] == 0, "the last third mostly the last: " + Arrays.toString(thirds[2]));
		assertEquals(8, state.pick(Mode.GRADIENT, pool, all(), length, End.STAY, random::nextDouble), "and it stays there");
	}

	@Test
	void gradientEndsThreeWays() {
		assertEquals(0.0, TexturePool.progress(0, 5, End.STAY));
		assertEquals(0.5, TexturePool.progress(2, 5, End.STAY));
		assertEquals(1.0, TexturePool.progress(4, 5, End.STAY));
		assertEquals(1.0, TexturePool.progress(40, 5, End.STAY));
		assertEquals(1.0, TexturePool.progress(4, 5, End.RESTART));
		assertEquals(0.0, TexturePool.progress(5, 5, End.RESTART), "then from the start");
		assertEquals(1.0, TexturePool.progress(4, 5, End.BACK));
		assertEquals(0.75, TexturePool.progress(5, 5, End.BACK), "then back the way it came");
		assertEquals(0.0, TexturePool.progress(8, 5, End.BACK));
		assertEquals(0.25, TexturePool.progress(9, 5, End.BACK));
	}

	@Test
	void presetsKeepAndBringBackThePool() {
		PoolSetting pool = pool(0, 1);
		pool.setWeight(0, 80);
		assertEquals(0, pool.save("Stone wall"));
		pool.setIn(5, true);
		pool.setWeight(0, 10);
		assertFalse(pool.matches(0));
		assertEquals(1, pool.save("Path"));
		assertEquals(0, pool.save("stone WALL"), "the same name, whatever its capitals, replaces");
		assertEquals(2, pool.presets().size());
		assertEquals(10, pool.presets().get(0).weight()[0]);
		pool.setWeight(0, 99);
		pool.load(1);
		assertEquals(10, pool.weight(0));
		assertTrue(pool.in(5) && pool.matches(1));
		pool.rename(1, "Road");
		assertEquals("Road", pool.presets().get(1).name());
		pool.rename(1, "stone wall");
		assertEquals("Road", pool.presets().get(1).name(), "another preset's name is not taken");
		pool.rename(1, "  ");
		assertEquals("Road", pool.presets().get(1).name(), "nor an empty one");
		assertEquals(-1, pool.save(""));
		assertEquals("Pool 1", pool.freeName());
		pool.remove(0);
		assertEquals(1, pool.presets().size());
	}

	@Test
	void poolSurvivesTheFileAndAReset() {
		PoolSetting pool = pool(2, 7);
		pool.setWeight(2, 35);
		pool.save("Path");
		JsonElement json = JsonParser.parseString(pool.toJson().toString());
		PoolSetting read = new PoolSetting("pool", "Pool", "");
		read.fromJson(json);
		assertTrue(read.in(2) && read.in(7) && !read.in(0));
		assertEquals(35, read.weight(2));
		assertEquals("Path", read.presets().get(0).name());
		assertTrue(read.matches(0));

		read.fromJson(JsonParser.parseString("{\"slots\":[1,2,3]}"));
		assertEquals(35, read.weight(2), "a file of the wrong shape changes nothing");

		read.reset();
		assertTrue(read.in(0) && read.in(8));
		assertEquals(PoolSetting.DEFAULT_WEIGHT, read.weight(2));
		assertEquals(1, read.presets().size(), "a reset keeps the presets");
	}

	@Test
	void weightsStayInRange() {
		PoolSetting pool = new PoolSetting("pool", "Pool", "");
		pool.setWeight(0, 250);
		assertEquals(100, pool.weight(0));
		pool.setWeight(0, -4);
		assertEquals(0, pool.weight(0));
	}
}
