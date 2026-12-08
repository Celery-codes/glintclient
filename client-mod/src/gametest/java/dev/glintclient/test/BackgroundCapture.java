package dev.glintclient.test;

import dev.glintclient.GlintClient;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Not a test: a tool for taking the picture Glint's title screen comes with. It makes a
 * world from a seed, puts a shader pack on, goes to the nearest of each biome asked
 * for, stands on the highest ground near there at sunset and photographs the view to
 * the west, where the sun is going down.
 *
 * <pre>
 * GLINT_TEST_ONLY=capture
 * GLINT_TEST_SHADERPACK=path\to\pack.zip      (with -Piris)
 * GLINT_CAPTURE_SEED=some seed                (default "glint")
 * GLINT_CAPTURE_BIOMES=cherry_grove,meadow    (default a handful)
 * GLINT_CAPTURE_TIME=12350                    (the time of day, in ticks)
 * GLINT_CAPTURE_YAWS=60,90,120                (which ways to look; 90 is west)
 * GLINT_CAPTURE_UP=5, GLINT_CAPTURE_PITCH=2   (how far above the ground, and the tilt)
 * gradlew runClientGameTest -Piris
 * </pre>
 *
 * The pictures land in {@code build/run/clientGameTest/screenshots} as
 * {@code capture-<biome>-<direction>}. Pick one, save it as
 * {@code assets/glintclient/textures/title/default.png}, and a small JPEG of it as the
 * launcher's {@code src/assets/title-default.jpg}.
 */
final class BackgroundCapture {
	private final ClientGameTestContext context;

	BackgroundCapture(ClientGameTestContext context) {
		this.context = context;
	}

	private static String env(String name, String fallback) {
		String value = System.getenv(name);
		return value == null || value.isBlank() ? fallback : value;
	}

	void run() {
		String seed = env("GLINT_CAPTURE_SEED", "glint");
		String[] biomes = env("GLINT_CAPTURE_BIOMES", "cherry_grove,meadow,windswept_hills,savanna_plateau").split(",");
		String time = env("GLINT_CAPTURE_TIME", "12350");
		int width = Integer.parseInt(env("GLINT_CAPTURE_WIDTH", "1920"));
		int height = Integer.parseInt(env("GLINT_CAPTURE_HEIGHT", "1080"));

		context.runOnClient(minecraft -> {
			minecraft.getWindow().setWindowed(width, height);
			minecraft.options.renderDistance().set(Integer.parseInt(env("GLINT_CAPTURE_DISTANCE", "20")));
			minecraft.options.fov().set(Integer.parseInt(env("GLINT_CAPTURE_FOV", "75")));
		});
		context.waitTicks(20);

		// A real world, not the flat one the tests use, with commands allowed.
		try (TestSingleplayerContext singleplayer = context.worldBuilder().setUseConsistentSettings(false).adjustSettings(settings -> {
			settings.setSeed(seed);
			settings.setAllowCommands(true);
			settings.setGameMode(net.minecraft.client.gui.screens.worldselection.WorldCreationUiState.SelectedGameMode.CREATIVE);
		}).create()) {
			// Not "until every chunk is drawn": at this view distance that takes longer than the wait allows.
			context.waitTicks(200);
			String pack = System.getenv("GLINT_TEST_SHADERPACK");
			if (pack != null) {
				Path source = Path.of(pack);
				try {
					context.runOnClient(minecraft -> {
						Class<?> iris = Class.forName("net.irisshaders.iris.Iris");
						Path folder = (Path) iris.getMethod("getShaderpacksDirectory").invoke(null);
						Files.createDirectories(folder);
						Files.copy(source, folder.resolve(source.getFileName()), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
						Object config = iris.getMethod("getIrisConfig").invoke(null);
						config.getClass().getMethod("setShaderPackName", String.class).invoke(config, source.getFileName().toString());
						config.getClass().getMethod("setShadersEnabled", boolean.class).invoke(config, true);
						config.getClass().getMethod("save").invoke(config);
						iris.getMethod("reload").invoke(null);
					});
				} catch (Exception e) {
					throw new AssertionError("couldn't put the shader pack on", e);
				}
				context.waitTicks(100);
			}
			singleplayer.getServer().runCommand("gamemode spectator @p");
			// F1: no HUD in the picture.
			context.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_F1);
			singleplayer.getServer().runCommand("weather clear");

			for (String biome : biomes) {
				Identifier id = Identifier.withDefaultNamespace(biome.strip());
				int[] found = singleplayer.getServer().computeOnServer(server -> {
					ServerLevel level = server.overworld();
					var hit = level.findClosestBiome3d((Holder<Biome> holder) -> holder.is(id),
							BlockPos.containing(server.getPlayerList().getPlayers().get(0).position()), 6400, 64, 64);
					return hit == null ? null : new int[] {hit.getFirst().getX(), hit.getFirst().getZ()};
				});
				if (found == null) {
					GlintClient.LOG.info("capture: no {} within reach of this seed's start", biome);
					continue;
				}
				// Go there so the land around it loads, then find the highest ground nearby to stand on.
				singleplayer.getServer().runCommand("tp @p " + found[0] + " 200 " + found[1]);
				context.waitTicks(200);
				int[] stand = singleplayer.getServer().computeOnServer(server -> {
					ServerLevel level = server.overworld();
					int[] best = {found[0], level.getHeight(Heightmap.Types.WORLD_SURFACE, found[0], found[1]), found[1]};
					for (int dx = -64; dx <= 64; dx += 8) {
						for (int dz = -64; dz <= 64; dz += 8) {
							int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, found[0] + dx, found[1] + dz);
							if (top > best[1]) {
								best = new int[] {found[0] + dx, top, found[1] + dz};
							}
						}
					}
					return best;
				});
				GlintClient.LOG.info("capture: {} at {} {} {}", biome, stand[0], stand[1], stand[2]);
				// A little above the ground, as a person standing on a rise would see it. Yaw 90 is west.
				boolean first = true;
				for (String direction : env("GLINT_CAPTURE_YAWS", "60,90,120").split(",")) {
					int yaw = Integer.parseInt(direction.strip());
					singleplayer.getServer().runCommand("tp @p " + stand[0] + " " + (stand[1] + Integer.parseInt(env("GLINT_CAPTURE_UP", "5"))) + " " + stand[2]
							+ " " + yaw + " " + env("GLINT_CAPTURE_PITCH", "2"));
					singleplayer.getServer().runCommand("time set " + time);
					// Longer the first time at a place: the land around it is still arriving.
					context.waitTicks(first ? 400 : 100);
					first = false;
					singleplayer.getServer().runCommand("time set " + time);
					context.waitTicks(10);
					context.takeScreenshot("capture-" + biome.strip() + "-" + yaw);
				}
			}
		}
	}
}
