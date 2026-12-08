package dev.glintclient.test;

import org.polyfrost.compose.render.PolyColor;
import org.polyfrost.oneconfig.api.config.v1.Config;
import org.polyfrost.oneconfig.api.config.v1.annotations.Color;
import org.polyfrost.oneconfig.api.config.v1.annotations.Dropdown;
import org.polyfrost.oneconfig.api.config.v1.annotations.MasterToggle;
import org.polyfrost.oneconfig.api.config.v1.annotations.Slider;
import org.polyfrost.oneconfig.api.config.v1.annotations.Switch;

/**
 * A config declared the way mods written for OneConfig declare theirs, for the test of
 * Glint's stand-in. Only made in the OneConfig scenario: once it exists its options are
 * what this test mod shows, in place of its YACL ones.
 */
public final class TestOneConfig extends Config {
	public static final TestOneConfig INSTANCE = new TestOneConfig();

	@MasterToggle
	public static boolean enabled = true;
	@Switch(title = "One toggle", description = "A switch declared for OneConfig.", category = "General", subcategory = "Switches")
	public static boolean oneToggle = false;
	@Slider(title = "One slider", category = "General", subcategory = "Numbers", max = 100f, step = 5f)
	public static int oneSlider = 20;
	@Dropdown(title = "One choice", category = "General", subcategory = "Numbers", options = {"First", "Second", "Third"})
	public static int oneChoice = 0;
	@Color(title = "One color", category = "Looks")
	public static PolyColor oneColor = new PolyColor(0xFF3366CC);

	private TestOneConfig() {
		super("glint-test-oneconfig.json", "Glint test", Category.QOL);
		save();
	}
}
