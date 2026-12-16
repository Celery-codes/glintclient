package dev.glintclient.test;

import com.mojang.authlib.GameProfile;
import dev.glintclient.GlintClient;
import dev.glintclient.cosmetics.CapeProfiler;
import dev.glintclient.cosmetics.CapeService;
import dev.glintclient.cosmetics.GlintCapes;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.CameraType;
import net.minecraft.client.InactivityFpsLimit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Measures what Glint capes cost in a real game: alone, and in a crowd of players all
 * wearing one, with no Glint cape, the game's stiff cape and the wavy cape. Each case
 * reports the average frame time, the time spent in Glint's cape code per frame and
 * the memory that code allocates per frame.
 *
 * <p>Results go to the log and to {@code cape-benchmark-<label>.txt} in the run
 * directory; the label comes from the {@code GLINT_BENCH_LABEL} environment variable.
 */
@SuppressWarnings("UnstableApiUsage")
final class CapeBenchmark {
	private static final int CROWD = 50;
	private static final int SETTLE_TICKS = 30;
	private static final int MEASURE_TICKS = 100;
	private static final int ROUNDS = 5;

	enum Mode {
		NONE("no Glint cape"), RIGID("stiff cape"), WAVY("wavy cape");

		final String label;

		Mode(String label) {
			this.label = label;
		}
	}

	private final ClientGameTestContext context;
	private final List<UUID> wearers = new ArrayList<>();
	private final List<Integer> bots = new ArrayList<>();
	private final StringBuilder report = new StringBuilder();

	CapeBenchmark(ClientGameTestContext context) {
		this.context = context;
	}

	void run() {
		context.runOnClient(minecraft -> {
			minecraft.options.enableVsync().set(false);
			minecraft.options.framerateLimit().set(260);
			minecraft.options.inactivityFpsLimit().set(InactivityFpsLimit.MINIMIZED);
			minecraft.options.setCameraType(CameraType.THIRD_PERSON_BACK);
			wearers.add(minecraft.player.getUUID());
		});
		line(String.format(Locale.ROOT, "%-8s %-14s %10s %12s %14s %12s", "players", "cape", "frame ms", "cape us/frm", "alloc B/frame", "frames"));

		measureAll(1);
		context.runOnClient(this::spawnCrowd);
		measureAll(CROWD);
		distanceFallback();
		context.runOnClient(minecraft -> {
			for (int id : bots) {
				minecraft.level.removeEntity(id, Entity.RemovalReason.DISCARDED);
			}
			minecraft.options.setCameraType(CameraType.FIRST_PERSON);
		});
		setMode(Mode.NONE);

		String label = System.getenv().getOrDefault("GLINT_BENCH_LABEL", "run");
		Path file = FabricLoader.getInstance().getGameDir().resolve("cape-benchmark-" + label + ".txt");
		try {
			Files.writeString(file, report);
		} catch (IOException e) {
			throw new AssertionError("couldn't write " + file, e);
		}
	}

	/** Only capes in view and within the wavy distance are simulated; the rest are the game's stiff cape. */
	private void distanceFallback() {
		setMode(Mode.WAVY);
		context.waitTicks(10);
		int near = context.computeOnClient(minecraft -> GlintCapes.get().simulatedCapes());
		setWavyDistance(8f);
		context.waitTicks(10);
		int far = context.computeOnClient(minecraft -> GlintCapes.get().simulatedCapes());
		context.takeScreenshot("cape-benchmark-distance-8");
		// Looking away from the crowd: the camera is behind the player, among the nearest of it, so a few are still in view.
		context.runOnClient(minecraft -> minecraft.player.setYRot(minecraft.player.getYRot() + 180f));
		setWavyDistance(32f);
		context.waitTicks(10);
		int behind = context.computeOnClient(minecraft -> GlintCapes.get().simulatedCapes());
		context.runOnClient(minecraft -> minecraft.player.setYRot(minecraft.player.getYRot() - 180f));
		line("simulated capes: " + near + " of " + CROWD + " in view within 32 blocks, " + far + " within 8 blocks, " + behind + " when facing away");
		if (near != CROWD || far < 1 || far >= near || behind > near / 4) {
			throw new AssertionError("Expected fewer capes to be simulated at a shorter distance and out of view: " + near + ", " + far + ", " + behind);
		}
	}

	private void setWavyDistance(float blocks) {
		context.runOnClient(minecraft -> GlintCapes.get().settings().stream().filter(setting -> setting.id().equals("wavy-distance")).findFirst()
				.ifPresent(setting -> ((dev.glintclient.config.FloatSetting) setting).set(blocks)));
	}

	/**
	 * Frame times drift with whatever else the machine is doing, so the three cases take
	 * turns for several rounds and each reports its median round.
	 */
	private void measureAll(int players) {
		Mode[] modes = Mode.values();
		double[][] frameMs = new double[modes.length][ROUNDS];
		double[][] capeMicros = new double[modes.length][ROUNDS];
		double[][] allocated = new double[modes.length][ROUNDS];
		long[] frames = new long[modes.length];
		for (int round = 0; round < ROUNDS; round++) {
			for (Mode mode : modes) {
				setMode(mode);
				context.waitTicks(SETTLE_TICKS);
				context.runOnClient(minecraft -> CapeProfiler.enable(true));
				context.waitTicks(MEASURE_TICKS);
				long[] totals = context.computeOnClient(minecraft -> {
					long[] read = {CapeProfiler.frames(), CapeProfiler.frameNanos(), CapeProfiler.nanos(), CapeProfiler.bytes()};
					CapeProfiler.enable(false);
					return read;
				});
				long drawn = Math.max(1, totals[0]);
				frameMs[mode.ordinal()][round] = totals[1] / 1e6;
				capeMicros[mode.ordinal()][round] = totals[2] / 1e3 / drawn;
				allocated[mode.ordinal()][round] = (double) totals[3] / drawn;
				frames[mode.ordinal()] += drawn;
				if (mode == Mode.WAVY && round == 0) {
					context.takeScreenshot("cape-benchmark-" + players);
				}
			}
		}
		for (Mode mode : modes) {
			int m = mode.ordinal();
			line(String.format(Locale.ROOT, "%-8d %-14s %10.3f %12.1f %14.0f %12d",
					players, mode.label, median(frameMs[m]), median(capeMicros[m]), median(allocated[m]), frames[m]));
		}
	}

	private static double median(double[] values) {
		double[] sorted = values.clone();
		java.util.Arrays.sort(sorted);
		return sorted[sorted.length / 2];
	}

	/** Players in rows ahead of the test player, backs to the camera so every cape is drawn. */
	private void spawnCrowd(Minecraft minecraft) {
		float yaw = minecraft.player.getYRot();
		float sin = Mth.sin(yaw * Mth.DEG_TO_RAD);
		float cos = Mth.cos(yaw * Mth.DEG_TO_RAD);
		for (int i = 0; i < CROWD - 1; i++) {
			int row = i / 7;
			double ahead = 3 + row * 2.2;
			double aside = (i % 7 - 3) * 1.6;
			// A player facing `yaw` looks along (-sin, cos); their right is (-cos, -sin).
			double x = minecraft.player.getX() - sin * ahead - cos * aside;
			double z = minecraft.player.getZ() + cos * ahead - sin * aside;
			UUID uuid = new UUID(0x676c696e74L, i + 1);
			RemotePlayer bot = spawn(minecraft, uuid, "Bot" + (i + 1), -1000 - i, x, minecraft.player.getY(), z, yaw);
			bots.add(bot.getId());
			wearers.add(uuid);
		}
	}

	/**
	 * Add another player to the client's world. Client-side entities get their ids from
	 * the server; these have none, so the caller picks one no real entity will have.
	 */
	static RemotePlayer spawn(Minecraft minecraft, UUID uuid, String name, int id, double x, double y, double z, float yaw) {
		RemotePlayer bot = new Bot(minecraft.level, new GameProfile(uuid, name));
		bot.snapTo(x, y, z, yaw, 0f);
		bot.setYBodyRot(yaw);
		bot.setYHeadRot(yaw);
		bot.setId(id);
		minecraft.level.addEntity(bot);
		return bot;
	}

	/** Another player, with every part of their skin switched on as a real player's would be: the cape among them. */
	private static final class Bot extends RemotePlayer {
		Bot(ClientLevel level, GameProfile profile) {
			super(level, profile);
			getEntityData().set(DATA_PLAYER_MODE_CUSTOMISATION, (byte) 0x7f);
		}
	}

	/** Put everyone in the scene into one of the three cases. */
	private void setMode(Mode mode) {
		context.runOnClient(minecraft -> {
			GlintCapes capes = GlintCapes.get();
			GlintClient.get().features().all().stream().filter(f -> f == capes).findFirst().orElseThrow()
					.enabled.set(mode != Mode.NONE);
			capes.settings().stream().filter(setting -> setting.id().equals("wavy")).findFirst()
					.ifPresent(setting -> ((dev.glintclient.config.BoolSetting) setting).set(mode == Mode.WAVY));
			for (UUID uuid : wearers) {
				capes.equipLocally(uuid, new CapeService.Equip("glint", CapeService.Style.WAVY));
			}
		});
	}

	private void line(String text) {
		GlintClient.LOG.info("[cape benchmark] {}", text);
		report.append(text).append('\n');
	}
}
