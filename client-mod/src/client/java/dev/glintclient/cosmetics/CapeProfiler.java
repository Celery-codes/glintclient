package dev.glintclient.cosmetics;

import java.lang.management.ManagementFactory;

/**
 * Measures what Glint's capes cost: the time spent in Glint's cape code and the memory
 * it allocates, summed until {@link #reset}. Off unless a test turns it on; when off
 * each hook is one field read.
 *
 * <p>Only the client thread is measured (ticking and drawing both happen there), so the
 * counters need no locking and the allocation count is exact for that thread.
 */
public final class CapeProfiler {
	private static boolean enabled;
	private static com.sun.management.ThreadMXBean threads;
	private static long startNanos;
	private static long startBytes;
	private static long nanos;
	private static long bytes;
	private static long sections;
	private static long frames;
	private static long firstFrameNanos;
	private static long lastFrameNanos;

	private CapeProfiler() {
	}

	/** Start (or stop) measuring. Starting clears the counters. */
	public static void enable(boolean on) {
		if (on && threads == null) {
			threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
		}
		enabled = on;
		reset();
	}

	public static void reset() {
		nanos = 0;
		bytes = 0;
		sections = 0;
		frames = 0;
	}

	/** Called once for every frame drawn, so costs can be given per frame. */
	public static void frame() {
		if (enabled) {
			lastFrameNanos = System.nanoTime();
			if (frames++ == 0) {
				firstFrameNanos = lastFrameNanos;
			}
		}
	}

	/** Frames drawn since the last reset. */
	public static long frames() {
		return frames;
	}

	/** Average time from one frame to the next since the last reset, in nanoseconds. */
	public static long frameNanos() {
		return frames < 2 ? 0 : (lastFrameNanos - firstFrameNanos) / (frames - 1);
	}

	/** Entering a piece of cape code. Sections don't nest. */
	public static void enter() {
		if (enabled) {
			startBytes = threads.getCurrentThreadAllocatedBytes();
			startNanos = System.nanoTime();
		}
	}

	public static void exit() {
		if (enabled) {
			nanos += System.nanoTime() - startNanos;
			bytes += threads.getCurrentThreadAllocatedBytes() - startBytes;
			sections++;
		}
	}

	/** Nanoseconds spent in cape code since the last reset. */
	public static long nanos() {
		return nanos;
	}

	/** Bytes allocated by cape code since the last reset. */
	public static long bytes() {
		return bytes;
	}

	/** How many times cape code ran since the last reset. */
	public static long sections() {
		return sections;
	}
}
