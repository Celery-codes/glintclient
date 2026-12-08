package dev.glintclient.mods;

import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ColorSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.ListSetting;
import dev.glintclient.config.TextSetting;
import dev.isxander.yacl3.api.ButtonOption;
import dev.isxander.yacl3.api.ConfigCategory;
import dev.isxander.yacl3.api.Controller;
import dev.isxander.yacl3.api.LabelOption;
import dev.isxander.yacl3.api.ListOption;
import dev.isxander.yacl3.api.Option;
import dev.isxander.yacl3.api.OptionFlag;
import dev.isxander.yacl3.api.OptionGroup;
import dev.isxander.yacl3.api.PlaceholderCategory;
import dev.isxander.yacl3.api.YetAnotherConfigLib;
import dev.isxander.yacl3.api.controller.ValueFormatter;
import dev.isxander.yacl3.gui.YACLScreen;
import dev.isxander.yacl3.gui.controllers.BooleanController;
import dev.isxander.yacl3.gui.controllers.ColorController;
import dev.isxander.yacl3.gui.controllers.TickBoxController;
import dev.isxander.yacl3.gui.controllers.cycling.CyclingListController;
import dev.isxander.yacl3.gui.controllers.cycling.ICyclingController;
import dev.isxander.yacl3.gui.controllers.dropdown.AbstractDropdownController;
import dev.isxander.yacl3.gui.controllers.slider.ISliderController;
import dev.isxander.yacl3.gui.controllers.string.IStringController;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

import java.awt.Color;
import java.lang.reflect.Field;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Reads the options out of a YetAnotherConfigLib screen. YACL screens are built from a
 * tree of categories, groups and options, each option with a controller that says what
 * kind of control it is; that tree is public API, and this walks it. Only loaded when
 * YACL is installed.
 */
final class YaclReader {
	private YaclReader() {
	}

	static NativeSettings read(Screen screen) {
		if (!(screen instanceof YACLScreen yacl)) {
			return null;
		}
		YetAnotherConfigLib config = yacl.config;
		NativeSettings out = new NativeSettings("YACL");
		// Options can ask for something to happen once they are saved (chunks rebuilt,
		// resources reloaded). They are collected here and run when the file is written.
		Set<OptionFlag> pending = new LinkedHashSet<>();
		boolean oneCategory = config.categories().size() == 1;

		for (ConfigCategory category : config.categories()) {
			if (category instanceof PlaceholderCategory) {
				// A tab that opens some other screen.
				out.incomplete();
				continue;
			}
			String categoryName = NativeSettings.clean(category.name().getString());
			for (OptionGroup group : category.groups()) {
				if (group instanceof ListOption<?>) {
					out.incomplete();
					continue;
				}
				String groupName = NativeSettings.clean(group.name().getString());
				String heading = group.isRoot() || groupName.isEmpty() ? (oneCategory ? "" : categoryName)
						: oneCategory ? groupName : categoryName + " › " + groupName;
				for (Option<?> option : group.options()) {
					add(out, heading, option, pending);
				}
			}
		}
		out.saver(() -> {
			config.saveFunction().run();
			Minecraft minecraft = Minecraft.getInstance();
			for (OptionFlag flag : pending) {
				flag.accept(minecraft);
			}
			pending.clear();
		});
		return out.settings().isEmpty() ? null : out;
	}

	@SuppressWarnings("unchecked")
	private static void add(NativeSettings out, String heading, Option<?> option, Set<OptionFlag> pending) {
		if (option instanceof LabelOption) {
			return;
		}
		if (option instanceof ButtonOption || !option.available()) {
			out.incomplete();
			return;
		}
		Controller<?> controller = option.controller();
		String name = NativeSettings.clean(option.name().getString());
		String description = NativeSettings.clean(option.description().text().getString());
		boolean restart = option.flags().contains(OptionFlag.GAME_RESTART);
		if (restart) {
			description = description.isEmpty() ? "Takes effect after a restart." : description + " Takes effect after a restart.";
		}
		String id = out.id(heading, name);
		// Applied at once, like Glint's own settings, rather than held until a Save button.
		Runnable apply = () -> {
			option.applyValue();
			for (OptionFlag flag : option.flags()) {
				// YACL's restart flag opens a screen of its own; the description says it instead.
				if (flag != OptionFlag.GAME_RESTART) {
					pending.add(flag);
				}
			}
		};

		if (controller instanceof BooleanController || controller instanceof TickBoxController) {
			Option<Boolean> flag = (Option<Boolean>) option;
			BoolSetting setting = new BoolSetting(id, name, description, Boolean.TRUE.equals(flag.pendingValue()));
			out.add(heading, setting, () -> {
				flag.requestSet(setting.get());
				apply.run();
			});
		} else if (controller instanceof ICyclingController<?> cycling) {
			String[] labels = labels(cycling);
			if (labels == null) {
				out.incomplete();
				return;
			}
			ListSetting setting = new ListSetting(id, name, description, labels, cycling.getPendingValue());
			out.add(heading, setting, () -> {
				cycling.setPendingValue(setting.index());
				apply.run();
			});
		} else if (controller instanceof ColorController color) {
			Option<Color> colorOption = (Option<Color>) option;
			ColorSetting setting = new ColorSetting(id, name, description, colorOption.pendingValue().getRGB(), color.allowAlpha());
			out.add(heading, setting, () -> {
				colorOption.requestSet(new Color(setting.get(), true));
				apply.run();
			});
		} else if (controller instanceof ISliderController<?> slider
				&& NativeSettings.sliderWorthy(slider.min(), slider.max(), slider.interval())) {
			FloatSetting setting = new FloatSetting(id, name, description, (float) slider.pendingValue(),
					(float) slider.min(), (float) slider.max(), (float) slider.interval(), "");
			out.add(heading, setting, () -> {
				slider.setPendingValue(setting.get());
				apply.run();
			});
		} else if (controller instanceof AbstractDropdownController<?> dropdown && !dropdown.allowAnyValue
				&& !dropdown.getAllowedValues().isEmpty() && dropdown.getAllowedValues().size() <= 60) {
			List<String> allowed = dropdown.getAllowedValues();
			ListSetting setting = new ListSetting(id, name, description, allowed.toArray(new String[0]),
					Math.max(0, allowed.indexOf(dropdown.getString())));
			out.add(heading, setting, () -> {
				dropdown.setFromString(allowed.get(setting.index()));
				apply.run();
			});
		} else if (controller instanceof IStringController<?> text) {
			// Free text, and numbers with too wide a range for a slider. YACL checks what is typed.
			TextSetting setting = new TextSetting(id, name, description, text.getString(), text::isInputValid);
			out.add(heading, setting, () -> {
				text.setFromString(setting.get());
				apply.run();
			});
		} else {
			out.incomplete();
		}
	}

	/** The name of every option a cycling control steps through, or null if they can't be read. */
	@SuppressWarnings({"unchecked", "rawtypes"})
	private static String[] labels(ICyclingController<?> cycling) {
		if (!(cycling instanceof CyclingListController<?>)) {
			return null;
		}
		try {
			// The values and how to name them are private to the controller.
			Field valuesField = CyclingListController.class.getDeclaredField("values");
			Field formatterField = CyclingListController.class.getDeclaredField("valueFormatter");
			valuesField.setAccessible(true);
			formatterField.setAccessible(true);
			List<Object> values = (List<Object>) valuesField.get(cycling);
			ValueFormatter formatter = (ValueFormatter) formatterField.get(cycling);
			String[] labels = new String[values.size()];
			for (int i = 0; i < labels.length; i++) {
				labels[i] = NativeSettings.clean(formatter.format(values.get(i)).getString());
			}
			return labels.length == cycling.getCycleLength() ? labels : null;
		} catch (ReflectiveOperationException | RuntimeException e) {
			return null;
		}
	}
}
