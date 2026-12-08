package dev.glintclient.mods;

import dev.glintclient.GlintClient;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.Screen;

/**
 * Tries each config library Glint understands on a mod, and returns its options as
 * Glint settings if one of them fits. Each reader names its library's classes, so a
 * reader is only touched when that library is installed. Anything a reader throws is
 * another mod's problem showing through: it is logged, and the mod simply keeps its
 * own screen.
 */
final class SettingsReader {
	private static final boolean ONECONFIG = FabricLoader.getInstance().isModLoaded(dev.glintclient.oneconfig.Standin.MOD_ID);
	private static final boolean MIDNIGHT = FabricLoader.getInstance().isModLoaded("midnightlib");
	private static final boolean YACL = FabricLoader.getInstance().isModLoaded("yet_another_config_lib_v3");
	private static final boolean CLOTH = FabricLoader.getInstance().isModLoaded("cloth-config");

	private SettingsReader() {
	}

	/**
	 * @param screen the mod's own config screen, freshly made, or null if it has none
	 * @return the mod's options, or null if they can't be shown natively
	 */
	static NativeSettings read(String modId, Screen screen) {
		try {
			if (ONECONFIG) {
				NativeSettings oneConfig = OneConfigReader.read(modId);
				if (oneConfig != null) {
					return oneConfig;
				}
			}
			if (MIDNIGHT) {
				NativeSettings midnight = MidnightReader.read(modId);
				if (midnight != null) {
					return midnight;
				}
			}
			if (screen != null && YACL) {
				NativeSettings yacl = YaclReader.read(screen);
				if (yacl != null) {
					return yacl;
				}
			}
			if (screen != null && CLOTH) {
				return ClothReader.read(screen);
			}
		} catch (Throwable e) {
			GlintClient.LOG.warn("Couldn't read {}'s settings; it keeps its own screen", modId, e);
		}
		return null;
	}
}
