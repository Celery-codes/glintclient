package dev.glintclient.test;

import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import dev.glintclient.GlintClient;
import dev.glintclient.config.ConfigStore;
import dev.glintclient.cosmetics.CapeService;
import dev.glintclient.cosmetics.GlintCapes;
import dev.glintclient.feature.Feature;
import dev.glintclient.features.Hitboxes;
import dev.glintclient.perf.FrameMeter;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.InactivityFpsLimit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Measures what Glint itself costs in the real game, with the performance mods loaded:
 * the same scene drawn with every Glint feature off, with a player's own set of
 * features, and with every feature on, in turn for several rounds. Each reports its
 * median round: average frame time, the slowest frame in a hundred, and the memory the
 * client thread allocates per frame.
 *
 * <p>Run with {@code GLINT_TEST_ONLY=overhead}. {@code GLINT_OVERHEAD_CONFIG} is a
 * glintclient.json to use as the player's set (the defaults if absent),
 * {@code GLINT_OVERHEAD_SCENES} and {@code GLINT_OVERHEAD_MODES} pick scenes and modes
 * (one mode alone is for profiling), {@code GLINT_OVERHEAD_WINDOW} (such as 1920x1080) the
 * window's size, {@code GLINT_PERF_ROUNDS} and
 * {@code GLINT_PERF_TICKS} change how long it takes. Results go to the log and to
 * {@code overhead-benchmark-<GLINT_BENCH_LABEL>.txt} in the run directory.
 */
@SuppressWarnings("UnstableApiUsage")
final class OverheadBenchmark {
	private static final int SETTLE_TICKS = Integer.parseInt(System.getenv().getOrDefault("GLINT_PERF_SETTLE", "30"));
	private static final int MEASURE_TICKS = Integer.parseInt(System.getenv().getOrDefault("GLINT_PERF_TICKS", "100"));
	private static final int ROUNDS = Integer.parseInt(System.getenv().getOrDefault("GLINT_PERF_ROUNDS", "5"));
	private static final int CROWD = 80;

	/** SINGLE is an ordinary singleplayer view; CROWD stands in for a busy server; MENU is the Glint menu open. */
	enum Scene {
		SINGLE, CROWD, MENU
	}

	enum Mode {
		OFF, MINE, ALL
	}

	private static boolean chatting;
	private static boolean chatHooked;
	private static int chatTick;

	private final ClientGameTestContext context;
	private final TestSingleplayerContext singleplayer;
	private final StringBuilder report = new StringBuilder();
	private final Set<String> mine = new HashSet<>();
	private final List<Integer> bots = new ArrayList<>();

	OverheadBenchmark(ClientGameTestContext context, TestSingleplayerContext singleplayer) {
		this.context = context;
		this.singleplayer = singleplayer;
	}

	void run() {
		context.runOnClient(minecraft -> {
			minecraft.options.enableVsync().set(false);
			minecraft.options.framerateLimit().set(260);
			minecraft.options.inactivityFpsLimit().set(InactivityFpsLimit.MINIMIZED);
			// GLINT_OVERHEAD_WINDOW=1920x1080 measures in a window of that size: what is drawn
			// over the whole screen (motion blur) costs more the more screen there is.
			String window = System.getenv("GLINT_OVERHEAD_WINDOW");
			if (window != null && window.contains("x")) {
				String[] size = window.strip().split("x");
				minecraft.getWindow().setWindowed(Integer.parseInt(size[0]), Integer.parseInt(size[1]));
				minecraft.resizeGui();
			}
		});
		loadPlayerConfig();
		command("gamemode creative @p");
		command("time set noon");
		command("gamerule advance_time false");
		command("gamerule advance_weather false");
		command("gamerule spawn_mobs false");
		command("weather clear");
		// What the HUDs have to show: armor, an enchanted sword, effects.
		command("item replace entity @p armor.head with minecraft:diamond_helmet[enchantment_glint_override=true]");
		command("item replace entity @p armor.chest with minecraft:diamond_chestplate[damage=264]");
		command("item replace entity @p armor.legs with minecraft:diamond_leggings");
		command("item replace entity @p armor.feet with minecraft:diamond_boots[damage=410]");
		command("item replace entity @p weapon.mainhand with minecraft:diamond_sword[enchantment_glint_override=true]");
		command("item replace entity @p weapon.offhand with minecraft:shield");
		command("effect give @p minecraft:speed 3600 1");
		command("effect give @p minecraft:strength 3600 0");
		command("effect give @p minecraft:fire_resistance 3600 0");

		List<Scene> scenes = pick(Scene.values(), System.getenv("GLINT_OVERHEAD_SCENES"));
		List<Mode> modes = pick(Mode.values(), System.getenv("GLINT_OVERHEAD_MODES"));
		line(String.format(Locale.ROOT, "%-8s %-14s %9s %9s %9s %9s %11s", "scene", "case", "frame ms", "avg fps", "1% ms", "1% fps", "B/frame"));
		for (Scene scene : scenes) {
			enter(scene);
			if (scene == Scene.MENU) {
				menu();
			} else if (System.getenv("GLINT_OVERHEAD_EACH") != null) {
				each(scene);
			} else {
				compare(scene, modes);
			}
			leave(scene);
		}
		context.runOnClient(minecraft -> apply(minecraft, Mode.MINE));

		String label = System.getenv().getOrDefault("GLINT_BENCH_LABEL", "run");
		Path file = FabricLoader.getInstance().getGameDir().resolve("overhead-benchmark-" + label + ".txt");
		try {
			Files.writeString(file, report);
		} catch (IOException e) {
			throw new AssertionError("couldn't write " + file, e);
		}
	}

	/** Take a player's glintclient.json as the MINE case, if one was given. */
	private void loadPlayerConfig() {
		String given = System.getenv("GLINT_OVERHEAD_CONFIG");
		context.runOnClient(minecraft -> {
			if (given != null && !given.isBlank()) {
				try {
					Field field = GlintClient.class.getDeclaredField("config");
					field.setAccessible(true);
					((ConfigStore) field.get(GlintClient.get())).apply(JsonParser.parseString(Files.readString(Path.of(given))).getAsJsonObject());
				} catch (ReflectiveOperationException | IOException e) {
					throw new AssertionError("couldn't apply " + given, e);
				}
			}
			for (Feature feature : GlintClient.get().features().all()) {
				if (feature.isEnabled()) {
					mine.add(feature.id);
				}
			}
			GlintClient.LOG.info("[overhead benchmark] MINE has {} features on: {}", mine.size(), mine);
		});
	}

	private void apply(Minecraft minecraft, Mode mode) {
		for (Feature feature : GlintClient.get().features().all()) {
			if (feature.toggleable()) {
				feature.enabled.set(mode == Mode.ALL || mode == Mode.MINE && mine.contains(feature.id));
			}
		}
		// Hitboxes are drawn only once switched on with the key; the ALL case has them showing.
		Hitboxes hitboxes = Hitboxes.get();
		if (hitboxes.showing(minecraft) != (mode == Mode.ALL)) {
			hitboxes.toggleShown(minecraft);
		}
	}

	private void compare(Scene scene, List<Mode> modes) {
		double[][][] results = new double[Mode.values().length][3][ROUNDS];
		for (int round = 0; round < ROUNDS; round++) {
			for (int i = 0; i < modes.size(); i++) {
				// The order turns each round, so no case always follows the same one.
				Mode mode = modes.get((i + round) % modes.size());
				context.runOnClient(minecraft -> apply(minecraft, mode));
				double[] result = measure();
				for (int k = 0; k < 3; k++) {
					results[mode.ordinal()][k][round] = result[k];
				}
				if (round == 0) {
					context.takeScreenshot("overhead-" + scene.name().toLowerCase(Locale.ROOT) + "-" + mode.name().toLowerCase(Locale.ROOT));
				}
			}
		}
		for (Mode mode : modes) {
			double[][] r = results[mode.ordinal()];
			row(scene.name(), mode.name(), median(r[0]), median(r[1]), median(r[2]));
		}
	}

	/** One feature of the player's set at a time against none, to see which of them the cost belongs to. */
	private void each(Scene scene) {
		List<String> ids = new ArrayList<>(mine);
		java.util.Collections.sort(ids);
		String only = System.getenv("GLINT_OVERHEAD_ONLY");
		if (only != null) {
			// A name that is no feature's ("control") measures nothing against nothing: the noise.
			ids = Arrays.asList(only.split(","));
		}
		for (String id : ids) {
			double[][] off = new double[3][ROUNDS];
			double[][] on = new double[3][ROUNDS];
			for (int round = 0; round < ROUNDS; round++) {
				for (int side = 0; side < 2; side++) {
					boolean enabled = (side == 0) == (round % 2 == 1);
					context.runOnClient(minecraft -> {
						apply(minecraft, Mode.OFF);
						for (Feature feature : GlintClient.get().features().all()) {
							if (enabled && feature.id.equals(id) && feature.toggleable()) {
								feature.enabled.set(true);
							}
						}
					});
					double[] result = measure();
					for (int k = 0; k < 3; k++) {
						(enabled ? on : off)[k][round] = result[k];
					}
				}
			}
			double offMs = median(off[0]);
			double onMs = median(on[0]);
			line(String.format(Locale.ROOT, "%-8s %-16s off %7.3f  on %7.3f  %+7.3f ms %+6.1f%%  B/frame %+9.0f", scene, id, offMs, onMs, onMs - offMs,
					(onMs - offMs) / offMs * 100.0, median(on[2]) - median(off[2])));
		}
	}

	/** No screen, the game's Options screen and the Glint menu over the same view, with the player's features. */
	private void menu() {
		context.runOnClient(minecraft -> apply(minecraft, Mode.MINE));
		String[] names = {"no screen", "game options", "glint menu"};
		double[][][] results = new double[names.length][3][ROUNDS];
		for (int round = 0; round < ROUNDS; round++) {
			for (int i = 0; i < names.length; i++) {
				int which = (i + round) % names.length;
				context.runOnClient(minecraft -> {
					switch (which) {
						case 1 -> minecraft.setScreenAndShow(new OptionsScreen(null, minecraft.options));
						case 2 -> GlintClient.get().openMenu(minecraft, null);
						default -> minecraft.setScreenAndShow(null);
					}
				});
				double[] result = measure();
				for (int k = 0; k < 3; k++) {
					results[which][k][round] = result[k];
				}
				if (round == 0) {
					context.takeScreenshot("overhead-menu-" + which);
				}
			}
		}
		context.setScreen(() -> null);
		for (int i = 0; i < names.length; i++) {
			row("MENU", names[i], median(results[i][0]), median(results[i][1]), median(results[i][2]));
		}
	}

	private void row(String scene, String name, double ms, double onePercent, double bytes) {
		line(String.format(Locale.ROOT, "%-8s %-14s %9.3f %9.0f %9.3f %9.0f %11.0f", scene, name, ms, 1000 / ms, onePercent, 1000 / onePercent, bytes));
	}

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

	// --------------------------------------------------------------- scenes

	private void enter(Scene scene) {
		int x = 3000 + scene.ordinal() * 200;
		command("tp @p " + x + " -60 0 0 8");
		singleplayer.getConnection().waitForChunksRender();
		context.waitTicks(20);
		switch (scene) {
			case SINGLE, MENU -> {
				// A small farm and base: some animals, a few chests and signs, torches.
				String[] kinds = {"cow", "pig", "sheep", "chicken", "villager"};
				for (int i = 0; i < 30; i++) {
					command("summon minecraft:" + kinds[i % kinds.length] + " " + (x - 9 + (i % 10) * 2) + " -60 " + (5 + (i / 10) * 3)
							+ " {NoAI:1b,Silent:1b,PersistenceRequired:1b,Tags:[\"bench\"]}");
				}
				command("fill " + (x - 5) + " -60 16 " + (x + 5) + " -60 17 minecraft:chest");
				command("fill " + (x - 5) + " -60 19 " + (x + 5) + " -60 19 minecraft:oak_sign{front_text:{messages:[\"Glint\",\"bench\",\"mark\",\"sign\"]}}");
				command("fill " + (x - 8) + " -60 21 " + (x + 8) + " -60 21 minecraft:torch");
			}
			case CROWD -> {
				command("scoreboard objectives add bench dummy \"Glint benchmark\"");
				command("scoreboard objectives setdisplay sidebar bench");
				for (int i = 0; i < 15; i++) {
					command("scoreboard players set Line_number_" + i + " bench " + (i * 37));
				}
				command("bossbar add glint:bench \"A boss bar with a fairly long name\"");
				command("bossbar set glint:bench players @a");
				context.runOnClient(this::spawnCrowd);
				chat(true);
			}
		}
		context.waitTicks(40);
	}

	private void leave(Scene scene) {
		switch (scene) {
			case SINGLE, MENU -> command("kill @e[tag=bench]");
			case CROWD -> {
				chat(false);
				command("scoreboard objectives remove bench");
				command("bossbar remove glint:bench");
				context.runOnClient(minecraft -> {
					for (int id : bots) {
						minecraft.level.removeEntity(id, Entity.RemovalReason.DISCARDED);
					}
					bots.clear();
					minecraft.gui.hud.getChat().clearMessages(true);
				});
			}
		}
		context.waitTicks(10);
	}

	/** Other players in armor ahead of the test player, half with their backs turned, every one with a Glint cape. */
	private void spawnCrowd(Minecraft minecraft) {
		float yaw = minecraft.player.getYRot();
		float sin = Mth.sin(yaw * Mth.DEG_TO_RAD);
		float cos = Mth.cos(yaw * Mth.DEG_TO_RAD);
		GlintCapes capes = GlintCapes.get();
		for (int i = 0; i < CROWD; i++) {
			int row = i / 10;
			double ahead = 4 + row * 2.2;
			double aside = (i % 10 - 4.5) * 1.6;
			double x = minecraft.player.getX() - sin * ahead - cos * aside;
			double z = minecraft.player.getZ() + cos * ahead - sin * aside;
			UUID uuid = new UUID(0x676c696e75L, i + 1);
			RemotePlayer bot = CapeBenchmark.spawn(minecraft, uuid, "Player" + (i + 1), -2000 - i, x, minecraft.player.getY(), z, i % 2 == 0 ? yaw : yaw + 180f);
			ItemStack chest = new ItemStack(i % 3 == 0 ? Items.DIAMOND_CHESTPLATE : Items.IRON_CHESTPLATE);
			if (i % 4 == 0) {
				chest.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
			}
			bot.setItemSlot(EquipmentSlot.CHEST, chest);
			bot.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
			bot.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
			bot.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
			ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
			if (i % 2 == 0) {
				sword.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
			}
			bot.setItemSlot(EquipmentSlot.MAINHAND, sword);
			bots.add(bot.getId());
			capes.equipLocally(uuid, new CapeService.Equip("glint", CapeService.Style.WAVY));
		}
	}

	/** Chat as a busy server sends it: two lines a second. */
	private void chat(boolean on) {
		context.runOnClient(minecraft -> {
			chatting = on;
			if (!chatHooked) {
				chatHooked = true;
				ClientTickEvents.END_CLIENT_TICK.register(client -> {
					if (chatting && client.level != null && ++chatTick % 10 == 0) {
						client.gui.hud.getChat().addClientSystemMessage(Component.literal(
								"<Player" + (chatTick / 10 % CROWD + 1) + "> gg that was close, anyone selling diamonds? " + chatTick));
					}
				});
			}
		});
	}

	private void command(String command) {
		singleplayer.getServer().runCommand(command);
	}

	private void line(String text) {
		GlintClient.LOG.info("[overhead benchmark] {}", text);
		report.append(text).append('\n');
	}
}
