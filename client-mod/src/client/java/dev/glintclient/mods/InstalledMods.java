package dev.glintclient.mods;

import dev.glintclient.GlintClient;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.CustomValue;
import net.fabricmc.loader.api.metadata.ModMetadata;
import net.fabricmc.loader.api.metadata.Person;
import net.minecraft.client.gui.screens.Screen;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * The mods Fabric Loader has loaded, other than Glint itself. The list is made the first
 * time the menu asks for it and kept: mods can't change while the game is running.
 */
public final class InstalledMods {
	private static List<ModInfo> mods;

	private InstalledMods() {
	}

	/** Whether Mod Menu is installed. Without it, other mods' config screens can't be found. */
	public static boolean modMenuPresent() {
		return FabricLoader.getInstance().isModLoaded("modmenu");
	}

	/**
	 * Every installed mod, sorted by name.
	 *
	 * @param parent the screen a config screen would return to; used once, to find out
	 *               which mods really have one
	 */
	public static List<ModInfo> get(Screen parent) {
		if (mods == null) {
			long start = System.nanoTime();
			mods = Collections.unmodifiableList(scan(parent));
			GlintClient.LOG.info("Listed {} installed mods in {} ms", mods.size(), (System.nanoTime() - start) / 1_000_000);
		}
		return mods;
	}

	private static List<ModInfo> scan(Screen parent) {
		List<ModInfo> found = new ArrayList<>();
		for (ModContainer container : FabricLoader.getInstance().getAllMods()) {
			ModMetadata metadata = container.getMetadata();
			String id = metadata.getId();
			// The game and Java are listed by the loader but aren't mods; Glint is this menu.
			if (id.equals(GlintClient.MOD_ID) || id.equals("minecraft") || id.equals("java")) {
				continue;
			}
			found.add(describe(container));
		}
		found.sort((a, b) -> a.name.compareToIgnoreCase(b.name));

		if (modMenuPresent()) {
			Map<String, Function<Screen, Screen>> screens;
			try {
				screens = ModMenuBridge.configScreens();
			} catch (Throwable e) {
				GlintClient.LOG.warn("Couldn't read config screens from Mod Menu's entrypoints", e);
				screens = Map.of();
			}
			for (ModInfo mod : found) {
				Function<Screen, Screen> factory = screens.get(mod.id);
				if (factory != null) {
					mod.configScreen(factory);
				}
			}
		}
		// Find out what each mod really offers. Mod Menu's default factory answers "no
		// screen" by returning null, so the only way to know is to ask once; and the
		// screen that comes back is what the config libraries' options are read from.
		for (ModInfo mod : found) {
			mod.readSettings(parent);
		}
		return found;
	}

	private static ModInfo describe(ModContainer container) {
		ModMetadata metadata = container.getMetadata();
		String name = metadata.getName() == null || metadata.getName().isBlank() ? metadata.getId() : metadata.getName();
		String description = metadata.getDescription() == null ? "" : metadata.getDescription().replaceAll("\\s+", " ").strip();
		Path icon = metadata.getIconPath(64).flatMap(container::findPath).orElse(null);
		return new ModInfo(metadata.getId(), name, metadata.getVersion().getFriendlyString(), description,
				people(metadata.getAuthors()), String.join(", ", metadata.getLicense()), isLibrary(container), icon);
	}

	/** Up to three names, then how many more. */
	static String people(Collection<Person> people) {
		List<String> names = new ArrayList<>();
		for (Person person : people) {
			names.add(person.getName());
		}
		return joinNames(names);
	}

	public static String joinNames(List<String> names) {
		if (names.size() <= 3) {
			return String.join(", ", names);
		}
		return String.join(", ", names.subList(0, 3)) + " and " + (names.size() - 3) + " more";
	}

	private static boolean isLibrary(ModContainer container) {
		ModMetadata metadata = container.getMetadata();
		String id = metadata.getId();
		// Bundled inside another mod's jar, the loader, Fabric API or one of its modules.
		if (container.getContainingMod().isPresent() || id.equals("fabricloader") || id.equals("fabric-api") || id.equals("mixinextras")
				|| metadata.containsCustomValue("fabric-api:module-lifecycle") || "builtin".equals(metadata.getType())) {
			return true;
		}
		// Mods mark themselves as libraries with Mod Menu's badge, whether or not Mod Menu is installed.
		return hasLibraryBadge(metadata.getCustomValue("modmenu"));
	}

	private static boolean hasLibraryBadge(CustomValue modMenu) {
		if (modMenu == null || modMenu.getType() != CustomValue.CvType.OBJECT) {
			return false;
		}
		CustomValue badges = modMenu.getAsObject().get("badges");
		if (badges == null || badges.getType() != CustomValue.CvType.ARRAY) {
			return false;
		}
		for (CustomValue badge : badges.getAsArray()) {
			if (badge.getType() == CustomValue.CvType.STRING && badge.getAsString().equals("library")) {
				return true;
			}
		}
		return false;
	}
}
