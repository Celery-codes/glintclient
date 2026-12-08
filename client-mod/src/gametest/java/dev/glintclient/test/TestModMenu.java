package dev.glintclient.test;

import com.mojang.blaze3d.platform.InputConstants;
import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import dev.isxander.yacl3.api.ConfigCategory;
import dev.isxander.yacl3.api.Option;
import dev.isxander.yacl3.api.OptionDescription;
import dev.isxander.yacl3.api.YetAnotherConfigLib;
import dev.isxander.yacl3.api.controller.ColorControllerBuilder;
import dev.isxander.yacl3.api.controller.EnumControllerBuilder;
import dev.isxander.yacl3.api.controller.IntegerSliderControllerBuilder;
import dev.isxander.yacl3.api.controller.StringControllerBuilder;
import dev.isxander.yacl3.api.controller.TickBoxControllerBuilder;
import me.shedaniel.clothconfig2.api.ConfigBuilder;
import me.shedaniel.clothconfig2.api.ConfigEntryBuilder;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.awt.Color;
import java.util.Map;

/**
 * Gives the test mod a YACL config screen, and FerriteCore (which has none of its own)
 * a Cloth Config one, through Mod Menu's API: the same way real mods offer theirs. The
 * in-game test then checks Glint reads both and writes changes back.
 */
public final class TestModMenu implements ModMenuApi {
	public enum Mode { ONE, TWO, THREE }

	// The "config files": what the screens read and write.
	public static boolean yaclToggle;
	public static int yaclSlider = 10;
	public static Mode yaclMode = Mode.ONE;
	public static Color yaclColor = new Color(0xFF3366);
	public static String yaclText = "hello";
	public static int yaclSaves;

	public static boolean clothToggle;
	public static int clothSlider = 10;
	public static Mode clothMode = Mode.ONE;
	public static String clothText = "hello";
	public static int clothNumber = 5;
	public static int clothSaves;

	@Override
	public ConfigScreenFactory<?> getModConfigScreenFactory() {
		return TestModMenu::yacl;
	}

	@Override
	public Map<String, ConfigScreenFactory<?>> getProvidedConfigScreenFactories() {
		return Map.of("ferritecore", TestModMenu::cloth);
	}

	private static Screen yacl(Screen parent) {
		return YetAnotherConfigLib.createBuilder()
				.title(Component.literal("Glint test (YACL)"))
				.category(ConfigCategory.createBuilder()
						.name(Component.literal("General"))
						.option(Option.<Boolean>createBuilder()
								.name(Component.literal("Yacl toggle"))
								.description(OptionDescription.of(Component.literal("A switch from a YACL screen.")))
								.binding(false, () -> yaclToggle, value -> yaclToggle = value)
								.controller(TickBoxControllerBuilder::create)
								.build())
						.option(Option.<Integer>createBuilder()
								.name(Component.literal("Yacl slider"))
								.binding(10, () -> yaclSlider, value -> yaclSlider = value)
								.controller(option -> IntegerSliderControllerBuilder.create(option).range(0, 100).step(5))
								.build())
						.option(Option.<Mode>createBuilder()
								.name(Component.literal("Yacl mode"))
								.binding(Mode.ONE, () -> yaclMode, value -> yaclMode = value)
								.controller(option -> EnumControllerBuilder.create(option).enumClass(Mode.class))
								.build())
						.option(Option.<Color>createBuilder()
								.name(Component.literal("Yacl color"))
								.binding(new Color(0xFF3366), () -> yaclColor, value -> yaclColor = value)
								.controller(ColorControllerBuilder::create)
								.build())
						.option(Option.<String>createBuilder()
								.name(Component.literal("Yacl text"))
								.binding("hello", () -> yaclText, value -> yaclText = value)
								.controller(StringControllerBuilder::create)
								.build())
						.build())
				.save(() -> yaclSaves++)
				.build()
				.generateScreen(parent);
	}

	private static Screen cloth(Screen parent) {
		ConfigBuilder builder = ConfigBuilder.create().setParentScreen(parent).setTitle(Component.literal("Glint test (Cloth)"));
		ConfigEntryBuilder entries = builder.entryBuilder();
		me.shedaniel.clothconfig2.api.ConfigCategory general = builder.getOrCreateCategory(Component.literal("General"));
		general.addEntry(entries.startBooleanToggle(Component.literal("Cloth toggle"), clothToggle)
				.setDefaultValue(false)
				.setTooltip(Component.literal("A switch from a Cloth Config screen."))
				.setSaveConsumer(value -> clothToggle = value)
				.build());
		general.addEntry(entries.startIntSlider(Component.literal("Cloth slider"), clothSlider, 0, 50)
				.setDefaultValue(10)
				.setSaveConsumer(value -> clothSlider = value)
				.build());
		general.addEntry(entries.startEnumSelector(Component.literal("Cloth mode"), Mode.class, clothMode)
				.setDefaultValue(Mode.ONE)
				.setSaveConsumer(value -> clothMode = value)
				.build());
		general.addEntry(entries.startStrField(Component.literal("Cloth text"), clothText)
				.setDefaultValue("hello")
				.setSaveConsumer(value -> clothText = value)
				.build());
		general.addEntry(entries.startIntField(Component.literal("Cloth number"), clothNumber)
				.setDefaultValue(5)
				.setMin(0)
				.setMax(1000)
				.setSaveConsumer(value -> clothNumber = value)
				.build());
		// A kind of option Glint doesn't draw itself, so the page has to send you to the mod's screen for it.
		general.addEntry(entries.startKeyCodeField(Component.literal("Cloth key"), InputConstants.UNKNOWN)
				.setDefaultValue(InputConstants.UNKNOWN)
				.build());
		builder.setSavingRunnable(() -> clothSaves++);
		return builder.build();
	}
}
