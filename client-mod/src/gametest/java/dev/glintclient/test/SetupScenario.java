package dev.glintclient.test;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.GlintClient;
import dev.glintclient.config.Setting;
import dev.glintclient.feature.Feature;
import dev.glintclient.setup.SetupPlan;
import dev.glintclient.ui.MenuScreen;
import dev.glintclient.ui.SetupScreen;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A new instance's first start: Glint's setup comes up by itself in place of the title
 * screen and is gone through every way there is. Quick setup with a way of playing,
 * Full setup with the list of mods and a slide for each one that is on, the HUD editor
 * from the last slide, and Skip. Pictures of each slide are saved to look at.
 */
@SuppressWarnings("UnstableApiUsage")
final class SetupScenario {
	private final ClientGameTestContext context;

	SetupScenario(ClientGameTestContext context) {
		this.context = context;
	}

	private static void check(boolean condition, String what) {
		if (!condition) {
			throw new AssertionError(what);
		}
	}

	private Object screen() {
		return context.computeOnClient(minecraft -> minecraft.gui.screen());
	}

	private <T> T setup(java.util.function.Function<SetupScreen, T> question) {
		return context.computeOnClient(minecraft -> question.apply((SetupScreen) minecraft.gui.screen()));
	}

	private void settle() {
		for (int i = 0; i < 60; i++) {
			context.waitTicks(2);
			if (setup(SetupScreen::settled)) {
				context.waitTicks(4);
				return;
			}
		}
		throw new AssertionError("the setup never finished animating");
	}

	private int[] at(String key) {
		return setup(s -> s.locate(key));
	}

	private void click(int guiX, int guiY) {
		int scale = context.computeOnClient(minecraft -> minecraft.getWindow().getGuiScale());
		context.getInput().setCursorPos(guiX * scale, guiY * scale);
		context.waitTick();
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitTicks(2);
	}

	private void clickOn(String key) {
		String widget = key.contains("#") ? key.substring(0, key.indexOf('#')) : key;
		context.runOnClient(minecraft -> ((SetupScreen) minecraft.gui.screen()).reveal(widget));
		context.waitTick();
		int[] rect = at(key);
		check(rect != null, key + " should be on the setup's slide");
		click(rect[0] + rect[2] / 2, rect[1] + rect[3] / 2);
	}

	private String slide() {
		return screen() instanceof SetupScreen ? setup(SetupScreen::slide) : null;
	}

	private Feature feature(String id) {
		for (Feature feature : GlintClient.get().features().all()) {
			if (feature.id.equals(id)) {
				return feature;
			}
		}
		throw new AssertionError("no feature " + id);
	}

	private boolean on(String id) {
		return context.computeOnClient(minecraft -> feature(id).isEnabled());
	}

	void run() {
		for (int i = 0; i < 100 && !(screen() instanceof SetupScreen); i++) {
			context.waitTicks(2);
		}
		// GLINT_SETUP_WINDOW=1920x1080 goes through it in a window of that size, to look at the wide layout.
		String window = System.getenv("GLINT_SETUP_WINDOW");
		if (window != null) {
			String[] size = window.split("x");
			context.runOnClient(minecraft -> minecraft.getWindow().setWindowed(Integer.parseInt(size[0]), Integer.parseInt(size[1])));
			context.waitTicks(20);
		}
		check("welcome".equals(slide()), "a new instance opens on Glint's setup, not the title screen");
		check(!GlintClient.get().settings().setupDone(), "which isn't done yet");
		Map<String, Boolean> atStart = new HashMap<>();
		context.runOnClient(minecraft -> GlintClient.get().features().all().forEach(each -> atStart.put(each.id, each.isEnabled())));
		planIsHonest();
		settle();
		check(at("option:quick") != null && at("option:full") != null && at("option:skip") != null && at("new-instances") != null,
				"the first slide offers Quick setup, Full setup and Skip setup, and the switch for new instances");
		context.takeScreenshot("00a-setup-welcome");

		// Escape is not a way out of it.
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(4);
		check("welcome".equals(slide()), "Escape doesn't close the setup");
		context.takeScreenshot("00a-setup-welcome-escape");

		quick();
		full();

		// Run again from Glint's settings, and skip it this time.
		context.runOnClient(minecraft -> GlintClient.get().runSetup());
		context.waitTicks(4);
		check("welcome".equals(slide()), "the setup can be run again");
		settle();
		clickOn("option:skip");
		context.waitTicks(4);
		check(!(screen() instanceof SetupScreen) && GlintClient.get().settings().setupDone(), "Skip setup closes it for good too");

		if (window != null) {
			context.runOnClient(minecraft -> minecraft.getWindow().setWindowed(854, 480));
			context.waitTicks(20);
		}
		// As the instance was, for the scenarios that follow.
		context.runOnClient(minecraft -> GlintClient.get().features().all().forEach(each -> {
			if (each.toggleable()) {
				each.enabled.set(atStart.get(each.id));
			}
		}));
		context.runOnClient(minecraft -> GlintClient.get().saveConfig());
	}

	/** Every feature a way of playing names exists, and so does every setting picked for a slide. */
	private void planIsHonest() {
		context.runOnClient(minecraft -> {
			List<Feature> all = GlintClient.get().features().all();
			Set<String> ids = new HashSet<>();
			all.forEach(each -> ids.add(each.id));
			for (SetupPlan.Playstyle style : SetupPlan.Playstyle.values()) {
				for (String id : style.featureIds()) {
					check(ids.contains(id), style + " turns on " + id + ", which isn't a feature");
				}
				check(style.features(all).size() == style.featureIds().size(), style + " lists a feature that has no switch");
			}
			for (Feature each : all) {
				List<String> picked = SetupPlan.pickedIds(each.id);
				if (picked == null) {
					continue;
				}
				Set<String> settings = new HashSet<>();
				for (Setting<?> setting : each.settings()) {
					settings.add(setting.id());
				}
				for (String id : picked) {
					check(settings.contains(id), each.id + "'s slide lists " + id + ", which isn't one of its settings");
				}
				check(!SetupPlan.keySettings(each).isEmpty(), each.id + "'s slide has settings");
			}
		});
	}

	/** Quick setup: one slide, a way of playing, and what it turned on. */
	private void quick() {
		clickOn("option:quick");
		settle();
		check("quick".equals(slide()), "Quick setup goes to the ways of playing");
		for (String style : new String[] {"pvp", "survival", "building", "all_round"}) {
			check(at("style:" + style) != null, "which has a card for " + style);
		}
		boolean crosshairBefore = on("crosshair");
		clickOn("next");
		context.waitTicks(4);
		check("quick".equals(slide()), "Continue does nothing before a way of playing is picked");
		context.takeScreenshot("00b-setup-quick");

		clickOn("style:pvp");
		context.waitTicks(4);
		check(on("crosshair") && on("keystrokes") && on("hit-color"), "picking PvP turns its mods on");
		clickOn("style:building");
		context.waitTicks(4);
		check(on("freecam") && on("texture-builder") && on("crosshair") == crosshairBefore && !on("keystrokes"),
				"picking another puts the first one's back as they were");
		settle();
		context.takeScreenshot("00b-setup-quick-picked");

		clickOn("next");
		settle();
		check("done".equals(slide()) && setup(s -> s.has("turned-on")), "Continue goes to the last slide, which says what was turned on");
		context.takeScreenshot("00c-setup-quick-done");
		clickOn("back");
		settle();
		check("quick".equals(slide()), "Back from there is the ways of playing again");
		clickOn("back");
		settle();
		check("welcome".equals(slide()), "and Back again the first slide");
	}

	/** Full setup: the list, a slide for each mod that is on, the HUD editor, Finish. */
	private void full() {
		clickOn("option:full");
		settle();
		check("mods".equals(slide()) && at("mod:fps") != null, "Full setup goes to the list of mods");
		context.takeScreenshot("00d-setup-mods");

		// Two that are off so far, to see their previews: the crosshair and the weather.
		for (String id : new String[] {"crosshair", "weather", "keystrokes"}) {
			boolean was = on(id);
			clickOn("mod:" + id);
			check(on(id) != was, "a click on a mod in the list switches it");
			if (was) {
				clickOn("mod:" + id);
			}
			check(on(id), id + " is on for the slides");
		}
		clickOn("mod:keystrokes#toggle");
		check(!on("keystrokes"), "the switch itself works too");
		context.runOnClient(minecraft -> ((SetupScreen) minecraft.gui.screen()).reveal("mod:weather"));
		context.waitTicks(10);
		context.takeScreenshot("00d-setup-mods-scrolled");

		List<String> expected = context.computeOnClient(minecraft -> {
			java.util.ArrayList<String> ids = new java.util.ArrayList<>();
			for (Feature each : GlintClient.get().features().all()) {
				if (each.toggleable() && each.isEnabled() && !each.settings().isEmpty() && !each.id.equals("glint")) {
					ids.add(each.id);
				}
			}
			return ids;
		});
		clickOn("next");
		settle();
		check("mod".equals(slide()), "Continue goes to the first mod's slide");

		Set<String> seen = new HashSet<>();
		for (int i = 0; i < expected.size(); i++) {
			String id = setup(SetupScreen::modId);
			check(id != null && seen.add(id) && expected.contains(id), "slide " + (i + 1) + " is for a mod that is on, once: " + id);
			check(at("preview") != null && at("header") != null, id + "'s slide has a preview and says what it is");
			String kind = setup(SetupScreen::previewKind);
			context.waitTicks(6);
			context.takeScreenshot("00e-setup-mod-" + id);
			if (id.equals("fps")) {
				check("hud".equals(kind), "a HUD element is drawn live in its preview");
				Setting<?> label = feature("fps").find("label");
				Object was = label.get();
				clickOn("row:label#control");
				check(!label.get().equals(was), "a setting on the slide can be changed");
				clickOn("row:label#control");
			}
			if (id.equals("coordinates")) {
				check(at("row:layout") != null && at("row:label-color") == null, "a slide starts with the few settings picked for it");
				clickOn("more");
				context.waitTicks(6);
				context.runOnClient(minecraft -> ((SetupScreen) minecraft.gui.screen()).reveal("row:label-color"));
				context.waitTicks(4);
				check(at("row:label-color") != null, "All settings brings out the rest");
				context.takeScreenshot("00e-setup-mod-coordinates-all");
				clickOn("more");
				context.waitTicks(6);
				check(at("row:label-color") == null, "and Fewer settings puts them away");
			}
			if (id.equals("crosshair")) {
				check("crosshair".equals(kind), "the crosshair is drawn live in its preview");
			}
			if (id.equals("weather")) {
				// Something that only shows in a world has photographs, and the one shown follows the setting.
				check("pictures".equals(kind), "the weather's preview is photographs of the game");
				check("off".equals(setup(SetupScreen::previewShowing)), "set to clear, it shows the game as it is");
				context.runOnClient(minecraft -> ((dev.glintclient.config.ChoiceSetting<?>) feature("weather").find("kind")).select(1));
				context.waitTicks(10);
				check("rain".equals(setup(SetupScreen::previewShowing)), "and set to rain, the photograph of rain");
				int[] pane = at("preview");
				click(pane[0] + pane[2] / 4, pane[1] + pane[3] / 2);
				context.waitTicks(10);
				context.takeScreenshot("00e-setup-mod-weather-rain");
				context.runOnClient(minecraft -> ((dev.glintclient.config.ChoiceSetting<?>) feature("weather").find("kind")).select(0));
			}
			if (id.equals("fullbright")) {
				check("night-vision".equals(setup(SetupScreen::previewShowing)), "fullbright shows the photograph for its mode");
			}
			if (i == 1) {
				clickOn("back");
				settle();
				check(!id.equals(setup(SetupScreen::modId)), "Back goes to the slide before");
				clickOn("next");
				settle();
				check(id.equals(setup(SetupScreen::modId)), "and Next comes forward again");
			}
			clickOn("next");
			settle();
		}
		check(seen.size() == expected.size(), "every mod that is on had a slide: " + seen + " of " + expected);
		check("done".equals(slide()), "after the last mod comes the last slide");
		check(at("arrange") != null, "which offers to arrange the HUD, since HUD elements are on");
		context.takeScreenshot("00f-setup-done");

		clickOn("arrange");
		context.waitTicks(10);
		check(screen() instanceof MenuScreen && context.computeOnClient(minecraft -> ((MenuScreen) minecraft.gui.screen()).editingHud()),
				"Arrange the HUD opens the HUD editor");
		context.takeScreenshot("00f-setup-arrange");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(6);
		check("done".equals(slide()), "and leaving it comes back to the last slide");
		settle();

		clickOn("next");
		context.waitTicks(4);
		check(!(screen() instanceof SetupScreen) && GlintClient.get().settings().setupDone(), "Finish closes the setup for good");
		context.waitTicks(10);
		check(!(screen() instanceof SetupScreen), "and it doesn't come back");
	}
}
