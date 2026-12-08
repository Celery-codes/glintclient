package org.polyfrost.oneconfig.utils.v1;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/** A shared pool of background threads for mods' slow work. */
public final class Multithreading {
	private static final AtomicInteger count = new AtomicInteger();
	private static final ExecutorService pool = Executors.newCachedThreadPool(task -> {
		Thread thread = new Thread(task, "Glint OneConfig worker " + count.incrementAndGet());
		// Never keeps the game from closing.
		thread.setDaemon(true);
		return thread;
	});

	private Multithreading() {
	}

	public static Future<?> submit(Runnable task) {
		return pool.submit(task);
	}

	public static void runAsync(Runnable task) {
		pool.execute(task);
	}
}
