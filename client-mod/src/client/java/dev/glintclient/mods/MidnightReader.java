package dev.glintclient.mods;

import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ColorSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.ListSetting;
import dev.glintclient.config.TextSetting;
import dev.glintclient.theme.Theme;
import eu.midnightdust.lib.config.EntryInfo;
import eu.midnightdust.lib.config.MidnightConfig;
import net.minecraft.locale.Language;

import java.lang.reflect.Field;
import java.util.Collection;
import java.util.Locale;
import java.util.Map;

/**
 * Reads a mod's MidnightLib config. MidnightLib configs are classes of static fields
 * marked {@code @Entry}; the library keeps a list of them, which is all this needs, so
 * it works whether or not Mod Menu is installed. Only loaded when MidnightLib is.
 */
final class MidnightReader {
	private MidnightReader() {
	}

	static NativeSettings read(String modId) throws ReflectiveOperationException {
		if (!MidnightConfig.configInstances.containsKey(modId)) {
			return null;
		}
		// The library's list of entries isn't public.
		Field entriesField = MidnightConfig.class.getDeclaredField("entries");
		entriesField.setAccessible(true);
		Collection<?> entries = ((Map<?, ?>) entriesField.get(null)).values();

		NativeSettings out = new NativeSettings("MidnightLib");
		Language language = Language.getInstance();
		for (Object each : entries) {
			if (!(each instanceof EntryInfo info) || !modId.equals(info.modid) || info.field == null) {
				continue;
			}
			if (info.entry == null) {
				// A comment line, not an option.
				continue;
			}
			add(out, info, language);
		}
		out.saver(() -> MidnightConfig.write(modId));
		return out.settings().isEmpty() ? null : out;
	}

	private static String translated(Language language, String key, String fallback) {
		return language.has(key) ? language.getOrDefault(key) : fallback;
	}

	private static void add(NativeSettings out, EntryInfo info, Language language) throws ReflectiveOperationException {
		Field field = info.field;
		Class<?> type = field.getType();
		String name = translated(language, info.translationKey, info.fieldName);
		String description = NativeSettings.clean(translated(language, info.translationKey + ".tooltip", ""));
		String category = info.entry.category();
		String heading = category.equals("default") ? ""
				: translated(language, info.modid + ".midnightconfig.category." + category, category);
		String id = out.id(heading, info.fieldName);
		Object value = field.get(null);

		if (type == boolean.class || type == Boolean.class) {
			BoolSetting setting = new BoolSetting(id, name, description, Boolean.TRUE.equals(value));
			out.add(heading, setting, () -> write(info, setting.get()));
		} else if (type == int.class || type == float.class || type == double.class) {
			double min = info.entry.min();
			double max = info.entry.max();
			boolean whole = type == int.class;
			double step = whole ? 1 : 1.0 / Math.max(1, info.entry.precision());
			double current = ((Number) value).doubleValue();
			if (info.entry.isSlider() && NativeSettings.sliderWorthy(min, max, step)) {
				FloatSetting setting = new FloatSetting(id, name, description, (float) current, (float) min, (float) max, (float) step, "");
				out.add(heading, setting, () -> write(info, number(type, setting.get())));
			} else {
				TextSetting setting = new TextSetting(id, name, description, whole ? Integer.toString((int) current) : trim(current),
						text -> parse(text, whole, min, max) != null);
				out.add(heading, setting, () -> write(info, number(type, parse(setting.get(), whole, min, max))));
			}
		} else if (type == String.class && info.entry.isColor()) {
			Integer parsed = Theme.parseHex(String.valueOf(value));
			ColorSetting setting = new ColorSetting(id, name, description, parsed == null ? 0xFFFFFFFF : parsed);
			out.add(heading, setting, () -> write(info, String.format(Locale.ROOT, "#%06X", setting.get() & 0x00FFFFFF)));
		} else if (type == String.class) {
			TextSetting setting = new TextSetting(id, name, description, String.valueOf(value));
			out.add(heading, setting, () -> write(info, setting.get()));
		} else if (type.isEnum()) {
			Object[] constants = type.getEnumConstants();
			String[] labels = new String[constants.length];
			int chosen = 0;
			for (int i = 0; i < constants.length; i++) {
				String constant = ((Enum<?>) constants[i]).name();
				labels[i] = translated(language, "%s.midnightconfig.enum.%s.%s".formatted(info.modid, type.getSimpleName(), constant), constant);
				if (constants[i] == value) {
					chosen = i;
				}
			}
			ListSetting setting = new ListSetting(id, name, description, labels, chosen);
			out.add(heading, setting, () -> write(info, constants[setting.index()]));
		} else {
			// Lists, identifiers and the like: left to MidnightLib's own screen.
			out.incomplete();
		}
	}

	/** Set the config field, and the copy MidnightLib's own screen shows. */
	private static void write(EntryInfo info, Object value) {
		try {
			info.field.set(null, value);
			info.setValue(value);
		} catch (IllegalAccessException e) {
			throw new IllegalStateException(e);
		}
	}

	private static Object number(Class<?> type, Number value) {
		if (type == int.class) {
			return Math.round(value.floatValue());
		}
		return type == float.class ? (Object) value.floatValue() : (Object) value.doubleValue();
	}

	private static Double parse(String text, boolean whole, double min, double max) {
		try {
			double value = whole ? Integer.parseInt(text.strip()) : Double.parseDouble(text.strip());
			return Double.isFinite(value) && value >= min && value <= max ? value : null;
		} catch (NumberFormatException e) {
			return null;
		}
	}

	private static String trim(double value) {
		String text = Double.toString(value);
		return text.endsWith(".0") ? text.substring(0, text.length() - 2) : text;
	}
}
