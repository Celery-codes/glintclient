package dev.glintclient.notes;

/**
 * A number of items as stacks, shulker boxes and double chests. Free of game classes.
 *
 * <p>A shulker box holds 27 stacks and a double chest 54, whatever the stack is: 64 for
 * most things, 16 for ender pearls, signs and the like, 1 for tools and other things
 * that don't stack.
 */
public final class Stacks {
	/** The biggest container a count is broken into. */
	public enum Top {
		STACKS("Stacks", 0),
		SHULKERS("Shulker boxes", 27),
		DOUBLE_CHESTS("Double chests", 54);

		public final String label;
		/** How many stacks one holds; 0 for stacks themselves. */
		final int stacks;

		Top(String label, int stacks) {
			this.label = label;
			this.stacks = stacks;
		}
	}

	public static final int[] SIZES = {64, 16, 1};

	private Stacks() {
	}

	/**
	 * A count in words, biggest first, leaving out what there is none of:
	 * 5000 at 64 a stack is "2 shulker boxes + 24 stacks + 8".
	 */
	public static String describe(long count, int stackSize, Top top) {
		if (count <= 0) {
			return "0";
		}
		int size = Math.max(1, stackSize);
		long stacks = count / size;
		long loose = count % size;
		long containers = 0;
		if (top.stacks > 0) {
			containers = stacks / top.stacks;
			stacks %= top.stacks;
		}
		StringBuilder out = new StringBuilder();
		if (containers > 0) {
			out.append(containers).append(top == Top.SHULKERS
					? containers == 1 ? " shulker box" : " shulker boxes"
					: containers == 1 ? " double chest" : " double chests");
		}
		if (stacks > 0) {
			plus(out);
			// Things that don't stack are counted as themselves.
			out.append(stacks).append(size == 1 ? "" : stacks == 1 ? " stack" : " stacks");
		}
		if (loose > 0) {
			plus(out);
			out.append(loose);
		}
		return out.toString();
	}

	private static void plus(StringBuilder out) {
		if (out.length() > 0) {
			out.append(" + ");
		}
	}

	/** How many slots a count fills: whole stacks, and one more for what is left over. */
	public static long slots(long count, int stackSize) {
		int size = Math.max(1, stackSize);
		return count <= 0 ? 0 : (count + size - 1) / size;
	}
}
