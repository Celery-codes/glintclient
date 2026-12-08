package dev.glintclient.features;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.KeySetting;
import dev.glintclient.config.Setting;
import dev.glintclient.feature.Category;
import dev.glintclient.feature.Feature;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/**
 * Settings for Glint itself, reached from the menu's Settings entry. It has no card and
 * no switch: it is always on.
 */
public final class GlintSettings extends Feature {
	{
		group("Menu");
	}

	/**
	 * The key that opens the menu. The game owns the key (the binding is also listed in
	 * Controls); Glint's config keeps it too, for any modifiers held with it.
	 */
	public final KeySetting menuKey = setting(new KeySetting(
			"menu_key", "Menu key", "Opens this menu in game.", "key.keyboard.right.shift"));
	public final BoolSetting animations = setting(new BoolSetting(
			"animations", "Animations", "Fade and slide as the menu changes.", true));

	{
		group("Sounds");
	}

	/** Glint's own short sounds in its menus and screens, in place of the game's click. */
	public final BoolSetting uiSounds = setting(new BoolSetting(
			"ui-sounds", "Menu sounds", "Soft sounds for pointing at, clicking and switching things in Glint's menus and screens.", true));
	public final dev.glintclient.config.FloatSetting uiVolume = setting(new dev.glintclient.config.FloatSetting(
			"ui-volume", "Menu sound volume", "How loud they are, under the game's master volume.", 60f, 0f, 100f, 5f, "%"));
	/** Glint's quiet track on the title screen and the menus around it, in place of the game's menu music. */
	public final BoolSetting titleMusic = setting(new BoolSetting(
			"title-music", "Glint music on the title screen",
			"The launcher's quiet track before you enter a world, in place of the game's menu music. It plays even with the game's Music slider at nothing.", true));
	public final dev.glintclient.config.FloatSetting titleVolume = setting(new dev.glintclient.config.FloatSetting(
			"title-volume", "Title music volume", "How loud the track is, under the game's Master and UI sliders.", 60f, 0f, 100f, 5f, "%"));
	/** The title screen's speaker button. Silences whichever music plays there, Glint's or the game's. */
	public final BoolSetting titleMuted = setting(new BoolSetting(
			"title-muted", "Mute music on the title screen",
			"No music before you enter a world. The same switch as the speaker button on the title screen.", false));
	/** A quiet held chord for as long as Glint's menu is open. */
	public final BoolSetting menuAmbient = setting(new BoolSetting(
			"menu-ambient", "Ambient sound in this menu",
			"A soft held chord that fades in while this menu is open and out when it closes.", true));
	public final dev.glintclient.config.FloatSetting menuAmbientVolume = setting(new dev.glintclient.config.FloatSetting(
			"menu-ambient-volume", "Menu ambient volume", "How loud it is, under the game's Master and UI sliders.", 50f, 0f, 100f, 5f, "%"));

	{
		uiVolume.shownWhen(uiSounds::get);
		titleVolume.shownWhen(titleMusic::get);
		menuAmbientVolume.shownWhen(menuAmbient::get);
		group("Screens");
	}

	/** How Glint's pause menu is laid out. */
	public enum PauseLayout {
		LEFT("Left"),
		CENTER("Centered"),
		COMPACT("Compact");

		private final String label;

		PauseLayout(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	/** How big the pause menu's buttons are. */
	public enum PauseSize {
		SMALL("Small"),
		MEDIUM("Medium"),
		LARGE("Large");

		private final String label;

		PauseSize(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	/** What is done to the game behind the pause menu. */
	public enum PauseBackground {
		BLUR("Blur and dim"),
		DIM("Dim"),
		NONE("None");

		private final String label;

		PauseBackground(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	/** Glint's title screen in place of the game's: the launcher's scene, and the buttons redrawn. */
	public final BoolSetting customTitle = setting(new BoolSetting(
			"custom-title", "Glint title screen",
			"Glint's own title screen: a picture of the game, your player, and Glint's buttons. Turn off for the game's own.", true));
	/** Glint's loading screens: the one while the game starts, and the scene behind loading a world or connecting. */
	public final BoolSetting customLoading = setting(new BoolSetting(
			"custom-loading", "Glint loading screens",
			"Glint's mark and progress bar while the game starts, and a plain Glint background behind loading a world or connecting.", true));
	public final BoolSetting customPause = setting(new BoolSetting(
			"custom-pause", "Glint pause menu",
			"The pause menu in Glint's look, with your pinned features beside it. Turn off for the game's own.", true));
	/** How the pause menu is laid out. */
	public final dev.glintclient.config.ChoiceSetting<PauseLayout> pauseLayout = setting(new dev.glintclient.config.ChoiceSetting<>(
			"pause-layout", "Pause menu layout",
			"Left is a column at the side. Centered is one column in the middle under Glint's logo, with the lesser buttons small in the corner. Compact is only the four buttons that matter, small, in the middle.",
			PauseLayout.LEFT));
	public final dev.glintclient.config.ChoiceSetting<PauseSize> pauseSize = setting(new dev.glintclient.config.ChoiceSetting<>(
			"pause-size", "Pause menu button size", "How wide and tall the pause menu's buttons are.", PauseSize.MEDIUM));
	/** The button that leaves is put where the cursor appears as the menu opens. */
	public final BoolSetting pauseLeaveMiddle = setting(new BoolSetting(
			"pause-leave-middle", "Leave button under the cursor",
			"Puts the button that leaves the world exactly in the middle of the window, so Escape and one click leaves. Off, the buttons are centered as a group.", true));
	public final BoolSetting pauseLogo = setting(new BoolSetting(
			"pause-logo", "Show the Glint logo", "Glint's mark and name over the pause menu's buttons.", true));
	public final BoolSetting pauseIcons = setting(new BoolSetting(
			"pause-icons", "Icons on the buttons", "A small icon beside each button's name.", true));
	public final BoolSetting pauseExtras = setting(new BoolSetting(
			"pause-extras", "Show the lesser buttons",
			"Advancements, Statistics, Open to LAN and the game's small square buttons. Off, only Back to Game, Glint mods, Options and the button that leaves are left.", true));
	public final BoolSetting pausePins = setting(new BoolSetting(
			"pause-pins", "Show pinned features", "A button for each feature or mod you pinned, at the top right of the pause menu.", true));
	public final dev.glintclient.config.ChoiceSetting<PauseBackground> pauseBackground = setting(new dev.glintclient.config.ChoiceSetting<>(
			"pause-background", "Behind the pause menu",
			"Blur and dim follows the game's own menu blur setting. Dim only darkens the game. None leaves it as it is.", PauseBackground.BLUR));
	public final BoolSetting customWorlds = setting(new BoolSetting(
			"custom-worlds", "Glint singleplayer screen", "The list of worlds in Glint's look. Turn off for the game's own.", true));
	public final BoolSetting customServers = setting(new BoolSetting(
			"custom-servers", "Glint multiplayer screen", "The list of servers in Glint's look. Turn off for the game's own.", true));
	public final BoolSetting customPacks = setting(new BoolSetting(
			"custom-packs", "Glint resource packs screen", "The resource pack lists in Glint's look. Turn off for the game's own.", true));

	{
		pauseLayout.shownWhen(customPause::get);
		pauseSize.shownWhen(customPause::get);
		pauseBackground.shownWhen(customPause::get);
		pauseLeaveMiddle.shownWhen(() -> customPause.get() && pauseLayout.get() != PauseLayout.LEFT);
		// Compact is the four buttons and nothing else: these have nothing to switch there.
		java.util.function.BooleanSupplier roomy = () -> customPause.get() && pauseLayout.get() != PauseLayout.COMPACT;
		pauseLogo.shownWhen(roomy);
		pauseIcons.shownWhen(roomy);
		pauseExtras.shownWhen(roomy);
		pausePins.shownWhen(roomy);
		group("Keybinds");
	}

	/**
	 * Switches to the keybinds of a profile saved in the Glint launcher: the game's keys
	 * and Glint's change at once. What it keeps is only which profile that was.
	 */
	public final dev.glintclient.config.ProfileSetting keybindProfile = setting(new dev.glintclient.config.ProfileSetting(
			"keybind-profile", "Keybind profile",
			"Switch to a set of keybinds saved on the Profiles page of the Glint launcher. The change takes effect straight away.",
			GlintSettings::keybindProfiles, profile -> dev.glintclient.GlintClient.get().useKeybinds(profile)));

	private static java.util.List<dev.glintclient.profiles.KeybindProfile> keybindProfiles() {
		dev.glintclient.GlintClient glint = dev.glintclient.GlintClient.get();
		return glint == null ? java.util.List.of() : glint.keybindProfiles().list();
	}

	{
		group("Theme");
	}

	/** The menu's colors and shapes. Minecraft is the game's font and stepped corners; the others are smooth. */
	public final dev.glintclient.config.ChoiceSetting<dev.glintclient.theme.Theme.Look> menuTheme = setting(new dev.glintclient.config.ChoiceSetting<>(
			"menu-theme", "Menu theme",
			"Dark and Light are solid. Glass lets the game show through, blurred. Minecraft and Minecraft Dark use the game's own font, in its light grey or a dark one.",
			dev.glintclient.theme.Theme.Look.DARK));
	{
		group("Font");
	}

	/** The face of ordinary text in the smooth looks: the menu, Glint's screens and the ones it restyles. */
	public final dev.glintclient.config.ChoiceSetting<dev.glintclient.theme.Theme.Typeface> menuFont = setting(new dev.glintclient.config.ChoiceSetting<>(
			"menu-font", "Font",
			"The typeface of Glint's menu and screens. Headings keep their wide face.",
			dev.glintclient.theme.Theme.Typeface.INTER));

	{
		menuFont.shownWhen(() -> !menuTheme.get().pixel());
		group("Theme");
	}

	/** An accent for the game alone. Off, the game follows the launcher's. */
	public final BoolSetting ownAccent = setting(new BoolSetting(
			"own-accent", "Own accent color in game",
			"Pick an accent for the game that is different from the launcher's. The launcher keeps its own.", false));
	public final dev.glintclient.config.ColorSetting accent = setting(new dev.glintclient.config.ColorSetting(
			"accent", "Accent color", "Buttons, switches and highlights in Glint's menus and screens.", 0xFFF2C14E));

	{
		accent.shownWhen(ownAccent::get);
		group("Backgrounds");
	}

	/** Moves the title screen on to its next picture. Pictures are added in the launcher's Appearance settings. */
	public final dev.glintclient.config.ActionSetting nextBackground = setting(new dev.glintclient.config.ActionSetting(
			"next-background", "Title screen background",
			"Switch to the next picture. Add your own in the Glint launcher, under Settings, Appearance.",
			index -> dev.glintclient.ui.title.Backgrounds.next(), "Next picture"));
	/** The title screen's picture behind the loading screens too, in place of the plain background. */
	public final BoolSetting loadingBackground = setting(new BoolSetting(
			"loading-background", "Title background on loading screens",
			"Show the title screen's picture, dimmed, behind loading a world or connecting.", false));

	{
		group("Setup");
	}

	/** Goes through the features step by step again, as on a new instance's first start. */
	public final dev.glintclient.config.ActionSetting runSetup = setting(new dev.glintclient.config.ActionSetting(
			"run-setup", "First-time setup",
			"Open Glint's setup again, as when this instance first started: quick, full, or skipped.",
			index -> dev.glintclient.GlintClient.get().runSetup(), "Run setup"));
	/**
	 * Whether instances made from now on start with the setup. One answer for all of
	 * them, kept with the launcher rather than in this instance's config.
	 */
	public final BoolSetting setupNewInstances = setting(new BoolSetting(
			"setup-new-instances", "Set up new instances",
			"Each new instance starts with the setup the first time it is played. Turn off to skip it from now on.",
			dev.glintclient.setup.NewInstanceSetup.wanted()));

	{
		setupNewInstances.notPersisted();
		group("Other players");
	}

	/** A small Glint mark in front of the names of players who use Glint. */
	public final BoolSetting badges = setting(new BoolSetting(
			"badges", "Glint badge on name tags", "A small Glint mark in front of the name of anyone who plays with Glint, yours included in third person.", true));

	{
		group("Restricted features");
	}

	/** Servers where freecam and the autoclicker may be used. Singleplayer and LAN need no entry. */
	public final dev.glintclient.config.RulesSetting allowedServers = setting(new dev.glintclient.config.RulesSetting(
			"allowed-servers", "Allowed on these servers", "Freecam and the autoclicker work here. They always work in singleplayer and on LAN.",
			false, "Server address", null));
	public final dev.glintclient.config.RulesSetting neverServers = setting(new dev.glintclient.config.RulesSetting(
			"never-servers", "Never on these servers", "Their keys do nothing here, and Glint doesn't ask.",
			false, "Server address", null));

	private KeyMapping mapping;
	/**
	 * Whether this instance has been through the setup, or said no to it. False only in
	 * an instance whose config has never held Glint's own settings: a new one.
	 */
	private boolean setupDone;

	public boolean setupDone() {
		return setupDone;
	}

	public void setupDone(boolean done) {
		if (setupDone != done) {
			setupDone = done;
			changed();
		}
	}
	/** The sections of settings pages the player has folded away, as "page/section". Kept between sessions. */
	private final java.util.Set<String> folded = new java.util.LinkedHashSet<>();

	/** The folded sections. A change to it is followed by {@link #foldedChanged}. */
	public java.util.Set<String> folded() {
		return folded;
	}

	public void foldedChanged() {
		changed();
	}

	/** What the player has pinned for quick access, in the order pinned: "card:" and a feature's id, or "mod:" and a mod's. */
	private final java.util.Set<String> pinned = new java.util.LinkedHashSet<>();

	/** The pins. A change to it is followed by {@link #pinnedChanged}. */
	public java.util.Set<String> pinned() {
		return pinned;
	}

	public void pinnedChanged() {
		changed();
	}

	@Override
	public void writeExtra(com.google.gson.JsonObject json) {
		com.google.gson.JsonArray list = new com.google.gson.JsonArray();
		folded.forEach(list::add);
		json.add("folded", list);
		com.google.gson.JsonArray pins = new com.google.gson.JsonArray();
		pinned.forEach(pins::add);
		json.add("pinned", pins);
		json.addProperty("setup_done", setupDone);
	}

	@Override
	public void readExtra(com.google.gson.JsonObject json) {
		// A config from before there was a setup belongs to an instance already in use.
		setupDone = !(json.get("setup_done") instanceof com.google.gson.JsonPrimitive done) || done.getAsBoolean();
		pinned.clear();
		if (json.get("pinned") instanceof com.google.gson.JsonArray pins) {
			for (com.google.gson.JsonElement each : pins) {
				if (each.isJsonPrimitive() && pinned.size() < 100) {
					pinned.add(each.getAsString());
				}
			}
		}
		folded.clear();
		if (json.get("folded") instanceof com.google.gson.JsonArray list) {
			for (com.google.gson.JsonElement each : list) {
				if (each.isJsonPrimitive() && folded.size() < 500) {
					folded.add(each.getAsString());
				}
			}
		}
	}

	public GlintSettings() {
		super("glint", "Glint settings", "Options for this menu.", Category.GENERAL, true);
	}

	@Override
	public boolean toggleable() {
		return false;
	}

	/** Tie the menu key setting to the game's key binding. */
	public void bind(KeyMapping menuMapping) {
		this.mapping = menuMapping;
		pull();
	}

	/** Take the binding's current key, in case it was changed in Controls. */
	public void pull() {
		if (mapping != null) {
			menuKey.adoptMain(mapping.saveString());
		}
	}

	@Override
	protected void settingChanged(Setting<?> setting) {
		if (setting == setupNewInstances) {
			dev.glintclient.setup.NewInstanceSetup.want(setupNewInstances.get());
		}
		if (setting == ownAccent || setting == accent) {
			dev.glintclient.theme.LauncherAppearance.ownAccent(ownAccent.get() ? accent.get() : null);
		}
		if (setting != menuKey || mapping == null || mapping.saveString().equals(menuKey.main())) {
			return;
		}
		try {
			mapping.setKey(InputConstants.getKey(menuKey.main()));
		} catch (RuntimeException e) {
			// Not a key name the game knows: leave the binding as it was.
			pull();
			return;
		}
		KeyMapping.resetMapping();
		Minecraft.getInstance().options.save();
	}
}
