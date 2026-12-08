package dev.glintclient.perf;

import java.lang.management.ManagementFactory;
import java.util.Arrays;

/**
 * Times every frame while a benchmark has it switched on: the average, the slowest one
 * in a hundred, and the memory the client thread allocates per frame. Off, it is one
 * field read a frame.
 */
public final class FrameMeter {
	private static final int MAX_FRAMES = 1 << 17;

	private static boolean enabled;
	private static com.sun.management.ThreadMXBean threads;
	private static final long[] nanos = new long[MAX_FRAMES];
	private static int frames;
	private static long last;
	private static long startBytes;
	private static long endBytes;

	private FrameMeter() {
	}

	/** Start measuring from the next frame, or stop. */
	public static void enable(boolean on) {
		if (on) {
			if (threads == null) {
				threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
			}
			frames = 0;
			last = 0;
		}
		enabled = on;
	}

	/** Called once for every frame drawn, on the client thread. */
	public static void frame() {
		if (!enabled) {
			return;
		}
		long now = System.nanoTime();
		long bytes = threads.getCurrentThreadAllocatedBytes();
		if (last == 0) {
			startBytes = bytes;
		} else if (frames < MAX_FRAMES) {
			nanos[frames++] = now - last;
		}
		endBytes = bytes;
		last = now;
	}

	public static int frames() {
		return frames;
	}

	/** Average frame time in milliseconds. */
	public static double averageMs() {
		if (frames == 0) {
			return 0;
		}
		long total = 0;
		for (int i = 0; i < frames; i++) {
			total += nanos[i];
		}
		return total / 1e6 / frames;
	}

	/** The frame time that one frame in a hundred is slower than, in milliseconds. */
	public static double onePercentMs() {
		if (frames == 0) {
			return 0;
		}
		long[] sorted = Arrays.copyOf(nanos, frames);
		Arrays.sort(sorted);
		return sorted[Math.min(frames - 1, (int) (frames * 0.99))] / 1e6;
	}

	/** Bytes the client thread allocated per frame. */
	public static double bytesPerFrame() {
		return frames == 0 ? 0 : (double) (endBytes - startBytes) / frames;
	}
}
