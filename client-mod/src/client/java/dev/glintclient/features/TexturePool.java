package dev.glintclient.features;

import dev.glintclient.config.PoolSetting;

import java.util.function.DoubleSupplier;

/**
 * Which hotbar slot the Texture Builder places from next. Free of game classes, so it
 * can be tested without the game.
 *
 * <p>A slot can be picked if it is in the pool and holds something to place; the
 * caller says which slots do. With nothing to pick, the answer is -1 and the slot in
 * hand is left alone.
 */
public final class TexturePool {
	public enum Mode {
		RANDOM("Random"),
		CYCLE("Cycle"),
		GRADIENT("Gradient");

		private final String label;

		Mode(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	/** What a gradient does once it has reached its last slot. */
	public enum End {
		STAY("Stay on the last"),
		RESTART("Start over"),
		BACK("Go back the other way");

		private final String label;

		End(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	private static final int SLOTS = PoolSetting.SLOTS;

	/** The slot last picked in cycle mode, or -1 before the first. */
	private int last = -1;
	/** How many blocks have been placed since the gradient began. */
	private int placed;

	/** Begin again: the cycle from the first slot, the gradient from its first end. */
	public void restart() {
		last = -1;
		placed = 0;
	}

	/** A block went down: the cycle and the gradient move on. */
	public void placed(int slot) {
		last = slot;
		placed++;
	}

	public int placedCount() {
		return placed;
	}

	/**
	 * The slot to place from next.
	 *
	 * @param usable   which slots hold something to place
	 * @param length   how many blocks a gradient takes from one end to the other
	 * @param random   numbers from 0 up to but not including 1
	 */
	public int pick(Mode mode, PoolSetting pool, boolean[] usable, int length, End end, DoubleSupplier random) {
		return switch (mode) {
			case RANDOM -> weighted(pool, usable, random);
			case CYCLE -> next(pool, usable, last);
			case GRADIENT -> gradient(pool, usable, placed, length, end, random);
		};
	}

	/** A slot by chance, each as likely as its weight; a weight of nothing is never picked. */
	static int weighted(PoolSetting pool, boolean[] usable, DoubleSupplier random) {
		int total = 0;
		for (int slot = 0; slot < SLOTS; slot++) {
			if (pool.in(slot) && usable[slot]) {
				total += pool.weight(slot);
			}
		}
		if (total <= 0) {
			return -1;
		}
		double roll = random.getAsDouble() * total;
		int fallback = -1;
		for (int slot = 0; slot < SLOTS; slot++) {
			if (!pool.in(slot) || !usable[slot] || pool.weight(slot) <= 0) {
				continue;
			}
			fallback = slot;
			roll -= pool.weight(slot);
			if (roll < 0) {
				return slot;
			}
		}
		return fallback;
	}

	/** The pool's next usable slot after one, going round. */
	static int next(PoolSetting pool, boolean[] usable, int after) {
		for (int step = 1; step <= SLOTS; step++) {
			int slot = Math.floorMod(after + step, SLOTS);
			if (pool.in(slot) && usable[slot]) {
				return slot;
			}
		}
		return -1;
	}

	/**
	 * A slot for a place along the gradient. Between two neighboring slots the choice is
	 * by chance, more and more often the later one, so one texture thins out into the
	 * next instead of changing at a line.
	 */
	static int gradient(PoolSetting pool, boolean[] usable, int placed, int length, End end, DoubleSupplier random) {
		int[] stops = new int[SLOTS];
		int count = 0;
		for (int slot = 0; slot < SLOTS; slot++) {
			if (pool.in(slot) && usable[slot]) {
				stops[count++] = slot;
			}
		}
		if (count == 0) {
			return -1;
		}
		if (count == 1) {
			return stops[0];
		}
		double along = progress(placed, Math.max(2, length), end) * (count - 1);
		int lower = Math.min(count - 2, (int) Math.floor(along));
		double share = along - lower;
		return random.getAsDouble() < share ? stops[lower + 1] : stops[lower];
	}

	/** How far along a gradient is after this many blocks, 0 to 1. */
	public static double progress(int placed, int length, End end) {
		int steps = Math.max(1, length - 1);
		return switch (end) {
			case STAY -> Math.min(1.0, (double) placed / steps);
			case RESTART -> (double) (placed % (steps + 1)) / steps;
			case BACK -> {
				int turn = placed % (steps * 2);
				yield (double) (turn <= steps ? turn : steps * 2 - turn) / steps;
			}
		};
	}
}
