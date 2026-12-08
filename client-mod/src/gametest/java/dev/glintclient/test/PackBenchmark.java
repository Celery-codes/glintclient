package dev.glintclient.test;

import dev.glintclient.GlintClient;
import dev.glintclient.perf.FrameMeter;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.InactivityFpsLimit;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.world.level.levelgen.Heightmap;

import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;

/**
 * Measures the game as a whole with whatever mods are loaded, for comparing one set of
 * mods with another: how long the game takes to start and to make a world, frame times
 * standing still high up and on the ground, among animals, and flying into new land,
 * how long new land takes to appear, the server's tick time, and memory.
 *
 * <p>Run with {@code GLINT_TEST_ONLY=pack}; the mods come from {@code -Dfabric.addMods}.
 * One line of results is added to the file named by {@code GLINT_PACK_OUT}, labelled
 * {@code GLINT_BENCH_LABEL}. The world is an ordinary one from a fixed seed.
 */
@SuppressWarnings("UnstableApiUsage")
final class PackBenchmark {
	private static final int MEASURE_TICKS = Integer.parseInt(System.getenv().getOrDefault("GLINT_PERF_TICKS", "200"));
	/** Blocks a tick the player is carried along x while held in the air; negative for not held. */
	private static double carry = -1;
	private static boolean hooked;

	private final ClientGameTestContext context;
	private final StringBuilder out = new StringBuilder();

	PackBenchmark(ClientGameTestContext context) {
		this.context = context;
	}

	void run() {
		long startupMs = ManagementFactory.getRuntimeMXBean().getUptime();
		// Whatever a mod or Glint's setup put up first, the test starts from the title screen.
		context.waitTicks(40);
		context.runOnClient(minecraft -> {
			GlintClient.get().settings().setupDone(true);
			minecraft.setScreenAndShow(new TitleScreen());
			minecraft.options.enableVsync().set(false);
			minecraft.options.framerateLimit().set(260);
			minecraft.options.inactivityFpsLimit().set(InactivityFpsLimit.MINIMIZED);
			minecraft.options.renderDistance().set(12);
			minecraft.options.simulationDistance().set(8);
		});
		context.waitTicks(20);
		put("label", System.getenv().getOrDefault("GLINT_BENCH_LABEL", "run"));
		put("mods", FabricLoader.getInstance().getAllMods().size());
		put("startup_s", startupMs / 1000.0);

		long before = System.nanoTime();
		try (TestSingleplayerContext singleplayer = context.worldBuilder().setUseConsistentSettings(false).adjustSettings(state -> {
			state.setSeed("8675309");
			state.setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE);
			state.setAllowCommands(true);
		}).create()) {
			waitRendered();
			put("world_s", (System.nanoTime() - before) / 1e9);
			command(singleplayer, "time set noon");
			command(singleplayer, "gamerule advance_time false");
			command(singleplayer, "gamerule advance_weather false");
			command(singleplayer, "gamerule spawn_mobs false");
			command(singleplayer, "weather clear");
			command(singleplayer, "kill @e[type=!player]");

			// High up, looking out over the land.
			command(singleplayer, "tp @p 0 140 0 -45 15");
			fly(0);
			settle(singleplayer);
			measure("high");
			context.takeScreenshot("pack-high");
			fly(-1);

			// On the ground.
			int ground = singleplayer.getServer().computeOnServer(server ->
					server.overworld().getHeight(Heightmap.Types.MOTION_BLOCKING, 0, 0));
			command(singleplayer, "tp @p 0 " + (ground + 1) + " 0 -45 0");
			settle(singleplayer);
			measure("ground");
			context.takeScreenshot("pack-ground");

			// Among animals that think and walk.
			String[] kinds = {"cow", "pig", "sheep", "chicken", "villager"};
			for (int i = 0; i < 150; i++) {
				command(singleplayer, "summon minecraft:" + kinds[i % kinds.length] + " " + (8 + i % 15) + " " + (ground + 2) + " " + (8 + i / 15)
						+ " {PersistenceRequired:1b,Silent:1b,Tags:[\"bench\"]}");
			}
			context.waitTicks(60);
			measure("animals");
			put("animals_mspt", singleplayer.getServer().computeOnServer(server -> server.getAverageTickTimeNanos() / 1e6));
			context.takeScreenshot("pack-animals");
			command(singleplayer, "kill @e[tag=bench]");
			command(singleplayer, "kill @e[type=item]");

			// Flying into land that has never been made, 30 blocks a second.
			command(singleplayer, "tp @p 0 140 0 -90 15");
			fly(0);
			settle(singleplayer);
			fly(1.5);
			context.waitTicks(20);
			measure("fly");
			put("fly_blocks", context.computeOnClient(minecraft -> minecraft.player.getX()));
			context.takeScreenshot("pack-fly");
			put("fly_mspt", singleplayer.getServer().computeOnServer(server -> server.getAverageTickTimeNanos() / 1e6));
			fly(0);
			long caught = System.nanoTime();
			waitRendered();
			put("fly_catchup_s", (System.nanoTime() - caught) / 1e9);

			// How long new land takes to appear, twice.
			double total = 0;
			for (int i = 1; i <= 2; i++) {
				long from = System.nanoTime();
				command(singleplayer, "tp @p " + (i * 6000) + " 140 " + (i * 6000) + " -45 15");
				context.waitTicks(5);
				waitRendered();
				total += (System.nanoTime() - from) / 1e9;
			}
			put("newland_s", total / 2);

			System.gc();
			context.waitTicks(10);
			Runtime runtime = Runtime.getRuntime();
			put("heap_mb", (runtime.totalMemory() - runtime.freeMemory()) / 1048576.0);
			long gcMs = 0;
			for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
				gcMs += Math.max(0, gc.getCollectionTime());
			}
			put("gc_s", gcMs / 1000.0);
		}

		String file = System.getenv("GLINT_PACK_OUT");
		String line = "{" + out + "}";
		GlintClient.LOG.info("[pack benchmark] {}", line);
		if (file != null) {
			try {
				Files.writeString(Path.of(file), line + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
			} catch (IOException e) {
				throw new AssertionError("couldn't write " + file, e);
			}
		}
	}

	/**
	 * Wait until the land around the player has arrived and been drawn: nothing left to
	 * build, and no new chunk for a second. (The game test's own wait wants a full square
	 * of chunks, which never comes at this view distance.) The second of quiet is part of
	 * every wait alike.
	 */
	private void waitRendered() {
		int last = -1;
		int quiet = 0;
		for (int waited = 0; waited < 6000; waited += 5) {
			context.waitTicks(5);
			int[] now = context.computeOnClient(minecraft -> new int[] {
					minecraft.level.getChunkSource().getLoadedChunksCount(), minecraft.levelRenderer.hasRenderedAllSections() ? 1 : 0});
			quiet = now[0] == last && now[1] == 1 && now[0] > 50 ? quiet + 5 : 0;
			last = now[0];
			if (quiet >= 20) {
				return;
			}
		}
		throw new AssertionError("the land never finished arriving: " + last + " chunks");
	}

	private void settle(TestSingleplayerContext singleplayer) {
		context.waitTicks(10);
		waitRendered();
		// A screen a mod has put up (a welcome, a warning) would be measured in place of the game.
		context.runOnClient(minecraft -> {
			if (minecraft.gui.screen() != null) {
				minecraft.setScreenAndShow(null);
			}
		});
		context.waitTicks(60);
	}

	private void measure(String name) {
		context.runOnClient(minecraft -> FrameMeter.enable(true));
		context.waitTicks(MEASURE_TICKS);
		double[] result = context.computeOnClient(minecraft -> {
			// A minimized or covered window is held to a few frames a second: such a reading is no reading.
			double[] read = {FrameMeter.averageMs(), FrameMeter.onePercentMs(), FrameMeter.bytesPerFrame(), FrameMeter.frames(),
					minecraft.getWindow().isIconified() ? 1 : 0, minecraft.getWindow().isFocused() ? 1 : 0};
			FrameMeter.enable(false);
			return read;
		});
		if (result[3] == 0) {
			throw new AssertionError("no frames were counted in " + name);
		}
		put(name + "_ms", result[0]);
		put(name + "_1pct_ms", result[1]);
		put(name + "_kb", result[2] / 1024.0);
		put(name + "_minimized", (int) result[4]);
		put(name + "_focused", (int) result[5]);
	}

	private void fly(double speed) {
		context.runOnClient(minecraft -> {
			carry = speed;
			if (!hooked) {
				hooked = true;
				ClientTickEvents.END_CLIENT_TICK.register(client -> {
					if (carry >= 0 && client.player != null) {
						client.player.getAbilities().flying = true;
						client.player.setDeltaMovement(carry, 0, 0);
					}
				});
			}
		});
	}

	private static void command(TestSingleplayerContext singleplayer, String command) {
		singleplayer.getServer().runCommand(command);
	}

	private void put(String key, Object value) {
		if (!out.isEmpty()) {
			out.append(", ");
		}
		out.append('"').append(key).append("\": ");
		if (value instanceof Double number) {
			out.append(String.format(Locale.ROOT, "%.3f", number));
		} else if (value instanceof Number) {
			out.append(value);
		} else {
			out.append('"').append(value).append('"');
		}
	}
}
