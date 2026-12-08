package dev.glintclient.mods;

import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ColorSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.ListSetting;
import dev.glintclient.config.TextSetting;
import me.shedaniel.clothconfig2.api.AbstractConfigEntry;
import me.shedaniel.clothconfig2.api.AbstractConfigListEntry;
import me.shedaniel.clothconfig2.gui.AbstractConfigScreen;
import me.shedaniel.clothconfig2.gui.entries.BooleanListEntry;
import me.shedaniel.clothconfig2.gui.entries.ColorEntry;
import me.shedaniel.clothconfig2.gui.entries.IntegerSliderEntry;
import me.shedaniel.clothconfig2.gui.entries.LongSliderEntry;
import me.shedaniel.clothconfig2.gui.entries.SelectionListEntry;
import me.shedaniel.clothconfig2.gui.entries.SubCategoryListEntry;
import me.shedaniel.clothconfig2.gui.entries.TextFieldListEntry;
import me.shedaniel.clothconfig2.gui.entries.TextListEntry;
import me.shedaniel.clothconfig2.gui.entries.TooltipListEntry;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * Reads the options out of a Cloth Config screen. A Cloth screen is a set of entries,
 * each one a widget that holds its value until the screen is saved. Cloth has no public
 * way to set most of them from outside, so this reaches into a few well-known entry
 * types and leaves every other kind to the mod's own screen. If an entry isn't shaped
 * as expected it is skipped, never guessed at. Only loaded when Cloth Config is installed.
 */
final class ClothReader {
	private ClothReader() {
	}

	static NativeSettings read(Screen screen) {
		if (!(screen instanceof AbstractConfigScreen cloth)) {
			return null;
		}
		NativeSettings out = new NativeSettings("Cloth Config");
		Map<Component, List<AbstractConfigEntry<?>>> categories = cloth.getCategorizedEntries();
		boolean oneCategory = categories.size() == 1;
		for (Map.Entry<Component, List<AbstractConfigEntry<?>>> category : categories.entrySet()) {
			String heading = oneCategory ? "" : NativeSettings.clean(category.getKey().getString());
			for (AbstractConfigEntry<?> entry : category.getValue()) {
				add(out, cloth, heading, entry);
			}
		}
		// Runs every entry's save and then the mod's own "write the file" step, without
		// leaving for another screen.
		out.saver(() -> cloth.saveAll(false));
		return out.settings().isEmpty() ? null : out;
	}

	private static void add(NativeSettings out, AbstractConfigScreen cloth, String heading, AbstractConfigEntry<?> entry) {
		if (entry instanceof TextListEntry) {
			return;
		}
		// Entries inside a sub-category aren't told which screen they belong to until that
		// screen is first shown, and some of their answers depend on it.
		if (entry.getConfigScreen() == null) {
			entry.setScreen(cloth);
		}
		if (entry instanceof SubCategoryListEntry sub) {
			String name = NativeSettings.clean(sub.getCategoryName().getString());
			String inner = heading.isEmpty() ? name : heading + " › " + name;
			for (AbstractConfigListEntry<?> child : sub.getValue()) {
				add(out, cloth, inner, child);
			}
			return;
		}
		if (entry instanceof AbstractConfigListEntry<?> listEntry && !listEntry.isEditable()) {
			out.incomplete();
			return;
		}
		String name = NativeSettings.clean(entry.getFieldName().getString());
		String description = description(entry);
		String id = out.id(heading, name);
		try {
			if (entry instanceof BooleanListEntry bool) {
				AtomicBoolean held = (AtomicBoolean) field(BooleanListEntry.class, "bool").get(bool);
				BoolSetting setting = new BoolSetting(id, name, description, bool.getValue());
				out.add(heading, setting, () -> {
					held.set(setting.get());
					bool.save();
				});
			} else if (entry instanceof IntegerSliderEntry slider) {
				int min = field(IntegerSliderEntry.class, "minimum").getInt(slider);
				int max = field(IntegerSliderEntry.class, "maximum").getInt(slider);
				if (!NativeSettings.sliderWorthy(min, max, 1)) {
					out.incomplete();
					return;
				}
				FloatSetting setting = new FloatSetting(id, name, description, slider.getValue(), min, max, 1f, "");
				out.add(heading, setting, () -> {
					slider.setValue(Math.round(setting.get()));
					slider.save();
				});
			} else if (entry instanceof LongSliderEntry slider) {
				long min = field(LongSliderEntry.class, "minimum").getLong(slider);
				long max = field(LongSliderEntry.class, "maximum").getLong(slider);
				if (!NativeSettings.sliderWorthy(min, max, 1)) {
					out.incomplete();
					return;
				}
				FloatSetting setting = new FloatSetting(id, name, description, slider.getValue(), min, max, 1f, "");
				out.add(heading, setting, () -> {
					slider.setValue(Math.round(setting.get()));
					slider.save();
				});
			} else if (entry instanceof SelectionListEntry<?> selection) {
				addSelection(out, heading, id, name, description, selection);
			} else if (entry instanceof ColorEntry color) {
				boolean alpha = field(ColorEntry.class, "alpha").getBoolean(color);
				ColorSetting setting = new ColorSetting(id, name, description, alpha ? color.getValue() : color.getValue() | 0xFF000000, alpha);
				out.add(heading, setting, () -> {
					color.setValue(alpha ? setting.get() : setting.get() & 0x00FFFFFF);
					color.save();
				});
			} else if (entry instanceof TextFieldListEntry<?> text) {
				// Strings, and whole or decimal numbers typed into a box. Cloth judges what is
				// typed: a value it reports an error for is put back and refused.
				String current = String.valueOf(text.getValue());
				String[] last = {current};
				TextSetting setting = new TextSetting(id, name, description, current, candidate -> {
					text.setValue(candidate);
					boolean fine = text.getError().isEmpty();
					if (!fine) {
						text.setValue(last[0]);
					}
					return fine;
				});
				out.add(heading, setting, () -> {
					text.setValue(setting.get());
					last[0] = setting.get();
					text.save();
				});
			} else {
				// Key bindings, lists, dropdowns and anything a mod made itself.
				out.incomplete();
			}
		} catch (ReflectiveOperationException | RuntimeException e) {
			// This version of Cloth isn't laid out the way this expects.
			out.incomplete();
		}
	}

	@SuppressWarnings({"unchecked", "rawtypes"})
	private static void addSelection(NativeSettings out, String heading, String id, String name, String description,
			SelectionListEntry<?> selection) throws ReflectiveOperationException {
		List<Object> values = (List<Object>) field(SelectionListEntry.class, "values").get(selection);
		AtomicInteger index = (AtomicInteger) field(SelectionListEntry.class, "index").get(selection);
		Function namer = (Function) field(SelectionListEntry.class, "nameProvider").get(selection);
		String[] labels = new String[values.size()];
		for (int i = 0; i < labels.length; i++) {
			Object label = namer.apply(values.get(i));
			labels[i] = NativeSettings.clean(label instanceof Component component ? component.getString() : String.valueOf(label));
		}
		ListSetting setting = new ListSetting(id, name, description, labels, index.get());
		out.add(heading, setting, () -> {
			index.set(setting.index());
			selection.save();
		});
	}

	private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
		Field field = owner.getDeclaredField(name);
		field.setAccessible(true);
		return field;
	}

	private static String description(AbstractConfigEntry<?> entry) {
		StringBuilder text = new StringBuilder();
		if (entry instanceof TooltipListEntry<?> withTooltip) {
			withTooltip.getTooltip().ifPresent(lines -> {
				for (Component line : lines) {
					text.append(line.getString()).append(' ');
				}
			});
		}
		if (entry.isRequiresRestart()) {
			text.append("Takes effect after a restart.");
		}
		return NativeSettings.clean(text.toString());
	}
}
