package dev.glintclient.test;

import dev.glintclient.GlintClient;
import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ColorSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.Setting;
import dev.glintclient.feature.Feature;
import dev.glintclient.features.Hitboxes;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * Not a test: a tool for taking the photographs the first-time setup shows beside a
 * mod's settings ({@code SetupPreview}). In a world made from a seed it stands in one
 * place and photographs the game with each mod off and on: the same view, so the two
 * halves of the preview line up.
 *
 * <pre>
 * GLINT_TEST_ONLY=setup-capture
 * GLINT_CAPTURE_SEED=some seed      (default "glint")
 * GLINT_CAPTURE_BIOME=meadow        (the nearest one is where it stands)
 * gradlew runClientGameTest
 * </pre>
 *
 * The pictures are written as JPEGs under {@code build/setup-capture/<feature id>/}.
 * Look at them, then copy the folders into
 * {@code src/client/resources/assets/glintclient/textures/setup/}.
 */
@SuppressWarnings("UnstableApiUsage")
final class SetupCapture {
	private static final int WIDTH = 960;
	private static final int HEIGHT = 540;

	private final ClientGameTestContext context;
	private final Path out;
	/** What every setting touched here was before, to put back: the pictures are of the mods as they come. */
	private final Map<Setting<?>, Object> changed = new HashMap<>();

	SetupCapture(ClientGameTestContext context) {
		this.context = context;
		// The game runs in build/run/clientGameTest.
		this.out = Path.of("..", "..", "setup-capture").toAbsolutePath().normalize();
	}

	private static String env(String name, String fallback) {
		String value = System.getenv(name);
		return value == null || value.isBlank() ? fallback : value;
	}

	private Feature feature(String id) {
		for (Feature feature : GlintClient.get().features().all()) {
			if (feature.id.equals(id)) {
				return feature;
			}
		}
		throw new AssertionError("no feature " + id);
	}

	private void enable(String id, boolean on) {
		context.runOnClient(minecraft -> feature(id).enabled.set(on));
	}

	@SuppressWarnings("unchecked")
	private void set(String id, String setting, Object value) {
		context.runOnClient(minecraft -> {
			Setting<?> found = feature(id).find(setting);
			changed.putIfAbsent(found, found.get());
			switch (found) {
				case BoolSetting bool -> bool.set((Boolean) value);
				case FloatSetting number -> number.set((Float) value);
				case ColorSetting color -> color.set((Integer) value);
				case dev.glintclient.config.ChoiceSetting<?> choice -> choice.select((Integer) value);
				default -> throw new AssertionError("no way to set " + setting);
			}
		});
	}

	/** Photograph the game as it is now and keep it as {@code <feature>/<name>.jpg}. */
	private void shoot(String featureId, String name) {
		context.waitTicks(4);
		Path png = context.takeScreenshot("setup-" + featureId + "-" + name);
		try {
			BufferedImage shot = ImageIO.read(png.toFile());
			BufferedImage plain = new BufferedImage(shot.getWidth(), shot.getHeight(), BufferedImage.TYPE_INT_RGB);
			plain.getGraphics().drawImage(shot, 0, 0, null);
			Path file = out.resolve(featureId).resolve(name + ".jpg");
			Files.createDirectories(file.getParent());
			ImageWriter writer = ImageIO.getImageWritersByFormatName("jpg").next();
			ImageWriteParam how = writer.getDefaultWriteParam();
			how.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
			how.setCompressionQuality(0.86f);
			try (ImageOutputStream stream = ImageIO.createImageOutputStream(file.toFile())) {
				writer.setOutput(stream);
				writer.write(null, new IIOImage(plain, null, null), how);
			} finally {
				writer.dispose();
			}
			GlintClient.LOG.info("setup capture: {} ({} bytes)", file, Files.size(file));
		} catch (Exception e) {
			throw new AssertionError("couldn't save the picture " + featureId + "/" + name, e);
		}
	}

	private void hud(boolean shown) {
		// F1, as a player would: pressed only if the HUD isn't already as wanted.
		if (context.computeOnClient(minecraft -> minecraft.gui.hud.isHidden()) == shown) {
			context.getInput().pressKey(com.mojang.blaze3d.platform.InputConstants.KEY_F1);
			context.waitTicks(2);
		}
	}

	void run() {
		context.runOnClient(minecraft -> {
			minecraft.getWindow().setWindowed(WIDTH, HEIGHT);
			minecraft.options.renderDistance().set(16);
			minecraft.options.fov().set(75);
			// Nothing of Glint's own in the pictures but the mod being shown.
			for (Feature each : GlintClient.get().features().all()) {
				if (each.toggleable() && !each.id.equals("performance")) {
					each.enabled.set(false);
				}
			}
		});
		context.waitTicks(20);

		try (TestSingleplayerContext singleplayer = context.worldBuilder().setUseConsistentSettings(false).adjustSettings(settings -> {
			settings.setSeed(env("GLINT_CAPTURE_SEED", "glint"));
			settings.setAllowCommands(true);
			settings.setGameMode(net.minecraft.client.gui.screens.worldselection.WorldCreationUiState.SelectedGameMode.CREATIVE);
		}).create()) {
			var server = singleplayer.getServer();
			context.waitTicks(100);
			server.runCommand("gamerule advance_time false");
			server.runCommand("gamerule advance_weather false");
			server.runCommand("gamerule spawn_mobs false");
			server.runCommand("gamerule send_command_feedback false");
			server.runCommand("weather clear");
			server.runCommand("time set 1500");
			server.runCommand("kill @e[type=!player]");

			// The highest ground near the nearest meadow: a view worth looking at.
			Identifier biome = Identifier.withDefaultNamespace(env("GLINT_CAPTURE_BIOME", "meadow"));
			int[] found = server.computeOnServer(running -> {
				ServerLevel level = running.overworld();
				var hit = level.findClosestBiome3d((Holder<Biome> holder) -> holder.is(biome),
						BlockPos.containing(running.getPlayerList().getPlayers().get(0).position()), 6400, 64, 64);
				return hit == null ? null : new int[] {hit.getFirst().getX(), hit.getFirst().getZ()};
			});
			if (found == null) {
				throw new AssertionError("no " + biome + " within reach of this seed's start");
			}
			server.runCommand("tp @p " + found[0] + " 200 " + found[1]);
			context.waitTicks(200);
			int[] stand = server.computeOnServer(running -> {
				ServerLevel level = running.overworld();
				int[] best = {found[0], level.getHeight(Heightmap.Types.WORLD_SURFACE, found[0], found[1]), found[1]};
				for (int dx = -48; dx <= 48; dx += 8) {
					for (int dz = -48; dz <= 48; dz += 8) {
						int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, found[0] + dx, found[1] + dz);
						if (top > best[1]) {
							best = new int[] {found[0] + dx, top, found[1] + dz};
						}
					}
				}
				return best;
			});
			int x = stand[0];
			int y = stand[1];
			int z = stand[2];
			GlintClient.LOG.info("setup capture: standing at {} {} {}", x, y, z);
			String far = "tp @p " + (x + 0.5) + " " + y + " " + (z + 0.5) + " " + env("GLINT_CAPTURE_YAW", "135") + " 4";
			server.runCommand(far);
			context.waitTicks(300);
			server.runCommand(far);
			server.runCommand("kill @e[type=!player]");
			context.waitTicks(20);

			// The view, with nothing on: what a HUD element or the crosshair is drawn over.
			hud(false);
			shoot("scene", "on");

			// Time: the morning the world is in, against the times of day that can be chosen.
			shoot("time", "off");
			enable("time", true);
			set("time", "smooth", false);
			float[] times = {23000f, 6000f, 12500f, 18000f};
			String[] names = {"sunrise", "noon", "sunset", "midnight"};
			for (int i = 0; i < times.length; i++) {
				set("time", "fixed", times[i]);
				context.waitTicks(20);
				shoot("time", names[i]);
			}
			enable("time", false);
			context.waitTicks(10);

			// Weather.
			shoot("weather", "off");
			enable("weather", true);
			String[] kinds = {"rain", "snow", "thunderstorm"};
			for (int i = 0; i < kinds.length; i++) {
				set("weather", "kind", i + 1);
				context.waitTicks(80);
				shoot("weather", kinds[i]);
			}
			enable("weather", false);
			context.waitTicks(60);

			// Zoom, with the key held.
			shoot("zoom", "off");
			enable("zoom", true);
			context.getInput().holdKey(com.mojang.blaze3d.platform.InputConstants.KEY_C);
			context.waitTicks(40);
			shoot("zoom", "on");
			context.getInput().releaseKey(com.mojang.blaze3d.platform.InputConstants.KEY_C);
			enable("zoom", false);
			context.waitTicks(20);

			// Fullbright, at night.
			server.runCommand("time set 18000");
			context.waitTicks(40);
			shoot("fullbright", "off");
			enable("fullbright", true);
			set("fullbright", "mode", 0);
			context.waitTicks(20);
			shoot("fullbright", "night-vision");
			set("fullbright", "mode", 1);
			context.waitTicks(20);
			shoot("fullbright", "gamma");
			enable("fullbright", false);
			server.runCommand("time set 1500");
			context.waitTicks(40);

			// A level lawn to stand things on, a little way down the slope so the view stays behind it.
			server.runCommand("fill " + (x - 7) + " " + (y - 1) + " " + (z - 12) + " " + (x + 7) + " " + (y - 1) + " " + (z + 1) + " minecraft:grass_block");
			server.runCommand("fill " + (x - 7) + " " + y + " " + (z - 12) + " " + (x + 7) + " " + (y + 8) + " " + (z + 1) + " minecraft:air");
			String near = "tp @p " + (x + 0.5) + " " + y + " " + (z + 0.5) + " 180 8";
			server.runCommand(near);
			context.waitTicks(40);

			// Block outline: looking at a block, with the game's HUD in view as it would be.
			hud(true);
			server.runCommand("setblock " + x + " " + y + " " + (z - 3) + " minecraft:oak_log");
			server.runCommand("setblock " + x + " " + (y + 1) + " " + (z - 3) + " minecraft:crafting_table");
			server.runCommand(near);
			context.waitTicks(30);
			shoot("block-outline", "off");
			enable("block-outline", true);
			set("block-outline", "thickness", 5f);
			set("block-outline", "fill", true);
			context.waitTicks(20);
			shoot("block-outline", "on");
			enable("block-outline", false);
			server.runCommand("setblock " + x + " " + y + " " + (z - 3) + " minecraft:air");
			server.runCommand("setblock " + x + " " + (y + 1) + " " + (z - 3) + " minecraft:air");
			hud(false);

			// Hitboxes and name tags: a few animals, held still.
			String at = "execute as @p at @s run summon ";
			String held = "NoAI:1b,Tags:[\"glint\"],Rotation:[20f,0f]";
			server.runCommand(at + "minecraft:pig ~-0.3 ~ ~-4 {" + held + ",CustomName:\"Glint pig\",CustomNameVisible:1b}");
			server.runCommand(at + "minecraft:cow ~2.4 ~ ~-5.5 {" + held + "}");
			server.runCommand(at + "minecraft:sheep ~-2.6 ~ ~-5 {" + held + ",CustomName:\"Woolly\",CustomNameVisible:1b}");
			context.waitTicks(40);
			shoot("hitboxes", "off");
			Hitboxes hitboxes = (Hitboxes) feature("hitboxes");
			enable("hitboxes", true);
			context.runOnClient(minecraft -> {
				if (!hitboxes.showing(minecraft)) {
					hitboxes.toggleShown(minecraft);
				}
			});
			context.waitTicks(20);
			shoot("hitboxes", "on");
			context.runOnClient(minecraft -> {
				if (hitboxes.showing(minecraft)) {
					hitboxes.toggleShown(minecraft);
				}
			});
			enable("hitboxes", false);
			context.waitTicks(10);

			// Name tags are part of the HUD: F1 hides them with it.
			hud(true);
			context.waitTicks(10);
			shoot("nametags", "off");
			enable("nametags", true);
			set("nametags", "background", 0xD0203A6B);
			set("nametags", "shadow", true);
			set("nametags", "scale", 1.5f);
			context.waitTicks(20);
			shoot("nametags", "on");
			enable("nametags", false);
			hud(false);
			server.runCommand("kill @e[tag=glint]");
			context.waitTicks(10);
		} finally {
			context.runOnClient(minecraft -> changed.forEach((setting, was) -> setting.reset()));
		}
	}
}
