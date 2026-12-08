package dev.glintclient.mods;

import dev.glintclient.GlintClient;
import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ColorSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.ListSetting;
import dev.glintclient.config.TextSetting;
import dev.glintclient.oneconfig.Option;
import dev.glintclient.oneconfig.Standin;
import dev.glintclient.ui.MenuScreen;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.minecraft.client.Minecraft;
import net.minecraft.locale.Language;
import org.polyfrost.oneconfig.api.config.v1.Config;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Reads the options of mods written for OneConfig. Glint ships its own small stand-in
 * for that library (see {@link Standin}), which holds each such mod's config; this
 * turns their options into Glint settings. Only loaded when the stand-in is.
 */
public final class OneConfigReader {
	private static final Pattern ITEM_IDS = Pattern.compile("\\s*([a-z0-9_.-]+:[a-z0-9_./-]+\\s*(,\\s*|$))*");
	/** Which mod each config belongs to; worked out once, since neither changes. */
	private static final Map<Config, String> owners = new IdentityHashMap<>();
	/** A config a mod asked to have shown, opened on the next tick, once whatever asked has finished. */
	private static Config toOpen;

	private OneConfigReader() {
	}

	/** Have the stand-in show options through Glint's menu. */
	public static void install() {
		Standin.host((config, parent) -> new MenuScreen(parent, ownerOf(config)), config -> toOpen = config);
		// Mods' short messages become the game's own toasts; they may come from any thread.
		Standin.notifier((title, message) -> {
			Minecraft minecraft = Minecraft.getInstance();
			minecraft.execute(() -> net.minecraft.client.gui.components.toasts.SystemToast.add(minecraft.gui.toastManager(),
					net.minecraft.client.gui.components.toasts.SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
					net.minecraft.network.chat.Component.literal(title), net.minecraft.network.chat.Component.literal(message)));
		});
		net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.JOIN.register((handler, sender, minecraft) ->
				dev.glintclient.oneconfig.Events.post(new org.polyfrost.oneconfig.api.event.v1.events.ServerJoinEvent()));
	}

	/** Read configs made since the last tick, and open one if a mod asked. */
	public static void tick(Minecraft minecraft) {
		Standin.settle();
		if (toOpen != null) {
			Config config = toOpen;
			toOpen = null;
			minecraft.setScreenAndShow(new MenuScreen(minecraft.gui.screen(), ownerOf(config)));
		}
	}

	static NativeSettings read(String modId) {
		List<Config> mine = new ArrayList<>();
		for (Config config : Standin.configs()) {
			if (modId.equals(ownerOf(config))) {
				mine.add(config);
			}
		}
		if (mine.isEmpty()) {
			return null;
		}
		NativeSettings out = new NativeSettings("OneConfig");
		Language language = Language.getInstance();
		for (Config config : mine) {
			for (Option option : config.standinOptions()) {
				add(out, option, language);
			}
		}
		out.saver(() -> mine.forEach(Config::saveIfChanged));
		return out.settings().isEmpty() ? null : out;
	}

	/** Mods give either the text itself or a translation key for it. */
	private static String text(Language language, String keyOrText) {
		return language.has(keyOrText) ? language.getOrDefault(keyOrText) : keyOrText;
	}

	/** A description, or nothing if all there is is a translation key nobody translated. */
	private static String description(Language language, String keyOrText) {
		if (language.has(keyOrText)) {
			return NativeSettings.clean(language.getOrDefault(keyOrText));
		}
		return keyOrText.contains(" ") ? NativeSettings.clean(keyOrText) : "";
	}

	private static void add(NativeSettings out, Option option, Language language) {
		String category = text(language, option.category);
		String subcategory = text(language, option.subcategory);
		String heading = category.isEmpty() || subcategory.isEmpty() || category.equalsIgnoreCase(subcategory)
				? (category.isEmpty() ? subcategory : category)
				: category + " \u00b7 " + subcategory;
		String name = option.title.isEmpty() ? option.name : text(language, option.title);
		String description = description(language, option.description);
		String id = out.id(heading, option.name);
		switch (option.kind) {
			case SWITCH -> {
				BoolSetting setting = new BoolSetting(id, name, description, Boolean.TRUE.equals(option.get()));
				out.add(heading, setting, () -> option.set(setting.get()));
			}
			case SLIDER -> {
				boolean whole = option.whole();
				float step = option.step > 0 ? option.step : whole ? 1f : (option.max - option.min) / 100f;
				float value = option.get() instanceof Number number ? number.floatValue() : option.min;
				FloatSetting setting = new FloatSetting(id, name, description, value, option.min, option.max, step, "");
				setting.formatter(shown -> {
					String formatted = option.format(whole ? (Number) Math.round(shown) : (Number) shown);
					return formatted == null ? null : text(language, formatted);
				});
				out.add(heading, setting, () -> option.set(setting.get()));
			}
			case COLOR -> {
				ColorSetting setting = new ColorSetting(id, name, description, option.alpha ? option.argb() : option.argb() | 0xFF000000, option.alpha);
				out.add(heading, setting, () -> option.set(setting.get()));
			}
			case DROPDOWN -> {
				Object value = option.get();
				String[] labels = option.choices;
				int chosen = value instanceof Number number ? number.intValue() : 0;
				if (value instanceof Enum<?> constant) {
					labels = Arrays.stream(constant.getDeclaringClass().getEnumConstants()).map(Enum::name).toArray(String[]::new);
					chosen = constant.ordinal();
				} else if (value instanceof String picked) {
					chosen = Math.max(0, Arrays.asList(labels).indexOf(picked));
				}
				if (labels.length == 0) {
					return;
				}
				String[] choices = labels;
				String[] shown = Arrays.stream(labels).map(label -> text(language, label)).toArray(String[]::new);
				boolean byName = value instanceof String;
				ListSetting setting = new ListSetting(id, name, description, shown, chosen);
				out.add(heading, setting, () -> option.set(byName ? (Object) choices[setting.index()] : (Object) setting.index()));
			}
			case TEXT -> {
				TextSetting setting = new TextSetting(id, name, description, String.valueOf(option.get()));
				out.add(heading, setting, () -> option.set(setting.get()));
			}
			case ITEM_LIST -> {
				List<?> items = option.get() instanceof List<?> list ? list : List.of();
				String joined = String.join(", ", items.stream().map(String::valueOf).toList());
				TextSetting setting = new TextSetting(id, name,
						description.isEmpty() ? "Item ids separated by commas, such as minecraft:apple." : description,
						joined, candidate -> ITEM_IDS.matcher(candidate.toLowerCase(Locale.ROOT)).matches());
				out.add(heading, setting, () -> option.set(Arrays.stream(setting.get().toLowerCase(Locale.ROOT).split(","))
						.map(String::strip).filter(item -> !item.isEmpty()).toList()));
			}
			case INFO, HIDDEN -> {
				// A note, or a value the mod keeps for itself: nothing to set.
			}
		}
	}

	/** The id of the mod whose jar a config's class came from. */
	static String ownerOf(Config config) {
		synchronized (owners) {
			return owners.computeIfAbsent(config, OneConfigReader::findOwner);
		}
	}

	private static String findOwner(Config config) {
		try {
			Path home = Path.of(config.getClass().getProtectionDomain().getCodeSource().getLocation().toURI());
			for (ModContainer mod : FabricLoader.getInstance().getAllMods()) {
				// A mod bundled inside another's jar has the outer jar's path too; the outer mod is the one meant.
				if (mod.getContainingMod().isPresent() || mod.getOrigin().getKind() != net.fabricmc.loader.api.metadata.ModOrigin.Kind.PATH) {
					continue;
				}
				for (Path path : mod.getOrigin().getPaths()) {
					if (Files.exists(path) && Files.isSameFile(path, home)) {
						return mod.getMetadata().getId();
					}
				}
			}
		} catch (Exception | LinkageError e) {
			GlintClient.LOG.debug("Couldn't tell which mod {} belongs to by its jar", config.standinId(), e);
		}
		// Failing that, the config's file is nearly always named after the mod.
		String file = config.standinId().toLowerCase(Locale.ROOT).replaceAll("\\.json$", "");
		String best = "";
		for (ModContainer mod : FabricLoader.getInstance().getAllMods()) {
			String id = mod.getMetadata().getId();
			if (file.startsWith(id) && id.length() > best.length()) {
				best = id;
			}
		}
		return best.isEmpty() ? file : best;
	}
}
