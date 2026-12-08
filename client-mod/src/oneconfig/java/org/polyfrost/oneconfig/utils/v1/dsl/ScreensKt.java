package org.polyfrost.oneconfig.utils.v1.dsl;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.glintclient.oneconfig.Standin;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.gui.screens.Screen;
import org.polyfrost.oneconfig.api.config.v1.Config;

import java.util.Locale;

/** Opening a config's options. They are drawn by whoever hosts the stand-in: Glint's menu. */
public final class ScreensKt {
	private ScreensKt() {
	}

	/** A screen showing the config's options, or null if nothing can show them. */
	public static Screen createScreen(Config config) {
		return Standin.screen(config, null);
	}

	public static void openUI(Config config) {
		Standin.open(config);
	}

	/** Give the mod a chat command, named after it unless a name is given, that shows its options. */
	public static LiteralArgumentBuilder<FabricClientCommandSource> addDefaultCommand(Config config, String name) {
		String command = name == null || name.isBlank()
				? config.standinTitle().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]+", "")
				: name;
		if (command.isEmpty()) {
			command = "oneconfig";
		}
		String literal = command;
		LiteralArgumentBuilder<FabricClientCommandSource> builder = ClientCommands.literal(literal).executes(context -> {
			openUI(config);
			return 1;
		});
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> dispatcher.register(
				ClientCommands.literal(literal).executes(context -> {
					openUI(config);
					return 1;
				})));
		return builder;
	}

	/** What Kotlin callers that leave out the name are compiled to call. */
	public static LiteralArgumentBuilder<FabricClientCommandSource> addDefaultCommand$default(Config config, String name, int defaults, Object marker) {
		return addDefaultCommand(config, (defaults & 1) != 0 ? null : name);
	}
}
