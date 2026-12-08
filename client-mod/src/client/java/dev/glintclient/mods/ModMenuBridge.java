package dev.glintclient.mods;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import dev.glintclient.GlintClient;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.entrypoint.EntrypointContainer;
import net.minecraft.client.gui.screens.Screen;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * Reads the config screens mods announce through Mod Menu's API: the {@code modmenu}
 * entrypoint. This is the only class that names Mod Menu's types, and it must only be
 * loaded when Mod Menu is installed ({@link InstalledMods} checks first). It asks the
 * loader for the same entrypoints Mod Menu does and changes nothing, so the two menus
 * can sit side by side.
 */
final class ModMenuBridge {
	private ModMenuBridge() {
	}

	/** Mod id to config screen factory, for every mod that offers one. */
	static Map<String, Function<Screen, Screen>> configScreens() {
		Map<String, Function<Screen, Screen>> own = new HashMap<>();
		Map<String, Function<Screen, Screen>> provided = new HashMap<>();
		for (EntrypointContainer<ModMenuApi> container : FabricLoader.getInstance().getEntrypointContainers("modmenu", ModMenuApi.class)) {
			String modId = container.getProvider().getMetadata().getId();
			try {
				ModMenuApi api = container.getEntrypoint();
				ConfigScreenFactory<?> factory = api.getModConfigScreenFactory();
				if (factory != null) {
					own.put(modId, factory::create);
				}
				// A mod may also supply screens for other mods (a config library for its users).
				Map<String, ConfigScreenFactory<?>> others = api.getProvidedConfigScreenFactories();
				if (others != null) {
					others.forEach((id, other) -> provided.putIfAbsent(id, other::create));
				}
			} catch (Throwable e) {
				GlintClient.LOG.warn("{}'s Mod Menu entrypoint failed; its config screen won't be listed", modId, e);
			}
		}
		// A mod's own screen wins over one somebody else supplies for it.
		provided.putAll(own);
		return provided;
	}
}
