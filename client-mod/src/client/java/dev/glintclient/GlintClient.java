package dev.glintclient;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.config.ConfigStore;
import dev.glintclient.cosmetics.CapeProfiler;
import dev.glintclient.cosmetics.GlintCapes;
import dev.glintclient.feature.Feature;
import dev.glintclient.feature.FeatureRegistry;
import dev.glintclient.features.ArmorHud;
import dev.glintclient.features.AutoClicker;
import dev.glintclient.features.Chat;
import dev.glintclient.features.ChatTweaks;
import dev.glintclient.features.CoordinatesHud;
import dev.glintclient.features.Crosshair;
import dev.glintclient.features.FpsHud;
import dev.glintclient.features.Freecam;
import dev.glintclient.features.Fullbright;
import dev.glintclient.features.GlintSettings;
import dev.glintclient.features.HitColor;
import dev.glintclient.features.Hitboxes;
import dev.glintclient.features.MotionBlur;
import dev.glintclient.features.Nametags;
import dev.glintclient.features.Particles;
import dev.glintclient.features.PotionHud;
import dev.glintclient.features.Performance;
import dev.glintclient.features.SoundController;
import dev.glintclient.features.SprintSneak;
import dev.glintclient.features.TimeChanger;
import dev.glintclient.features.Weather;
import dev.glintclient.features.Zoom;
import dev.glintclient.features.KeystrokesHud;
import dev.glintclient.hud.HudManager;
import dev.glintclient.theme.Theme;
import dev.glintclient.ui.ChatTabs;
import dev.glintclient.ui.MenuScreen;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.options.OptionsScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.List;

public final class GlintClient implements ClientModInitializer {
	public static final String MOD_ID = "glintclient";
	public static final Logger LOG = LoggerFactory.getLogger("Glint");
	/** Unsaved changes are written this often, as a backstop to saving when a menu closes. */
	private static final int AUTOSAVE_TICKS = 200;

	private static GlintClient instance;

	private final FeatureRegistry features = new FeatureRegistry();
	private final GlintSettings settings = new GlintSettings();
	private final Hitboxes hitboxes = new Hitboxes();
	private final SprintSneak sprintSneak = new SprintSneak();
	private final Chat chat = new Chat();
	private final Performance performance = new Performance();
	private final Freecam freecam = new Freecam();
	/** Made in {@link #registerFeatures}, after the theme its default colors come from is loaded. */
	private CoordinatesHud coordinates;
	private KeyMapping copyCoordinatesKey;
	private final Fullbright fullbright = new Fullbright();
	private KeyMapping fullbrightKey;
	private KeyMapping fullbrightModeKey;
	private final Zoom zoom = new Zoom();
	private KeyMapping zoomKey;
	private final dev.glintclient.features.VelocityHud velocity = new dev.glintclient.features.VelocityHud();
	private KeyMapping resetPeakKey;
	private final dev.glintclient.features.TextureBuilder textureBuilder = new dev.glintclient.features.TextureBuilder();
	private KeyMapping textureBuilderKey;
	private final dev.glintclient.features.Notes notes = new dev.glintclient.features.Notes();
	private KeyMapping notesKey;
	private final dev.glintclient.features.TntTimer tntTimer = new dev.glintclient.features.TntTimer();
	private final dev.glintclient.permit.ServerPermissions permissions =
			new dev.glintclient.permit.ServerPermissions(settings.allowedServers, settings.neverServers);
	private KeyMapping freecamKey;
	private final AutoClicker autoClicker = new AutoClicker();
	private KeyMapping autoClickerKey;
	private KeyMapping hitboxKey;
	private KeyMapping sprintModeKey;
	private KeyMapping sneakModeKey;
	private ConfigStore config;
	private KeyMapping menuKey;
	private int ticksSinceSave;
	/** The setup has been put up once since the game started; closing it without an answer leaves it for next time. */
	private boolean setupOffered;
	private final dev.glintclient.profiles.KeybindProfiles keybindProfiles = new dev.glintclient.profiles.KeybindProfiles();

	public static GlintClient get() {
		return instance;
	}

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}

	public FeatureRegistry features() {
		return features;
	}

	/** Glint's own options: the menu key, animations. */
	public GlintSettings settings() {
		return settings;
	}

	/** Open the menu, returning to {@code parent} (or the game, if null) when it closes. */
	public void openMenu(Minecraft minecraft, Screen parent) {
		// The menu key may have been rebound in Controls since the menu was last open.
		pullKeys(minecraft);
		minecraft.setScreenAndShow(new MenuScreen(parent));
	}

	/** Start the setup, which goes back to whatever the menu was opened from when it ends. */
	public void runSetup() {
		Minecraft minecraft = Minecraft.getInstance();
		Screen behind = minecraft.gui.screen() instanceof MenuScreen menu ? menu.parent() : minecraft.gui.screen();
		pullKeys(minecraft);
		minecraft.setScreenAndShow(new dev.glintclient.ui.SetupScreen(behind));
	}

	/**
	 * A new instance's first title screen gets the setup, once per start of the game,
	 * unless new instances were told to skip it.
	 */
	private void offerSetup(Minecraft minecraft) {
		if (setupOffered || settings.setupDone()
				|| !(minecraft.gui.screen() instanceof net.minecraft.client.gui.screens.TitleScreen)) {
			return;
		}
		setupOffered = true;
		if (!dev.glintclient.setup.NewInstanceSetup.wanted()) {
			// Opted out: this instance counts as set up, so turning setups back on later doesn't surprise it.
			settings.setupDone(true);
			saveConfig();
			return;
		}
		runSetup();
	}

	/** The keybind profiles saved in the Glint launcher. */
	public dev.glintclient.profiles.KeybindProfiles keybindProfiles() {
		return keybindProfiles;
	}

	/** Switch to a launcher profile's keybinds, now, and save them. */
	public int useKeybinds(dev.glintclient.profiles.KeybindProfile profile) {
		Minecraft minecraft = Minecraft.getInstance();
		int changed = dev.glintclient.profiles.KeybindProfiles.apply(minecraft, features, profile, () -> pullKeys(minecraft));
		saveConfig();
		LOG.info("Switched to the keybind profile {} ({} bindings changed)", profile.name(), changed);
		return changed;
	}

	/** Have every Glint key setting take the key its binding has now. */
	private void pullKeys(Minecraft minecraft) {
		settings.pull();
		hitboxes.pull();
		sprintSneak.pull(minecraft);
		chat.pull(minecraft);
		freecam.pull();
		coordinates.pull();
		fullbright.pull();
		zoom.pull();
		velocity.pull();
		textureBuilder.pull();
		notes.pull();
		autoClicker.pull();
	}

	@Override
	public void onInitializeClient() {
		instance = this;
		// Before the features, whose default colors come from the theme.
		Theme.load();
		// The accent chosen in the launcher, over the built-in one.
		dev.glintclient.theme.LauncherAppearance.load();
		// Notices from the launcher (friends' messages and the like), shown as toasts.
		dev.glintclient.notify.LauncherLink.start();
		registerFeatures();
		// The rim around the player on the title screen is a picture the game draws for Glint.
		net.fabricmc.fabric.api.client.rendering.v1.PictureInPictureRendererRegistry.register(
				context -> new dev.glintclient.ui.title.Silhouette.Renderer());

		config = new ConfigStore(FabricLoader.getInstance().getConfigDir().resolve("glintclient.json"), features);
		try {
			config.load();
		} catch (IOException e) {
			// Leave the unreadable file where it is and run on defaults.
			LOG.error("Couldn't read the Glint config; using defaults", e);
		}

		KeyMapping.Category keys = KeyMapping.Category.register(id("glint"));
		menuKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.glintclient.menu", InputConstants.KEY_RSHIFT, keys));
		settings.bind(menuKey);
		// Unbound until the player picks a key; F3+B works either way.
		hitboxKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.glintclient.hitboxes", InputConstants.UNKNOWN.getValue(), keys));
		hitboxes.bind(hitboxKey);
		// Unbound until the player picks keys: they switch sprint and sneak between toggle and hold.
		sprintModeKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.glintclient.sprint_mode", InputConstants.UNKNOWN.getValue(), keys));
		sneakModeKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.glintclient.sneak_mode", InputConstants.UNKNOWN.getValue(), keys));
		sprintSneak.bind(sprintModeKey, sneakModeKey);
		freecamKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.glintclient.freecam", InputConstants.UNKNOWN.getValue(), keys));
		freecam.bind(freecamKey);
		autoClickerKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.glintclient.autoclicker", InputConstants.UNKNOWN.getValue(), keys));
		// Unbound until the player picks keys: they turn fast clicking on the held mouse button on and off.
		KeyMapping fastLeftKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.glintclient.fast_left_click", InputConstants.UNKNOWN.getValue(), keys));
		KeyMapping fastRightKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.glintclient.fast_right_click", InputConstants.UNKNOWN.getValue(), keys));
		// Unbound until chosen: press it, then click a mouse button, and that button keeps clicking.
		KeyMapping stickyKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.glintclient.sticky_click", InputConstants.UNKNOWN.getValue(), keys));
		autoClicker.bind(autoClickerKey, fastLeftKey, fastRightKey, stickyKey);
		// Unbound until the player picks a key: it copies the position to the clipboard.
		copyCoordinatesKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.glintclient.copy_coordinates", InputConstants.UNKNOWN.getValue(), keys));
		coordinates.bind(copyCoordinatesKey);
		// The one Glint key bound from the start, to C as zoom usually is.
		zoomKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.glintclient.zoom", InputConstants.KEY_C, keys));
		zoom.bind(zoomKey);
		// Unbound until the player picks keys: fullbright on and off, and its two modes.
		fullbrightKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.glintclient.fullbright", InputConstants.UNKNOWN.getValue(), keys));
		fullbrightModeKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.glintclient.fullbright_mode", InputConstants.UNKNOWN.getValue(), keys));
		fullbright.bind(fullbrightKey, fullbrightModeKey);
		// Unbound until the player picks a key: it starts the velocity HUD's peak speed again.
		resetPeakKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.glintclient.reset_peak_speed", InputConstants.UNKNOWN.getValue(), keys));
		velocity.bind(resetPeakKey);
		// Unbound until the player picks a key: it turns the Texture Builder on and off.
		textureBuilderKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.glintclient.texture_builder", InputConstants.UNKNOWN.getValue(), keys));
		textureBuilder.bind(textureBuilderKey);
		// Unbound until the player picks a key: it opens notes and the calculator over the game.
		notesKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.glintclient.notes", InputConstants.UNKNOWN.getValue(), keys));
		notes.bind(notesKey);
		// Notes are kept in a file of their own: they can get long, and are not settings.
		notes.load(FabricLoader.getInstance().getConfigDir().resolve("glintclient-notes.json"));
		// "Not now" on the permission question lasts until the server is left.
		net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register((handler, minecraft) -> {
			// The launcher's play statistics read this line: the game itself does not
			// log leaving a server. Its wording is `LEFT_MARKER` in the launcher's stats.rs.
			LOG.info("Glint: left the world");
			permissions.left();
			freecam.stop();
			autoClicker.idle();
		});
		LevelExtractionEvents.END_EXTRACTION.register(hitboxes::extract);
		LevelRenderEvents.COLLECT_SUBMITS.register(hitboxes::submit);
		LevelExtractionEvents.END_EXTRACTION.register(tntTimer::extract);
		LevelRenderEvents.COLLECT_SUBMITS.register(tntTimer::submit);

		// A filled map's tooltip picture: the stack says which map, this draws it.
		net.fabricmc.fabric.api.client.rendering.v1.ClientTooltipComponentCallback.EVENT.register(data ->
				data instanceof dev.glintclient.features.MapPreviews.MapTooltip map ? dev.glintclient.features.MapPreviews.get().component(map) : null);

		HudManager hud = new HudManager(features);
		HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, id("hud"), graphics -> {
			CapeProfiler.frame();
			dev.glintclient.perf.FrameMeter.frame();
			hud.extract(graphics, graphics.deltaTracker());
		});

		ClientTickEvents.END_CLIENT_TICK.register(this::tick);
		// Mods written for OneConfig: Glint stands in for it and shows their options.
		if (FabricLoader.getInstance().isModLoaded(dev.glintclient.oneconfig.Standin.MOD_ID)) {
			dev.glintclient.mods.OneConfigReader.install();
			ClientTickEvents.END_CLIENT_TICK.register(dev.glintclient.mods.OneConfigReader::tick);
		}
		ClientLifecycleEvents.CLIENT_STOPPING.register(minecraft -> saveConfig());
		ScreenEvents.AFTER_INIT.register(this::addOptionsButton);
		ScreenEvents.AFTER_INIT.register(this::addBuilderButton);
		ScreenEvents.AFTER_INIT.register((minecraft, screen, width, height) -> ChatTabs.attach(minecraft, screen));
		// Chat and inventories leave the HUD in view: a left click on a HUD element there goes to the element first.
		ScreenEvents.AFTER_INIT.register((minecraft, screen, width, height) -> {
			if (screen instanceof net.minecraft.client.gui.screens.ChatScreen
					|| screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>) {
				net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents.allowMouseClick(screen).register((clicked, event) ->
						event.button() != InputConstants.MOUSE_BUTTON_LEFT || !hud.click(event.x(), event.y()));
			}
		});
		LOG.info("Glint Client ready with {} features", features.all().size());
	}

	/** Every feature is listed here, in the order the menu shows them. */
	private void registerFeatures() {
		features.register(new FpsHud());
		coordinates = features.register(new CoordinatesHud());
		features.register(new PotionHud());
		features.register(new ArmorHud());
		features.register(new KeystrokesHud());
		features.register(velocity);
		features.register(tntTimer);
		features.register(new dev.glintclient.features.MapPreviews());
		features.register(textureBuilder);
		features.register(notes);
		features.register(new dev.glintclient.features.TabList());
		features.register(sprintSneak);
		features.register(zoom);
		features.register(new SoundController());
		features.register(performance);
		features.register(freecam);
		features.register(autoClicker);
		features.register(chat);
		features.register(new ChatTweaks());
		features.register(new Crosshair());
		features.register(new HitColor());
		features.register(hitboxes);
		features.register(new Nametags());
		features.register(new Particles());
		features.register(new TimeChanger());
		features.register(new Weather());
		features.register(new MotionBlur());
		features.register(fullbright);
		features.register(new dev.glintclient.features.EnchantGlint());
		// Made here, after the theme its default colors come from is loaded.
		dev.glintclient.features.BlockOutline blockOutline = features.register(new dev.glintclient.features.BlockOutline());
		LevelRenderEvents.BEFORE_BLOCK_OUTLINE.register(blockOutline::draw);
		features.register(new GlintCapes());
		features.register(settings);
	}

	private void tick(Minecraft minecraft) {
		dev.glintclient.theme.LauncherAppearance.tick();
		dev.glintclient.ui.UiSounds.tick(minecraft);
		offerSetup(minecraft);
		// Answers the performance tweaks remembered are good until the next tick.
		dev.glintclient.perf.Tweaks.tick++;
		if (!dev.glintclient.perf.Tweaks.benchmarking) {
			dev.glintclient.perf.Tweaks.master = performance.isEnabled();
		}
		// Each counts only with its modifiers held (Alt + a key, say); a plain key needs none.
		if (settings.menuKey.pressed(menuKey) && minecraft.gui.screen() == null) {
			openMenu(minecraft, null);
		}
		if (hitboxes.key.pressed(hitboxKey) && hitboxes.isEnabled()) {
			hitboxes.toggleShown(minecraft);
		}
		if (sprintSneak.switchKey(true).pressed(sprintModeKey) && sprintSneak.isEnabled()) {
			sprintSneak.switchMode(minecraft, true);
		}
		if (sprintSneak.switchKey(false).pressed(sneakModeKey) && sprintSneak.isEnabled()) {
			sprintSneak.switchMode(minecraft, false);
		}
		if (freecam.key().pressed(freecamKey)) {
			freecam.toggle(minecraft);
		}
		if (coordinates.copyKey().pressed(copyCoordinatesKey) && coordinates.isEnabled()) {
			coordinates.copy(minecraft);
		}
		if (zoom.key().pressed(zoomKey) && zoom.isEnabled()) {
			zoom.pressed();
		}
		if (velocity.resetKey().pressed(resetPeakKey) && velocity.isEnabled()) {
			velocity.resetPeak();
		}
		if (textureBuilder.key().pressed(textureBuilderKey) && textureBuilder.isEnabled()) {
			textureBuilder.toggle(minecraft);
		}
		if (notes.key().pressed(notesKey) && notes.isEnabled() && minecraft.gui.screen() == null) {
			notes.open(minecraft);
		}
		// These two work with the card off: they are how it is switched on.
		if (fullbright.toggleKey().pressed(fullbrightKey)) {
			fullbright.toggle(minecraft);
		}
		if (fullbright.modeKey().pressed(fullbrightModeKey)) {
			fullbright.switchMode(minecraft);
		}
		if (!freecam.isEnabled()) {
			// Switched off in the menu while flying.
			freecam.stop();
		}
		if (!autoClicker.isEnabled()) {
			autoClicker.idle();
		}
		// The capes feature asks who uses Glint as it looks up capes; with capes off, the badges still need asking.
		GlintCapes capes = GlintCapes.get();
		if (capes != null && !capes.isEnabled() && settings.badges.get()) {
			capes.lookUp(minecraft);
		}
		List<Feature> all = features.all();
		for (int i = 0; i < all.size(); i++) {
			Feature feature = all.get(i);
			if (feature.isEnabled()) {
				feature.tick(minecraft);
			}
		}
		if (++ticksSinceSave >= AUTOSAVE_TICKS) {
			ticksSinceSave = 0;
			saveConfig();
		}
	}

	/** Put a "Glint" button in the top-right corner of the game's Options screen and of the pause menu. */
	private void addOptionsButton(Minecraft minecraft, Screen screen, int width, int height) {
		boolean pauseMenu = screen instanceof net.minecraft.client.gui.screens.PauseScreen pause && pause.showsPauseMenu();
		if (!(screen instanceof OptionsScreen) && !pauseMenu) {
			return;
		}
		if (pauseMenu && settings.customPause.get()) {
			// Glint's own pause menu has its button and the pins in its layout.
			return;
		}
		Button button = Button.builder(Component.literal("Glint"), pressed -> openMenu(minecraft, screen))
				.bounds(width - 66, 6, 60, 20)
				.build();
		Screens.getWidgets(screen).add(button);
		if (!pauseMenu) {
			return;
		}
		// Quick access: a button under it for each thing the player has pinned, straight to its settings.
		int y = 28;
		int shown = 0;
		for (String pin : settings.pinned()) {
			if (shown == MAX_QUICK_BUTTONS || y + 20 > height) {
				break;
			}
			String name = null;
			java.util.function.Supplier<Screen> target = null;
			if (pin.startsWith("card:")) {
				String id = pin.substring(5);
				for (Feature feature : features.all()) {
					if (feature.id.equals(id)) {
						name = feature.name;
						target = () -> new MenuScreen(screen, feature);
					}
				}
			} else if (pin.startsWith("mod:")) {
				String id = pin.substring(4);
				for (dev.glintclient.mods.ModInfo mod : dev.glintclient.mods.InstalledMods.get(screen)) {
					if (mod.id.equals(id)) {
						name = mod.name;
						target = () -> new MenuScreen(screen, id);
					}
				}
			}
			if (target == null) {
				// Pinned once, gone now (a mod taken out): nothing to open.
				continue;
			}
			java.util.function.Supplier<Screen> open = target;
			int buttonWidth = Math.min(140, Math.max(60, minecraft.font.width(name) + 12));
			Button quick = Button.builder(Component.literal(name), pressed -> {
				pullKeys(minecraft);
				minecraft.setScreenAndShow(open.get());
			}).bounds(width - 6 - buttonWidth, y, buttonWidth, 20).build();
			Screens.getWidgets(screen).add(quick);
			y += 22;
			shown++;
		}
	}

	private static final int MAX_QUICK_BUTTONS = 8;

	/** While the Texture Builder's card is on, a button in the corner of the inventory opens its page. */
	private void addBuilderButton(Minecraft minecraft, Screen screen, int width, int height) {
		if (!textureBuilder.isEnabled()
				|| !(screen instanceof net.minecraft.client.gui.screens.inventory.InventoryScreen
						|| screen instanceof net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen)) {
			return;
		}
		Button button = Button.builder(Component.literal("Texture Builder"), pressed -> {
			pullKeys(minecraft);
			minecraft.setScreenAndShow(new MenuScreen(null, textureBuilder));
		}).bounds(width - 96, 6, 90, 20).build();
		Screens.getWidgets(screen).add(button);
	}

	/** Write the config if anything changed. Failures are logged, never thrown into the game. */
	public void saveConfig() {
		notes.save();
		try {
			config.saveIfDirty();
		} catch (IOException e) {
			LOG.error("Couldn't save the Glint config", e);
		}
	}
}
