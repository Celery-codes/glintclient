package dev.glintclient.oneconfig;

import com.google.gson.JsonElement;
import org.polyfrost.oneconfig.api.config.v1.Config;
import org.polyfrost.oneconfig.api.config.v1.ValueFormatter;
import org.polyfrost.oneconfig.api.config.v1.annotations.Checkbox;
import org.polyfrost.oneconfig.api.config.v1.annotations.Color;
import org.polyfrost.oneconfig.api.config.v1.annotations.Dropdown;
import org.polyfrost.oneconfig.api.config.v1.annotations.Include;
import org.polyfrost.oneconfig.api.config.v1.annotations.Info;
import org.polyfrost.oneconfig.api.config.v1.annotations.ItemList;
import org.polyfrost.oneconfig.api.config.v1.annotations.MasterToggle;
import org.polyfrost.oneconfig.api.config.v1.annotations.Slider;
import org.polyfrost.oneconfig.api.config.v1.annotations.Switch;
import org.polyfrost.oneconfig.api.config.v1.annotations.Text;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

/** Finds a config's options: its fields that carry one of the option annotations. */
public final class Options {
	private static final String[] NONE = {};

	private Options() {
	}

	public static List<Option> find(Config config) {
		// A subclass's fields come after its parent's, as they would be declared.
		List<Class<?>> classes = new ArrayList<>();
		for (Class<?> each = config.getClass(); each != null && each != Config.class; each = each.getSuperclass()) {
			classes.add(0, each);
		}
		List<Option> found = new ArrayList<>();
		for (Class<?> each : classes) {
			for (Field field : each.getDeclaredFields()) {
				try {
					Option option = option(field, config);
					if (option != null) {
						found.add(option);
					}
				} catch (RuntimeException e) {
					Standin.LOG.warn("Skipping the option {} of {}", field.getName(), each.getName(), e);
				}
			}
		}
		return found;
	}

	private static Option option(Field field, Config config) {
		int modifiers = field.getModifiers();
		if (field.isSynthetic()) {
			return null;
		}
		Object owner = Modifier.isStatic(modifiers) ? null : config;
		Info info = field.getAnnotation(Info.class);
		if (info != null) {
			field.setAccessible(true);
			return plain(Option.Kind.INFO, field, owner, info.title(), info.description(), info.category(), info.subcategory());
		}
		// A field that can't be assigned can't be an option.
		if (Modifier.isFinal(modifiers)) {
			return null;
		}
		Switch toggle = field.getAnnotation(Switch.class);
		Checkbox checkbox = field.getAnnotation(Checkbox.class);
		Slider slider = field.getAnnotation(Slider.class);
		Color color = field.getAnnotation(Color.class);
		Dropdown dropdown = field.getAnnotation(Dropdown.class);
		Text text = field.getAnnotation(Text.class);
		ItemList items = field.getAnnotation(ItemList.class);
		Option option;
		if (field.isAnnotationPresent(MasterToggle.class)) {
			option = new Option(Option.Kind.SWITCH, field, owner, "Enabled", "", "", "", true, 0, 0, 0, NONE, false, null);
		} else if (toggle != null) {
			option = plain(Option.Kind.SWITCH, field, owner, toggle.title(), toggle.description(), toggle.category(), toggle.subcategory());
		} else if (checkbox != null) {
			option = plain(Option.Kind.SWITCH, field, owner, checkbox.title(), checkbox.description(), checkbox.category(), checkbox.subcategory());
		} else if (slider != null) {
			float max = slider.max() > slider.min() ? slider.max() : slider.min() + 100f;
			option = new Option(Option.Kind.SLIDER, field, owner, slider.title(), slider.description(), slider.category(),
					slider.subcategory(), false, slider.min(), max, Math.max(0f, slider.step()), NONE, false, formatter(slider.formatter()));
		} else if (color != null) {
			option = new Option(Option.Kind.COLOR, field, owner, color.title(), color.description(), color.category(),
					color.subcategory(), false, 0, 0, 0, NONE, color.alpha(), null);
		} else if (dropdown != null) {
			option = new Option(Option.Kind.DROPDOWN, field, owner, dropdown.title(), dropdown.description(), dropdown.category(),
					dropdown.subcategory(), false, 0, 0, 0, dropdown.options().clone(), false, null);
		} else if (text != null) {
			option = plain(Option.Kind.TEXT, field, owner, text.title(), text.description(), text.category(), text.subcategory());
		} else if (items != null) {
			option = plain(Option.Kind.ITEM_LIST, field, owner, items.title(), items.description(), items.category(), items.subcategory());
		} else if (field.isAnnotationPresent(Include.class)) {
			option = plain(Option.Kind.HIDDEN, field, owner, "", "", "", "");
		} else {
			return null;
		}
		field.setAccessible(true);
		return option;
	}

	private static Option plain(Option.Kind kind, Field field, Object owner, String title, String description, String category, String subcategory) {
		return new Option(kind, field, owner, title, description, category, subcategory, false, 0, 0, 0, NONE, false, null);
	}

	private static ValueFormatter formatter(Class<? extends ValueFormatter> type) {
		if (type == ValueFormatter.class) {
			return null;
		}
		try {
			var constructor = type.getDeclaredConstructor();
			constructor.setAccessible(true);
			return constructor.newInstance();
		} catch (ReflectiveOperationException | RuntimeException e) {
			Standin.LOG.warn("Couldn't make the formatter {}", type.getName(), e);
			return null;
		}
	}

	// What the config needs of an option, kept out of the option's public face.

	public static JsonElement json(Option option) {
		return option.toJson();
	}

	public static void read(Option option, JsonElement json) {
		option.fromJson(json);
	}

	public static void listen(Option option, Runnable callback) {
		option.onChange(callback);
	}

	public static void check(Option option, java.util.function.Predicate<Object> check) {
		option.onCheck(check);
	}

	public static void changed(Option option, Runnable changed) {
		option.whenChanged(changed);
	}
}
