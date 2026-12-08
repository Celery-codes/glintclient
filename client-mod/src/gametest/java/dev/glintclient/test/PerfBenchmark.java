package dev.glintclient.test;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.GlintClient;
import dev.glintclient.perf.FrameMeter;
import dev.glintclient.perf.Tweaks;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.InactivityFpsLimit;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Measures Glint's performance tweaks in the real game, with the performance mods
 * loaded: a handful of fixed scenes, each drawn with a tweak off and on in turn for
 * several rounds. A scene reports its median round: average frame time, the slowest
 * frame in a hundred, and the memory the client thread allocates per frame.
 *
 * <p>Run with {@code GLINT_TEST_ONLY=perf}. {@code GLINT_PERF_SCENES} picks scenes and
 * {@code GLINT_PERF_TWEAKS} picks tweaks (comma separated; {@code none} measures the
 * scenes once, untouched, for profiling; add {@code all} for every tweak together).
 * {@code GLINT_PERF_ROUNDS} and {@code GLINT_PERF_TICKS} change how long it takes. Results go to the log and to
 * {@code perf-benchmark-<GLINT_BENCH_LABEL>.txt} in the run directory.
 */
@SuppressWarnings("UnstableApiUsage")
final class PerfBenchmark {
	private static final int SETTLE_TICKS = 30;
	private static final int MEASURE_TICKS = Integer.parseInt(System.getenv().getOrDefault("GLINT_PERF_TICKS", "100"));
	private static final int ROUNDS = Integer.parseInt(System.getenv().getOrDefault("GLINT_PERF_ROUNDS", "5"));

	/** A place in the test world made to lean on one part of the game. */
	enum Scene {
		EMPTY, ENTITIES, BLOCK_ENTITIES, PARTICLES, TEXT, RAIN
	}

	private final ClientGameTestContext context;
	private final TestSingleplayerContext singleplayer;
	private final StringBuilder report = new StringBuilder();
	private int shots;

	PerfBenchmark(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		this.context = context;
		this.singleplayer = singleplayer;
	}

	void run() {
		context.runOnClient(minecraft -> {
			minecraft.options.enableVsync().set(false);
			minecraft.options.framerateLimit().set(260);
			minecraft.options.inactivityFpsLimit().set(InactivityFpsLimit.MINIMIZED);
			Tweaks.benchmarking = true;
			Tweaks.master = false;
		});
		command("gamemode creative @p");
		command("time set noon");
		command("gamerule advance_time false");
		command("gamerule advance_weather false");
		command("gamerule spawn_mobs false");
		command("weather clear");

		List<Scene> scenes = pick(Scene.values(), System.getenv("GLINT_PERF_SCENES"));
		String wanted = System.getenv("GLINT_PERF_TWEAKS");
		List<Tweaks.Tweak> tweaks = "none".equals(wanted) ? List.of() : pick(Tweaks.Tweak.values(), wanted);
		line(String.format(Locale.ROOT, "%-15s %-22s %9s %9s %9s %9s %11s %11s %7s", "scene", "tweak", "off ms", "on ms", "off 1%", "on 1%",
				"off B/frm", "on B/frm", "change"));
		for (Scene scene : scenes) {
			enter(scene);
			if (tweaks.isEmpty()) {
				double[] alone = measure();
				line(String.format(Locale.ROOT, "%-15s %-22s %9.3f %9s %9.3f %9s %11.0f", scene, "(untouched)", alone[0], "", alone[1], "", alone[2]));
			}
			for (Tweaks.Tweak tweak : tweaks) {
				compare(scene, tweak);
			}
			if (wanted != null && wanted.contains("all")) {
				// Every tweak together against none.
				compare(scene, null);
			}
			leave(scene);
		}
		context.runOnClient(minecraft -> {
			Tweaks.all();
			Tweaks.benchmarking = false;
		});

		String label = System.getenv().getOrDefault("GLINT_BENCH_LABEL", "run");
		Path file = FabricLoader.getInstance().getGameDir().resolve("perf-benchmark-" + label + ".txt");
		try {
			Files.writeString(file, report);
		} catch (IOException e) {
			throw new AssertionError("couldn't write " + file, e);
		}
	}

	private static <E extends Enum<E>> List<E> pick(E[] all, String names) {
		if (names == null || names.isBlank()) {
			return Arrays.asList(all);
		}
		List<E> picked = new ArrayList<>();
		for (String name : names.split(",")) {
			for (E one : all) {
				if (one.name().equalsIgnoreCase(name.strip())) {
					picked.add(one);
				}
			}
		}
		return picked;
	}

	/** The tweak off and on in turn; each side reports its median round. */
	private void compare(Scene scene, Tweaks.Tweak tweak) {
		double[][] off = new double[3][ROUNDS];
		double[][] on = new double[3][ROUNDS];
		for (int round = 0; round < ROUNDS; round++) {
			for (int side = 0; side < 2; side++) {
				// Which side goes first alternates, so neither always follows a warm-up.
				boolean enabled = (side == 0) == (round % 2 == 1);
				context.runOnClient(minecraft -> {
					Tweaks.master = true;
					if (tweak == null && enabled) {
						Tweaks.all();
					} else {
						Tweaks.only(enabled ? tweak : null);
					}
				});
				double[] result = measure();
				for (int i = 0; i < 3; i++) {
					(enabled ? on : off)[i][round] = result[i];
				}
			}
		}
		context.runOnClient(minecraft -> {
			Tweaks.only(null);
			Tweaks.master = false;
		});
		double offMs = median(off[0]);
		double onMs = median(on[0]);
		line(String.format(Locale.ROOT, "%-15s %-22s %9.3f %9.3f %9.3f %9.3f %11.0f %11.0f %+6.1f%%", scene, tweak == null ? "ALL" : tweak, offMs, onMs,
				median(off[1]), median(on[1]), median(off[2]), median(on[2]), (onMs - offMs) / offMs * 100.0));
	}

	/** Average frame milliseconds, the slowest-in-a-hundred frame, and bytes allocated per frame. */
	private double[] measure() {
		context.waitTicks(SETTLE_TICKS);
		context.runOnClient(minecraft -> FrameMeter.enable(true));
		context.waitTicks(MEASURE_TICKS);
		return context.computeOnClient(minecraft -> {
			double[] result = {FrameMeter.averageMs(), FrameMeter.onePercentMs(), FrameMeter.bytesPerFrame()};
			FrameMeter.enable(false);
			return result;
		});
	}

	private static double median(double[] values) {
		double[] sorted = values.clone();
		Arrays.sort(sorted);
		return sorted[sorted.length / 2];
	}

	// --------------------------------------------------------------- scenes

	/** Each scene has its own patch of the flat test world, 160 blocks from the next. */
	private void enter(Scene scene) {
		int x = 1000 + scene.ordinal() * 160;
		command("tp @p " + x + " -60 0 0 12");
		singleplayer.getConnection().waitForChunksRender();
		context.waitTicks(20);
		switch (scene) {
			case ENTITIES -> {
				// 240 animals and villagers in rows ahead, a third of them with a name showing, and some armor stands.
				String[] kinds = {"cow", "pig", "sheep", "villager", "chicken", "iron_golem"};
				for (int row = 0; row < 12; row++) {
					for (int column = 0; column < 20; column++) {
						String kind = kinds[(row + column) % kinds.length];
						String name = column % 3 == 0 ? ",CustomName:\"Bench " + row + "-" + column + "\",CustomNameVisible:1b" : "";
						command("summon minecraft:" + kind + " " + (x - 19 + column * 2) + " -60 " + (4 + row * 2)
								+ " {NoAI:1b,Silent:1b,PersistenceRequired:1b,Tags:[\"bench\"]" + name + "}");
					}
				}
				for (int column = 0; column < 20; column++) {
					command("summon minecraft:armor_stand " + (x - 19 + column * 2) + " -60 3 {Tags:[\"bench\"],ShowArms:1b}");
				}
			}
			case BLOCK_ENTITIES -> {
				command("fill " + (x - 12) + " -60 4 " + (x + 12) + " -60 14 minecraft:chest");
				command("fill " + (x - 12) + " -60 16 " + (x + 12) + " -60 22 minecraft:oak_sign{front_text:{messages:[\"Glint\",\"bench\",\"mark\",\"sign\"]}}");
				command("fill " + (x - 12) + " -60 24 " + (x + 12) + " -60 30 minecraft:red_banner");
				command("fill " + (x - 12) + " -60 32 " + (x + 12) + " -60 36 minecraft:ender_chest");
			}
			case PARTICLES -> {
				command("fill " + (x - 10) + " -60 4 " + (x + 10) + " -60 24 minecraft:campfire");
				command("fill " + (x - 10) + " -60 26 " + (x + 10) + " -60 30 minecraft:torch");
			}
			case TEXT -> {
				command("scoreboard objectives add bench dummy \"Glint benchmark\"");
				command("scoreboard objectives setdisplay sidebar bench");
				for (int i = 0; i < 15; i++) {
					command("scoreboard players set Line_number_" + i + " bench " + (i * 37));
				}
				command("bossbar add glint:bench \"A boss bar with a fairly long name\"");
				command("bossbar set glint:bench players @a");
				context.runOnClient(minecraft -> {
					for (int i = 0; i < 20; i++) {
						minecraft.gui.hud.getChat().addClientSystemMessage(
								Component.literal("<Player" + i + "> a chat line of ordinary length, number " + i + ", to fill the chat"));
					}
				});
				context.getInput().pressKey(InputConstants.KEY_F3);
				// The chat open, so every line is drawn at full strength.
				context.getInput().pressKey(InputConstants.KEY_T);
			}
			case RAIN -> command("weather thunder");
			default -> { }
		}
		context.waitTicks(scene == Scene.PARTICLES ? 120 : 40);
		context.takeScreenshot("perf-" + (++shots) + "-" + scene.name().toLowerCase(Locale.ROOT));
	}

	private void leave(Scene scene) {
		switch (scene) {
			case ENTITIES -> command("kill @e[tag=bench]");
			case TEXT -> {
				context.setScreen(() -> null);
				context.getInput().pressKey(InputConstants.KEY_F3);
				command("scoreboard objectives remove bench");
				command("bossbar remove glint:bench");
				context.runOnClient(minecraft -> minecraft.gui.hud.getChat().clearMessages(true));
			}
			case RAIN -> command("weather clear");
			default -> { }
		}
		context.waitTicks(10);
	}

	private void command(String command) {
		singleplayer.getServer().runCommand(command);
	}

	private void line(String text) {
		GlintClient.LOG.info("[perf benchmark] {}", text);
		report.append(text).append('\n');
	}
}
