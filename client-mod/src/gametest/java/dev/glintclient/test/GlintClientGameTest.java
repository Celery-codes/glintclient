package dev.glintclient.test;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.GlintClient;
import dev.glintclient.cosmetics.CapeService;
import dev.glintclient.cosmetics.GlintCapes;
import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ColorSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.feature.Feature;
import dev.glintclient.features.Crosshair;
import dev.glintclient.features.Hitboxes;
import dev.glintclient.features.MotionBlur;
import dev.glintclient.features.Nametags;
import dev.glintclient.features.Chat;
import dev.glintclient.features.ChatTweaks;
import dev.glintclient.features.Particles;
import dev.glintclient.features.SprintSneak;
import dev.glintclient.features.TimeChanger;
import dev.glintclient.features.Weather;
import dev.glintclient.hud.HudElement;
import dev.glintclient.hud.HudLayout;
import dev.glintclient.ui.MenuScreen;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.options.OptionsScreen;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Drives the real game: opens the menu, clicks through it, drags a HUD element, then
 * loads a world. Screenshots land in the run directory's {@code screenshots} folder.
 *
 * <p>The menu is asked where things are ({@code MenuScreen.locate}) and the test clicks
 * there with the real mouse, so it exercises the menu's own hit-testing at whatever
 * size the window and GUI scale make it.
 */
@SuppressWarnings("UnstableApiUsage")
public class GlintClientGameTest implements FabricClientGameTest {
	private ClientGameTestContext context;

	@Override
	public void runTest(ClientGameTestContext context) {
		this.context = context;
		Path config = FabricLoader.getInstance().getConfigDir().resolve("glintclient.json");
		// GLINT_TEST_ONLY=mixins loads every class Glint hooks into, so after a Minecraft update all the broken hooks are in one log.
		if ("mixins".equals(System.getenv("GLINT_TEST_ONLY"))) {
			org.spongepowered.asm.mixin.MixinEnvironment.getCurrentEnvironment().audit();
			context.setScreen(() -> new net.minecraft.client.gui.screens.TitleScreen());
			return;
		}
		// GLINT_TEST_ONLY=pack isn't a test: it measures the game with whatever mods are loaded.
		if ("pack".equals(System.getenv("GLINT_TEST_ONLY"))) {
			new PackBenchmark(context).run();
			return;
		}
		// GLINT_TEST_ONLY=setup-capture isn't a test: it photographs the game for the setup's previews.
		if ("setup-capture".equals(System.getenv("GLINT_TEST_ONLY"))) {
			for (int i = 0; i < 100 && !(screen() instanceof dev.glintclient.ui.SetupScreen); i++) {
				context.waitTicks(2);
			}
			context.setScreen(() -> new net.minecraft.client.gui.screens.TitleScreen());
			new SetupCapture(context).run();
			return;
		}
		// Always first: the test's game folder is new, so the setup is waiting in place of the title screen.
		firstTimeSetup();
		// GLINT_TEST_ONLY=setup stops here: the first-time setup alone.
		if ("setup".equals(System.getenv("GLINT_TEST_ONLY"))) {
			return;
		}
		// GLINT_TEST_ONLY=capture isn't a test: it photographs landscapes for the title screen's own picture.
		if ("capture".equals(System.getenv("GLINT_TEST_ONLY"))) {
			new BackgroundCapture(context).run();
			return;
		}
		titleScreen();
		// GLINT_TEST_ONLY=title stops here: the title screen and what it opens.
		if ("title".equals(System.getenv("GLINT_TEST_ONLY"))) {
			return;
		}

		// GLINT_TEST_ONLY=capes skips the menu scenarios, for working on capes alone.
		// GLINT_TEST_ONLY=pvp runs only the crosshair and hit color scenario.
		// GLINT_TEST_ONLY=oneconfig runs only the scenario for mods written for OneConfig.
		// GLINT_TEST_ONLY=menu runs the menu on the title screen, its looks and the restyled screens.
		if ("menu".equals(System.getenv("GLINT_TEST_ONLY"))) {
			menuOnTitleScreen();
			looksAndWindow();
			restyledScreens();
			glintSettings();
			return;
		}
		// GLINT_TEST_ONLY=pause runs only the restyled screens, the pause menu's layouts among them.
		if ("pause".equals(System.getenv("GLINT_TEST_ONLY"))) {
			restyledScreens();
			return;
		}
		// GLINT_TEST_ONLY=big photographs the menu in a 2560 by 1440 window at GUI scale 4, for looking at closely.
		if ("big".equals(System.getenv("GLINT_TEST_ONLY"))) {
			context.runOnClient(minecraft -> {
				minecraft.getWindow().setWindowed(2560, 1440);
				minecraft.options.guiScale().set(4);
				minecraft.resizeGui();
			});
			context.waitTicks(10);
			openMenu();
			settle();
			context.takeScreenshot("90-big-menu");
			context.setScreen(() -> null);
			context.runOnClient(minecraft -> minecraft.getWindow().setWindowed(854, 480));
			context.waitTicks(10);
			return;
		}
		if ("oneconfig".equals(System.getenv("GLINT_TEST_ONLY"))) {
			oneConfigMods();
			return;
		}
		if (System.getenv("GLINT_TEST_ONLY") != null) {
			inWorld();
			return;
		}
		menuOnTitleScreen();
		looksAndWindow();
		restyledScreens();
		menuByKeyboard();
		glintSettings();
		otherMods();
		nativeModSettings();
		menuAtEveryScale();
		hudEditor();
		check(Files.exists(config), "closing the menus should have written " + config);
		optionsButton();
		inWorld();
	}

	// ------------------------------------------------------------- scenarios

	/** A new instance's first start: the setup, gone through every way. See {@link SetupScenario}. */
	private void firstTimeSetup() {
		new SetupScenario(context).run();
	}

	private int[] titleButton(String key) {
		return context.computeOnClient(minecraft -> dev.glintclient.ui.title.GlintTitle.locate(key));
	}

	/** Scroll the open menu down and back for two seconds; logs the cost and returns how many frames were drawn. */
	private int scrollNumbers(String label) {
		MenuScreen.drawNanos = 0;
		MenuScreen.drawFrames = 0;
		for (int i = 0; i < 40; i++) {
			int direction = i < 20 ? -1 : 1;
			context.runOnClient(minecraft -> minecraft.gui.screen().mouseScrolled(300, 200, 0, direction));
			context.waitTick();
			if (i == 30 && label.equals("smooth")) {
				// Part-way through a glide, to look at: nothing should be blurred or torn.
				context.takeScreenshot("00m-menu-mid-scroll");
			}
		}
		int frames = MenuScreen.drawFrames;
		GlintClient.LOG.info("Menu scrolling ({}): {} microseconds a frame over {} frames", label,
				MenuScreen.drawNanos / 1000 / Math.max(1, frames), frames);
		return frames;
	}

	private void clickTitle(String key) {
		int[] rect = titleButton(key);
		check(rect != null, "the title screen should have a " + key + " button");
		click(rect[0] + rect[2] / 2, rect[1] + rect[3] / 2);
		context.waitTicks(4);
	}

	private boolean glintTitleShown() {
		return context.computeOnClient(minecraft -> dev.glintclient.ui.title.GlintTitle.shown());
	}

	/** Glint's title screen: its own buttons working, the shortcuts, the original menu and the way back, and the off switch. */
	private void titleScreen() {
		context.waitTicks(10);
		check(screen() instanceof net.minecraft.client.gui.screens.TitleScreen && glintTitleShown(),
				"the title screen is Glint's");
		moveCursor(300, 60);
		context.waitTicks(20);
		context.takeScreenshot("00e-title");
		// How long a frame of the title screen takes to draw, with the cursor on the move.
		dev.glintclient.ui.title.GlintTitle.drawNanos = 0;
		dev.glintclient.ui.title.GlintTitle.drawFrames = 0;
		for (int i = 0; i < 40; i++) {
			moveCursor(60 + i * 8, 60 + (i % 10) * 12);
		}
		GlintClient.LOG.info("Title screen draw: {} microseconds a frame over {} frames",
				dev.glintclient.ui.title.GlintTitle.drawNanos / 1000 / Math.max(1, dev.glintclient.ui.title.GlintTitle.drawFrames),
				dev.glintclient.ui.title.GlintTitle.drawFrames);
		for (String key : new String[] {"singleplayer", "multiplayer", "glint", "original", "quit", "screenshots", "music", "options", "resource-packs", "account", "skin"}) {
			check(titleButton(key) != null, "the title screen has a " + key + " button");
		}

		// The speaker button: a click silences the title's track, another brings it back, the wheel is its volume.
		context.waitTicks(50);
		float playing = context.computeOnClient(minecraft -> dev.glintclient.ui.UiSounds.titleLevel());
		check(playing > 0.3f, "the title's track is playing before it is muted, level " + playing);
		clickTitle("music");
		context.waitTicks(20);
		context.takeScreenshot("00e-title-muted");
		float silenced = context.computeOnClient(minecraft -> dev.glintclient.ui.UiSounds.titleLevel());
		check(GlintClient.get().settings().titleMuted.get() && silenced == 0f, "the speaker button mutes the title's track, level " + silenced);
		check(context.computeOnClient(minecraft -> minecraft.getSituationalMusic() == null), "and the game's own menu music does not take its place");
		int[] speaker = titleButton("music");
		context.runOnClient(minecraft -> minecraft.gui.screen().mouseScrolled(speaker[0] + speaker[2] / 2, speaker[1] + speaker[3] / 2, 0, -1));
		check(GlintClient.get().settings().titleMuted.get(), "scrolling down leaves it muted");
		context.runOnClient(minecraft -> minecraft.gui.screen().mouseScrolled(speaker[0] + speaker[2] / 2, speaker[1] + speaker[3] / 2, 0, 1));
		check(!GlintClient.get().settings().titleMuted.get(), "scrolling up brings it back");
		float volumeBefore = GlintClient.get().settings().titleVolume.get();
		context.runOnClient(minecraft -> minecraft.gui.screen().mouseScrolled(speaker[0] + speaker[2] / 2, speaker[1] + speaker[3] / 2, 0, -1));
		check(GlintClient.get().settings().titleVolume.get() == volumeBefore - 5f, "a notch down is five percent quieter");
		for (int i = 0; i < 30; i++) {
			context.runOnClient(minecraft -> minecraft.gui.screen().mouseScrolled(speaker[0] + speaker[2] / 2, speaker[1] + speaker[3] / 2, 0, -1));
		}
		check(GlintClient.get().settings().titleVolume.get() == 5f, "the wheel stops short of nothing");
		context.runOnClient(minecraft -> GlintClient.get().settings().titleVolume.set(volumeBefore));
		clickTitle("music");
		clickTitle("music");
		context.waitTicks(50);
		float back = context.computeOnClient(minecraft -> dev.glintclient.ui.UiSounds.titleLevel());
		check(!GlintClient.get().settings().titleMuted.get() && back > 0.3f, "and a second click brings the track back, level " + back);

		// The player's head follows the cursor: pictures to look at, cursor to each side of the head and above and below it.
		int width = context.computeOnClient(minecraft -> minecraft.getWindow().getGuiScaledWidth());
		int height = context.computeOnClient(minecraft -> minecraft.getWindow().getGuiScaledHeight());
		int[] figure = titleButton("skin");
		check(figure != null, "the player on the title screen can be clicked");
		int headY = figure[1] + figure[3] / 8;
		moveCursor(figure[0] - 120, headY);
		context.waitTicks(20);
		context.takeScreenshot("00f-title-cursor-left");
		check(context.computeOnClient(minecraft -> dev.glintclient.ui.title.GlintTitle.headYaw()) < -0.2f, "the head turns left for a cursor on the left");
		moveCursor(width - 8, headY);
		context.waitTicks(20);
		context.takeScreenshot("00f-title-cursor-right");
		check(context.computeOnClient(minecraft -> dev.glintclient.ui.title.GlintTitle.headYaw()) > 0.2f, "and right for one on the right");
		moveCursor(figure[0] - 40, 4);
		context.waitTicks(20);
		context.takeScreenshot("00f-title-cursor-above");
		moveCursor(figure[0] - 40, height - 4);
		context.waitTicks(20);
		context.takeScreenshot("00f-title-cursor-below");
		// On the player: the rim around them, and what a click will do.
		moveCursor(figure[0] + figure[2] / 2, figure[1] + figure[3] / 2);
		context.waitTicks(20);
		context.takeScreenshot("00h-title-skin-pointed-at");
		downloadedSkinOutline();

		panels();

		clickTitle("glint");
		check(screen() instanceof MenuScreen, "Glint mods opens the menu");
		settle();
		// How the menu scrolls from the title screen: frames drawn and what each costs, in both looks.
		int smoothFrames = scrollNumbers("smooth");
		context.runOnClient(minecraft -> GlintClient.get().settings().menuTheme.set(dev.glintclient.theme.Theme.Look.MINECRAFT));
		context.waitTicks(6);
		scrollNumbers("pixel");
		context.runOnClient(minecraft -> GlintClient.get().settings().menuTheme.set(dev.glintclient.theme.Theme.Look.DARK));
		context.waitTicks(6);
		// A color that may be see-through has an opacity bar in its picker.
		clickOn("card:block-outline#settings");
		settle();
		clickOn("row:fill-color#control");
		context.waitTicks(10);
		context.runOnClient(minecraft -> ((MenuScreen) minecraft.gui.screen()).reveal("row:fill-color"));
		context.waitTicks(8);
		context.takeScreenshot("00n-fill-color-picker");
		int[] opacity = at("row:fill-color#alpha");
		check(opacity != null, "the fill color's picker has an opacity bar");
		int fillBefore = (Integer) feature("block-outline").settings().stream().filter(s -> s.id().equals("fill-color")).findFirst().orElseThrow().get();
		click(opacity[0] + opacity[2] / 2, opacity[1] + 2);
		int fillAfter = (Integer) feature("block-outline").settings().stream().filter(s -> s.id().equals("fill-color")).findFirst().orElseThrow().get();
		check(fillAfter >>> 24 > fillBefore >>> 24, "and clicking near its top makes the color more solid: " + Integer.toHexString(fillAfter));
		context.runOnClient(minecraft -> feature("block-outline").settings().forEach(dev.glintclient.config.Setting::reset));
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(6);
		check(smoothFrames > 100,"the menu isn't held to 60 frames a second on the title screen: " + smoothFrames + " frames in two seconds");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(6);
		check(glintTitleShown(), "and closing it comes back to Glint's title screen");

		// A stand-in presses the game's own button: the settings shortcut opens the game's Options.
		clickTitle("options");
		check(screen() instanceof OptionsScreen, "the settings shortcut opens the game's Options screen");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(6);
		clickTitle("resource-packs");
		check(screen() instanceof net.minecraft.client.gui.screens.packs.PackSelectionScreen, "the resource packs shortcut opens the pack list");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		for (int i = 0; i < 400 && !(screen() instanceof net.minecraft.client.gui.screens.TitleScreen
				&& context.computeOnClient(minecraft -> minecraft.gui.overlay() == null)); i++) {
			context.waitTick();
		}
		context.waitTicks(10);
		check(glintTitleShown(), "and leaving it comes back to the title screen");
		clickTitle("multiplayer");
		check(!(screen() instanceof net.minecraft.client.gui.screens.TitleScreen), "Multiplayer leaves the title screen");
		context.setScreen(() -> new net.minecraft.client.gui.screens.TitleScreen());
		context.waitTicks(6);
		check(glintTitleShown(), "a new title screen is Glint's too");

		// The original main menu: the game's screen with everything on it, and one button to come back.
		clickTitle("original");
		context.waitTicks(4);
		check(!glintTitleShown() && titleButton("singleplayer") == null && titleButton("come-back") != null,
				"Original main menu shows the game's title screen, with a way back");
		context.takeScreenshot("00g-title-original");
		context.clickScreenButton("menu.options");
		context.waitTicks(4);
		check(screen() instanceof OptionsScreen, "with its own buttons working");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(6);
		check(!glintTitleShown() && titleButton("come-back") != null, "it stays the original menu after visiting another screen");
		// What the original menu leads to is the game's own as well, until Glint's menu is asked for again.
		check(context.computeOnClient(minecraft -> dev.glintclient.ui.title.ScreenSkin.kind(
				new net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen(minecraft.gui.screen())) == null),
				"from the original main menu, the multiplayer screen is the game's own");
		clickTitle("come-back");
		context.waitTicks(6);
		check(glintTitleShown() && titleButton("come-back") == null, "and the button comes back to Glint's");
		check(context.computeOnClient(minecraft -> dev.glintclient.ui.title.ScreenSkin.kind(
				new net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen(minecraft.gui.screen())) == dev.glintclient.ui.title.ScreenSkin.Kind.SERVERS),
				"and back on Glint's, the multiplayer screen is Glint's again");

		// Switched off, the game's own title screen is back for good; and on again.
		context.runOnClient(minecraft -> GlintClient.get().settings().customTitle.set(false));
		context.waitTicks(6);
		check(!glintTitleShown() && titleButton("singleplayer") == null && titleButton("come-back") == null,
				"the setting gives the game's title screen back");
		context.runOnClient(minecraft -> GlintClient.get().settings().customTitle.set(true));
		context.waitTicks(6);
		check(glintTitleShown(), "and Glint's returns when it is switched on again");
		loadingScreens();
	}

	/** Where a Glint button on whatever screen is showing is, by its key; null if there is none. */
	private int[] panelButton(String key) {
		return context.computeOnClient(minecraft -> {
			for (net.minecraft.client.gui.components.AbstractWidget widget : net.fabricmc.fabric.api.client.screen.v1.Screens.getWidgets(minecraft.gui.screen())) {
				if (widget instanceof dev.glintclient.ui.title.TitleButton button && button.key.equals(key)) {
					return new int[] {button.getX(), button.getY(), button.getWidth(), button.getHeight()};
				}
			}
			return null;
		});
	}

	private void clickPanel(String key) {
		int[] rect = panelButton(key);
		check(rect != null, "there should be a " + key + " button");
		click(rect[0] + rect[2] / 2, rect[1] + rect[3] / 2);
		context.waitTicks(4);
	}

	private dev.glintclient.ui.title.CosmeticsScreen cosmeticsScreen() {
		return (dev.glintclient.ui.title.CosmeticsScreen) net.minecraft.client.Minecraft.getInstance().gui.screen();
	}

	private void clickTile(String key) {
		int[] rect = context.computeOnClient(minecraft -> cosmeticsScreen().locate(key));
		check(rect != null, "the cosmetics screen should show " + key);
		click(rect[0] + rect[2] / 2, rect[1] + rect[3] / 2);
		context.waitTicks(4);
	}

	/**
	 * The cosmetics screen: opened by clicking the player or the account button, the skins
	 * saved in the launcher's folder with one put on (against a stand-in for Minecraft's
	 * profile service, which checks what is sent), a dropped file, and the capes.
	 */
	private void cosmetics() {
		Path library = FabricLoader.getInstance().getGameDir().resolve("skin-library-test");
		java.util.List<String> uploads = new java.util.concurrent.CopyOnWriteArrayList<>();
		String profile = "{\"id\":\"x\",\"name\":\"Player0\",\"skins\":[{\"id\":\"s\",\"state\":\"ACTIVE\","
				+ "\"url\":\"http://textures.minecraft.net/texture/x\",\"variant\":\"SLIM\"}],\"capes\":[{\"id\":\"c1\",\"state\":\"INACTIVE\","
				+ "\"url\":\"http://textures.minecraft.net/texture/2340c0e03dd24a11b15a8b33c2a7e9e32abb2051b2481d0ba7defd635ca7a933\",\"alias\":\"Migrator\"}]}";
		com.sun.net.httpserver.HttpServer server;
		try {
			server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
		} catch (java.io.IOException e) {
			throw new AssertionError(e);
		}
		server.createContext("/", exchange -> {
			byte[] body = exchange.getRequestBody().readAllBytes();
			String text = new String(body, java.nio.charset.StandardCharsets.ISO_8859_1);
			String auth = exchange.getRequestHeaders().getFirst("Authorization");
			String type = String.valueOf(exchange.getRequestHeaders().getFirst("Content-Type"));
			String path = exchange.getRequestURI().getPath();
			String answer = profile;
			int status = 200;
			if (auth == null || !auth.startsWith("Bearer ")) {
				status = 401;
				answer = "{}";
			} else if (path.equals("/minecraft/profile/skins")) {
				String boundary = type.contains("boundary=") ? type.substring(type.indexOf("boundary=") + 9) : "?";
				boolean whole = exchange.getRequestMethod().equals("POST") && type.startsWith("multipart/form-data")
						&& text.startsWith("--" + boundary + "\r\n") && text.endsWith("\r\n--" + boundary + "--\r\n")
						&& text.contains("name=\"file\"; filename=\"skin.png\"\r\nContent-Type: image/png\r\n\r\n\u0089PNG");
				String variant = text.contains("name=\"variant\"\r\n\r\nslim\r\n") ? "slim"
						: text.contains("name=\"variant\"\r\n\r\nclassic\r\n") ? "classic" : "?";
				uploads.add(whole ? variant : "malformed");
			} else if (path.equals("/minecraft/profile/capes/active")) {
				uploads.add(exchange.getRequestMethod() + " cape " + text);
			}
			byte[] out = answer.getBytes(java.nio.charset.StandardCharsets.UTF_8);
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			exchange.sendResponseHeaders(status, out.length);
			exchange.getResponseBody().write(out);
			exchange.close();
		});
		server.start();
		try {
			// Two skins the launcher would have saved: the game's own Steve (classic) and Alex (slim).
			Path steve = library.resolve("in").resolve("Steve the Builder.png");
			Path alex = library.resolve("in").resolve("alex.png");
			context.runOnClient(minecraft -> {
				try {
					Files.createDirectories(steve.getParent());
					for (Object[] skin : new Object[][] {{steve, "wide/steve"}, {alex, "slim/alex"}}) {
						try (java.io.InputStream in = minecraft.getResourceManager().open(
								net.minecraft.resources.Identifier.withDefaultNamespace("textures/entity/player/" + skin[1] + ".png"))) {
							Files.write((Path) skin[0], in.readAllBytes());
						}
					}
				} catch (java.io.IOException e) {
					throw new AssertionError(e);
				}
				dev.glintclient.cosmetics.Skins.use(library, new dev.glintclient.cosmetics.SkinApi("http://127.0.0.1:" + server.getAddress().getPort()));
				check(dev.glintclient.cosmetics.Skins.add(steve) == null, "a 64x64 PNG is saved as a skin");
			});

			// Clicking the player opens it.
			clickTitle("skin");
			check(screen() instanceof dev.glintclient.ui.title.CosmeticsScreen, "clicking the player opens the cosmetics screen");
			context.waitTicks(10);
			java.util.List<String> skins = context.computeOnClient(minecraft -> cosmeticsScreen().keys());
			check(skins.size() == 1 && skins.get(0).startsWith("skin:"), "which lists the saved skins: " + skins);
			// A file dropped on the window joins them; a file that isn't a skin is refused in words.
			context.runOnClient(minecraft -> minecraft.gui.screen().onFilesDrop(java.util.List.of(alex)));
			context.waitTicks(6);
			skins = context.computeOnClient(minecraft -> cosmeticsScreen().keys());
			check(skins.size() == 2, "a dropped skin file is added: " + skins);
			check(context.computeOnClient(minecraft -> dev.glintclient.cosmetics.Skins.saved().stream()
					.anyMatch(skin -> skin.name().equals("alex") && skin.slim())), "and its slim arms are noticed");
			Path notSkin = FabricLoader.getInstance().getGameDir().resolve("screenshots");
			try (java.util.stream.Stream<Path> taken = Files.list(notSkin)) {
				Path picture = taken.filter(file -> file.toString().endsWith(".png")).findFirst().orElseThrow();
				String refusal = context.computeOnClient(minecraft -> dev.glintclient.cosmetics.Skins.add(picture));
				check(refusal != null && refusal.contains("64x64"), "a picture of another size is refused: " + refusal);
			} catch (java.io.IOException e) {
				throw new AssertionError(e);
			}
			context.waitTicks(10);
			context.takeScreenshot("00j-cosmetics-skins");

			// Wearing one sends it to Minecraft with its arm model, and the figure changes.
			String alexKey = "skin:" + context.computeOnClient(minecraft -> dev.glintclient.cosmetics.Skins.saved().stream()
					.filter(skin -> skin.name().equals("alex")).findFirst().orElseThrow().id());
			clickTile(alexKey);
			for (int i = 0; i < 100 && context.computeOnClient(minecraft -> dev.glintclient.cosmetics.Skins.busy()); i++) {
				context.waitTicks(2);
			}
			check(uploads.equals(java.util.List.of("slim")), "the skin is uploaded whole, as slim: " + uploads);
			check(alexKey.equals("skin:" + context.computeOnClient(minecraft -> dev.glintclient.cosmetics.Skins.wornId())), "and is marked as worn");
			check(context.computeOnClient(minecraft -> dev.glintclient.cosmetics.Skins.mine().get().model()
					== net.minecraft.world.entity.player.PlayerModelType.SLIM
					&& dev.glintclient.cosmetics.Skins.mine().get().body().texturePath().getPath().startsWith("skins/")),
					"the player's figure now wears it");
			context.waitTicks(10);
			context.takeScreenshot("00j-cosmetics-skin-worn");

			// The capes: Glint's from the catalog, and the account's Minecraft capes.
			clickPanel("tab-capes");
			check(context.computeOnClient(minecraft -> cosmeticsScreen().tab()) == dev.glintclient.ui.title.CosmeticsScreen.Tab.CAPES, "the Capes tab opens");
			boolean listed = false;
			for (int i = 0; i < 60 && !listed; i++) {
				context.waitTicks(10);
				java.util.List<String> keys = context.computeOnClient(minecraft -> cosmeticsScreen().keys());
				listed = keys.contains("cape:glint") && keys.contains("minecraft-cape:c1");
			}
			check(listed, "it lists the Glint capes and the account's Minecraft capes: "
					+ context.computeOnClient(minecraft -> cosmeticsScreen().keys()));
			context.waitTicks(30);
			context.takeScreenshot("00j-cosmetics-capes");
			context.runOnClient(minecraft -> minecraft.gui.screen().mouseScrolled(300, 150, 0, -6));
			context.waitTicks(12);
			clickTile("minecraft-cape:c1");
			for (int i = 0; i < 100 && context.computeOnClient(minecraft -> dev.glintclient.cosmetics.Skins.busy()); i++) {
				context.waitTicks(2);
			}
			check(uploads.size() == 2 && uploads.get(1).equals("PUT cape {\"capeId\":\"c1\"}"), "a Minecraft cape is put on through the profile service: " + uploads);
			context.waitTicks(10);
			context.takeScreenshot("00j-cosmetics-minecraft-cape");
			clickPanel("cape-settings");
			check(screen() instanceof MenuScreen && menu(m -> m.section()) == MenuScreen.Section.COSMETICS, "Cape settings opens the menu at Capes");
			context.getInput().pressKey(InputConstants.KEY_ESCAPE);
			context.waitTicks(4);
			check(screen() instanceof dev.glintclient.ui.title.CosmeticsScreen, "which comes back to the cosmetics screen");
			clickPanel("done");
			check(glintTitleShown(), "Done returns to the title screen");
			context.waitTicks(10);
			context.takeScreenshot("00j-title-new-skin");
			// The account button leads to the same place.
			clickTitle("account");
			check(screen() instanceof dev.glintclient.ui.title.CosmeticsScreen, "the account shortcut opens the cosmetics screen too");
			context.getInput().pressKey(InputConstants.KEY_ESCAPE);
			context.waitTicks(6);
			check(glintTitleShown(), "and Escape leaves it");
		} finally {
			server.stop(0);
		}
	}

	/** The panels the title screen's shortcuts open: the cosmetics, and the screenshots. */
	private void panels() {
		cosmetics();

		// A file of the test's own to delete, newer than any picture taken so far.
		Path shots = FabricLoader.getInstance().getGameDir().resolve("screenshots");
		Path doomed = shots.resolve("zz-delete-me.png");
		try (java.util.stream.Stream<Path> taken = Files.list(shots)) {
			Files.copy(taken.filter(file -> file.toString().endsWith(".png")).findFirst().orElseThrow(), doomed);
			Files.setLastModifiedTime(doomed, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() + 60_000));
		} catch (java.io.IOException e) {
			throw new AssertionError("couldn't make a screenshot to delete", e);
		}
		clickTitle("screenshots");
		check(screen() instanceof dev.glintclient.ui.title.ScreenshotsScreen, "the screenshots shortcut opens the gallery");
		int count = context.computeOnClient(minecraft -> ((dev.glintclient.ui.title.ScreenshotsScreen) minecraft.gui.screen()).count());
		check(count >= 3, "which lists this instance's screenshots, got " + count);
		context.waitTicks(40);
		context.takeScreenshot("00k-screenshots");
		int[] tile = context.computeOnClient(minecraft -> ((dev.glintclient.ui.title.ScreenshotsScreen) minecraft.gui.screen()).locateTile(0));
		click(tile[0] + tile[2] / 2, tile[1] + tile[3] / 2);
		context.waitTicks(30);
		check(context.computeOnClient(minecraft -> ((dev.glintclient.ui.title.ScreenshotsScreen) minecraft.gui.screen()).viewing()) == 0,
				"clicking a picture opens it large");
		context.takeScreenshot("00l-screenshot-large");
		context.getInput().pressKey(InputConstants.KEY_RIGHT);
		context.waitTicks(4);
		check(context.computeOnClient(minecraft -> ((dev.glintclient.ui.title.ScreenshotsScreen) minecraft.gui.screen()).viewing()) == 1,
				"the right arrow goes to the next");
		context.getInput().pressKey(InputConstants.KEY_LEFT);
		context.waitTicks(4);
		// Delete asks once more, then does it.
		clickPanel("delete");
		check(Files.exists(doomed), "the first press on Delete only asks");
		clickPanel("delete");
		check(!Files.exists(doomed), "the second deletes the file");
		check(context.computeOnClient(minecraft -> ((dev.glintclient.ui.title.ScreenshotsScreen) minecraft.gui.screen()).count()) == count - 1,
				"and it is gone from the list");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(4);
		check(screen() instanceof dev.glintclient.ui.title.ScreenshotsScreen
				&& context.computeOnClient(minecraft -> ((dev.glintclient.ui.title.ScreenshotsScreen) minecraft.gui.screen()).viewing()) == -1,
				"Escape goes back to the grid");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(6);
		check(glintTitleShown(), "and a second Escape to the title screen");
	}

	/** Glint's loading screens: the startup one (seen again on a resource reload), and the scene behind the others. */
	private void loadingScreens() {
		check(dev.glintclient.ui.title.GlintLoading.startupFrames() > 0, "the game started behind Glint's loading screen");

		// A resource reload shows the same screen again, this time long enough to take a picture of.
		int before = dev.glintclient.ui.title.GlintLoading.startupFrames();
		context.runOnClient(minecraft -> minecraft.reloadResourcePacks());
		for (int i = 0; i < 200 && context.computeOnClient(minecraft -> minecraft.gui.overlay() == null); i++) {
			context.waitTick();
		}
		context.waitTicks(3);
		context.takeScreenshot("00h-loading-startup");
		for (int i = 0; i < 1200 && context.computeOnClient(minecraft -> minecraft.gui.overlay() != null); i++) {
			context.waitTick();
		}
		check(dev.glintclient.ui.title.GlintLoading.startupFrames() > before, "a resource reload is drawn by Glint too");
		context.waitTicks(10);
		check(glintTitleShown(), "and the title screen is back after it");

		// A message screen, as when a world is saving: the game's words over Glint's scene.
		int backdrops = dev.glintclient.ui.title.GlintLoading.backdropFrames();
		context.setScreen(() -> new net.minecraft.client.gui.screens.GenericMessageScreen(
				net.minecraft.network.chat.Component.translatable("menu.savingLevel")));
		context.waitTicks(10);
		check(dev.glintclient.ui.title.GlintLoading.backdropFrames() > backdrops, "a loading screen has Glint's backdrop");
		context.takeScreenshot("00i-loading-message");

		// Switched off, the game's own are back.
		context.runOnClient(minecraft -> GlintClient.get().settings().customLoading.set(false));
		context.waitTicks(4);
		backdrops = dev.glintclient.ui.title.GlintLoading.backdropFrames();
		context.waitTicks(6);
		check(dev.glintclient.ui.title.GlintLoading.backdropFrames() == backdrops, "the setting gives the game's loading screens back");
		context.runOnClient(minecraft -> GlintClient.get().settings().customLoading.set(true));
		context.setScreen(() -> new net.minecraft.client.gui.screens.TitleScreen());
		context.waitTicks(6);
	}

	private void menuOnTitleScreen() {
		openMenu();
		context.takeScreenshot("01-menu");

		Feature fps = feature("fps");
		Feature keystrokes = feature("keystrokes");
		Feature coordinates = feature("coordinates");
		check(fps.isEnabled() && !keystrokes.isEnabled(), "defaults: FPS on, Keystrokes off");

		clickOn("card:keystrokes#toggle");
		check(keystrokes.isEnabled(), "clicking a card's switch turns the feature on");
		check(menu(m -> m.openFeatureId()) == null, "and doesn't open its settings");

		// The sidebar filters the grid. HUD lists every HUD element; Visual has none of them.
		filterTo("visual");
		settle();
		check(at("card:fps") == null && at("card:glint-capes") != null, "Visual shows the capes feature only");
		filterTo("hud");
		settle();
		check(at("card:fps") != null && at("card:keystrokes") != null && at("card:glint-capes") == null,
				"HUD shows the HUD elements");
		context.takeScreenshot("02-section-hud");
		clickOn("nav:cosmetics");
		settle();
		check(at("status") != null && at("row:wavy") != null && at("reset") != null && at("row:others") != null,
				"Capes has what is worn, the wavy settings and the other-players switch");
		context.takeScreenshot("03-capes-on-title-screen");
		filterTo("all");
		settle();

		// A card's body opens its settings page; so does its settings button.
		clickOn("card:coordinates#settings");
		settle();
		check("coordinates".equals(menu(m -> m.openFeatureId())), "the settings button opens the feature's page");
		context.takeScreenshot("04-settings-page");

		// Dropdown: open it and pick the second option.
		String before = coordinates.settings().get(3).get().toString();
		clickOn("row:layout#control");
		context.waitTicks(4);
		context.takeScreenshot("05-dropdown");
		clickOn("dropdown#1");
		check(!coordinates.settings().get(3).get().toString().equals(before), "picking from a dropdown changes the setting");

		// Toggle row.
		boolean direction = (Boolean) coordinates.settings().get(4).get();
		clickOn("row:direction#control");
		check((Boolean) coordinates.settings().get(4).get() != direction, "clicking a toggle row flips it");

		// Color picker: unfold it and click in the square.
		int color = (Integer) coordinates.settings().get(1).get();
		clickOn("row:text_color#control");
		context.waitTicks(8);
		context.runOnClient(minecraft -> ((MenuScreen) minecraft.gui.screen()).reveal("row:text_color"));
		context.waitTicks(2);
		int[] square = at("row:text_color#square");
		click(square[0] + square[2] * 3 / 4, square[1] + square[3] / 4);
		check((Integer) coordinates.settings().get(1).get() != color, "clicking in the color square picks a color");
		int[] hue = at("row:text_color#hue");
		click(hue[0] + hue[2] / 2, hue[1] + hue[3] / 2);
		context.takeScreenshot("06-color-picker");
		// The hex field takes typed digits and applies them on Enter.
		clickOn("row:text_color#hex");
		context.getInput().typeChars("3366ff");
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(2);
		check((Integer) coordinates.settings().get(1).get() == 0xFF3366FF, "typing a hex color sets it");
		check("coordinates".equals(menu(m -> m.openFeatureId())), "and the typing didn't go to search");

		// Typing anywhere searches, and leaves the settings page.
		context.getInput().typeChars("color");
		context.waitTicks(2);
		settle();
		check(menu(m -> m.openFeatureId()) == null, "typing starts a search");
		context.takeScreenshot("07-search");

		// A setting in the results opens its feature at that setting.
		clickOn("result:0");
		settle();
		check(menu(m -> m.openFeatureId()) != null, "a search result opens the feature that owns it");
		context.takeScreenshot("08-search-jump");

		// Escape steps back: page, then search text, then the menu.
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(2);
		check(screen() instanceof MenuScreen && menu(m -> m.openFeatureId()) == null, "Escape leaves the settings page first");
		check(at("result:0") != null, "back to the search results");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(2);
		check(screen() instanceof MenuScreen && at("result:0") == null, "a second Escape clears the search");
		// Focused and empty again: the caret and the hint share a line without overlapping.
		// The caret blinks, so two pictures a few ticks apart are sure to catch it.
		context.getInput().typeChars("a");
		context.waitTicks(2);
		context.getInput().pressKey(InputConstants.KEY_BACKSPACE);
		context.waitTicks(3);
		context.takeScreenshot("08b-search-empty-focused");
		context.waitTicks(6);
		context.takeScreenshot("08c-search-empty-focused");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(2);
		check(!(screen() instanceof MenuScreen), "a third Escape closes the menu");

		// Put the color back so later screenshots show the default HUD.
		context.runOnClient(minecraft -> coordinates.settings().get(1).reset());
	}

	/** The whole menu from the keyboard: arrows to a card, Enter to open, change a setting, Escape back out. */
	private void menuByKeyboard() {
		context.setScreen(() -> null);
		context.waitTicks(2);
		context.setScreen(() -> new MenuScreen(null, (String) null));
		settle();
		filterTo("all");
		// Open it afresh, so nothing is selected yet.
		context.setScreen(() -> null);
		context.waitTicks(2);
		openMenu();
		Feature fps = feature("fps");
		boolean label = (Boolean) fps.settings().get(3).get();

		// Down selects the first card (FPS); Enter opens it.
		context.getInput().pressKey(InputConstants.KEY_DOWN);
		context.waitTicks(2);
		context.takeScreenshot("09-keyboard-card");
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(2);
		settle();
		check("fps".equals(menu(m -> m.openFeatureId())), "Enter on a selected card opens it");
		// The first thing on the page is selected: the buttons. Down six times reaches
		// "Show label": the Appearance heading (a section's name can be selected, to fold it),
		// background, text color, text shadow, the Display heading, then it.
		for (int i = 0; i < 6; i++) {
			context.getInput().pressKey(InputConstants.KEY_DOWN);
			context.waitTick();
		}
		context.getInput().pressKey(InputConstants.KEY_SPACE);
		context.waitTicks(2);
		context.takeScreenshot("10-keyboard-row");
		check((Boolean) fps.settings().get(3).get() != label, "Space flips the selected toggle row");
		check("fps".equals(menu(m -> m.openFeatureId())), "and Space isn't typed into search");
		context.getInput().pressKey(InputConstants.KEY_SPACE);
		context.waitTicks(2);

		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(2);
		check(screen() instanceof MenuScreen && menu(m -> m.openFeatureId()) == null, "Escape goes back to the grid");
		// Space on the card we came back to toggles the feature.
		context.getInput().pressKey(InputConstants.KEY_SPACE);
		context.waitTicks(2);
		check(!fps.isEnabled(), "Space on a selected card switches the feature");
		context.getInput().pressKey(InputConstants.KEY_SPACE);
		context.waitTicks(2);
		check(fps.isEnabled(), "and back on");

		// Search from the keyboard: type, Enter goes to the best match.
		context.getInput().typeChars("keystrokes");
		context.waitTicks(2);
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(2);
		check("keystrokes".equals(menu(m -> m.openFeatureId())), "Enter in search opens the first match");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(2);
		check(!(screen() instanceof MenuScreen), "Escape three times closes it from there");
	}

	/** Glint's own settings: rebinding the menu key changes the game's key binding. */
	private void glintSettings() {
		openMenu();
		clickOn("nav:settings");
		settle();
		check("glint".equals(menu(m -> m.openFeatureId())), "Settings opens Glint's own options");
		check(at("row:run-setup") != null && at("row:menu_key") == null, "which are the ones with no page of their own");
		clickOn("nav:preferences");
		settle();
		check(menu(m -> m.section()) == MenuScreen.Section.PREFERENCES && at("row:ui-sounds") != null && at("row:custom-pause") != null,
				"Preferences has the menu key, the sounds and the screens");
		clickOn("row:menu_key#control");
		context.waitTicks(2);
		context.takeScreenshot("11-glint-settings-listening");
		context.getInput().pressKey(InputConstants.KEY_G);
		context.waitTicks(2);
		String bound = context.computeOnClient(minecraft -> net.minecraft.client.KeyMapping.get("key.glintclient.menu").saveString());
		check("key.keyboard.g".equals(bound), "pressing a key rebinds the menu key, got " + bound);
		check(screen() instanceof MenuScreen, "and the key press didn't do anything else");
		// And back, with Right Shift itself.
		clickOn("row:menu_key#control");
		context.getInput().pressKey(InputConstants.KEY_RSHIFT);
		context.waitTicks(2);
		bound = context.computeOnClient(minecraft -> net.minecraft.client.KeyMapping.get("key.glintclient.menu").saveString());
		check("key.keyboard.right.shift".equals(bound), "a modifier key can be bound too, got " + bound);
		context.takeScreenshot("12-glint-settings");
		context.setScreen(() -> null);
		context.waitTicks(2);
	}

	/** Installed mods: listed with their icons, libraries tucked away, config screens opened through Mod Menu's API. */
	private void otherMods() {
		openMenu();
		check(menu(m -> m.badgeOf("mod:sodium")) == null, "Mods lists Glint's own features, not other mods");
		clickOn("nav:other");
		settle();
		check(menu(m -> m.badgeOf("mod:sodium")) != null && menu(m -> m.badgeOf("mod:modmenu")) != null, "Other mods lists the installed mods");
		check(at("card:fps") == null, "and none of Glint's own features");
		check(menu(m -> m.badgeOf("mod:fabric-api")) == null && menu(m -> m.badgeOf("mod:fabricloader")) == null,
				"libraries are hidden to begin with");
		check("Own screen".equals(menu(m -> m.badgeOf("mod:modmenu"))), "a mod with a config screen says it opens its own screen");
		check("No settings".equals(menu(m -> m.badgeOf("mod:lithium"))), "a mod without one says so");
		// Give the icons a moment: they are read one per frame.
		context.waitTicks(20);
		context.takeScreenshot("14-other-mods");

		// The card opens the mod's page; its button opens the mod's own screen, and closing that comes back.
		clickOn("mod:modmenu#body");
		settle();
		check("mod:modmenu".equals(menu(m -> m.openFeatureId())), "clicking a mod's card opens its page");
		context.takeScreenshot("15-mod-page");
		clickOn("buttons#Open settings");
		context.waitTicks(6);
		check(!(screen() instanceof MenuScreen), "Open settings shows the mod's own config screen");
		context.takeScreenshot("16-mod-own-screen");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(4);
		check(screen() instanceof MenuScreen && "mod:modmenu".equals(menu(m -> m.openFeatureId())),
				"closing it returns to the mod's page in the Glint menu");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(2);
		settle();

		// The settings button on the card goes straight there.
		clickOn("mod:modmenu#settings");
		context.waitTicks(6);
		check(!(screen() instanceof MenuScreen), "a card's settings button opens the mod's screen directly");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(4);
		check(screen() instanceof MenuScreen, "and closing it returns to the menu");
		settle();

		// Libraries on request.
		clickOn("libraries#first");
		settle();
		check(menu(m -> m.badgeOf("mod:fabric-api")) != null, "Show libraries lists Fabric API");
		context.runOnClient(minecraft -> ((MenuScreen) minecraft.gui.screen()).reveal("mod:fabric-api"));
		context.waitTicks(20);
		context.takeScreenshot("17-other-mods-libraries");
		clickOn("libraries#first");
		settle();
		check(menu(m -> m.badgeOf("mod:fabric-api")) == null, "and hides them again");

		// Search reaches mods too.
		context.getInput().typeChars("sodium");
		context.waitTicks(2);
		settle();
		check(menu(m -> m.badgeOf("mod:sodium")) != null && menu(m -> m.badgeOf("mod:lithium")) == null, "search finds a mod by name");
		// Leave the menu on All, where the tests after this expect to find it.
		filterTo("all");
		context.setScreen(() -> null);
		context.waitTicks(2);
	}

	/**
	 * Other mods' options drawn in Glint's menu: read from YACL, Cloth Config and
	 * MidnightLib, changed here, and written back through each library.
	 */
	private void nativeModSettings() {
		openMenu();
		clickOn("nav:other");
		settle();
		check("Glint settings".equals(menu(m -> m.badgeOf("mod:glintclient-test"))), "a YACL mod's card says Glint settings");
		check("Glint settings".equals(menu(m -> m.badgeOf("mod:ferritecore"))), "a Cloth Config mod's card says Glint settings");
		check("Own screen".equals(menu(m -> m.badgeOf("mod:modmenu"))), "a mod with its own kind of screen still says Own screen");
		context.waitTicks(20);
		context.takeScreenshot("18-mods-with-glint-settings");

		// ---- YACL
		clickOn("mod:glintclient-test#body");
		settle();
		context.takeScreenshot("19-yacl-settings");
		clickOn("row:/yacl_toggle#control");
		check(TestModMenu.yaclToggle, "a YACL switch changed in Glint reaches the mod");
		clickOn("row:/yacl_mode#control");
		context.waitTicks(4);
		clickOn("dropdown#2");
		check(TestModMenu.yaclMode == TestModMenu.Mode.THREE, "a YACL enum is a dropdown, got " + TestModMenu.yaclMode);
		// Slider: 0 to 100 in steps of 5, so the middle of the track is 50.
		clickOn("row:/yacl_slider#control");
		check(TestModMenu.yaclSlider == 50, "a YACL slider keeps its range and step, got " + TestModMenu.yaclSlider);
		clickOn("row:/yacl_text#control");
		context.getInput().typeChars(" there");
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(2);
		check("hello there".equals(TestModMenu.yaclText), "a YACL text option is typed into, got " + TestModMenu.yaclText);
		check("mod:glintclient-test".equals(menu(m -> m.openFeatureId())), "and typing into it didn't start a search");
		clickOn("row:/yacl_color#control");
		context.waitTicks(8);
		clickOn("row:/yacl_color#hex");
		context.getInput().typeChars("00ff00");
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(2);
		check(TestModMenu.yaclColor.getRGB() == 0xFF00FF00, "a YACL color uses Glint's picker, got " + TestModMenu.yaclColor);
		context.takeScreenshot("20-yacl-settings-changed");
		check(TestModMenu.yaclSaves == 0, "nothing is written to disk on every click");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(2);
		settle();
		check(TestModMenu.yaclSaves == 1, "leaving the page has YACL save once, got " + TestModMenu.yaclSaves);

		// ---- Cloth Config
		clickOn("mod:ferritecore#body");
		settle();
		context.takeScreenshot("21-cloth-settings");
		clickOn("row:/cloth_toggle#control");
		check(TestModMenu.clothToggle, "a Cloth switch changed in Glint reaches the mod");
		clickOn("row:/cloth_mode#control");
		context.waitTicks(4);
		clickOn("dropdown#1");
		check(TestModMenu.clothMode == TestModMenu.Mode.TWO, "a Cloth enum is a dropdown, got " + TestModMenu.clothMode);
		clickOn("row:/cloth_slider#control");
		check(TestModMenu.clothSlider == 25, "a Cloth slider keeps its range, got " + TestModMenu.clothSlider);
		// A number box: 5, then "0" typed after it makes 50; a value out of range is refused.
		clickOn("row:/cloth_number#control");
		context.getInput().typeChars("0");
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(2);
		check(TestModMenu.clothNumber == 50, "a Cloth number box is typed into, got " + TestModMenu.clothNumber);
		clickOn("row:/cloth_number#control");
		context.getInput().typeChars("000");
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(2);
		context.takeScreenshot("22-cloth-number-refused");
		check(TestModMenu.clothNumber == 50, "a number Cloth says is out of range is refused, got " + TestModMenu.clothNumber);
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(2);
		// The key binding can't be shown, so the page offers the mod's own screen.
		check(at("row:/cloth_key") == null && at("buttons") != null, "an option Glint can't draw is left to the mod's own screen");
		clickOn("buttons#first");
		context.waitTicks(6);
		check(!(screen() instanceof MenuScreen), "the mod's own screen opens from its page");
		check(TestModMenu.clothSaves == 1, "and Cloth saved before Glint handed over, got " + TestModMenu.clothSaves);
		context.takeScreenshot("23-cloth-own-screen");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(6);
		check(screen() instanceof MenuScreen && "mod:ferritecore".equals(menu(m -> m.openFeatureId())), "closing it comes back to the page");
		settle();
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(2);
		settle();

		// ---- Search reaches other mods' settings and jumps to them.
		context.getInput().typeChars("ferritecore cloth slider");
		context.waitTicks(2);
		settle();
		context.takeScreenshot("24-search-mod-setting");
		clickOn("result:0");
		settle();
		check("mod:ferritecore".equals(menu(m -> m.openFeatureId())) && at("row:/cloth_slider") != null,
				"a search result for a mod's setting opens that mod's page");
		context.takeScreenshot("25-search-mod-setting-jump");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(2);
		settle();

		// ---- MidnightLib: its own config, which needs no Mod Menu screen to be read.
		context.getInput().typeChars("midnightlib");
		context.waitTicks(2);
		settle();
		check("Glint settings".equals(menu(m -> m.badgeOf("mod:midnightlib"))), "a MidnightLib config says Glint settings");
		clickOn("mod:midnightlib#body");
		settle();
		context.takeScreenshot("26-midnightlib-settings");
		Object before = context.computeOnClient(minecraft -> eu.midnightdust.core.config.MidnightLibConfig.config_screen_list);
		clickOn("row:/config_screen_list#control");
		context.waitTicks(4);
		clickOn(before == eu.midnightdust.core.config.MidnightLibConfig.ConfigButton.FALSE ? "dropdown#0" : "dropdown#1");
		Object after = context.computeOnClient(minecraft -> eu.midnightdust.core.config.MidnightLibConfig.config_screen_list);
		check(after != before, "a MidnightLib option changed in Glint reaches the mod, still " + after);
		// Put it back, so the game is left as it was found.
		clickOn("row:/config_screen_list#control");
		context.waitTicks(4);
		clickOn("dropdown#" + ((Enum<?>) before).ordinal());
		check(context.computeOnClient(minecraft -> eu.midnightdust.core.config.MidnightLibConfig.config_screen_list) == before, "and back");
		context.setScreen(() -> null);
		context.waitTicks(2);
		openMenu();
		filterTo("all");
		context.setScreen(() -> null);
		context.waitTicks(2);
	}

	/**
	 * Mods written for OneConfig, running on Glint's stand-in for it: their options are
	 * in Glint's menu, changing one reaches the mod, and it is saved where OneConfig
	 * saved it. Real mods of that kind are checked too when they are in the run's mods
	 * folder; they aren't Glint's to ship with its tests.
	 */
	private void oneConfigMods() {
		Path saved = FabricLoader.getInstance().getConfigDir().resolve("glint-test-oneconfig.json");
		try {
			// As OneConfig would have left it.
			Files.writeString(saved, "{\"oneSlider\": 35, \"oneColor\": {\"value\": [10, 20, 30, 255], \"class\": \"org.polyfrost.compose.render.PolyColor\"}}");
		} catch (java.io.IOException e) {
			throw new AssertionError(e);
		}
		check(TestOneConfig.INSTANCE != null && TestOneConfig.oneSlider == 20, "a config is made with its defaults");
		context.waitTicks(5);
		check(TestOneConfig.oneSlider == 35, "its saved values are read soon after, got " + TestOneConfig.oneSlider);
		check(TestOneConfig.oneColor.getArgb() == 0xFF0A141E, "a saved color is read");

		context.setScreen(() -> new MenuScreen(null, "glintclient-test"));
		settle();
		check("mod:glintclient-test".equals(menu(MenuScreen::openFeatureId)), "the menu opens straight on a mod's page");
		context.takeScreenshot("oneconfig-01-test-config");
		clickOn("row:general_switches/onetoggle#control");
		check(TestOneConfig.oneToggle, "a OneConfig switch changed in Glint reaches the mod");
		clickOn("row:/enabled#control");
		check(!TestOneConfig.enabled, "so does its master switch");
		// 0 to 100 in steps of 5: the middle of the track is 50.
		clickOn("row:general_numbers/oneslider#control");
		check(TestOneConfig.oneSlider == 50, "a OneConfig slider keeps its range and step, got " + TestOneConfig.oneSlider);
		clickOn("row:general_numbers/onechoice#control");
		context.waitTicks(4);
		clickOn("dropdown#2");
		check(TestOneConfig.oneChoice == 2, "a OneConfig dropdown sets the position chosen, got " + TestOneConfig.oneChoice);
		context.setScreen(() -> null);
		context.waitTicks(5);
		try {
			String text = Files.readString(saved);
			check(text.contains("\"oneSlider\": 50") && text.contains("\"oneToggle\": true") && text.contains("\"enabled\": false"),
					"closing the menu saves the config where OneConfig kept it: " + text);
		} catch (java.io.IOException e) {
			throw new AssertionError(e);
		}

		// What the mod itself offers as its screen (to Mod Menu, or by a command) is Glint's menu on its page.
		context.runOnClient(minecraft -> org.polyfrost.oneconfig.utils.v1.dsl.ScreensKt.openUI(TestOneConfig.INSTANCE));
		context.waitTicks(3);
		settle();
		check("mod:glintclient-test".equals(menu(MenuScreen::openFeatureId)), "a mod asking for its options gets Glint's menu");
		context.setScreen(() -> null);
		context.waitTicks(3);

		// The rest of what mods use OneConfig for: events, a refusable change, a toast.
		int[] joins = {0};
		new org.polyfrost.oneconfig.api.event.v1.invoke.EventHandler<org.polyfrost.oneconfig.api.event.v1.events.ServerJoinEvent>() {
			@Override
			public boolean handle(org.polyfrost.oneconfig.api.event.v1.events.ServerJoinEvent event) {
				joins[0]++;
				return false;
			}

			@Override
			public Class<org.polyfrost.oneconfig.api.event.v1.events.ServerJoinEvent> getEventClass() {
				return org.polyfrost.oneconfig.api.event.v1.events.ServerJoinEvent.class;
			}
		}.register();
		context.runOnClient(minecraft -> dev.glintclient.oneconfig.Events.post(new org.polyfrost.oneconfig.api.event.v1.events.ServerJoinEvent()));
		check(joins[0] == 1, "a registered handler hears its event");
		TestOneConfig.INSTANCE.addCallback("oneSlider", (java.util.function.Predicate<Object>) value -> ((Number) value).intValue() > 90);
		check(TestOneConfig.INSTANCE.getProperty("oneSlider").setAs(95) && TestOneConfig.oneSlider == 50, "a mod can refuse a change");
		check(TestOneConfig.INSTANCE.getProperty("oneSlider").setAs(60) && TestOneConfig.oneSlider == 60, "and let another through");
		context.runOnClient(minecraft -> org.polyfrost.oneconfig.api.notifications.v1.Notifications.info("Glint test", "A notification from a mod", 2f));
		context.waitTicks(30);
		context.takeScreenshot("oneconfig-02-notification");
		context.waitTicks(120);

		int real = 0;
		for (String id : List.of("overlaytweaks", "rendertweaks", "droppeditemtweaks", "itemphysicliteconfig", "countdown", "screenshotmessageenhancer", "redaction")) {
			if (!FabricLoader.getInstance().isModLoaded(id)) {
				continue;
			}
			real++;
			context.setScreen(() -> new MenuScreen(null, id));
			settle();
			check(("mod:" + id).equals(menu(MenuScreen::openFeatureId)), id + " has a page");
			List<String> rows = context.computeOnClient(minecraft -> {
				for (dev.glintclient.mods.ModInfo mod : dev.glintclient.mods.InstalledMods.get(minecraft.gui.screen())) {
					if (mod.id.equals(id) && mod.settings() != null) {
						return mod.settings().settings().stream().map(setting -> setting.id() + " = " + setting.get()).toList();
					}
				}
				return List.<String>of();
			});
			GlintClient.LOG.info("OneConfig options of {}: {}", id, rows);
			check(!rows.isEmpty(), id + " shows its options in Glint's menu");
			context.takeScreenshot("oneconfig-real-" + id);
			// Flip its first switch and put it back: the mod's own field has to follow.
			String first = rows.stream().filter(row -> row.endsWith(" = true") || row.endsWith(" = false")).findFirst().orElse(null);
			if (first != null) {
				String key = "row:" + first.substring(0, first.lastIndexOf(" = "));
				clickOn(key + "#control");
				clickOn(key + "#control");
			}
			context.setScreen(() -> null);
			context.waitTicks(3);
		}
		GlintClient.LOG.info("OneConfig scenario done, with {} real mods", real);
	}

	/** The menu at every GUI scale: it has to fit, and clicks have to land. */
	private void menuAtEveryScale() {
		int original = context.computeOnClient(minecraft -> minecraft.options.guiScale().get());
		Feature keystrokes = feature("keystrokes");
		for (int scale = 1; scale <= 4; scale++) {
			final int guiScale = scale;
			context.runOnClient(minecraft -> {
				minecraft.options.guiScale().set(guiScale);
				minecraft.resizeGui();
			});
			context.waitTicks(2);
			openMenu();
			context.runOnClient(minecraft -> ((MenuScreen) minecraft.gui.screen()).reveal("card:keystrokes"));
			context.waitTicks(2);
			int[] screen = guiSize();
			int[] card = at("card:keystrokes");
			check(card != null && card[0] >= 0 && card[1] >= 0 && card[0] + card[2] <= screen[0] && card[1] + card[3] <= screen[1],
					"the cards are on screen at GUI scale " + scale);
			boolean was = keystrokes.isEnabled();
			clickOn("card:keystrokes#toggle");
			check(keystrokes.isEnabled() != was, "clicks land at GUI scale " + scale);
			clickOn("card:keystrokes#toggle");
			context.takeScreenshot("13-menu-gui-scale-" + scale);
			context.setScreen(() -> null);
			context.waitTicks(2);
		}
		context.runOnClient(minecraft -> {
			minecraft.options.guiScale().set(original);
			minecraft.resizeGui();
		});
		context.waitTicks(2);
	}

	private void hudEditor() {
		openMenu();
		clickOn("nav:edit-hud");
		context.waitTicks(10);
		check(menu(MenuScreen::editingHud), "Edit HUD opens the editor inside the menu");
		context.takeScreenshot("30-hud-editor");

		HudElement fps = (HudElement) feature("fps");
		HudElement coordinates = (HudElement) feature("coordinates");
		int[] screen = guiSize();
		int[] start = bounds(fps);

		// Drag it to the middle-right, dropping a couple of pixels short of the edge so
		// it has to snap.
		moveCursor(start[0] + 5, start[1] + 5);
		context.getInput().holdMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitTick();
		int targetLeft = screen[0] - start[2] - 2;
		moveCursor(targetLeft + 5, screen[1] / 2);
		context.waitTicks(2);
		context.takeScreenshot("31-hud-dragging");
		context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitTicks(2);

		int[] end = bounds(fps);
		check(end[0] == screen[0] - end[2], "dragging near the right edge snaps to it, got x=" + end[0]);
		check(fps.position.anchorX == dev.glintclient.hud.HudPosition.AnchorX.RIGHT, "and anchors it to the right");

		// Scroll over it to make it bigger.
		float scaleBefore = fps.position.scale;
		moveCursor(end[0] + 5, end[1] + 5);
		context.getInput().scroll(2);
		context.waitTicks(2);
		check(fps.position.scale > scaleBefore, "scrolling over an element resizes it");

		// Right-click puts it back.
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitTicks(2);
		check(fps.position.scale == 1f && fps.position.anchorX == dev.glintclient.hud.HudPosition.AnchorX.LEFT,
				"right-click resets position and size");

		int[] home = bounds(fps);
		// Drag Coordinates to just off FPS's left edge, lower down: it lines up with it,
		// and the guide runs between the two.
		int[] other = bounds(coordinates);
		moveCursor(other[0] + 5, other[1] + 5);
		context.getInput().holdMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitTick();
		moveCursor(home[0] + 3 + 5, home[1] + 70 + 5);
		context.waitTicks(2);
		context.takeScreenshot("32-hud-aligned-guide");
		context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitTicks(2);
		// Either of its edges may be the nearer one: how wide the FPS box is depends on the frame rate's digits.
		int[] snapped = bounds(coordinates);
		check(snapped[0] == home[0] || snapped[0] + snapped[2] == home[0] + home[2],
				"an element snaps to another element's edge, got x=" + snapped[0] + " width " + snapped[2] + " beside x=" + home[0] + " width " + home[2]);

		// Holding Shift places freely.
		other = bounds(coordinates);
		moveCursor(other[0] + 5, other[1] + 5);
		context.getInput().holdKey(InputConstants.KEY_LSHIFT);
		context.getInput().holdMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitTick();
		moveCursor(other[0] + 3 + 5, other[1] + 5);
		context.waitTicks(2);
		context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.getInput().releaseKey(InputConstants.KEY_LSHIFT);
		context.waitTicks(2);
		check(bounds(coordinates)[0] == other[0] + 3, "Shift turns snapping off, got x=" + bounds(coordinates)[0]);
		moveCursor(other[0] + 8, other[1] + 5);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitTicks(2);

		// Drag the bottom-right corner outwards: it grows, and the top-left stays put.
		int[] before = bounds(fps);
		int[] corner = at("hud:fps#corner3");
		moveCursor(corner[0], corner[1]);
		context.getInput().holdMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitTick();
		moveCursor(corner[0] + before[2], corner[1] + 4);
		context.waitTicks(2);
		context.takeScreenshot("33-hud-corner-resize");
		context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitTicks(2);
		int[] after = bounds(fps);
		check(fps.position.scale == 2f, "dragging a corner to twice the width doubles the size, got " + fps.position.scale);
		check(after[0] == before[0] && after[1] == before[1], "and the opposite corner doesn't move");

		// Keyboard: the element just dragged is selected. Arrows nudge, minus shrinks, Delete resets.
		context.getInput().pressKey(InputConstants.KEY_RIGHT);
		context.getInput().pressKey(InputConstants.KEY_DOWN);
		context.waitTicks(2);
		after = bounds(fps);
		check(after[0] == before[0] + 1 && after[1] == before[1] + 1, "arrow keys nudge the selected element a pixel");
		context.getInput().pressKey(InputConstants.KEY_MINUS);
		context.waitTicks(2);
		check(fps.position.scale == 1.95f, "minus shrinks it a step, got " + fps.position.scale);
		context.getInput().pressKey(InputConstants.KEY_DELETE);
		context.waitTicks(2);
		check(fps.position.scale == 1f && bounds(fps)[0] == before[0], "Delete resets it");
		context.getInput().pressKey(InputConstants.KEY_TAB);
		context.waitTicks(2);
		check("coordinates".equals(menu(MenuScreen::selectedHudId)), "Tab selects the next element");

		// Escape goes back to the menu, not out of it.
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(2);
		check(screen() instanceof MenuScreen && !menu(MenuScreen::editingHud), "Escape leaves the editor for the menu");
		settle();

		// From a HUD feature's page, "Move on screen" opens the editor on that element.
		clickOn("card:coordinates#settings");
		settle();
		clickOn("buttons#Move on screen");
		context.waitTicks(4);
		check(menu(MenuScreen::editingHud) && "coordinates".equals(menu(MenuScreen::selectedHudId)),
				"Move on screen opens the editor with that element selected");
		clickOn("editor#done");
		context.waitTicks(2);
		check("coordinates".equals(menu(m -> m.openFeatureId())), "Done returns to the page it came from");
		context.setScreen(() -> null);
		context.waitTicks(2);
	}

	private void optionsButton() {
		context.setScreen(() -> new OptionsScreen(null, context.computeOnClient(minecraft -> minecraft.options)));
		context.waitTicks(3);
		context.takeScreenshot("34-options");
		context.clickScreenButton("Glint");
		context.waitTicks(2);
		check(screen() instanceof MenuScreen, "the Options screen's Glint button opens the menu");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(2);
		check(screen() instanceof OptionsScreen, "closing the menu returns to Options");
		context.setScreen(() -> null);
	}

	private void inWorld() {
		try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
			singleplayer.getConnection().waitForChunksRender();
			context.waitTicks(20);
			context.takeScreenshot("35-hud-in-world");

			context.getInput().pressKey(InputConstants.KEY_RSHIFT);
			context.waitTicks(14);
			check(screen() instanceof MenuScreen, "Right Shift opens the menu in a world");
			context.takeScreenshot("36-menu-in-world");

			settle();
			clickOn("nav:edit-hud");
			context.waitTicks(10);
			context.takeScreenshot("37-hud-editor-in-world");
			context.setScreen(() -> null);
			context.waitTicks(2);

			// GLINT_TEST_ONLY picks scenarios: pvp (crosshair, hit color, hitboxes, nametags),
			// hitboxes (the last two of those), world (particles, time, weather), blur, tweaks (the performance tweaks give the game's own answers), freecam (with the permission question), clicker, chat, sprint, huds (coordinates, potion status, armor status), view (zoom and fullbright), sounds (the sound controller), motion (the velocity HUD and the TNT timer), maps (map previews), builder (the Texture Builder), glint (the enchant glint), notes (notes and the calculator), capes; perf measures them.
			String only = System.getenv("GLINT_TEST_ONLY");
			if ("perf".equals(only)) {
				new PerfBenchmark(context, singleplayer).run();
				return;
			}
			if ("overhead".equals(only)) {
				new OverheadBenchmark(context, singleplayer).run();
				return;
			}
			if (only == null || "pvp".equals(only)) {
				crosshairAndHitColor(singleplayer);
			}
			if (only == null || "pvp".equals(only) || "hitboxes".equals(only)) {
				hitboxesAndNametags(singleplayer);
			}
			if (only == null || "world".equals(only)) {
				timeWeatherAndParticles(singleplayer);
			}
			if (only == null || "blur".equals(only)) {
				motionBlur();
			}
			if (only == null || "tweaks".equals(only)) {
				performanceTweaks(singleplayer);
			}
			if (only == null || "freecam".equals(only)) {
				freecam(singleplayer);
			}
			if (only == null || "clicker".equals(only)) {
				autoClicker(singleplayer);
			}
			if (only == null || "chat".equals(only)) {
				chatTweaks();
				chatTabsAndInput();
				chatCopyHeadsAndMotion();
			}
			if (only == null || "sprint".equals(only)) {
				sprintAndSneak(singleplayer);
			}
			if (only == null || "huds".equals(only)) {
				coordinatesAndPotions(singleplayer);
				armorStatus(singleplayer);
			}
			if (only == null || "view".equals(only)) {
				zoomAndFullbright(singleplayer);
			}
			if (only == null || "sounds".equals(only)) {
				soundController();
			}
			if (only == null || "motion".equals(only)) {
				velocityAndTnt(singleplayer);
			}
			if (only == null || "maps".equals(only)) {
				mapPreviews(singleplayer);
			}
			if (only == null || "builder".equals(only)) {
				textureBuilder(singleplayer);
			}
			if (only == null || "glint".equals(only)) {
				enchantGlint(singleplayer);
			}
			if (only == null || "notes".equals(only)) {
				notesAndCalculator(singleplayer);
				materialsAndCrafting(singleplayer);
			}
			if (only == null || "tablist".equals(only)) {
				tabList(singleplayer);
			}
			if (only == null || "outline".equals(only)) {
				blockOutline(singleplayer);
			}
			if (only == null || "profiles".equals(only)) {
				keybindProfiles();
			}
			if (only != null && !"capes".equals(only)) {
				return;
			}
			capesPage();
			glintCape();
			// GLINT_SKIP_BENCH=1 leaves the measuring out, for a quicker run while working on something else.
			if (System.getenv("GLINT_SKIP_BENCH") == null) {
				new CapeBenchmark(context).run();
			}
		}
	}

	/**
	 * The coordinates HUD (what it shows, copying by key and by click, saved places) and
	 * the potion status HUD (its texts, sorting, the game's own display hidden). Everything
	 * is put back after.
	 */
	private void coordinatesAndPotions(TestSingleplayerContext singleplayer) {
		// The biome line: off to begin with, and one more line with the biome's own name when on.
		Feature coordinatesHud = feature("coordinates");
		context.runOnClient(minecraft -> coordinatesHud.enabled.set(true));
		context.waitTicks(4);
		int withoutBiome = context.computeOnClient(minecraft -> ((dev.glintclient.hud.HudElement) coordinatesHud).height());
		set(coordinatesHud, "biome", true);
		context.waitTicks(4);
		String expected = context.computeOnClient(minecraft -> net.minecraft.client.resources.language.I18n.get(
				"biome.minecraft." + minecraft.level.getBiome(minecraft.player.blockPosition()).unwrapKey().orElseThrow().identifier().getPath()));
		check(context.computeOnClient(minecraft -> ((dev.glintclient.hud.HudElement) coordinatesHud).height()) > withoutBiome,
				"Show biome adds a line to the coordinates");
		check(context.computeOnClient(minecraft -> ((dev.glintclient.features.CoordinatesHud) coordinatesHud).biomeShown()).equals(expected),
				"and it names the biome the player stands in: " + expected);
		context.takeScreenshot("100a-coordinates-biome");
		set(coordinatesHud, "biome", false);
		dev.glintclient.features.CoordinatesHud coordinates = (dev.glintclient.features.CoordinatesHud) feature("coordinates");
		dev.glintclient.features.PotionHud potions = (dev.glintclient.features.PotionHud) feature("potions");
		check(coordinates.isEnabled() && !potions.isEnabled(), "coordinates start on, potion status off");
		// The menu scenarios before this one leave their choices on the coordinates card.
		context.runOnClient(minecraft -> {
			for (dev.glintclient.config.Setting<?> setting : coordinates.settings()) {
				setting.reset();
			}
		});
		double[] home = playerPlace();
		String mode = context.computeOnClient(minecraft -> minecraft.gameMode.getPlayerMode().getName());
		singleplayer.getServer().runCommand("gamemode creative @p");
		// Somewhere with known numbers, on a block put there to stand on.
		singleplayer.getServer().runCommand("tp @p 800.5 100 -160.5 180 10");
		context.waitTicks(10);
		singleplayer.getServer().runCommand("setblock 800 99 -161 minecraft:glass");
		singleplayer.getServer().runCommand("tp @p 800.5 100 -160.5 180 10");
		context.waitTicks(20);
		String place = context.computeOnClient(minecraft -> minecraft.player.getX() + " " + minecraft.player.getY() + " " + minecraft.player.getZ());
		check("800.5 100.0 -160.5".equals(place), "the player is where the test put them, got " + place);

		// What it shows.
		check("800, 100, -161  N".equals(coordinates.shown()), "one line with the way faced, got " + coordinates.shown());
		set(coordinates, "other-dimension", true);
		context.waitTicks(2);
		check("800, 100, -161  N\nNether  100, -21".equals(coordinates.shown()), "the Nether position is an eighth, got " + coordinates.shown());
		set(coordinates, "layout", 1);
		set(coordinates, "direction-style", 1);
		set(coordinates, "decimals", 1f);
		context.waitTicks(2);
		check("X  800.5  North\nY  100.0\nZ  -160.5\nNether  100.1, -20.1".equals(coordinates.shown()),
				"stacked, with decimals and the direction as a word, got " + coordinates.shown());
		context.takeScreenshot("200-coordinates-stacked");
		set(coordinates, "show-y", false);
		context.waitTicks(2);
		check("X  800.5  North\nZ  -160.5\nNether  100.1, -20.1".equals(coordinates.shown()), "Y can be left out, got " + coordinates.shown());
		set(coordinates, "show-y", true);
		context.runOnClient(minecraft -> minecraft.player.setYRot(-135f));
		context.waitTicks(3);
		check(coordinates.shown().startsWith("X  800.5  Northeast\n"), "the diagonals are named, got " + coordinates.shown());
		context.runOnClient(minecraft -> minecraft.player.setYRot(180f));

		// Copying: the key, then a click with chat open, then with the inventory open.
		context.runOnClient(minecraft -> {
			minecraft.keyboardHandler.setClipboard("nothing");
			((dev.glintclient.config.KeySetting) coordinates.find("copy-key")).set("key.keyboard.j");
		});
		context.waitTicks(2);
		context.getInput().pressKey(InputConstants.KEY_J);
		context.waitTicks(3);
		check("800.5 100.0 -160.5".equals(clipboard()), "the key copies the position, got " + clipboard());
		context.takeScreenshot("201-coordinates-copied");
		context.runOnClient(minecraft -> ((dev.glintclient.config.TextSetting) coordinates.find("copy-format")).offer("/tp {x} {y} {z} ({dim}, {facing})"));
		context.getInput().pressKey(InputConstants.KEY_J);
		context.waitTicks(3);
		check("/tp 800.5 100.0 -160.5 (Overworld, North)".equals(clipboard()), "in the format chosen, got " + clipboard());

		context.runOnClient(minecraft -> minecraft.keyboardHandler.setClipboard("nothing"));
		context.getInput().pressKey(InputConstants.KEY_T);
		context.waitTicks(4);
		check(screen() instanceof net.minecraft.client.gui.screens.ChatScreen, "T opens the chat");
		int[] box = bounds(coordinates);
		click(box[0] + box[2] / 2, box[1] + box[3] / 2);
		check("/tp 800.5 100.0 -160.5 (Overworld, North)".equals(clipboard()), "a click on the HUD with chat open copies, got " + clipboard());
		check(screen() instanceof net.minecraft.client.gui.screens.ChatScreen, "and the chat stays open");
		context.setScreen(() -> null);
		context.waitTicks(3);

		context.runOnClient(minecraft -> minecraft.keyboardHandler.setClipboard("nothing"));
		set(coordinates, "click-to-copy", false);
		context.getInput().pressKey(InputConstants.KEY_E);
		context.waitTicks(6);
		click(box[0] + box[2] / 2, box[1] + box[3] / 2);
		check("nothing".equals(clipboard()), "with click to copy off a click does nothing, got " + clipboard());
		set(coordinates, "click-to-copy", true);
		click(box[0] + box[2] / 2, box[1] + box[3] / 2);
		check("/tp 800.5 100.0 -160.5 (Overworld, North)".equals(clipboard()), "a click with the inventory open copies, got " + clipboard());
		context.setScreen(() -> null);
		context.waitTicks(3);

		// Saved places: save, name, copy, delete.
		dev.glintclient.config.PlacesSetting places = coordinates.places();
		check(places.places().isEmpty(), "nothing is saved to begin with");
		openMenu();
		filterTo("qol");
		settle();
		clickOn("card:coordinates#settings");
		settle();
		clickOn("row:places#add");
		context.waitTicks(2);
		check(places.places().size() == 1 && "Place 1".equals(places.places().get(0).name()), "Save here adds a place with a name");
		context.getInput().typeChars("Base");
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(2);
		dev.glintclient.config.PlacesSetting.Place saved = places.places().get(0);
		check("Base".equals(saved.name()), "typing right after names it, got " + saved.name());
		check(saved.x() == 800 && saved.y() == 100 && saved.z() == -161 && "minecraft:overworld".equals(saved.dimension()) && !saved.world().isEmpty(),
				"it holds the block, dimension and world: " + saved);
		clickOn("row:places#name:0");
		context.getInput().typeChars("2");
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(2);
		check("Base2".equals(places.places().get(0).name()), "a name can be changed, got " + places.places().get(0).name());
		clickOn("row:places#add");
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(2);
		check(places.places().size() == 2 && "Place 1".equals(places.places().get(1).name()), "left empty, a new place keeps the name it was given");
		clickOn("row:places#copy:0");
		check("/tp 800 100 -161 (Overworld, )".equals(clipboard()), "copying a place uses the format, got " + clipboard());
		context.waitTicks(2);
		context.takeScreenshot("202-coordinates-saved");
		clickOn("row:places#remove:0");
		context.waitTicks(2);
		check(places.places().size() == 1 && "Place 1".equals(places.places().get(0).name()), "the x deletes that place");
		clickOn("row:places#remove:0");
		context.waitTicks(2);
		check(places.places().isEmpty(), "and the last");
		context.setScreen(() -> null);
		context.waitTicks(3);

		// Put the coordinates HUD back.
		context.runOnClient(minecraft -> {
			for (dev.glintclient.config.Setting<?> setting : coordinates.settings()) {
				setting.reset();
			}
		});

		// Potion status.
		context.runOnClient(minecraft -> potions.enabled.set(true));
		context.waitTicks(3);
		check(potions.shown().isEmpty() && potions.width() == 0, "with no effects nothing is drawn, got " + potions.shown());
		singleplayer.getServer().runCommand("effect give @p minecraft:speed 90 1");
		singleplayer.getServer().runCommand("effect give @p minecraft:poison 8 0");
		context.waitTicks(10);
		String shown = potions.shown();
		check(shown.startsWith("Poison|0:0") && shown.contains("\nSpeed II|1:2"), "soonest to end first, with level and time, got " + shown);
		context.takeScreenshot("203-potions-vertical");
		set(potions, "sort", 2);
		context.waitTicks(3);
		check(potions.shown().startsWith("Speed II|"), "by type, the good ones come first, got " + potions.shown());
		set(potions, "sort", 1);
		context.waitTicks(3);
		check(potions.shown().startsWith("Poison|"), "by name, got " + potions.shown());
		set(potions, "show-name", false);
		context.waitTicks(3);
		check(potions.shown().startsWith("I|0:0") && potions.shown().contains("\nII|1:2"), "the level alone, got " + potions.shown());
		set(potions, "show-name", true);
		set(potions, "show-time", false);
		context.waitTicks(3);
		check("Poison|\nSpeed II|".equals(potions.shown()), "without the time, got " + potions.shown());
		set(potions, "show-time", true);
		int tall = potions.height();
		set(potions, "layout", 1);
		set(potions, "warning", 3);
		context.waitTicks(3);
		check(potions.height() < tall * 2 && potions.width() > 60, "side by side in the horizontal layout");
		context.takeScreenshot("204-potions-horizontal");
		// The other style: the game's icons, each with its time and level on it.
		set(potions, "style", 1);
		context.waitTicks(3);
		check(potions.shown().matches("\\|\\d\nII\\|1m"), "seconds or minutes on the icon and the level in its corner, got " + potions.shown());
		check(potions.width() == 24 + 1 + 24 + 6 && potions.height() == 24 + 6, "two frames side by side, got " + potions.width() + " by " + potions.height());
		context.takeScreenshot("208-potions-icons-with-timers");
		set(potions, "style", 0);
		set(potions, "hide-vanilla-inventory", true);
		context.getInput().pressKey(InputConstants.KEY_E);
		context.waitTicks(6);
		context.takeScreenshot("205-potions-inventory-list-hidden");
		context.setScreen(() -> null);
		context.waitTicks(3);
		set(potions, "hide-vanilla-inventory", false);
		set(potions, "hide-vanilla-hud", false);
		context.getInput().pressKey(InputConstants.KEY_E);
		context.waitTicks(6);
		context.takeScreenshot("206-potions-with-the-games-own");
		context.setScreen(() -> null);
		context.waitTicks(3);
		singleplayer.getServer().runCommand("effect clear @p");
		context.waitTicks(10);
		check(potions.shown().isEmpty(), "when the effects end the HUD empties, got " + potions.shown());

		// The HUD editor shows a sample, so there is something to move.
		openMenu();
		clickOn("nav:edit-hud");
		context.waitTicks(10);
		check(potions.shown().contains("Speed II|1:30"), "the editor shows sample effects, got " + potions.shown());
		context.takeScreenshot("207-potions-in-the-editor");
		context.setScreen(() -> null);
		context.waitTicks(3);

		context.runOnClient(minecraft -> {
			for (dev.glintclient.config.Setting<?> setting : potions.settings()) {
				setting.reset();
			}
			potions.enabled.set(false);
			potions.resetPosition();
		});
		singleplayer.getServer().runCommand("setblock 800 99 -161 minecraft:air");
		singleplayer.getServer().runCommand("tp @p " + home[0] + " " + home[1] + " " + home[2] + " " + home[3] + " " + home[4]);
		singleplayer.getServer().runCommand("gamemode " + mode + " @p");
		context.waitTicks(10);
	}

	/**
	 * The armor status HUD: what each part says, counts, the layouts, and parts switched
	 * off and on by clicking them in the HUD editor. Everything is put back after.
	 */
	private void armorStatus(TestSingleplayerContext singleplayer) {
		dev.glintclient.features.ArmorHud armor = (dev.glintclient.features.ArmorHud) feature("armor");
		check(!armor.isEnabled(), "armor status is off until turned on");
		String mode = context.computeOnClient(minecraft -> minecraft.gameMode.getPlayerMode().getName());
		singleplayer.getServer().runCommand("gamemode creative @p");
		singleplayer.getServer().runCommand("clear @p");
		context.runOnClient(minecraft -> {
			armor.enabled.set(true);
			minecraft.player.getInventory().setSelectedSlot(0);
		});
		context.waitTicks(5);
		check(armor.shown().isEmpty() && armor.width() == 0, "wearing and holding nothing, nothing is drawn, got " + armor.shown());

		singleplayer.getServer().runCommand("item replace entity @p armor.head with minecraft:diamond_helmet");
		singleplayer.getServer().runCommand("item replace entity @p armor.chest with minecraft:diamond_chestplate[damage=264]");
		singleplayer.getServer().runCommand("item replace entity @p armor.feet with minecraft:diamond_boots[damage=410]");
		singleplayer.getServer().runCommand("item replace entity @p weapon.mainhand with minecraft:cobblestone 64");
		singleplayer.getServer().runCommand("item replace entity @p weapon.offhand with minecraft:shield");
		singleplayer.getServer().runCommand("give @p minecraft:cobblestone 32");
		context.waitTicks(10);
		check("head:363:\nchest:264:\nfeet:19:\nmainhand::96\noffhand:336:".equals(armor.shown()),
				"durability left for what wears, a count for what stacks, got " + armor.shown());
		context.takeScreenshot("210-armor-vertical");

		set(armor, "durability-chest", 1);
		set(armor, "durability-head", 2);
		set(armor, "durability-offhand", 3);
		set(armor, "hide-empty", false);
		context.waitTicks(3);
		set(armor, "durability-feet", 2);
		context.waitTicks(3);
		check(!armor.barShown("head") && armor.barShown("feet"), "a bar shows only once something has worn off");
		set(armor, "durability-feet", 0);
		context.waitTicks(3);
		check("head::\nchest:50%:\nlegs::\nfeet:19:\nmainhand::96\noffhand::".equals(armor.shown()),
				"a style for each part, and the empty slot kept, got " + armor.shown());
		set(armor, "show-mainhand", false);
		set(armor, "counts", false);
		context.waitTicks(3);
		check("head::\nchest:50%:\nlegs::\nfeet:19:\noffhand::".equals(armor.shown()), "a part can be switched off, got " + armor.shown());
		set(armor, "show-mainhand", true);
		set(armor, "counts", true);
		set(armor, "hide-empty", true);
		context.waitTicks(3);

		// Five of six shown: which end they gather at.
		int packed = armor.height();
		check(armor.part("head")[1] == 2, "automatic takes only the room it needs");
		set(armor, "start", 1);
		context.waitTicks(3);
		check(armor.height() == packed + 18 && armor.part("head")[1] == 2, "from the top keeps room for all six, got " + armor.height());
		set(armor, "start", 2);
		context.waitTicks(3);
		check(armor.height() == packed + 18 && armor.part("head")[1] == 20, "from the bottom leaves the room at the top, got " + armor.part("head")[1]);
		set(armor, "layout", 1);
		context.waitTicks(3);
		check(armor.part("head")[0] == 2 + 20, "and from the right in the horizontal layout, got " + armor.part("head")[0]);
		context.takeScreenshot("214-armor-from-the-right");
		set(armor, "layout", 0);
		set(armor, "start", 0);

		// A bow counts arrows.
		singleplayer.getServer().runCommand("item replace entity @p weapon.mainhand with minecraft:bow");
		context.waitTicks(5);
		check(armor.shown().contains("\nmainhand:384:0\n"), "a bow with no arrows says 0, got " + armor.shown());
		singleplayer.getServer().runCommand("give @p minecraft:arrow 20");
		context.waitTicks(5);
		check(armor.shown().contains("\nmainhand:384:20\n"), "and counts the arrows there are, got " + armor.shown());
		int tall = armor.height();
		set(armor, "layout", 1);
		context.waitTicks(3);
		check(armor.height() < tall && armor.width() > 80, "side by side in the horizontal layout");
		context.takeScreenshot("211-armor-horizontal");
		set(armor, "layout", 0);

		// In the HUD editor every part shows; a click on the selected element's part switches it.
		openMenu();
		clickOn("nav:edit-hud");
		context.waitTicks(10);
		check(armor.shown().contains("legs:"), "the editor shows the empty slot too, got " + armor.shown());
		clickOn("hud:armor#head");
		context.waitTicks(2);
		check((Boolean) armor.find("show-head").get(), "the first click only selects the element");
		clickOn("hud:armor#head");
		context.waitTicks(2);
		check(!(Boolean) armor.find("show-head").get() && armor.shown().startsWith("head:off:"), "a click on a part of the selected element switches it off, got " + armor.shown());
		clickOn("hud:armor#legs");
		context.waitTicks(2);
		check(!(Boolean) armor.find("show-legs").get(), "and another");
		context.takeScreenshot("212-armor-in-the-editor");
		clickOn("hud:armor#head");
		context.waitTicks(2);
		check((Boolean) armor.find("show-head").get(), "a click on the box switches it back on");
		int[] before = bounds(armor);
		clickOn("editor#done");
		context.waitTicks(4);
		context.setScreen(() -> null);
		context.waitTicks(4);
		check(java.util.Arrays.equals(before, before) && !armor.shown().contains("legs"), "out of the editor the part switched off is gone, got " + armor.shown());
		context.takeScreenshot("213-armor-legs-off");

		singleplayer.getServer().runCommand("clear @p");
		context.runOnClient(minecraft -> {
			for (dev.glintclient.config.Setting<?> setting : armor.settings()) {
				setting.reset();
			}
			armor.enabled.set(false);
			armor.resetPosition();
		});
		singleplayer.getServer().runCommand("gamemode " + mode + " @p");
		context.waitTicks(10);
	}

	/** How bright a screenshot is on average, 0 to 255. */
	private static double brightness(Path screenshot) {
		try {
			java.awt.image.BufferedImage image = javax.imageio.ImageIO.read(screenshot.toFile());
			long sum = 0;
			long count = 0;
			for (int y = 0; y < image.getHeight(); y += 4) {
				for (int x = 0; x < image.getWidth(); x += 4) {
					int rgb = image.getRGB(x, y);
					sum += (rgb >> 16 & 0xFF) + (rgb >> 8 & 0xFF) + (rgb & 0xFF);
					count += 3;
				}
			}
			return sum / (double) count;
		} catch (java.io.IOException e) {
			throw new AssertionError("couldn't read " + screenshot, e);
		}
	}

	private float fov() {
		return context.computeOnClient(minecraft -> minecraft.gameRenderer.mainCamera().getFov());
	}

	/**
	 * Zoom (hold and toggle, the wheel, the glide, the hand and spyglass) and fullbright
	 * (both modes at night, its keys). Everything is put back after.
	 */
	private void zoomAndFullbright(TestSingleplayerContext singleplayer) {
		dev.glintclient.features.Zoom zoom = (dev.glintclient.features.Zoom) feature("zoom");
		dev.glintclient.features.Fullbright fullbright = (dev.glintclient.features.Fullbright) feature("fullbright");
		check(!zoom.isEnabled() && !fullbright.isEnabled(), "zoom and fullbright are off until turned on");
		String mode = context.computeOnClient(minecraft -> minecraft.gameMode.getPlayerMode().getName());
		singleplayer.getServer().runCommand("gamemode creative @p");
		singleplayer.getServer().runCommand("clear @p");
		singleplayer.getServer().runCommand("item replace entity @p weapon.mainhand with minecraft:diamond_sword");
		context.runOnClient(minecraft -> {
			minecraft.player.getInventory().setSelectedSlot(0);
			minecraft.player.setXRot(20f);
		});
		context.waitTicks(10);
		float base = fov();

		// Off: the key does nothing.
		context.getInput().holdKey(InputConstants.KEY_C);
		context.waitTicks(10);
		check(Math.abs(fov() - base) < 0.01f, "with the card off the key does nothing, got " + fov());
		context.getInput().releaseKey(InputConstants.KEY_C);
		context.runOnClient(minecraft -> zoom.enabled.set(true));
		context.waitTicks(3);

		// Hold.
		context.getInput().holdKey(InputConstants.KEY_C);
		context.waitTicks(4);
		float early = fov();
		check(early < base * 0.6f && early > base / 4f + 0.5f, "a fifth of a second in, most of the way there and still moving, got " + early + " from " + base);
		context.waitTicks(30);
		check(zoom.zooming() && Math.abs(fov() - base / 4f) < 0.05f, "holding the key divides the field of view by 4, got " + fov() + " from " + base);
		check(Math.abs(zoom.mouseScale() - 0.25) < 1e-6, "and the mouse is a quarter as fast, got " + zoom.mouseScale());
		context.takeScreenshot("220-zoom-held");
		int slot = context.computeOnClient(minecraft -> minecraft.player.getInventory().getSelectedSlot());
		context.getInput().scroll(3);
		context.waitTicks(40);
		float further = (float) (4 * Math.pow(dev.glintclient.features.Zoom.SCROLL_STEP, 3));
		check(Math.abs(fov() - base / further) < 0.05f, "the wheel zooms further in, got " + fov());
		check(slot == context.computeOnClient(minecraft -> minecraft.player.getInventory().getSelectedSlot()), "and leaves the hotbar alone");
		set(zoom, "min-level", 1.5f);
		context.getInput().scroll(-60);
		context.waitTicks(40);
		check(Math.abs(fov() - base / 1.5f) < 0.05f, "out as far as the limit, got " + fov());
		context.getInput().releaseKey(InputConstants.KEY_C);
		context.waitTicks(20);
		check(!zoom.zooming() && Math.abs(fov() - base) < 0.01f, "letting go zooms back out, got " + fov());
		context.getInput().scroll(-1);
		context.waitTicks(3);
		check(slot != context.computeOnClient(minecraft -> minecraft.player.getInventory().getSelectedSlot()), "and the wheel is the hotbar's again");
		context.runOnClient(minecraft -> minecraft.player.getInventory().setSelectedSlot(0));

		// The glide takes its time; instant doesn't.
		set(zoom, "duration", 1f);
		set(zoom, "easing", 2);
		context.getInput().holdKey(InputConstants.KEY_C);
		context.waitTicks(8);
		float partway = fov();
		check(partway < base - 1f && partway > base / 4f + 1f, "part-way through a one second glide, got " + partway);
		context.getInput().releaseKey(InputConstants.KEY_C);
		context.waitTicks(30);
		set(zoom, "easing", 1);
		context.getInput().holdKey(InputConstants.KEY_C);
		context.waitTicks(3);
		check(Math.abs(fov() - base / 4f) < 0.05f, "instant is there at once, got " + fov());
		context.getInput().releaseKey(InputConstants.KEY_C);
		context.waitTicks(3);
		check(Math.abs(fov() - base) < 0.01f, "and back at once");

		// Toggle, with the spyglass overlay and no hand.
		set(zoom, "mode", 1);
		set(zoom, "spyglass", true);
		set(zoom, "hide-hand", true);
		context.getInput().pressKey(InputConstants.KEY_C);
		context.waitTicks(20);
		check(zoom.zooming() && Math.abs(fov() - base / 4f) < 0.05f, "one press leaves the zoom on, got " + fov());
		context.takeScreenshot("221-zoom-spyglass-no-hand");
		context.getInput().pressKey(InputConstants.KEY_C);
		context.waitTicks(10);
		check(!zoom.zooming() && Math.abs(fov() - base) < 0.01f, "and another takes it off");

		context.runOnClient(minecraft -> {
			for (dev.glintclient.config.Setting<?> setting : zoom.settings()) {
				setting.reset();
			}
			zoom.enabled.set(false);
		});

		// Fullbright, at night.
		singleplayer.getServer().runCommand("time set midnight");
		singleplayer.getServer().runCommand("weather clear");
		context.waitTicks(40);
		double dark = brightness(context.takeScreenshot("222-fullbright-off"));
		context.runOnClient(minecraft -> fullbright.enabled.set(true));
		context.waitTicks(10);
		double nightVision = brightness(context.takeScreenshot("223-fullbright-night-vision"));
		check(nightVision > dark * 1.5 + 10, "night vision mode lights the night, " + dark + " to " + nightVision);
		check(!context.computeOnClient(minecraft -> minecraft.player.hasEffect(net.minecraft.world.effect.MobEffects.NIGHT_VISION)),
				"without the player having the effect");
		set(fullbright, "mode", 1);
		context.waitTicks(10);
		double gamma = brightness(context.takeScreenshot("224-fullbright-gamma"));
		check(gamma > dark * 1.5 + 10, "gamma mode lights it too, " + dark + " to " + gamma);
		set(fullbright, "gamma", 1f);
		context.waitTicks(10);
		double low = brightness(context.takeScreenshot("225-fullbright-gamma-low"));
		check(low < gamma, "less at a lower level, " + low + " against " + gamma);
		set(fullbright, "gamma", 10f);

		// The keys: on and off, and the other mode.
		context.runOnClient(minecraft -> {
			((dev.glintclient.config.KeySetting) fullbright.find("toggle-key")).set("key.keyboard.k");
			((dev.glintclient.config.KeySetting) fullbright.find("mode-key")).set("key.keyboard.j");
		});
		context.waitTicks(2);
		context.getInput().pressKey(InputConstants.KEY_K);
		context.waitTicks(10);
		check(!fullbright.isEnabled(), "the on/off key switches it off");
		double off = brightness(context.takeScreenshot("226-fullbright-off-again"));
		check(off < gamma / 1.5, "and the night is dark again, " + off);
		context.getInput().pressKey(InputConstants.KEY_K);
		context.waitTicks(3);
		check(fullbright.isEnabled() && fullbright.mode() == dev.glintclient.features.Fullbright.Mode.GAMMA, "and on again, in the mode it was in");
		context.getInput().pressKey(InputConstants.KEY_J);
		context.waitTicks(3);
		check(fullbright.mode() == dev.glintclient.features.Fullbright.Mode.NIGHT_VISION, "the mode key switches mode");
		context.runOnClient(minecraft -> fullbright.enabled.set(false));
		context.getInput().pressKey(InputConstants.KEY_J);
		context.waitTicks(3);
		check(fullbright.isEnabled() && fullbright.mode() == dev.glintclient.features.Fullbright.Mode.NIGHT_VISION, "or switches it on, when it was off");

		context.runOnClient(minecraft -> {
			for (dev.glintclient.config.Setting<?> setting : fullbright.settings()) {
				setting.reset();
			}
			fullbright.enabled.set(false);
		});
		singleplayer.getServer().runCommand("time set noon");
		singleplayer.getServer().runCommand("clear @p");
		singleplayer.getServer().runCommand("gamemode " + mode + " @p");
		context.waitTicks(20);
	}

	/**
	 * The velocity HUD (walking speed, units, the peak and its reset, the graph, the speed
	 * of what is looked at) and the TNT timer (the countdown, its units and sources, the
	 * list, the outline, the warning sound). Everything is put back after.
	 */
	private void velocityAndTnt(TestSingleplayerContext singleplayer) {
		dev.glintclient.features.VelocityHud velocity = (dev.glintclient.features.VelocityHud) feature("velocity");
		dev.glintclient.features.TntTimer tnt = (dev.glintclient.features.TntTimer) feature("tnt-timer");
		check(!velocity.isEnabled() && !tnt.isEnabled(), "velocity and the TNT timer are off until turned on");
		double[] home = playerPlace();
		String mode = context.computeOnClient(minecraft -> minecraft.gameMode.getPlayerMode().getName());
		singleplayer.getServer().runCommand("gamemode creative @p");
		context.runOnClient(minecraft -> {
			minecraft.player.setYRot(0f);
			minecraft.player.setXRot(0f);
			velocity.enabled.set(true);
		});
		set(velocity, "smoothing", 0f);
		context.waitTicks(10);
		check("Horizontal 0.0 b/s".equals(velocity.shown()), "standing still, got " + velocity.shown());

		// Walking.
		set(velocity, "show-peak", true);
		set(velocity, "show-graph", true);
		set(velocity, "show-vertical", true);
		set(velocity, "show-total", true);
		context.getInput().holdKey(InputConstants.KEY_W);
		context.waitTicks(40);
		double walking = context.computeOnClient(minecraft -> velocity.speed(dev.glintclient.features.VelocityHud.Measure.HORIZONTAL));
		check(Math.abs(walking - 4.317) < 0.15, "walking is about 4.3 blocks a second, got " + walking);
		check(velocity.shown().startsWith("Horizontal 4.3 b/s\nVertical 0.0 b/s\nTotal 4.3 b/s\nPeak 4.3 b/s"), "as text, got " + velocity.shown());
		context.takeScreenshot("250-velocity-walking");
		set(velocity, "unit", 1);
		context.waitTicks(3);
		check(velocity.shown().startsWith("Horizontal 15.5 km/h"), "in kilometres an hour, got " + velocity.shown());
		set(velocity, "unit", 0);
		context.getInput().releaseKey(InputConstants.KEY_W);
		context.waitTicks(20);
		check(velocity.shown().startsWith("Horizontal 0.0 b/s\nVertical 0.0 b/s\nTotal 0.0 b/s\nPeak 4.3 b/s"), "the peak stays after stopping, got " + velocity.shown());
		check(context.computeOnClient(minecraft -> velocity.graphColumns()) > 10, "and the graph has the walk in it");
		context.takeScreenshot("251-velocity-peak-and-graph");

		// The reset key.
		context.runOnClient(minecraft -> ((dev.glintclient.config.KeySetting) velocity.find("reset-key")).set("key.keyboard.j"));
		context.waitTicks(2);
		context.getInput().pressKey(InputConstants.KEY_J);
		context.waitTicks(3);
		check(context.computeOnClient(minecraft -> velocity.peak()) < 0.01, "the key starts the peak again");

		// Smoothing: a tick after starting to walk, the number is still on its way.
		set(velocity, "smoothing", 1f);
		context.getInput().holdKey(InputConstants.KEY_W);
		context.waitTicks(8);
		double early = context.computeOnClient(minecraft -> velocity.speed(dev.glintclient.features.VelocityHud.Measure.HORIZONTAL));
		check(early > 0.2 && early < 3.0, "smoothed, it follows gradually, got " + early);
		context.getInput().releaseKey(InputConstants.KEY_W);
		set(velocity, "smoothing", 0f);
		context.waitTicks(10);

		// Falling: the vertical speed is below zero, and total is not.
		singleplayer.getServer().runCommand("gamemode survival @p");
		singleplayer.getServer().runCommand("effect give @p minecraft:resistance 20 255 true");
		singleplayer.getServer().runCommand("execute as @p at @s run tp @s ~ ~30 ~");
		context.waitTicks(16);
		double falling = context.computeOnClient(minecraft -> velocity.speed(dev.glintclient.features.VelocityHud.Measure.VERTICAL));
		double total = context.computeOnClient(minecraft -> velocity.speed(dev.glintclient.features.VelocityHud.Measure.TOTAL));
		check(falling < -8 && Math.abs(total + falling) < 0.5, "falling is a vertical speed below zero, got " + falling + " and total " + total);
		context.waitTicks(40);
		singleplayer.getServer().runCommand("effect clear @p");
		singleplayer.getServer().runCommand("gamemode creative @p");

		// What is looked at.
		set(velocity, "show-target", true);
		set(velocity, "show-vertical", false);
		set(velocity, "show-total", false);
		set(velocity, "show-peak", false);
		set(velocity, "show-graph", false);
		context.runOnClient(minecraft -> {
			minecraft.player.setYRot(0f);
			minecraft.player.setXRot(0f);
		});
		context.waitTicks(5);
		check("Horizontal 0.0 b/s".equals(velocity.shown()), "nothing looked at, no target line, got " + velocity.shown());
		String at = "execute as @p at @s anchored eyes run summon ";
		singleplayer.getServer().runCommand(at + "minecraft:pig ^ ^-0.5 ^12 {NoAI:1b,NoGravity:1b,Tags:[\"glint\"]}");
		context.waitTicks(20);
		check("Horizontal 0.0 b/s\nPig 0.0 b/s".equals(velocity.shown()), "a pig twelve blocks away is the target, got " + velocity.shown());
		// Moved a fifth of a block a tick by the server, it is seen doing about four blocks a second.
		for (int i = 0; i < 30; i++) {
			singleplayer.getServer().runCommand("execute as @e[tag=glint] at @s run tp @s ~ ~ ~0.2");
			context.waitTicks(1);
		}
		String moving = velocity.shown();
		context.takeScreenshot("252-velocity-target");
		double seen = Double.parseDouble(moving.substring(moving.indexOf("Pig ") + 4, moving.lastIndexOf(" b/s")));
		check(seen > 2.5 && seen < 5.5, "a target moving four blocks a second reads about that, got " + moving);
		singleplayer.getServer().runCommand("kill @e[tag=glint]");
		// A killed mob is still there, falling over, for a second.
		context.waitTicks(40);
		check("Horizontal 0.0 b/s".equals(velocity.shown()), "gone, the line goes too, got " + velocity.shown());
		context.runOnClient(minecraft -> {
			for (dev.glintclient.config.Setting<?> setting : velocity.settings()) {
				setting.reset();
			}
			velocity.enabled.set(false);
		});

		// The TNT timer.
		context.runOnClient(minecraft -> tnt.enabled.set(true));
		singleplayer.getServer().runCommand(at + "minecraft:tnt ^ ^-1 ^5 {fuse:200,NoGravity:1b}");
		context.waitTicks(20);
		check(context.computeOnClient(minecraft -> tnt.following()) == 1, "the TNT is followed");
		check(context.computeOnClient(minecraft -> tnt.labelsDrawn()) == 1, "and has a countdown, got " + context.computeOnClient(minecraft -> tnt.labelsDrawn()));
		double left = Double.parseDouble(tnt.soonestText());
		check(left > 8.0 && left < 9.5, "about nine seconds a second in, got " + tnt.soonestText());
		int early1 = context.computeOnClient(minecraft -> tnt.soonestColor());
		check((early1 >> 8 & 0xFF) > 0xF0 && (early1 >> 16 & 0xFF) < 0x90, "green at the start, got " + Integer.toHexString(early1));
		context.takeScreenshot("253-tnt-countdown");

		set(tnt, "unit", 2);
		set(tnt, "decimals", 0f);
		set(tnt, "suffix", true);
		context.waitTicks(3);
		String ticks = tnt.soonestText();
		check(ticks.endsWith("t") && Integer.parseInt(ticks.substring(0, ticks.length() - 1)) > 150, "in ticks, got " + ticks);
		set(tnt, "unit", 1);
		context.waitTicks(3);
		check(tnt.soonestText().endsWith("ms") && tnt.soonestText().length() >= 6, "in milliseconds, got " + tnt.soonestText());
		set(tnt, "unit", 0);
		set(tnt, "decimals", 2f);
		set(tnt, "source", 1);
		context.waitTicks(3);
		String byClock = tnt.soonestText();
		check(byClock.endsWith("s") && byClock.indexOf('.') == byClock.length() - 4, "two decimals by the system clock, got " + byClock);
		context.waitTicks(10);
		check(Double.parseDouble(tnt.soonestText().replace("s", "")) < Double.parseDouble(byClock.replace("s", "")), "and it counts down");
		set(tnt, "source", 0);
		set(tnt, "decimals", 1f);
		set(tnt, "suffix", false);

		// The list, the outline, bigger text on another plate.
		set(tnt, "show-list", true);
		set(tnt, "show-radius", true);
		set(tnt, "outline", 1);
		set(tnt, "size", 3f);
		set(tnt, "background-color", 0xC0202060);
		context.waitTicks(5);
		check(context.computeOnClient(minecraft -> tnt.listRows()) == 1, "the list has the TNT");
		check(context.computeOnClient(minecraft -> tnt.outlinesDrawn()) == 1, "and its blast radius is outlined");
		context.takeScreenshot("254-tnt-list-outline-big");
		set(tnt, "outline", 0);
		set(tnt, "size", 1.5f);
		context.runOnClient(minecraft -> ((ColorSetting) tnt.find("background-color")).reset());

		// Out of range: no countdown, and off the list.
		set(tnt, "distance", 8f);
		singleplayer.getServer().runCommand("execute as @e[type=tnt] at @s run tp @s ~ ~ ~20");
		context.waitTicks(10);
		check(context.computeOnClient(minecraft -> tnt.labelsDrawn()) == 0 && context.computeOnClient(minecraft -> tnt.listRows()) == 0,
				"past the max distance there is no countdown");
		set(tnt, "distance", 48f);
		context.waitTicks(5);
		check(context.computeOnClient(minecraft -> tnt.labelsDrawn()) == 1, "and in range again there is");

		// The warning sound, and the color near the end.
		set(tnt, "sound", true);
		set(tnt, "sound-distance", 64f);
		int before = context.computeOnClient(minecraft -> tnt.beeps());
		context.waitTicks(20);
		check(context.computeOnClient(minecraft -> tnt.beeps()) == before, "no warning with more time left than it starts at");
		singleplayer.getServer().runCommand("kill @e[type=tnt]");
		context.waitTicks(5);
		check(context.computeOnClient(minecraft -> tnt.following()) == 0, "TNT that is gone is dropped");
		singleplayer.getServer().runCommand("execute as @p at @s anchored eyes run summon minecraft:tnt ^ ^-1 ^24 {fuse:70,NoGravity:1b}");
		context.waitTicks(30);
		int slow = context.computeOnClient(minecraft -> tnt.beeps()) - before;
		context.takeScreenshot("255-tnt-nearly-out");
		context.waitTicks(30);
		int fast = context.computeOnClient(minecraft -> tnt.beeps()) - before - slow;
		check(slow >= 1 && fast > slow, "the warning ticks, faster near the end: " + slow + " then " + fast);
		int late = context.computeOnClient(minecraft -> tnt.soonestColor());
		check((late >> 16 & 0xFF) > 0xF0 && (late >> 8 & 0xFF) < 0xB0, "red near the end, got " + Integer.toHexString(late));
		singleplayer.getServer().runCommand("kill @e[type=tnt]");
		context.waitTicks(10);

		context.runOnClient(minecraft -> {
			for (dev.glintclient.config.Setting<?> setting : tnt.settings()) {
				setting.reset();
			}
			tnt.enabled.set(false);
		});
		singleplayer.getServer().runCommand("gamemode " + mode + " @p");
		singleplayer.getServer().runCommand("tp @p " + home[0] + " " + home[1] + " " + home[2] + " " + home[3] + " " + home[4]);
		context.waitTicks(20);
	}

	/**
	 * Map previews: the picture and info in a filled map's tooltip, the map drawn in its
	 * slot, the preview while holding one, markers on and off, and a map this client was
	 * never sent. Everything is put back after.
	 */
	private void mapPreviews(TestSingleplayerContext singleplayer) {
		dev.glintclient.features.MapPreviews maps = (dev.glintclient.features.MapPreviews) feature("map-previews");
		check(!maps.isEnabled(), "map previews are off until turned on");
		String mode = context.computeOnClient(minecraft -> minecraft.gameMode.getPlayerMode().getName());
		singleplayer.getServer().runCommand("gamemode creative @p");
		singleplayer.getServer().runCommand("clear @p");
		// A map of where the player stands in the first hotbar slot, and one nobody has ever carried.
		int[] ids = singleplayer.getServer().computeOnServer(server -> {
			net.minecraft.server.level.ServerPlayer player = server.getPlayerList().getPlayers().get(0);
			net.minecraft.world.item.ItemStack carried = net.minecraft.world.item.MapItem.create(
					server.overworld(), player.getBlockX(), player.getBlockZ(), (byte) 1, true, false);
			net.minecraft.world.item.ItemStack stored = net.minecraft.world.item.MapItem.create(
					server.overworld(), player.getBlockX() + 2000, player.getBlockZ(), (byte) 3, false, false);
			player.getInventory().setItem(0, carried);
			return new int[] {
					carried.get(net.minecraft.core.component.DataComponents.MAP_ID).id(),
					stored.get(net.minecraft.core.component.DataComponents.MAP_ID).id()};
		});
		net.minecraft.world.level.saveddata.maps.MapId carried = new net.minecraft.world.level.saveddata.maps.MapId(ids[0]);
		net.minecraft.world.level.saveddata.maps.MapId stored = new net.minecraft.world.level.saveddata.maps.MapId(ids[1]);
		context.runOnClient(minecraft -> minecraft.player.getInventory().setSelectedSlot(0));
		// Held, the map fills in and is sent.
		context.waitTicks(60);

		// Off: the tooltip is the game's, the slot the item.
		context.getInput().pressKey(InputConstants.KEY_E);
		context.waitTicks(6);
		int[] slot = context.computeOnClient(minecraft -> {
			net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> screen =
					(net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>) minecraft.gui.screen();
			try {
				java.lang.reflect.Field left = net.minecraft.client.gui.screens.inventory.AbstractContainerScreen.class.getDeclaredField("leftPos");
				java.lang.reflect.Field top = net.minecraft.client.gui.screens.inventory.AbstractContainerScreen.class.getDeclaredField("topPos");
				left.setAccessible(true);
				top.setAccessible(true);
				for (net.minecraft.world.inventory.Slot each : screen.getMenu().slots) {
					if (dev.glintclient.features.MapPreviews.idOf(each.getItem()) != null) {
						return new int[] {left.getInt(screen) + each.x + 8, top.getInt(screen) + each.y + 8};
					}
				}
			} catch (ReflectiveOperationException e) {
				throw new AssertionError(e);
			}
			return null;
		});
		check(slot != null, "the map is in a slot of the inventory screen");
		moveCursor(slot[0], slot[1]);
		context.waitTicks(4);
		check(context.computeOnClient(minecraft -> maps.tooltipsDrawn()) == 0 && context.computeOnClient(minecraft -> maps.slotsDrawn()) == 0,
				"switched off, nothing of Glint's is drawn");
		context.takeScreenshot("260-map-tooltip-off");

		// The tooltip.
		context.runOnClient(minecraft -> maps.enabled.set(true));
		context.waitTicks(4);
		check(context.computeOnClient(minecraft -> maps.tooltipsDrawn()) > 0, "pointing at the map shows its picture");
		String info = context.computeOnClient(minecraft -> maps.infoOf(carried));
		check(("Map #" + ids[0] + "\nScale 1:2 (level 1 of 4)\nNot locked").equals(info), "with its number, scale and lock, got " + info);
		check(context.computeOnClient(minecraft -> maps.markersOf(carried)) >= 1, "and the player's marker");
		context.takeScreenshot("261-map-tooltip");
		set(maps, "tooltip-size", 64f);
		set(maps, "info", false);
		set(maps, "markers", false);
		context.waitTicks(4);
		check(context.computeOnClient(minecraft -> maps.markersOf(carried)) == 0, "markers can be left out");
		context.takeScreenshot("262-map-tooltip-small-no-info-no-markers");
		set(maps, "tooltip-size", 128f);
		set(maps, "info", true);
		set(maps, "markers", true);

		// In the slot, with no pointing.
		moveCursor(4, 4);
		set(maps, "in-slots", true);
		context.waitTicks(4);
		int before = context.computeOnClient(minecraft -> maps.tooltipsDrawn());
		check(context.computeOnClient(minecraft -> maps.slotsDrawn()) > 0, "the slot shows the map");
		context.waitTicks(4);
		check(context.computeOnClient(minecraft -> maps.tooltipsDrawn()) == before, "and no tooltip is drawn without pointing");
		context.takeScreenshot("263-map-in-slot");
		set(maps, "tooltip", false);
		moveCursor(slot[0], slot[1]);
		context.waitTicks(4);
		check(context.computeOnClient(minecraft -> maps.tooltipsDrawn()) == before, "the tooltip preview has its own switch");
		set(maps, "tooltip", true);
		context.setScreen(() -> null);
		context.waitTicks(3);
		check(context.computeOnClient(minecraft -> maps.hotbarDrawn()) > 0, "the hotbar's slot shows the map too");
		context.takeScreenshot("263b-map-on-hotbar");
		set(maps, "in-slots", false);
		context.waitTicks(3);
		int onHotbar = context.computeOnClient(minecraft -> maps.hotbarDrawn());
		context.waitTicks(3);
		check(context.computeOnClient(minecraft -> maps.hotbarDrawn()) == onHotbar, "and is the item again with the setting off");
		set(maps, "in-slots", true);

		// Above the hotbar while it is held.
		check(!context.computeOnClient(minecraft -> maps.holding()), "no preview on the HUD until asked for");
		set(maps, "hotbar", true);
		context.waitTicks(4);
		check(context.computeOnClient(minecraft -> maps.holding()), "holding the map shows it on the HUD");
		context.takeScreenshot("264-map-held-preview");
		context.runOnClient(minecraft -> minecraft.player.getInventory().setSelectedSlot(1));
		context.waitTicks(4);
		check(!context.computeOnClient(minecraft -> maps.holding()), "and another slot takes it away");

		// A map this client was never sent is read from the world, here in singleplayer.
		check(dev.glintclient.features.MapPreviews.NOT_LOADED.equals(context.computeOnClient(minecraft -> maps.infoOf(stored))),
				"a map never carried is not loaded at first");
		context.waitTicks(20);
		String fetched = context.computeOnClient(minecraft -> maps.infoOf(stored));
		check(("Map #" + ids[1] + "\nScale 1:8 (level 3 of 4)\nNot locked").equals(fetched), "then it is, from the world, got " + fetched);
		check(context.computeOnClient(minecraft -> maps.requests()) == 1, "asked for once");

		context.runOnClient(minecraft -> {
			for (dev.glintclient.config.Setting<?> setting : maps.settings()) {
				setting.reset();
			}
			maps.enabled.set(false);
			minecraft.player.getInventory().setSelectedSlot(0);
		});
		singleplayer.getServer().runCommand("clear @p");
		singleplayer.getServer().runCommand("gamemode " + mode + " @p");
		context.waitTicks(10);
	}

	/** Right-click once and say which block went down where the first one did; the block is taken away again. */
	private String placeOne(TestSingleplayerContext singleplayer, int[] spot) {
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitTicks(3);
		String placed = context.computeOnClient(minecraft -> net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(
				minecraft.level.getBlockState(new net.minecraft.core.BlockPos(spot[0], spot[1], spot[2])).getBlock()).getPath());
		singleplayer.getServer().runCommand("setblock " + spot[0] + " " + spot[1] + " " + spot[2] + " minecraft:air");
		// The game waits four ticks between two uses.
		context.waitTicks(6);
		return placed;
	}

	private int selectedSlot() {
		return context.computeOnClient(minecraft -> minecraft.player.getInventory().getSelectedSlot());
	}

	/**
	 * The Texture Builder: its key and HUD line, the three modes placing real blocks, the
	 * pool, a slot that isn't a block, refilling in survival, the button in the inventory
	 * and the pool's row in the menu with a preset. Everything is put back after.
	 */
	private void textureBuilder(TestSingleplayerContext singleplayer) {
		dev.glintclient.features.TextureBuilder builder = (dev.glintclient.features.TextureBuilder) feature("texture-builder");
		dev.glintclient.config.PoolSetting pool = builder.pool();
		check(!builder.isEnabled() && !builder.active(), "the Texture Builder is off until turned on");
		double[] home = playerPlace();
		String mode = context.computeOnClient(minecraft -> minecraft.gameMode.getPlayerMode().getName());
		singleplayer.getServer().runCommand("gamemode creative @p");
		singleplayer.getServer().runCommand("clear @p");
		singleplayer.getServer().runCommand("item replace entity @p hotbar.0 with minecraft:stone 64");
		singleplayer.getServer().runCommand("item replace entity @p hotbar.1 with minecraft:cobblestone 64");
		singleplayer.getServer().runCommand("item replace entity @p hotbar.2 with minecraft:andesite 64");
		singleplayer.getServer().runCommand("item replace entity @p hotbar.3 with minecraft:diamond_sword");
		context.runOnClient(minecraft -> {
			minecraft.player.setYRot(0f);
			minecraft.player.setXRot(50f);
			// An earlier scenario closes the creative inventory without the game being told.
			minecraft.player.closeContainer();
			minecraft.player.getInventory().setSelectedSlot(0);
		});
		context.waitTicks(10);
		int[] spot = context.computeOnClient(minecraft -> {
			net.minecraft.world.phys.BlockHitResult hit = (net.minecraft.world.phys.BlockHitResult) minecraft.hitResult;
			net.minecraft.core.BlockPos pos = hit.getBlockPos().relative(hit.getDirection());
			return new int[] {pos.getX(), pos.getY(), pos.getZ()};
		});

		// The card on but the builder off: placing is the game's.
		context.runOnClient(minecraft -> {
			builder.enabled.set(true);
			builder.seed(11);
		});
		context.waitTicks(2);
		check("stone".equals(placeOne(singleplayer, spot)) && selectedSlot() == 0, "off, a click places what is held");
		check(builder.placements() == 0 && context.computeOnClient(minecraft -> builder.shown()).isEmpty(), "and nothing is counted or shown");

		// The key turns it on, and the HUD says so.
		context.runOnClient(minecraft -> ((dev.glintclient.config.KeySetting) builder.find("key")).set("key.keyboard.j"));
		context.waitTicks(2);
		context.getInput().pressKey(InputConstants.KEY_J);
		context.waitTicks(3);
		check(builder.active() && "Texture Builder: ON (Random)".equals(context.computeOnClient(minecraft -> builder.shown())), "the key turns it on, got " + context.computeOnClient(minecraft -> builder.shown()));
		context.takeScreenshot("270-texture-builder-on");

		// Cycle: each block from the next slot, which stays selected.
		set(builder, "mode", 1);
		context.runOnClient(minecraft -> builder.restart());
		String[] order = {"stone", "cobblestone", "andesite", "stone", "cobblestone"};
		for (int i = 0; i < order.length; i++) {
			String placed = placeOne(singleplayer, spot);
			check(order[i].equals(placed) && selectedSlot() == i % 3, "cycle places " + order[i] + " from slot " + (i % 3 + 1) + ", got " + placed + " from " + (selectedSlot() + 1));
		}
		check(builder.placements() == order.length, "each is counted once, got " + builder.placements());
		check("Texture Builder: ON (Cycle)".equals(context.computeOnClient(minecraft -> builder.shown())), "the HUD names the mode, got " + context.computeOnClient(minecraft -> builder.shown()));

		// A sword in hand is left alone, and so is a slot out of the pool.
		context.runOnClient(minecraft -> minecraft.player.getInventory().setSelectedSlot(3));
		context.waitTicks(2);
		check("air".equals(placeOne(singleplayer, spot)) && selectedSlot() == 3, "holding something that isn't a block, nothing is switched");
		context.runOnClient(minecraft -> {
			pool.setIn(1, false);
			minecraft.player.getInventory().setSelectedSlot(1);
		});
		context.waitTicks(2);
		check("cobblestone".equals(placeOne(singleplayer, spot)) && selectedSlot() == 1, "a slot out of the pool places as the game does");
		context.runOnClient(minecraft -> {
			minecraft.player.getInventory().setSelectedSlot(0);
			builder.restart();
		});
		context.waitTicks(2);
		String first = placeOne(singleplayer, spot);
		String second = placeOne(singleplayer, spot);
		String third = placeOne(singleplayer, spot);
		check("stone".equals(first) && "andesite".equals(second) && "stone".equals(third), "and the cycle skips it: " + first + ", " + second + ", " + third);

		// Random by weight: all of it on one slot is always that slot; then both turn up.
		set(builder, "mode", 0);
		context.runOnClient(minecraft -> {
			pool.setWeight(0, 0);
			pool.setWeight(2, 100);
		});
		for (int i = 0; i < 4; i++) {
			check("andesite".equals(placeOne(singleplayer, spot)), "with the only weight on one slot, random is that slot");
		}
		context.runOnClient(minecraft -> pool.setWeight(0, 100));
		java.util.Set<String> seen = new java.util.HashSet<>();
		for (int i = 0; i < 12; i++) {
			seen.add(placeOne(singleplayer, spot));
		}
		check(seen.equals(java.util.Set.of("stone", "andesite")), "with two weighted slots both turn up and nothing else, got " + seen);

		// Gradient: from the first slot of the pool to the last.
		set(builder, "mode", 2);
		set(builder, "gradient-length", 4f);
		context.runOnClient(minecraft -> builder.restart());
		check("stone".equals(placeOne(singleplayer, spot)), "a gradient begins on the first slot");
		placeOne(singleplayer, spot);
		placeOne(singleplayer, spot);
		check("andesite".equals(placeOne(singleplayer, spot)) && "andesite".equals(placeOne(singleplayer, spot)), "and ends, and stays, on the last");

		// Survival: the last block of a slot is refilled from the inventory.
		singleplayer.getServer().runCommand("gamemode survival @p");
		singleplayer.getServer().runCommand("item replace entity @p hotbar.0 with minecraft:stone 1");
		singleplayer.getServer().runCommand("item replace entity @p inventory.4 with minecraft:stone 7");
		set(builder, "mode", 1);
		context.runOnClient(minecraft -> {
			pool.setIn(2, false);
			minecraft.player.getInventory().setSelectedSlot(0);
			builder.restart();
		});
		context.waitTicks(10);
		check("stone".equals(placeOne(singleplayer, spot)), "the last stone is placed");
		check(context.computeOnClient(minecraft -> minecraft.player.getInventory().getItem(0).isEmpty()) && builder.restocks() == 0,
				"with refilling off the slot stays empty");
		singleplayer.getServer().runCommand("item replace entity @p hotbar.0 with minecraft:stone 1");
		set(builder, "restock", true);
		context.waitTicks(10);
		check("stone".equals(placeOne(singleplayer, spot)), "the last stone again");
		context.waitTicks(10);
		int refilled = context.computeOnClient(minecraft -> minecraft.player.getInventory().getItem(0).getCount());
		boolean moved = singleplayer.getServer().computeOnServer(server -> {
			net.minecraft.world.entity.player.Inventory inventory = server.getPlayerList().getPlayers().get(0).getInventory();
			return inventory.getItem(0).getCount() == 7 && inventory.getItem(13).isEmpty();
		});
		check(refilled == 7 && builder.restocks() == 1 && moved, "with it on the seven from the inventory move up, on the server too: " + refilled);
		check("stone".equals(placeOne(singleplayer, spot)), "and building goes on");
		singleplayer.getServer().runCommand("gamemode creative @p");

		// The key turns it off again.
		context.getInput().pressKey(InputConstants.KEY_J);
		context.waitTicks(3);
		check(!builder.active() && context.computeOnClient(minecraft -> builder.shown()).isEmpty(), "the key turns it off");
		set(builder, "show-off", true);
		context.waitTicks(2);
		check("Texture Builder: OFF".equals(context.computeOnClient(minecraft -> builder.shown())), "which the HUD can say, got " + context.computeOnClient(minecraft -> builder.shown()));
		set(builder, "show-off", false);

		// The button in the inventory opens its page; the pool's row there.
		context.runOnClient(minecraft -> {
			for (int slot = 0; slot < dev.glintclient.config.PoolSetting.SLOTS; slot++) {
				pool.setIn(slot, true);
				pool.setWeight(slot, dev.glintclient.config.PoolSetting.DEFAULT_WEIGHT);
			}
		});
		singleplayer.getServer().runCommand("gamemode survival @p");
		context.waitTicks(5);
		context.getInput().pressKey(InputConstants.KEY_E);
		context.waitTicks(6);
		context.takeScreenshot("271-texture-builder-inventory-button");
		int width = context.computeOnClient(minecraft -> minecraft.getWindow().getGuiScaledWidth());
		click(width - 96 + 45, 16);
		settle();
		check(screen() instanceof MenuScreen && "texture-builder".equals(menu(MenuScreen::openFeatureId)), "the inventory's button opens the Texture Builder's page");
		clickOn("row:pool#slot:4");
		context.waitTicks(2);
		check(!pool.in(4) && pool.in(3), "a slot's switch takes it out of the pool");
		clickOn("row:pool#weight:1");
		context.waitTicks(2);
		check(pool.weight(1) == 50, "a click in the middle of a weight bar is 50, got " + pool.weight(1));
		int[] bar = at("row:pool#weight:0");
		click(bar[0] + bar[2] / 5, bar[1] + bar[3] / 2);
		context.waitTicks(2);
		check(pool.weight(0) == 20, "and a fifth along is 20, got " + pool.weight(0));
		clickOn("row:pool#add");
		context.waitTicks(2);
		check(pool.presets().size() == 1 && "Pool 1".equals(pool.presets().get(0).name()), "Save preset keeps the pool under a name");
		// Typed as a keyboard does: a key, then its letter.
		context.getInput().holdKey(InputConstants.KEY_P);
		context.getInput().typeChars("P");
		context.getInput().releaseKey(InputConstants.KEY_P);
		context.getInput().typeChars("ath");
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(2);
		check("Path".equals(pool.presets().get(0).name()), "typing right after names it, got " + pool.presets().get(0).name());
		clickOn("row:pool#slot:4");
		clickOn("row:pool#slot:0");
		context.waitTicks(2);
		check(pool.in(4) && !pool.in(0) && !pool.matches(0), "the pool changed since");
		clickOn("row:pool#load:0");
		context.waitTicks(2);
		check(!pool.in(4) && pool.in(0) && pool.weight(0) == 20 && pool.matches(0), "Load brings the saved pool back");
		context.takeScreenshot("272-texture-builder-pool-and-preset");
		clickOn("row:pool#remove:0");
		context.waitTicks(2);
		check(pool.presets().isEmpty(), "the x deletes the preset");
		context.setScreen(() -> null);
		context.waitTicks(3);

		context.runOnClient(minecraft -> {
			for (dev.glintclient.config.Setting<?> setting : builder.settings()) {
				setting.reset();
			}
			builder.enabled.set(false);
			minecraft.player.getInventory().setSelectedSlot(0);
		});
		singleplayer.getServer().runCommand("clear @p");
		singleplayer.getServer().runCommand("gamemode " + mode + " @p");
		singleplayer.getServer().runCommand("tp @p " + home[0] + " " + home[1] + " " + home[2] + " " + home[3] + " " + home[4]);
		context.waitTicks(20);
	}

	/** How much more of one color than the other two a part of a screenshot has, on average: 0 red, 1 green, 2 blue. The part is a share of the picture from each edge. */
	private static double tint(Path screenshot, int channel, double left, double top, double right, double bottom) {
		try {
			java.awt.image.BufferedImage image = javax.imageio.ImageIO.read(screenshot.toFile());
			double sum = 0;
			long count = 0;
			for (int y = (int) (image.getHeight() * top); y < image.getHeight() * bottom; y += 2) {
				for (int x = (int) (image.getWidth() * left); x < image.getWidth() * right; x += 2) {
					int rgb = image.getRGB(x, y);
					int[] parts = {rgb >> 16 & 0xFF, rgb >> 8 & 0xFF, rgb & 0xFF};
					int others = (parts[0] + parts[1] + parts[2] - parts[channel]) / 2;
					sum += Math.max(0, parts[channel] - others);
					count++;
				}
			}
			return sum / count;
		} catch (java.io.IOException e) {
			throw new AssertionError("couldn't read " + screenshot, e);
		}
	}

	private int restyled(dev.glintclient.features.EnchantGlint glint, dev.glintclient.features.EnchantGlint.Kind kind) {
		return context.computeOnClient(minecraft -> glint.restyled(kind));
	}

	/** Hold a hotbar slot for a moment and say how many glints of a kind were restyled meanwhile. */
	private int restyledHolding(dev.glintclient.features.EnchantGlint glint, dev.glintclient.features.EnchantGlint.Kind kind, int slot) {
		// With the HUD hidden: the hotbar draws every item in it, whatever is held. That hides the
		// hand too, so the item is looked at in the player's hand from behind.
		context.runOnClient(minecraft -> {
			minecraft.player.getInventory().setSelectedSlot(slot);
			minecraft.gui.hud.toggle();
			minecraft.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
		});
		context.waitTicks(12);
		int before = restyled(glint, kind);
		context.waitTicks(6);
		int during = restyled(glint, kind) - before;
		context.runOnClient(minecraft -> {
			minecraft.gui.hud.toggle();
			minecraft.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
		});
		context.waitTicks(2);
		return during;
	}

	/**
	 * The enchant glint: each kind of item gets its own look, in the hand, worn, in the
	 * inventory, and on the models of shields and tridents; a kind can be left to the game
	 * or have no glint; the color really reaches the screen. GLINT_TEST_SHADERPACK (with
	 * -Piris) and GLINT_TEST_RESOURCEPACK run the same on top of a shader pack and a
	 * resource pack. Everything is put back after.
	 */
	private void enchantGlint(TestSingleplayerContext singleplayer) {
		dev.glintclient.features.EnchantGlint glint = (dev.glintclient.features.EnchantGlint) feature("enchant-glint");
		check(!glint.isEnabled(), "the enchant glint is off until turned on");
		String mode = context.computeOnClient(minecraft -> minecraft.gameMode.getPlayerMode().getName());
		String label = System.getenv("GLINT_TEST_LABEL") == null ? "" : "-" + System.getenv("GLINT_TEST_LABEL");

		String resourcePack = System.getenv("GLINT_TEST_RESOURCEPACK");
		if (resourcePack != null) {
			Path source = Path.of(resourcePack);
			try {
				context.runOnClient(minecraft -> {
					Files.createDirectories(minecraft.getResourcePackDirectory());
					Files.copy(source, minecraft.getResourcePackDirectory().resolve(source.getFileName()), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
					net.minecraft.server.packs.repository.PackRepository packs = minecraft.getResourcePackRepository();
					packs.reload();
					java.util.List<String> selected = new java.util.ArrayList<>(packs.getSelectedIds());
					selected.add("file/" + source.getFileName());
					packs.setSelected(selected);
					minecraft.options.resourcePacks.clear();
					minecraft.options.resourcePacks.addAll(selected);
					minecraft.reloadResourcePacks();
				});
			} catch (Exception e) {
				throw new AssertionError("couldn't put the resource pack on", e);
			}
			context.waitTicks(200);
			boolean on = context.computeOnClient(minecraft -> minecraft.getResourcePackRepository().getSelectedIds().contains("file/" + source.getFileName()));
			check(on, "the resource pack is on");
		}
		String shaderPack = System.getenv("GLINT_TEST_SHADERPACK");
		if (shaderPack != null) {
			Path source = Path.of(shaderPack);
			try {
				context.runOnClient(minecraft -> {
					Class<?> iris = Class.forName("net.irisshaders.iris.Iris");
					Path folder = (Path) iris.getMethod("getShaderpacksDirectory").invoke(null);
					Files.createDirectories(folder);
					Files.copy(source, folder.resolve(source.getFileName()), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
					Object config = iris.getMethod("getIrisConfig").invoke(null);
					config.getClass().getMethod("setShaderPackName", String.class).invoke(config, source.getFileName().toString());
					config.getClass().getMethod("setShadersEnabled", boolean.class).invoke(config, true);
					config.getClass().getMethod("save").invoke(config);
					iris.getMethod("reload").invoke(null);
				});
			} catch (Exception e) {
				throw new AssertionError("couldn't put the shader pack on", e);
			}
			context.waitTicks(100);
		}

		singleplayer.getServer().runCommand("gamemode creative @p");
		singleplayer.getServer().runCommand("clear @p");
		singleplayer.getServer().runCommand("time set noon");
		String enchanted = "[minecraft:enchantments={\"minecraft:unbreaking\":1}]";
		singleplayer.getServer().runCommand("item replace entity @p hotbar.0 with minecraft:diamond_sword" + enchanted);
		singleplayer.getServer().runCommand("item replace entity @p hotbar.1 with minecraft:diamond_pickaxe" + enchanted);
		singleplayer.getServer().runCommand("item replace entity @p hotbar.2 with minecraft:enchanted_book");
		singleplayer.getServer().runCommand("item replace entity @p hotbar.3 with minecraft:enchanted_golden_apple");
		singleplayer.getServer().runCommand("item replace entity @p hotbar.4 with minecraft:diamond_chestplate" + enchanted);
		singleplayer.getServer().runCommand("item replace entity @p hotbar.5 with minecraft:shield" + enchanted);
		singleplayer.getServer().runCommand("item replace entity @p hotbar.6 with minecraft:trident" + enchanted);
		context.runOnClient(minecraft -> {
			minecraft.player.setYRot(0f);
			minecraft.player.setXRot(10f);
			minecraft.player.getInventory().setSelectedSlot(0);
		});
		context.waitTicks(30);
		// The hand is in the lower right of the picture.
		double gameGreen = tint(context.takeScreenshot("280" + label + "-glint-the-games"), 1, 0.55, 0.45, 1.0, 1.0);
		check(restyled(glint, dev.glintclient.features.EnchantGlint.Kind.WEAPONS) == 0, "switched off, nothing is restyled");

		// On: the sword is a weapon, and its glint is Glint's.
		context.runOnClient(minecraft -> glint.enabled.set(true));
		context.waitTicks(10);
		check(restyledHolding(glint, dev.glintclient.features.EnchantGlint.Kind.WEAPONS, 0) > 0, "a held sword's glint is restyled as a weapon's");
		check(!glint.failed(), "the game's glint render types could be copied");
		context.takeScreenshot("281" + label + "-glint-default-look");

		// A color that could not be the game's: it reaches the screen.
		set(glint, "weapons-color", 0xFF00FF00);
		set(glint, "weapons-strength", 200f);
		context.waitTicks(10);
		int brightest = context.computeOnClient(minecraft -> glint.brightest(dev.glintclient.features.EnchantGlint.Kind.WEAPONS));
		check((brightest >> 8 & 0xFF) > 200 && (brightest >> 16 & 0xFF) == 0 && (brightest & 0xFF) == 0, "the weapons texture is painted green, got " + Integer.toHexString(brightest));
		double green = tint(context.takeScreenshot("282" + label + "-glint-green-sword"), 1, 0.55, 0.45, 1.0, 1.0);
		GlintClient.LOG.info("Enchant glint test{}: green in the hand {} with the game's glint, {} with a green one", label, gameGreen, green);
		check(green > gameGreen + 1.0, "a green glint puts green on the sword: " + gameGreen + " to " + green);
		int handed = context.computeOnClient(minecraft -> glint.handedToShaders());
		GlintClient.LOG.info("Enchant glint test{}: a shader pack was handed Glint's texture {} times", label, handed);
		check(handed > 0 == (shaderPack != null), "a shader pack's program is handed Glint's texture exactly when a pack is on, got " + handed);

		// No glint, and the game's own.
		set(glint, "weapons-show", 2);
		context.waitTicks(10);
		check(restyledHolding(glint, dev.glintclient.features.EnchantGlint.Kind.WEAPONS, 0) == 0, "set to none, nothing is restyled");
		double none = tint(context.takeScreenshot("283" + label + "-glint-none"), 1, 0.55, 0.45, 1.0, 1.0);
		check(none < green - 1.0, "and the green is gone: " + none);
		set(glint, "weapons-show", 1);
		context.waitTicks(10);
		check(restyledHolding(glint, dev.glintclient.features.EnchantGlint.Kind.WEAPONS, 0) == 0, "set to the game's own, it is left alone");
		context.takeScreenshot("284" + label + "-glint-games-own-while-on");
		set(glint, "weapons-show", 0);

		// Each kind is its own.
		check(restyledHolding(glint, dev.glintclient.features.EnchantGlint.Kind.TOOLS, 1) > 0, "a pickaxe is a tool");
		check(restyledHolding(glint, dev.glintclient.features.EnchantGlint.Kind.WEAPONS, 1) == 0, "and not a weapon");
		check(restyledHolding(glint, dev.glintclient.features.EnchantGlint.Kind.BOOKS, 2) > 0, "an enchanted book is a book");
		check(restyledHolding(glint, dev.glintclient.features.EnchantGlint.Kind.OTHER, 3) > 0, "an enchanted golden apple is something else");
		check(restyledHolding(glint, dev.glintclient.features.EnchantGlint.Kind.ARMOR, 4) > 0, "a held chestplate is armor");
		check(restyledHolding(glint, dev.glintclient.features.EnchantGlint.Kind.WEAPONS, 5) > 0, "a shield's model glints as a weapon");
		context.takeScreenshot("285" + label + "-glint-green-shield");
		check(restyledHolding(glint, dev.glintclient.features.EnchantGlint.Kind.WEAPONS, 6) > 0, "and a trident's");
		context.takeScreenshot("286" + label + "-glint-green-trident");
		check(!glint.failed(), "none of them broke the copying");

		// Worn armor, seen from behind, with nothing in hand.
		singleplayer.getServer().runCommand("item replace entity @p armor.chest with minecraft:diamond_chestplate" + enchanted);
		singleplayer.getServer().runCommand("item replace entity @p armor.head with minecraft:diamond_helmet" + enchanted);
		set(glint, "armor-color", 0xFFFF0000);
		set(glint, "armor-strength", 1000f);
		context.runOnClient(minecraft -> {
			minecraft.player.getInventory().setSelectedSlot(8);
			minecraft.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
		});
		context.waitTicks(12);
		// Slot 8 is empty, and the HUD is hidden for the count: the hotbar has a chestplate in it.
		check(restyledHolding(glint, dev.glintclient.features.EnchantGlint.Kind.ARMOR, 8) > 0, "worn armor glints as armor");
		// Seen large on the player in the inventory: red against the game's own and against none.
		context.runOnClient(minecraft -> minecraft.player.closeContainer());
		singleplayer.getServer().runCommand("gamemode survival @p");
		context.waitTicks(5);
		context.getInput().pressKey(InputConstants.KEY_E);
		context.waitTicks(12);
		double red = tint(context.takeScreenshot("287" + label + "-glint-red-worn-armor"), 0, 0.36, 0.19, 0.465, 0.47);
		set(glint, "armor-show", 1);
		context.waitTicks(10);
		double gameRed = tint(context.takeScreenshot("287b" + label + "-glint-games-worn-armor"), 0, 0.36, 0.19, 0.465, 0.47);
		set(glint, "armor-show", 2);
		context.waitTicks(10);
		double noRed = tint(context.takeScreenshot("288" + label + "-glint-no-armor-glint"), 0, 0.36, 0.19, 0.465, 0.47);
		GlintClient.LOG.info("Enchant glint test{}: red on worn armor {} with a red glint, {} with the game's, {} with none", label, red, gameRed, noRed);
		// The glint moves, so how much red a picture catches varies: 0.35 to 0.85 over the others, which differ by under 0.03.
		check(red > noRed + 0.2 && red > gameRed + 0.2, "a red glint puts red on the armor: " + noRed + " and " + gameRed + " to " + red);
		set(glint, "armor-show", 0);
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(4);
		singleplayer.getServer().runCommand("gamemode creative @p");
		context.waitTicks(4);

		// Every kind in its own color, in the inventory.
		set(glint, "weapons-color", 0xFFFF2020);
		set(glint, "tools-color", 0xFF20FF20);
		set(glint, "tools-strength", 200f);
		set(glint, "books-color", 0xFFFFFF20);
		set(glint, "books-strength", 200f);
		set(glint, "other-color", 0xFFFFFFFF);
		set(glint, "other-strength", 200f);
		set(glint, "armor-color", 0xFF2060FF);
		set(glint, "armor-size", 2f);
		set(glint, "tools-speed", 0f);
		context.runOnClient(minecraft -> minecraft.player.closeContainer());
		singleplayer.getServer().runCommand("gamemode survival @p");
		context.waitTicks(5);
		context.getInput().pressKey(InputConstants.KEY_E);
		context.waitTicks(12);
		context.takeScreenshot("289" + label + "-glint-inventory-each-kind");

		// Items in an inventory can go without their glint, and only there.
		check(context.computeOnClient(minecraft -> glint.plainInInventory()) == 0, "items in the inventory glint until told not to");
		set(glint, "inventory-glint", 1);
		context.waitTicks(8);
		check(context.computeOnClient(minecraft -> glint.gameInInventory()) > 0 && context.computeOnClient(minecraft -> glint.plainInInventory()) == 0,
				"The game's regular glint leaves the items in the slots to the game");
		context.takeScreenshot("289a" + label + "-glint-games-in-inventory");
		set(glint, "inventory-glint", 2);
		context.waitTicks(8);
		check(context.computeOnClient(minecraft -> glint.plainInInventory()) > 0, "No glint in inventories takes it off the items in the slots");
		context.takeScreenshot("289b" + label + "-glint-plain-inventory");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(4);
		singleplayer.getServer().runCommand("gamemode creative @p");
		context.waitTicks(4);
		int plain = context.computeOnClient(minecraft -> glint.plainInInventory());
		check(restyledHolding(glint, dev.glintclient.features.EnchantGlint.Kind.WEAPONS, 0) > 0, "the sword in hand keeps its glint");
		context.waitTicks(6);
		check(context.computeOnClient(minecraft -> glint.plainInInventory()) > plain, "and the items on the hotbar lose theirs too");
		context.takeScreenshot("289d" + label + "-glint-plain-hotbar");
		set(glint, "inventory-glint", 0);

		// Worn armor can be covered the way items are (the Classic Glint look).
		set(glint, "armor-color", 0xFFFF0000);
		set(glint, "armor-strength", 100f);
		set(glint, "armor-size", 1f);
		context.waitTicks(3);
		set(glint, "armor-pattern", 0);
		context.waitTicks(3);
		double thin = context.computeOnClient(minecraft -> glint.wornBrightness());
		set(glint, "armor-pattern", 1);
		context.waitTicks(3);
		double full = context.computeOnClient(minecraft -> glint.wornBrightness());
		check(full > thin * 1.5, "wide bands put more color on worn armor: " + thin + " to " + full);
		context.runOnClient(minecraft -> minecraft.player.closeContainer());
		singleplayer.getServer().runCommand("gamemode survival @p");
		context.waitTicks(5);
		context.getInput().pressKey(InputConstants.KEY_E);
		context.waitTicks(12);
		context.takeScreenshot("289e" + label + "-glint-worn-wide-bands");
		set(glint, "armor-strength", 400f);
		context.waitTicks(6);
		// Turned up, the color stays the one chosen: pure red has no green or blue in it at any strength.
		int strong = context.computeOnClient(minecraft -> glint.brightest(dev.glintclient.features.EnchantGlint.Kind.ARMOR));
		check((strong >> 16 & 0xFF) > 240 && (strong >> 8 & 0xFF) < 8 && (strong & 0xFF) < 8, "a strong red glint is still red: " + Integer.toHexString(strong));
		set(glint, "armor-color", 0xFF6316FF);
		context.waitTicks(6);
		int violet = context.computeOnClient(minecraft -> glint.brightest(dev.glintclient.features.EnchantGlint.Kind.ARMOR));
		// The texture holds square roots: 0x63 against 0xFF is 0.62 of the way, 159 of 255.
		check(Math.abs((violet >> 16 & 0xFF) - 159) < 6 && (violet & 0xFF) > 250, "and a strong violet keeps its red part where it was: " + Integer.toHexString(violet));
		context.takeScreenshot("289f" + label + "-glint-worn-strong-violet");
		set(glint, "armor-color", 0xFFFF0000);
		set(glint, "armor-strength", 100f);
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(4);
		singleplayer.getServer().runCommand("gamemode creative @p");
		context.waitTicks(4);

		// The pause menu has a Glint button, and the menu opened from it leaves the game paused.
		context.setScreen(() -> new net.minecraft.client.gui.screens.PauseScreen(true));
		context.waitTicks(4);
		check(context.computeOnClient(minecraft -> minecraft.isPaused()), "the pause menu pauses the game");
		context.takeScreenshot("289g" + label + "-pause-menu-glint-button");
		check(context.computeOnClient(minecraft -> dev.glintclient.ui.title.ScreenSkin.locate(minecraft.gui.screen(), "menu.returnToGame") != null
				&& dev.glintclient.ui.title.ScreenSkin.locate(minecraft.gui.screen(), "glint") != null),
				"the pause menu is Glint's: its buttons stand in for the game's, with Glint mods among them");
		context.clickScreenButton("Glint mods");
		context.waitTicks(4);
		check(screen() instanceof MenuScreen, "the pause menu's Glint button opens the menu");
		settle();
		context.takeScreenshot("289g2" + label + "-menu-over-pause-menu");
		check(context.computeOnClient(minecraft -> minecraft.isPaused()), "and the game stays paused under it");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(3);
		check(screen() instanceof net.minecraft.client.gui.screens.PauseScreen, "closing it returns to the pause menu");
		context.setScreen(() -> null);
		context.waitTicks(3);
		context.setScreen(() -> new MenuScreen(null));
		context.waitTicks(4);
		check(!context.computeOnClient(minecraft -> minecraft.isPaused()), "opened in play, the menu does not pause");

		// A card can be pinned: it is then listed under Pinned and has its own button on the pause menu.
		filterTo("all");
		settle();
		java.util.Set<String> pins = GlintClient.get().settings().pinned();
		check(at("card:fps#pin") != null && context.computeOnClient(minecraft -> pins.isEmpty()), "a card has a pin, and nothing is pinned to begin with");
		clickOn("card:fps#pin");
		context.waitTicks(2);
		check(context.computeOnClient(minecraft -> pins.contains("card:fps")), "a click on the pin pins the card");
		check(menu(m -> m.openFeatureId()) == null, "without opening it");
		clickOn("nav:pinned");
		settle();
		check(at("card:fps") != null && at("card:keystrokes") == null, "Pinned lists what is pinned and nothing else");
		context.takeScreenshot("289h" + label + "-pinned-section");
		context.setScreen(() -> new net.minecraft.client.gui.screens.PauseScreen(true));
		context.waitTicks(4);
		context.takeScreenshot("289i" + label + "-pause-menu-quick-access");
		context.clickScreenButton(feature("fps").name);
		context.waitTicks(4);
		check(screen() instanceof MenuScreen && "fps".equals(menu(m -> m.openFeatureId())), "the pause menu's button for a pinned feature opens its settings");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(3);
		context.setScreen(() -> new MenuScreen(null));
		context.waitTicks(4);
		clickOn("nav:pinned");
		settle();
		clickOn("card:fps#pin");
		context.waitTicks(3);
		check(context.computeOnClient(minecraft -> pins.isEmpty()) && at("card:fps") == null, "a second click unpins it, and it leaves the list");
		filterTo("all");
		settle();
		context.setScreen(() -> null);
		context.waitTicks(3);

		// Held still (the tools are, from above), where the pattern stops can be chosen, with a look at it.
		context.setScreen(() -> new MenuScreen(null, glint));
		settle();
		check(at("row:weapons-across") == null && at("row:weapons-preview") == null, "a moving glint has no place to hold");
		check(at("row:tools-across") != null && at("row:tools-down") != null, "a still one has");
		context.runOnClient(minecraft -> ((MenuScreen) minecraft.gui.screen()).reveal("row:tools-preview"));
		context.waitTicks(4);
		int previews = MenuScreen.previewsDrawn();
		set(glint, "tools-across", 35f);
		set(glint, "tools-down", 60f);
		context.waitTicks(6);
		check(MenuScreen.previewsDrawn() > previews, "with a preview of the item");
		context.takeScreenshot("289c" + label + "-glint-held-still-preview");

		// A section folds away at a click on its name, and comes back at another.
		check(at("group:Tools#arrow") != null, "a section's name has an arrow");
		clickOn("group:Tools");
		context.waitTicks(3);
		check(at("row:tools-show") == null && at("row:tools-preview") == null, "a click on a section's name folds it away");
		check(at("row:armor-show") != null && at("row:weapons-show") != null, "and only that section");
		check(context.computeOnClient(minecraft -> GlintClient.get().settings().folded().contains("enchant-glint/Tools")), "which is remembered");
		context.runOnClient(minecraft -> ((MenuScreen) minecraft.gui.screen()).reveal("group:Tools"));
		context.waitTicks(3);
		context.takeScreenshot("289d" + label + "-section-folded");
		clickOn("group:Tools");
		context.waitTicks(3);
		check(at("row:tools-show") != null, "another click opens it again");
		check(context.computeOnClient(minecraft -> GlintClient.get().settings().folded().isEmpty()), "and nothing is left folded");
		context.setScreen(() -> null);
		context.waitTicks(3);

		// Rainbow repaints as it turns; the texture's own colors keep the game's purple.
		set(glint, "weapons-tint", 1);
		context.runOnClient(minecraft -> minecraft.player.getInventory().setSelectedSlot(0));
		context.waitTicks(10);
		int one = context.computeOnClient(minecraft -> glint.brightest(dev.glintclient.features.EnchantGlint.Kind.WEAPONS));
		context.waitTicks(30);
		int two = context.computeOnClient(minecraft -> glint.brightest(dev.glintclient.features.EnchantGlint.Kind.WEAPONS));
		check(one != two, "a rainbow changes color as time passes: " + Integer.toHexString(one) + " then " + Integer.toHexString(two));
		context.takeScreenshot("290" + label + "-glint-rainbow-sword");
		set(glint, "weapons-tint", 2);
		set(glint, "weapons-strength", 100f);
		context.waitTicks(10);
		int own = context.computeOnClient(minecraft -> glint.brightest(dev.glintclient.features.EnchantGlint.Kind.WEAPONS));
		check((own & 0xFF) > (own >> 8 & 0xFF), "the texture's own colors are the game's purple, more blue than green: " + Integer.toHexString(own));
		set(glint, "pack-texture", true);
		context.waitTicks(10);
		check(context.computeOnClient(minecraft -> glint.brightest(dev.glintclient.features.EnchantGlint.Kind.WEAPONS)) != 0 && !glint.failed(),
				"the resource pack's texture can be the pattern");
		context.takeScreenshot("291" + label + "-glint-pack-texture");

		context.runOnClient(minecraft -> {
			for (dev.glintclient.config.Setting<?> setting : glint.settings()) {
				setting.reset();
			}
			glint.enabled.set(false);
			minecraft.player.getInventory().setSelectedSlot(0);
		});
		singleplayer.getServer().runCommand("clear @p");
		singleplayer.getServer().runCommand("gamemode " + mode + " @p");
		context.waitTicks(10);
	}

	/** Click something in the notes overlay by its key. */
	private void clickNotes(String key) {
		context.waitTick();
		int[] rect = context.computeOnClient(minecraft -> ((dev.glintclient.ui.NotesScreen) minecraft.gui.screen()).locate(key));
		check(rect != null, key + " should be in the notes overlay");
		click(rect[0] + rect[2] / 2, rect[1] + rect[3] / 2);
		context.waitTick();
	}

	/** Type as a keyboard does: the first letter as a key with its character, the rest as characters. */
	private void typeLikeAKeyboard(int firstKey, String text) {
		context.getInput().holdKey(firstKey);
		context.getInput().typeChars(text.substring(0, 1));
		context.getInput().releaseKey(firstKey);
		context.getInput().typeChars(text.substring(1));
		context.waitTick();
	}

	/**
	 * Notes and the calculator: the key, the game going on behind, a note with a checklist
	 * typed in, pinned on the HUD and kept in its file, a note for this world only, the
	 * calculator and the item count converter. Everything is put back after.
	 */
	private void notesAndCalculator(TestSingleplayerContext singleplayer) {
		dev.glintclient.features.Notes notes = (dev.glintclient.features.Notes) feature("notes");
		dev.glintclient.notes.NoteBook book = notes.book();
		check(!notes.isEnabled(), "notes are off until turned on");
		context.runOnClient(minecraft -> {
			minecraft.player.closeContainer();
			for (dev.glintclient.notes.NoteBook.Note note : new java.util.ArrayList<>(book.notes())) {
				book.remove(note);
			}
			((dev.glintclient.config.KeySetting) notes.find("key")).set("key.keyboard.j");
		});
		context.waitTicks(2);
		context.getInput().pressKey(InputConstants.KEY_J);
		context.waitTicks(3);
		check(screen() == null, "with the card off the key does nothing");
		context.runOnClient(minecraft -> notes.enabled.set(true));
		context.waitTicks(2);
		context.getInput().pressKey(InputConstants.KEY_J);
		context.waitTicks(4);
		check(screen() instanceof dev.glintclient.ui.NotesScreen, "the key opens the overlay");
		long time = context.computeOnClient(minecraft -> minecraft.level.getGameTime());
		context.waitTicks(10);
		check(!context.computeOnClient(minecraft -> minecraft.isPaused()) && context.computeOnClient(minecraft -> minecraft.level.getGameTime()) > time,
				"and the game goes on behind it");
		context.takeScreenshot("300-notes-empty");

		// A note with a checklist, typed in.
		clickNotes("new");
		check(book.notes().size() == 1 && "Note 1".equals(book.notes().get(0).name), "New note makes one with a name");
		typeLikeAKeyboard(InputConstants.KEY_B, "Build");
		dev.glintclient.notes.NoteBook.Note note = book.notes().get(0);
		check("Build".equals(note.name), "typing right after names it, got " + note.name);
		clickNotes("text:line:0");
		typeLikeAKeyboard(InputConstants.KEY_M, "Materials");
		check("Materials".equals(note.lines.get(0).text), "the first line takes text, got " + note.lines.get(0).text);
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(2);
		int caret = context.computeOnClient(minecraft -> ((dev.glintclient.ui.NotesScreen) minecraft.gui.screen()).caretLine());
		check(note.lines.size() == 2 && caret == 1, "Enter starts the next line and moves to it, got " + note.lines.size() + " lines, caret in " + caret);
		typeLikeAKeyboard(InputConstants.KEY_O, "Oak logs");
		clickNotes("box:1");
		check(note.lines.get(1).box && !note.lines.get(1).checked, "a click on a line's dash makes it a checklist item");
		clickNotes("text:line:1");
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(2);
		check(note.lines.size() == 3 && note.lines.get(2).box, "the line after a checklist item is one too");
		typeLikeAKeyboard(InputConstants.KEY_G, "Glass");
		clickNotes("box:1");
		check(note.lines.get(1).checked && "1/2".equals(note.progress()), "a click on a box ticks it, got " + note.progress());
		clickNotes("text:line:2");
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(2);
		check(note.lines.size() == 4, "another line");
		context.getInput().pressKey(InputConstants.KEY_BACKSPACE);
		context.waitTicks(2);
		caret = context.computeOnClient(minecraft -> ((dev.glintclient.ui.NotesScreen) minecraft.gui.screen()).caretLine());
		check(note.lines.size() == 3 && caret == 2, "Backspace in an empty line takes it away and goes back up, got " + note.lines.size() + " lines, caret in " + caret);
		context.getInput().pressKey(InputConstants.KEY_UP);
		context.waitTicks(2);
		check(context.computeOnClient(minecraft -> ((dev.glintclient.ui.NotesScreen) minecraft.gui.screen()).caretLine()) == 1, "the arrows move between lines");
		clickNotes("add-line");
		check(note.lines.size() == 4 && !note.lines.get(2).box && "Glass".equals(note.lines.get(3).text), "+ Line puts a plain line after the one the caret is in");
		clickNotes("remove:2");
		check(note.lines.size() == 3 && "Glass".equals(note.lines.get(2).text), "the x takes a line out");

		// Pinned: on the HUD once the overlay is closed, and in the file.
		clickNotes("pin");
		check(note.pinned, "Pin pins it");
		context.takeScreenshot("301-notes-checklist");
		int saved = notes.saves();
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(4);
		check(screen() == null, "Escape closes the overlay");
		check(notes.saves() == saved + 1, "closing writes the notes to their file");
		String file = context.computeOnClient(minecraft -> {
			try {
				return Files.readString(net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("glintclient-notes.json"));
			} catch (java.io.IOException e) {
				return "unreadable: " + e;
			}
		});
		check(file.contains("\"Build\"") && file.contains("\"Oak logs\"") && file.contains("\"checked\": true"), "the file has the note, got " + file);
		String pinned = context.computeOnClient(minecraft -> notes.pinned());
		check("Build  1/2\nMaterials\n[x] Oak logs\n[ ] Glass".equals(pinned), "the pinned note is on the HUD, got " + pinned);
		context.takeScreenshot("302-notes-pinned");
		set(notes, "hide-checked", true);
		context.waitTicks(2);
		pinned = context.computeOnClient(minecraft -> notes.pinned());
		check("Build  1/2\nMaterials\n[ ] Glass".equals(pinned), "ticked items can be left out, got " + pinned);
		set(notes, "hide-checked", false);

		// For this world only.
		context.getInput().pressKey(InputConstants.KEY_J);
		context.waitTicks(4);
		String world = context.computeOnClient(minecraft -> dev.glintclient.features.Notes.world(minecraft));
		clickNotes("scope");
		check(world != null && world.equals(note.world), "the note can be made this world's, got " + note.world);
		check(book.visible("another world").isEmpty() && book.visible(world).size() == 1, "and is then not shown in another");
		clickNotes("scope");
		check(note.global(), "and back to everywhere");

		// The calculator.
		clickNotes("tab:1");
		context.getInput().typeChars("64*27 + 12");
		context.waitTicks(2);
		String came = context.computeOnClient(minecraft -> ((dev.glintclient.ui.NotesScreen) minecraft.gui.screen()).calculated());
		check("1740".equals(came), "64*27 + 12 is 1740, got " + came);
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(2);
		check(notes.history.size() == 1 && "64*27 + 12 = 1740".equals(notes.history.get(0)), "Enter keeps it in the list, got " + notes.history);
		context.runOnClient(minecraft -> minecraft.keyboardHandler.setClipboard("nothing"));
		clickNotes("copy");
		check("1740".equals(clipboard()), "Copy copies what it came to, got " + clipboard());
		context.getInput().typeChars("/0");
		context.waitTicks(2);
		came = context.computeOnClient(minecraft -> ((dev.glintclient.ui.NotesScreen) minecraft.gui.screen()).calculated());
		check("Can't divide by zero".equals(came), "a mistake is named, got " + came);
		context.takeScreenshot("303-notes-calculator");
		clickNotes("history:0");
		came = context.computeOnClient(minecraft -> ((dev.glintclient.ui.NotesScreen) minecraft.gui.screen()).calculated());
		check("1740".equals(came), "a click on a kept calculation brings it back, got " + came);

		// The converter.
		clickNotes("tab:2");
		context.getInput().typeChars("5000");
		context.waitTicks(2);
		clickNotes("convert:1");
		check("5000 = 2 shulker boxes + 24 stacks + 8".equals(clipboard()), "5000 items in shulker boxes, got " + clipboard());
		clickNotes("convert:2");
		check("5000 = 1 double chest + 24 stacks + 8".equals(clipboard()), "and in double chests, got " + clipboard());
		context.takeScreenshot("304-notes-converter");
		clickNotes("size:16");
		clickNotes("convert:0");
		check("5000 = 312 stacks + 8".equals(clipboard()), "in stacks of 16, got " + clipboard());
		clickNotes("size:1");
		clickNotes("convert:1");
		check("5000 = 185 shulker boxes + 5".equals(clipboard()), "and of things that don't stack, got " + clipboard());

		// Closed and opened again, it is where it was left.
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(4);
		context.getInput().pressKey(InputConstants.KEY_J);
		context.waitTicks(4);
		check(notes.tab == 2 && "5000".equals(notes.converting), "the overlay opens where it was left");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(4);

		context.runOnClient(minecraft -> {
			for (dev.glintclient.notes.NoteBook.Note each : new java.util.ArrayList<>(book.notes())) {
				book.remove(each);
			}
			notes.history.clear();
			notes.calculation = "";
			notes.converting = "";
			notes.tab = 0;
			notes.stackSize = 64;
			for (dev.glintclient.config.Setting<?> setting : notes.settings()) {
				setting.reset();
			}
			notes.enabled.set(false);
			notes.save();
		});
		context.waitTicks(4);
	}

	/** Put text in the text box that has the caret, in place of what is there. */
	private void retype(String text) {
		// The test's keys carry no Ctrl, so the box is emptied from its end instead of with select-all.
		context.getInput().pressKey(InputConstants.KEY_END);
		for (int i = 0; i < 24; i++) {
			context.getInput().pressKey(InputConstants.KEY_BACKSPACE);
		}
		context.getInput().typeChars(text);
		context.waitTicks(2);
	}

	private dev.glintclient.ui.NotesScreen notesScreen() {
		return (dev.glintclient.ui.NotesScreen) screen();
	}

	/**
	 * Materials lists (adding by name, what is carried and what is missing, pinned on the
	 * HUD and following the inventory), Litematica lists brought in three ways, and the
	 * crafting breakdown in this world and as on a server. Everything is put back after.
	 */
	private void materialsAndCrafting(TestSingleplayerContext singleplayer) {
		dev.glintclient.features.Notes notes = (dev.glintclient.features.Notes) feature("notes");
		dev.glintclient.notes.MaterialBook book = notes.materials();
		String mode = context.computeOnClient(minecraft -> minecraft.gameMode.getPlayerMode().getName());
		singleplayer.getServer().runCommand("gamemode creative @p");
		singleplayer.getServer().runCommand("clear @p");
		context.runOnClient(minecraft -> {
			minecraft.player.closeContainer();
			for (dev.glintclient.notes.MaterialBook.Materials list : new java.util.ArrayList<>(book.lists())) {
				book.remove(list);
			}
			notes.enabled.set(true);
			notes.tab = 0;
			((dev.glintclient.config.KeySetting) notes.find("key")).set("key.keyboard.j");
		});
		context.waitTicks(4);
		context.getInput().pressKey(InputConstants.KEY_J);
		context.waitTicks(4);
		check(screen() instanceof dev.glintclient.ui.NotesScreen, "the key opens the overlay");
		clickNotes("tab:3");

		// A list, and an item added by typing its name.
		clickNotes("new-list");
		check(book.lists().size() == 1 && "List 1".equals(book.lists().get(0).name), "New list makes one with a name");
		typeLikeAKeyboard(InputConstants.KEY_W, "Wall");
		dev.glintclient.notes.MaterialBook.Materials wall = book.lists().get(0);
		check("Wall".equals(wall.name), "typing right after names it, got " + wall.name);
		clickNotes("text:add-amount");
		context.getInput().typeChars("2s");
		clickNotes("text:add");
		// More matches than fit: the wheel goes down the list, which stays up.
		typeLikeAKeyboard(InputConstants.KEY_L, "log");
		context.waitTicks(2);
		int logs = context.computeOnClient(minecraft -> notesScreen().matchCount());
		check(logs > 5, "log matches more items than the list shows at once, got " + logs);
		String topLog = context.computeOnClient(minecraft -> notesScreen().matchAt(0));
		context.getInput().scroll(-1);
		context.getInput().scroll(-1);
		context.waitTicks(2);
		check(context.computeOnClient(minecraft -> notesScreen().locate("match:0")) != null, "scrolling keeps the list of matches up");
		String scrolledLog = context.computeOnClient(minecraft -> notesScreen().matchAt(0));
		check(scrolledLog != null && !scrolledLog.equals(topLog), "and moves down it: " + topLog + " then " + scrolledLog);
		context.takeScreenshot("310b-materials-matches-scrolled");
		context.getInput().scroll(-500);
		context.waitTicks(2);
		check(context.computeOnClient(minecraft -> notesScreen().locate("match:4")) != null, "the end of the list is still a full list");
		for (int i = 0; i < 3; i++) {
			context.getInput().pressKey(InputConstants.KEY_BACKSPACE);
		}
		context.waitTicks(2);
		check(context.computeOnClient(minecraft -> notesScreen().matchCount()) == 0, "an empty box offers nothing");
		typeLikeAKeyboard(InputConstants.KEY_O, "oak log");
		context.waitTicks(2);
		check(context.computeOnClient(minecraft -> notesScreen().locate("match:0")) != null, "a typed name offers the items it matches");
		context.takeScreenshot("310-materials-matches");
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(2);
		check(wall.entries.size() == 1 && "minecraft:oak_log".equals(wall.entries.get(0).item) && wall.entries.get(0).needed == 128,
				"Enter adds the first match, 2s of it being 128, got " + (wall.entries.isEmpty() ? "nothing" : wall.entries.get(0).item + " x" + wall.entries.get(0).needed));
		typeLikeAKeyboard(InputConstants.KEY_G, "glass pane");
		clickNotes("match:0");
		check(wall.entries.size() == 2 && "minecraft:glass_pane".equals(wall.entries.get(1).item) && wall.entries.get(1).needed == 1,
				"a click on a match adds it too, one of it with the amount box empty again");
		clickNotes("text:needed:1");
		retype("40");
		check(wall.entries.get(1).needed == 40, "how many are needed can be typed over, got " + wall.entries.get(1).needed);

		// What is carried, and what is missing; pinned, it follows the inventory.
		clickNotes("list-pin");
		check(wall.pinned, "Pin pins the list");
		String pinned = context.computeOnClient(minecraft -> notes.pinned());
		check("Wall  0/2\n[ ] 128  Oak Log\n[ ] 40  Glass Pane".equals(pinned), "pinned with nothing carried, all of it is to get, got " + pinned);
		singleplayer.getServer().runCommand("give @p minecraft:oak_log 100");
		context.waitTicks(10);
		pinned = context.computeOnClient(minecraft -> notes.pinned());
		check("Wall  0/2\n[ ] 28  Oak Log\n[ ] 40  Glass Pane".equals(pinned), "a hundred logs picked up leave 28 to get, got " + pinned);
		context.takeScreenshot("311-materials-list");
		singleplayer.getServer().runCommand("give @p minecraft:oak_log 28");
		singleplayer.getServer().runCommand("give @p minecraft:glass_pane 10");
		context.waitTicks(10);
		pinned = context.computeOnClient(minecraft -> notes.pinned());
		check("Wall  1/2\n[x] Oak Log\n[ ] 30  Glass Pane".equals(pinned), "enough of one ticks it off, got " + pinned);
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(4);
		context.takeScreenshot("312-materials-pinned");
		singleplayer.getServer().runCommand("clear @p minecraft:oak_log 60");
		context.waitTicks(10);
		pinned = context.computeOnClient(minecraft -> notes.pinned());
		check("Wall  0/2\n[ ] 60  Oak Log\n[ ] 30  Glass Pane".equals(pinned), "and using some up brings it back, with the overlay closed, got " + pinned);
		set(notes, "hide-checked", true);
		singleplayer.getServer().runCommand("give @p minecraft:oak_log 60");
		context.waitTicks(10);
		pinned = context.computeOnClient(minecraft -> notes.pinned());
		check("Wall  1/2\n[ ] 30  Glass Pane".equals(pinned), "done materials can be left out, got " + pinned);
		set(notes, "hide-checked", false);
		String file = context.computeOnClient(minecraft -> {
			try {
				return Files.readString(net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("glintclient-notes.json"));
			} catch (java.io.IOException e) {
				return "unreadable: " + e;
			}
		});
		check(file.contains("\"materials\"") && file.contains("\"minecraft:glass_pane\"") && file.contains("\"needed\": 40"), "the list is in the notes file, got " + file);

		// A Litematica list, pasted: names become items, and a name no item has is kept and said.
		String table = String.join("\n",
				"+----------------------+-------+---------+-----------+",
				"| Material List for schematic 'House'              |",
				"+----------------------+-------+---------+-----------+",
				"| Item                 | Total | Missing | Available |",
				"+----------------------+-------+---------+-----------+",
				"| Oak Planks           |  1204 |    1204 |         0 |",
				"| Stone Brick Stairs   |    86 |      40 |        46 |",
				"| Mystery Thing        |     7 |       7 |         0 |",
				"+----------------------+-------+---------+-----------+");
		context.runOnClient(minecraft -> minecraft.keyboardHandler.setClipboard(table));
		context.getInput().pressKey(InputConstants.KEY_J);
		context.waitTicks(4);
		clickNotes("paste");
		context.waitTicks(2);
		check(book.lists().size() == 2, "a pasted list becomes a list of its own, since the open one has things on it");
		dev.glintclient.notes.MaterialBook.Materials pasted = book.lists().get(1);
		check(pasted.entries.size() == 3 && "minecraft:oak_planks".equals(pasted.entries.get(0).item) && pasted.entries.get(0).needed == 1204
						&& "minecraft:stone_brick_stairs".equals(pasted.entries.get(1).item) && pasted.entries.get(1).needed == 86
						&& !pasted.entries.get(2).known() && "Mystery Thing".equals(pasted.entries.get(2).label),
				"names become items with the total needed, and one that is no item is kept by name");
		String message = context.computeOnClient(minecraft -> notesScreen().message());
		check("Added 3 items. 1 not recognized, kept by name: Mystery Thing".equals(message), "and that is said, got " + message);
		context.takeScreenshot("313-materials-litematica");
		context.runOnClient(minecraft -> minecraft.keyboardHandler.setClipboard("just some chat"));
		clickNotes("paste");
		check(book.lists().size() == 2 && "That isn't a Litematica material list.".equals(context.computeOnClient(minecraft -> notesScreen().message())),
				"something that isn't a list adds nothing and says so");

		// From Litematica's folder, and dropped on the window.
		Path exported = context.computeOnClient(minecraft -> {
			try {
				Path folder = net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("litematica");
				Files.createDirectories(folder);
				Path csv = folder.resolve("material_list_2026-11-14_12.00.00.csv");
				Files.writeString(csv, "\"Item\",\"Total\",\"Missing\",\"Available\"\n\"Cobblestone\",640,640,0\n\"Torch\",12,12,0\n");
				Files.writeString(folder.resolve("something_else.txt"), "not a list");
				return csv;
			} catch (java.io.IOException e) {
				throw new AssertionError(e);
			}
		});
		clickNotes("files");
		context.waitTicks(2);
		check(context.computeOnClient(minecraft -> notesScreen().locate("file:0")) != null && context.computeOnClient(minecraft -> notesScreen().locate("file:1")) == null,
				"the Litematica button lists the material lists in its folder, and only those");
		context.takeScreenshot("314-materials-files");
		clickNotes("file:0");
		context.waitTicks(2);
		check(book.lists().size() == 3 && "material_list_2026-11-14_12.00.00".equals(book.lists().get(2).name)
						&& book.lists().get(2).entries.size() == 2 && book.lists().get(2).find("minecraft:cobblestone").needed == 640,
				"a file from the folder becomes a list named after it");
		context.runOnClient(minecraft -> notesScreen().onFilesDrop(java.util.List.of(exported)));
		context.waitTicks(2);
		check(book.lists().size() == 4 && book.lists().get(3).find("minecraft:torch").needed == 12, "and so does a file dropped on the window");
		clickNotes("list-delete");
		clickNotes("list-delete");
		check(book.lists().size() == 2, "the x deletes a list");

		// Crafting: ten chests in this world's recipes.
		clickNotes("tab:4");
		String note = context.computeOnClient(minecraft -> notesScreen().recipesNote());
		check(note.startsWith("Using this world's ") && note.endsWith(" crafting recipes."), "in singleplayer the world's recipes are used, got " + note);
		context.getInput().typeChars("chest");
		context.waitTicks(2);
		context.takeScreenshot("315-crafting-matches");
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(2);
		check("minecraft:chest".equals(notes.craftItem), "Enter picks the first match, got " + notes.craftItem);
		retype("10");
		String crafted = context.computeOnClient(minecraft -> notesScreen().crafted());
		check(crafted.matches("minecraft:[a-z_]*(log|stem)=20"), "ten chests are eighty planks are twenty logs, got " + crafted);
		context.takeScreenshot("316-crafting-chests");
		clickNotes("to-materials");
		context.waitTicks(2);
		check(notes.tab == 3 && book.lists().get(notes.selectedList).entries.stream().anyMatch(entry -> entry.needed == 20 && entry.item.matches("minecraft:[a-z_]*(log|stem)")),
				"Add to materials puts them on the open list and shows it");

		// An item that is the unit of what it packs into, and one with a longer way down.
		clickNotes("tab:4");
		clickNotes("text:craft");
		retype("iron ingot");
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(2);
		check("minecraft:iron_ingot".equals(notes.craftItem) && "raw".equals(context.computeOnClient(minecraft -> notesScreen().crafted())),
				"an iron ingot is raw, though blocks and nuggets craft into it, got " + notes.craftItem + ": " + context.computeOnClient(minecraft -> notesScreen().crafted()));
		clickNotes("text:craft");
		retype("iron block");
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(2);
		crafted = context.computeOnClient(minecraft -> notesScreen().crafted());
		check("minecraft:iron_block".equals(notes.craftItem) && "minecraft:iron_ingot=90".equals(crafted), "ten iron blocks are ninety ingots, got " + crafted);
		clickNotes("text:craft");
		retype("hopper");
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(2);
		crafted = context.computeOnClient(minecraft -> notesScreen().crafted());
		check(crafted.startsWith("minecraft:iron_ingot=50\n") && crafted.matches("(?s).*minecraft:[a-z_]*(log|stem)=20"), "ten hoppers are fifty ingots and twenty logs, got " + crafted);
		context.takeScreenshot("317-crafting-hoppers");

		// As on a server: only what the recipe book has, and that is said.
		context.runOnClient(minecraft -> dev.glintclient.features.NoteItems.pretendServer = true);
		clickNotes("text:craft");
		retype("netherite boots");
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(2);
		note = context.computeOnClient(minecraft -> notesScreen().recipesNote());
		check(note.startsWith("On a server only the recipes your recipe book has unlocked are known") || note.startsWith("This server has sent no recipes"),
				"on a server the recipe book is all there is, and that is said, got " + note);
		crafted = context.computeOnClient(minecraft -> notesScreen().crafted());
		check("raw".equals(crafted), "an item with no recipe known there is listed as it is, not guessed at, got " + crafted);
		context.takeScreenshot("318-crafting-on-a-server");
		context.runOnClient(minecraft -> dev.glintclient.features.NoteItems.pretendServer = false);
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(4);

		context.runOnClient(minecraft -> {
			for (dev.glintclient.notes.MaterialBook.Materials list : new java.util.ArrayList<>(book.lists())) {
				book.remove(list);
			}
			notes.tab = 0;
			notes.selectedList = 0;
			notes.craftItem = "";
			notes.craftAmount = "1";
			for (dev.glintclient.config.Setting<?> setting : notes.settings()) {
				setting.reset();
			}
			notes.enabled.set(false);
			notes.save();
			try {
				Files.deleteIfExists(exported);
				Files.deleteIfExists(exported.resolveSibling("something_else.txt"));
			} catch (java.io.IOException e) {
				throw new AssertionError(e);
			}
		});
		singleplayer.getServer().runCommand("clear @p");
		singleplayer.getServer().runCommand("gamemode " + mode + " @p");
		context.waitTicks(6);
	}

	/**
	 * The tab list: the game's own while the card is off, then toggle mode, the closing
	 * animation, ping as a number, the header and heads left out, the colors. A list
	 * objective makes the game show the list to a lone player. Everything is put back after.
	 */
	/** The outline of the block looked at: Glint draws it in place of the game's while the card is on. */
	private void blockOutline(TestSingleplayerContext singleplayer) {
		Feature outline = feature("block-outline");
		singleplayer.getServer().runCommand("gamemode creative @p");
		singleplayer.getServer().runCommand("time set noon");
		singleplayer.getServer().runCommand("tp @p 800.5 100 -160.5 180 10");
		context.waitTicks(10);
		singleplayer.getServer().runCommand("setblock 800 99 -161 minecraft:glass");
		// Two blocks ahead at eye height: a stair, whose outline isn't a plain cube.
		singleplayer.getServer().runCommand("setblock 800 101 -163 minecraft:oak_stairs");
		singleplayer.getServer().runCommand("tp @p 800.5 100 -160.5 180 10");
		context.waitTicks(30);
		check(context.computeOnClient(minecraft -> minecraft.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit
				&& hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK), "the player is looking at a block");

		check(!outline.isEnabled(), "Block outline is off by default");
		int before = dev.glintclient.features.BlockOutline.drawn();
		context.waitTicks(10);
		check(dev.glintclient.features.BlockOutline.drawn() == before, "and leaves the game's outline alone while off");
		context.takeScreenshot("260-block-outline-game");

		context.runOnClient(minecraft -> outline.enabled.set(true));
		set(outline, "color", 0xFF00FF40);
		set(outline, "fill-color", 0x6000FF40);
		set(outline, "thickness", 6f);
		context.waitTicks(10);
		check(dev.glintclient.features.BlockOutline.drawn() > before, "switched on, Glint draws the outline");
		context.takeScreenshot("261-block-outline-green-filled");

		set(outline, "fill", false);
		set(outline, "rainbow", true);
		context.waitTicks(10);
		context.takeScreenshot("262-block-outline-rainbow-lines");

		// Looking at nothing, there is nothing to outline.
		singleplayer.getServer().runCommand("tp @p 800.5 100 -160.5 180 -80");
		context.waitTicks(20);
		int away = dev.glintclient.features.BlockOutline.drawn();
		context.waitTicks(10);
		check(dev.glintclient.features.BlockOutline.drawn() == away, "nothing is drawn while looking at the sky");

		context.runOnClient(minecraft -> {
			for (dev.glintclient.config.Setting<?> setting : outline.settings()) {
				setting.reset();
			}
			outline.enabled.set(false);
		});
		singleplayer.getServer().runCommand("setblock 800 101 -163 minecraft:air");
		// Looking ahead again, as the scenarios after this one expect (the cape benchmark counts capes in view).
		singleplayer.getServer().runCommand("tp @p 800.5 100 -160.5 180 10");
		context.waitTicks(10);
	}

	private void tabList(TestSingleplayerContext singleplayer) {
		dev.glintclient.features.TabList tabList = (dev.glintclient.features.TabList) feature("tab-list");
		check(!tabList.isEnabled(), "the tab list card is off until turned on");
		singleplayer.getServer().runCommand("scoreboard objectives add glinttab dummy");
		singleplayer.getServer().runCommand("scoreboard objectives setdisplay list glinttab");
		singleplayer.getServer().runCommand("scoreboard players set @p glinttab 7");
		context.runOnClient(minecraft -> {
			minecraft.gui.hud.getTabList().setHeader(net.minecraft.network.chat.Component.literal("A server's header"));
			minecraft.gui.hud.getTabList().setFooter(net.minecraft.network.chat.Component.literal("and its footer"));
			try {
				java.lang.reflect.Method latency = net.minecraft.client.multiplayer.PlayerInfo.class.getDeclaredMethod("setLatency", int.class);
				latency.setAccessible(true);
				latency.invoke(minecraft.getConnection().getPlayerInfo(minecraft.player.getUUID()), 87);
			} catch (ReflectiveOperationException e) {
				throw new AssertionError(e);
			}
		});
		context.waitTicks(5);

		// Off: the game's list, only while the key is down.
		context.getInput().holdKey(InputConstants.KEY_TAB);
		context.waitTicks(5);
		context.takeScreenshot("240-tab-list-the-games");
		check(tabList.numbersDrawn() == 0 && tabList.progress() == 0f, "with the card off nothing of Glint's is drawn");
		context.getInput().releaseKey(InputConstants.KEY_TAB);
		context.waitTicks(3);

		// Hold, with the animation.
		context.runOnClient(minecraft -> tabList.enabled.set(true));
		set(tabList, "duration", 500f);
		context.getInput().holdKey(InputConstants.KEY_TAB);
		context.waitTicks(4);
		float opening = tabList.progress();
		check(opening > 0f && opening < 1f, "a fifth of a second in the list is still opening, got " + opening);
		context.takeScreenshot("241-tab-list-opening");
		context.waitTicks(15);
		check(tabList.progress() == 1f, "and then it is open, got " + tabList.progress());
		context.takeScreenshot("242-tab-list-default-look");
		context.getInput().releaseKey(InputConstants.KEY_TAB);
		context.waitTicks(4);
		float closing = tabList.progress();
		check(closing > 0f && closing < 1f, "letting go closes it over the same time, got " + closing);
		context.waitTicks(15);
		check(tabList.progress() == 0f, "until it is gone, got " + tabList.progress());
		set(tabList, "duration", 150f);

		// Toggle.
		set(tabList, "mode", 1);
		context.getInput().pressKey(InputConstants.KEY_TAB);
		context.waitTicks(10);
		check(tabList.toggledOn() && tabList.progress() == 1f, "in toggle mode one press leaves the list on");
		// The game refreshes its own ping every thirty seconds, which would put the pretend one back to nothing.
		context.runOnClient(minecraft -> {
			try {
				java.lang.reflect.Method latency = net.minecraft.client.multiplayer.PlayerInfo.class.getDeclaredMethod("setLatency", int.class);
				latency.setAccessible(true);
				latency.invoke(minecraft.getConnection().getPlayerInfo(minecraft.player.getUUID()), 87);
			} catch (ReflectiveOperationException e) {
				throw new AssertionError(e);
			}
		});
		context.waitTicks(2);
		int before = tabList.numbersDrawn();

		// Ping as a number, yourself the only player.
		set(tabList, "ping", 1);
		context.waitTicks(5);
		check(tabList.numbersDrawn() > before, "ping is drawn as a number");
		context.takeScreenshot("243-tab-list-ping-number");

		// The look.
		set(tabList, "header", false);
		set(tabList, "heads", false);
		set(tabList, "shadow", false);
		set(tabList, "body-background", 0xC0102040);
		set(tabList, "row-background", 0x6040A0FF);
		set(tabList, "footer-background", 0xC0402010);
		set(tabList, "ping-color-1", 0xFFFF40FF);
		context.waitTicks(5);
		context.takeScreenshot("244-tab-list-restyled");

		set(tabList, "ping", 2);
		set(tabList, "footer", false);
		context.waitTicks(5);
		before = tabList.numbersDrawn();
		context.waitTicks(5);
		check(tabList.numbersDrawn() == before, "with ping set to nothing no number is drawn");
		context.takeScreenshot("245-tab-list-no-ping");

		// A placeholder ping is left out when asked.
		set(tabList, "ping", 1);
		set(tabList, "hide-placeholders", true);
		context.runOnClient(minecraft -> {
			try {
				java.lang.reflect.Method latency = net.minecraft.client.multiplayer.PlayerInfo.class.getDeclaredMethod("setLatency", int.class);
				latency.setAccessible(true);
				latency.invoke(minecraft.getConnection().getPlayerInfo(minecraft.player.getUUID()), 1);
			} catch (ReflectiveOperationException e) {
				throw new AssertionError(e);
			}
		});
		context.waitTicks(5);
		before = tabList.numbersDrawn();
		context.waitTicks(5);
		check(tabList.numbersDrawn() == before, "a ping of 1 is a placeholder and is left out");

		context.getInput().pressKey(InputConstants.KEY_TAB);
		context.waitTicks(10);
		check(!tabList.toggledOn() && tabList.progress() == 0f, "a second press switches the list off");

		context.runOnClient(minecraft -> {
			tabList.settings().forEach(dev.glintclient.config.Setting::reset);
			tabList.enabled.set(false);
			minecraft.gui.hud.getTabList().reset();
		});
		singleplayer.getServer().runCommand("scoreboard objectives remove glinttab");
		context.waitTicks(3);
	}

	/**
	 * The sound controller: its list in the menu (headings, search, a volume bar, mute,
	 * play, presets), what it multiplies a sound by, and whether the audio system takes
	 * a volume above full. Everything is put back after.
	 */
	private void soundController() {
		dev.glintclient.features.SoundController controller = (dev.glintclient.features.SoundController) feature("sounds");
		dev.glintclient.config.SoundsSetting sounds = controller.sounds();
		String id = "minecraft:block.stone.break";
		net.minecraft.resources.Identifier sound = net.minecraft.resources.Identifier.parse(id);
		check(!controller.isEnabled() && sounds.changedCount() == 0, "the sound controller is off and nothing is changed to begin with");
		java.util.List<String> listed = context.computeOnClient(minecraft -> sounds.ids());
		check(listed.size() > 500 && listed.contains(id), "it lists the game's sounds, got " + listed.size());

		openMenu();
		filterTo("qol");
		settle();
		clickOn("card:sounds");
		settle();
		clickOn("header#toggle");
		check(controller.isEnabled(), "the switch on the page turns it on");
		context.waitTicks(3);
		check(at("row:sounds#group:Block") != null && at("row:sounds#line:" + id) == null, "headings to begin with, closed");
		context.takeScreenshot("230-sounds-headings");
		clickOn("row:sounds#group:Ambient");
		context.waitTicks(2);
		check(at("row:sounds#line:minecraft:ambient.cave") != null, "a click on a heading opens it");
		context.takeScreenshot("231-sounds-heading-open");
		clickOn("row:sounds#group:Ambient");
		context.waitTicks(2);
		check(at("row:sounds#line:minecraft:ambient.cave") == null, "and another closes it");

		// Search by id, then the bar, mute, play and reset of one sound.
		clickOn("row:sounds#search");
		// The game passes typed characters on only while text input is on; the test's own typing skips that, so it is checked here.
		check(context.computeOnClient(minecraft -> {
			try {
				java.lang.reflect.Field enabled = com.mojang.blaze3d.platform.TextInputManager.class.getDeclaredField("textInputEnabled");
				enabled.setAccessible(true);
				return enabled.getBoolean(minecraft.textInputManager());
			} catch (ReflectiveOperationException e) {
				throw new AssertionError(e);
			}
		}), "text input is switched on while the menu is up, so a real keyboard's typing arrives");
		// The way a keyboard does it: a key goes down, the character it types arrives, the key comes up.
		context.getInput().holdKey(InputConstants.KEY_S);
		context.getInput().typeChars("s");
		context.getInput().releaseKey(InputConstants.KEY_S);
		context.getInput().holdKey(InputConstants.KEY_T);
		context.getInput().typeChars("t");
		context.getInput().releaseKey(InputConstants.KEY_T);
		context.waitTicks(2);
		check(at("row:sounds#line:minecraft:ambient.cave") == null && at("row:sounds#line:" + id) != null, "typing on a real keyboard reaches the box");
		context.getInput().typeChars("one.break");
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(2);
		check(at("row:sounds#line:" + id) != null && at("row:sounds#line:minecraft:ambient.cave") == null, "searching shows what matches, by id");
		context.runOnClient(minecraft -> ((MenuScreen) minecraft.gui.screen()).reveal("row:sounds#slider:" + id));
		context.waitTick();
		int[] bar = at("row:sounds#slider:" + id);
		click(bar[0] + bar[2] * 3 / 4, bar[1] + bar[3] / 2);
		context.waitTicks(2);
		check(Math.abs(sounds.volume(id) - 1.5f) < 0.11f, "three quarters along the bar is about 150%, got " + sounds.volume(id));
		check(Math.abs(context.computeOnClient(minecraft -> controller.factor(sound)) - sounds.volume(id)) < 1e-6, "which is what the sound is multiplied by");
		clickOn("row:sounds#mute:" + id);
		context.waitTicks(2);
		check(sounds.muted(id) && context.computeOnClient(minecraft -> controller.factor(sound)) == 0f, "M mutes it");
		clickOn("row:sounds#mute:" + id);
		context.waitTicks(2);
		check(!sounds.muted(id), "and unmutes it");
		context.runOnClient(minecraft -> sounds.setVolume(id, 2f));
		context.waitTicks(2);
		clickOn("row:sounds#play:" + id);
		context.waitTicks(20);
		// Whether the audio system took a volume above full is reported, not required: a machine with no sound has no answer.
		GlintClient.LOG.info("Sound controller: a volume above full was taken by the audio system: {}", dev.glintclient.features.SoundController.boostTaken());
		check(!Boolean.FALSE.equals(dev.glintclient.features.SoundController.boostTaken()), "the audio system refused a volume above full");
		context.takeScreenshot("232-sounds-search");

		// Presets.
		clickOn("row:sounds#preset-name");
		context.getInput().typeChars("Loud stone");
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(2);
		check(sounds.presetNames().equals(java.util.List.of("Loud stone")), "Enter in the name box saves a preset, got " + sounds.presetNames());
		clickOn("row:sounds#reset-all");
		context.waitTicks(2);
		check(sounds.changedCount() == 0 && at("row:sounds#reset:" + id) == null, "Reset all puts every sound back");
		clickOn("row:sounds#preset-load:Loud stone");
		context.waitTicks(2);
		check(sounds.volume(id) == 2f, "Load brings the preset back, got " + sounds.volume(id));
		clickOn("row:sounds#search");
		for (int i = 0; i < 11; i++) {
			context.getInput().pressKey(InputConstants.KEY_BACKSPACE);
		}
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		clickOn("row:sounds#changed");
		context.waitTicks(2);
		check(at("row:sounds#line:" + id) != null && at("row:sounds#group:Ambient") == null, "Changed only leaves just the sounds that are set");
		context.takeScreenshot("233-sounds-changed-only-and-preset");
		clickOn("row:sounds#reset:" + id);
		context.waitTicks(2);
		check(!sounds.changed(id), "x puts one sound back");
		clickOn("row:sounds#preset-delete:Loud stone");
		context.waitTicks(2);
		check(sounds.presetNames().isEmpty(), "and the preset can be deleted");

		// Off, nothing is touched.
		context.runOnClient(minecraft -> {
			sounds.setVolume(id, 0.5f);
			controller.enabled.set(false);
		});
		check(context.computeOnClient(minecraft -> controller.factor(sound)) == 1f, "with the card off sounds are left alone");
		context.runOnClient(minecraft -> sounds.resetAll());
		context.setScreen(() -> null);
		context.waitTicks(4);
	}

	private int crosshairFrames(Crosshair crosshair) {
		return context.computeOnClient(minecraft -> crosshair.drawnFrames());
	}

	/**
	 * Keybind profiles saved by the launcher: listed in Glint's settings, and switching
	 * to one changes the game's keys and Glint's at once, with no restart. The keys are
	 * put back to the game's own after.
	 */
	private void keybindProfiles() {
		Path folder = FabricLoader.getInstance().getGameDir().resolve("glint-test-profiles");
		try {
			Files.createDirectories(folder);
			// As the launcher writes them. PvP moves jump to J and zoom to Alt+Z, and names
			// things this game doesn't have; Building is the game's own keys.
			Files.writeString(folder.resolve("pvp.json"), """
					{"format":1,"id":"pvp","name":"PvP","mc_version":"26.3","created_at":1,"updated_at":1,
					 "keybinds":{"game":{"key.jump":"key.keyboard.j","key.glintclient.zoom":"key.keyboard.z",
					                     "key.some.other.mod":"key.keyboard.k","key.sprint":"not a key"},
					             "glint":{"zoom":{"key":"alt+key.keyboard.z","no-such-setting":"key.keyboard.k"},
					                      "no-such-feature":{"key":"key.keyboard.k"}}}}
					""");
			Files.writeString(folder.resolve("building.json"), """
					{"format":1,"id":"building","name":"Building","mc_version":"26.3","created_at":1,"updated_at":1,
					 "keybinds":{"game":{"key.jump":"key.keyboard.space","key.glintclient.zoom":"key.keyboard.c"},
					             "glint":{"zoom":{"key":"key.keyboard.c"}}}}
					""");
			// A profile of settings only has nothing to switch to in the game.
			Files.writeString(folder.resolve("video.json"), """
					{"format":1,"id":"video","name":"Video only","mc_version":"26.3","created_at":1,"updated_at":1,
					 "game":{"options":{"fov":"0.5"}}}
					""");
			Files.writeString(folder.resolve("junk.json"), "not json");
		} catch (java.io.IOException e) {
			throw new AssertionError("couldn't write the test profiles", e);
		}
		GlintClient glint = GlintClient.get();
		context.runOnClient(minecraft -> glint.keybindProfiles().use(folder));
		dev.glintclient.config.ProfileSetting setting = (dev.glintclient.config.ProfileSetting) glint.settings().find("keybind-profile");
		dev.glintclient.config.KeySetting zoomKey = (dev.glintclient.config.KeySetting) feature("zoom").find("key");
		java.util.function.Function<String, String> bound = name ->
				context.computeOnClient(minecraft -> net.minecraft.client.KeyMapping.get(name).saveString());
		java.util.function.Supplier<Boolean> jumping = () -> context.computeOnClient(minecraft -> minecraft.options.keyJump.isDown());
		check("key.keyboard.space".equals(bound.apply("key.jump")), "jump starts on Space, got " + bound.apply("key.jump"));
		String sprint = bound.apply("key.sprint");

		openMenu();
		clickOn("nav:profiles");
		settle();
		String[] labels = context.computeOnClient(minecraft -> setting.labels());
		check(java.util.Arrays.equals(labels, new String[] {"None", "Building", "PvP"}),
				"the dropdown lists the profiles with keybinds by name, got " + java.util.Arrays.toString(labels));
		check(context.computeOnClient(minecraft -> setting.index()) == 0, "none is chosen to begin with");
		check(at("profile:building") != null && at("profile:pvp") != null, "the Profiles page lists them, each with a button");
		context.takeScreenshot("94-keybind-profiles");
		clickOn("profile:pvp#use");
		context.waitTicks(2);
		check("pvp".equals(setting.get()), "picking PvP remembers it, got " + setting.get());
		check("key.keyboard.j".equals(bound.apply("key.jump")), "PvP moves jump to J, got " + bound.apply("key.jump"));
		check("key.keyboard.z".equals(bound.apply("key.glintclient.zoom")), "and Glint's zoom key to Z");
		check("alt+key.keyboard.z".equals(zoomKey.get()), "with the Alt the profile has for it, got " + zoomKey.get());
		check(sprint.equals(bound.apply("key.sprint")), "a key name the game doesn't know leaves the binding alone");
		context.takeScreenshot("95-keybind-profile-chosen");
		String saved;
		try {
			saved = Files.readString(FabricLoader.getInstance().getGameDir().resolve("options.txt"));
		} catch (java.io.IOException e) {
			throw new AssertionError("couldn't read options.txt", e);
		}
		check(saved.contains("key_key.jump:key.keyboard.j"), "the new keys are saved to options.txt");

		// No restart: back in the world J is jump now, and Space isn't.
		context.setScreen(() -> null);
		context.waitTicks(4);
		context.getInput().holdKey(InputConstants.KEY_J);
		context.waitTicks(2);
		check(jumping.get(), "J is jump straight away");
		context.getInput().releaseKey(InputConstants.KEY_J);
		context.waitTicks(2);
		context.getInput().holdKey(InputConstants.KEY_SPACE);
		context.waitTicks(2);
		check(!jumping.get(), "and Space no longer is");
		context.getInput().releaseKey(InputConstants.KEY_SPACE);
		context.waitTicks(2);

		// Switching again, to the other profile.
		openMenu();
		clickOn("nav:profiles");
		settle();
		check(context.computeOnClient(minecraft -> setting.index()) == 2, "PvP is the one in use");
		clickOn("profile:building#use");
		context.waitTicks(2);
		check("building".equals(setting.get()), "picking Building remembers it");
		check("key.keyboard.space".equals(bound.apply("key.jump")), "Building puts jump back on Space");
		check("key.keyboard.c".equals(zoomKey.get()), "and zoom on C with no Alt, got " + zoomKey.get());
		context.setScreen(() -> null);
		context.waitTicks(4);
		context.getInput().holdKey(InputConstants.KEY_SPACE);
		context.waitTicks(2);
		check(jumping.get(), "Space is jump again straight away");
		context.getInput().releaseKey(InputConstants.KEY_SPACE);
		context.waitTicks(2);

		// As it was: no profile chosen, none to list.
		context.runOnClient(minecraft -> {
			setting.select(0);
			glint.keybindProfiles().use(null);
		});
		check(setting.get().isEmpty(), "None forgets the choice");
		check("key.keyboard.space".equals(bound.apply("key.jump")), "and leaves the keys as they are");
		check(context.computeOnClient(minecraft -> setting.labels()).length == 1, "with no profiles folder there is nothing to list");
	}

	private void set(Feature feature, String setting, Object value) {
		context.runOnClient(minecraft -> {
			switch (feature.find(setting)) {
				case BoolSetting bool -> bool.set((Boolean) value);
				case FloatSetting number -> number.set((Float) value);
				case ColorSetting color -> color.set((Integer) value);
				case dev.glintclient.config.ChoiceSetting<?> choice -> choice.select((Integer) value);
				case dev.glintclient.config.ListSetting list -> list.select((Integer) value);
				default -> throw new AssertionError("no way to set " + setting);
			}
		});
	}

	/**
	 * The crosshair editor and the custom crosshair in the world, then a hurt mob in the
	 * hit color. Everything is put back afterwards so later screenshots are the defaults.
	 */
	private void crosshairAndHitColor(TestSingleplayerContext singleplayer) {
		Crosshair crosshair = (Crosshair) feature("crosshair");
		Feature hitColor = feature("hit-color");
		check(!crosshair.isEnabled() && !hitColor.isEnabled(), "the crosshair and hit color are off until turned on");
		int drawn = crosshairFrames(crosshair);
		context.waitTicks(5);
		check(crosshairFrames(crosshair) == drawn, "switched off, the game draws its own crosshair");
		context.takeScreenshot("80-vanilla-crosshair");

		openMenu();
		filterTo("pvp");
		settle();
		context.takeScreenshot("81-pvp-section");
		clickOn("card:crosshair");
		settle();
		check("crosshair".equals(menu(MenuScreen::openFeatureId)), "the card opens the crosshair page");
		clickOn("row:shape#preset:4");
		check(crosshair.shape.get().equals(Crosshair.PRESETS[4].code()), "clicking a preset takes its drawing");
		clickOn("row:shape#cell:1,1");
		check(context.computeOnClient(minecraft -> crosshair.shape.cell(1, 1)), "clicking a cell draws it");
		clickOn("row:shape#cell:1,1");
		check(!context.computeOnClient(minecraft -> crosshair.shape.cell(1, 1)), "clicking it again erases it");
		clickOn("row:shape#Copy code");
		check(crosshair.shape.get().equals(context.computeOnClient(minecraft -> minecraft.keyboardHandler.getClipboard())),
				"Copy code puts the code on the clipboard");
		context.runOnClient(minecraft -> minecraft.keyboardHandler.setClipboard(Crosshair.PRESETS[6].code()));
		clickOn("row:shape#Paste code");
		check(crosshair.shape.get().equals(Crosshair.PRESETS[6].code()), "Paste code takes a code from the clipboard");
		context.runOnClient(minecraft -> minecraft.keyboardHandler.setClipboard("nonsense"));
		clickOn("row:shape#Paste code");
		check(crosshair.shape.get().equals(Crosshair.PRESETS[6].code()), "pasting something else changes nothing");
		clickOn("header#toggle");
		check(crosshair.isEnabled(), "the switch on the page turns the crosshair on");
		context.waitTicks(4);
		context.takeScreenshot("82-crosshair-page");
		context.runOnClient(minecraft -> ((MenuScreen) minecraft.gui.screen()).reveal("row:hide-in-gui"));
		context.waitTicks(4);
		context.takeScreenshot("83-crosshair-page-lower");
		context.setScreen(() -> null);
		context.waitTicks(5);

		drawn = crosshairFrames(crosshair);
		context.waitTicks(5);
		check(crosshairFrames(crosshair) > drawn, "switched on, the custom crosshair is drawn");
		context.takeScreenshot("84-custom-crosshair");
		set(crosshair, "scale", 3f);
		set(crosshair, "outline", true);
		set(crosshair, "color", 0xFF4ADE80);
		context.waitTicks(3);
		context.takeScreenshot("85-crosshair-large-green-outlined");
		set(crosshair, "blend", true);
		context.waitTicks(3);
		context.takeScreenshot("86-crosshair-inverting");

		// Third person: hidden as in the game, unless the option is turned off.
		context.runOnClient(minecraft -> minecraft.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK));
		context.waitTicks(2);
		drawn = crosshairFrames(crosshair);
		context.waitTicks(5);
		check(crosshairFrames(crosshair) == drawn, "hidden in third person by default");
		set(crosshair, "hide-third-person", false);
		context.waitTicks(5);
		check(crosshairFrames(crosshair) > drawn, "shown in third person when asked");
		context.takeScreenshot("87-crosshair-third-person");
		context.runOnClient(minecraft -> minecraft.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON));

		// Hidden while a screen is open, when asked.
		set(crosshair, "hide-in-gui", true);
		openMenu();
		drawn = crosshairFrames(crosshair);
		context.waitTicks(5);
		check(crosshairFrames(crosshair) == drawn, "hidden behind a screen when asked");
		context.setScreen(() -> null);

		// A mob held in front of the player, to aim at and to hurt.
		context.runOnClient(minecraft -> {
			minecraft.player.setXRot(0f);
			minecraft.player.setYRot(0f);
		});
		context.waitTicks(3);
		singleplayer.getServer().runCommand(
				"execute as @p at @s anchored eyes run summon minecraft:pig ^ ^-0.5 ^2.5 {NoAI:1b,NoGravity:1b,Tags:[\"glint\"]}");
		set(crosshair, "blend", false);
		set(crosshair, "dynamic", true);
		context.waitTicks(20);
		check(context.computeOnClient(minecraft -> minecraft.crosshairPickEntity != null), "the pig is in the crosshair");
		context.takeScreenshot("88-crosshair-on-a-target");
		check(!context.computeOnClient(minecraft -> crosshair.showingTargetShape()), "the shape stays the same on a target unless asked");
		set(crosshair, "reshape", true);
		context.waitTicks(3);
		check(context.computeOnClient(minecraft -> crosshair.showingTargetShape()), "the on-target drawing shows while aiming at the pig");
		context.takeScreenshot("88b-crosshair-shape-on-a-target");

		context.runOnClient(minecraft -> hitColor.enabled.set(true));
		set(hitColor, "mob-color", 0xC03366FF);
		singleplayer.getServer().runCommand("damage @e[tag=glint,limit=1] 1");
		context.waitTicks(3);
		context.takeScreenshot("89-hit-color-blue");
		context.waitTicks(20);
		set(hitColor, "fade", true);
		singleplayer.getServer().runCommand("damage @e[tag=glint,limit=1] 1");
		context.waitTicks(7);
		context.takeScreenshot("90-hit-color-fading");
		context.waitTicks(20);
		set(hitColor, "show", false);
		singleplayer.getServer().runCommand("damage @e[tag=glint,limit=1] 1");
		context.waitTicks(3);
		context.takeScreenshot("91-hit-color-no-tint");
		context.waitTicks(20);
		context.runOnClient(minecraft -> hitColor.enabled.set(false));
		singleplayer.getServer().runCommand("damage @e[tag=glint,limit=1] 1");
		context.waitTicks(3);
		context.takeScreenshot("92-hit-color-off-vanilla-red");

		openMenu();
		clickOn("card:hit-color");
		settle();
		clickOn("row:mob-color");
		settle();
		context.takeScreenshot("93-hit-color-page");
		context.setScreen(() -> null);

		singleplayer.getServer().runCommand("kill @e[tag=glint]");
		singleplayer.getServer().runCommand("kill @e[type=item]");
		context.runOnClient(minecraft -> {
			for (Feature feature : new Feature[] {crosshair, hitColor}) {
				feature.enabled.set(false);
				feature.settings().forEach(dev.glintclient.config.Setting::reset);
			}
		});
		context.waitTicks(30);
	}

	/** Degrees to turn the player, and blocks to move them sideways, on every frame drawn. */
	private static volatile float blurTurnPerFrame;
	private static volatile float blurStrafePerFrame;
	private static boolean movingEveryFrame;

	/** From now on, move the player by the amounts above each time the world is drawn. */
	private void moveEveryFrame() {
		if (movingEveryFrame) {
			return;
		}
		movingEveryFrame = true;
		net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.COLLECT_SUBMITS.register(frame -> {
			net.minecraft.client.player.LocalPlayer player = net.minecraft.client.Minecraft.getInstance().player;
			if (player == null) {
				return;
			}
			float turn = blurTurnPerFrame, strafe = blurStrafePerFrame;
			if (turn != 0f) {
				player.setYRot(player.getYRot() + turn);
				player.yRotO = player.getYRot();
			}
			if (strafe != 0f) {
				player.setPos(player.getX() + strafe, player.getY(), player.getZ());
				player.xo = player.getX();
				player.xOld = player.getX();
			}
		});
	}

	private boolean blurApplied() {
		return context.computeOnClient(minecraft -> ((MotionBlur) feature("motion-blur")).ranThisFrame());
	}

	/** The outline works for a skin the game downloaded, which is what a signed-in player has and the test's player doesn't. */
	private void downloadedSkinOutline() {
		net.minecraft.resources.Identifier id = net.minecraft.resources.Identifier.fromNamespaceAndPath("glintclient-test", "skins/downloaded");
		Path file = FabricLoader.getInstance().getGameDir().resolve("downloaded-skin");
		// Found where the game would have saved it, so nothing is fetched.
		var loading = context.computeOnClient(minecraft -> {
			try (var in = minecraft.getResourceManager().open(
					net.minecraft.resources.Identifier.withDefaultNamespace("textures/entity/player/wide/steve.png"))) {
				Files.write(file, in.readAllBytes());
			} catch (java.io.IOException e) {
				throw new AssertionError("couldn't write a skin to load", e);
			}
			return new net.minecraft.client.renderer.texture.SkinTextureDownloader(java.net.Proxy.NO_PROXY, minecraft.getTextureManager(), minecraft)
					.downloadAndRegisterSkin(id, file, "http://localhost/skin", true);
		});
		for (int i = 0; i < 100 && !loading.isDone(); i++) {
			context.waitTicks(1);
		}
		check(loading.isDone() && !loading.isCompletedExceptionally(), "a saved skin loads the way a downloaded one does");
		check(context.computeOnClient(minecraft -> dev.glintclient.ui.title.Silhouette.readable(id)), "and the title screen can outline it");
	}

	/**
	 * Motion blur: the effect loads and runs while switched on, smears a turning view,
	 * leaves the HUD sharp, and is gone from the frame when switched off.
	 */
	private void motionBlur() {
		MotionBlur blur = (MotionBlur) feature("motion-blur");
		check(!blur.isEnabled(), "motion blur is off until turned on");
		context.waitTicks(5);
		check(!blurApplied(), "switched off, the effect is not part of the frame");
		context.runOnClient(minecraft -> {
			minecraft.player.setXRot(5f);
			minecraft.player.setYRot(0f);
		});
		context.waitTicks(10);
		context.takeScreenshot("130-no-motion-blur-turning");

		// GLINT_TEST_SHADERPACK=<zip> with `-Piris`: put the pack on first, through Iris itself
		// (the run folder is emptied before each run, so it can't be left there beforehand).
		String pack = System.getenv("GLINT_TEST_SHADERPACK");
		if (pack != null) {
			Path source = Path.of(pack);
			try {
			context.runOnClient(minecraft -> {
				Class<?> iris = Class.forName("net.irisshaders.iris.Iris");
				Path folder = (Path) iris.getMethod("getShaderpacksDirectory").invoke(null);
				Files.createDirectories(folder);
				Files.copy(source, folder.resolve(source.getFileName()), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
				Object config = iris.getMethod("getIrisConfig").invoke(null);
				config.getClass().getMethod("setShaderPackName", String.class).invoke(config, source.getFileName().toString());
				config.getClass().getMethod("setShadersEnabled", boolean.class).invoke(config, true);
				config.getClass().getMethod("save").invoke(config);
				iris.getMethod("reload").invoke(null);
			});
			} catch (Exception e) {
				throw new AssertionError("couldn't put the shader pack on", e);
			}
			context.waitTicks(60);
			context.takeScreenshot("130b-shader-pack-on");
		}

		context.runOnClient(minecraft -> blur.enabled.set(true));
		set(blur, "strength", 100f);
		context.waitTicks(30);
		check(blurApplied(), "switched on, the effect loads and is part of the frame");
		// With `-Piris` and a pack in the run folder, the same checks run on top of a shader pack.
		boolean shaders = context.computeOnClient(minecraft -> blur.shaderPackOn());
		GlintClient.LOG.info("Motion blur test: shader pack in use = {}", shaders);
		check(shaders == (System.getenv("GLINT_TEST_SHADERPACK") != null), "a shader pack is in use exactly when the test was given one");
		check(!blur.pausedForShaders(), "motion blur runs with a shader pack unless told to pause");
		if (shaders) {
			set(blur, "pause-for-shaders", true);
			context.waitTicks(25);
			check(!blurApplied() && blur.pausedForShaders(), "told to, it pauses while the pack is on");
			set(blur, "pause-for-shaders", false);
			context.waitTicks(5);
			check(blurApplied(), "and runs again when the setting is turned off");
		}
		context.takeScreenshot("131-motion-blur-standing-still");
		// The blur is of the movement between one frame and the next, so the camera is
		// moved every frame, the picture taken while it moves, and the HUD and hand stay sharp.
		moveEveryFrame();
		blurTurnPerFrame = 3f;
		context.waitTicks(4);
		context.takeScreenshot("132-motion-blur-turning");
		// With improved fog (the game's default) the sky is drawn after the terrain, without it before.
		context.runOnClient(minecraft -> minecraft.options.improvedFog().set(false));
		context.waitTicks(10);
		check(blurApplied(), "it runs without improved fog too");
		context.takeScreenshot("132b-motion-blur-turning-old-fog");
		context.runOnClient(minecraft -> minecraft.options.improvedFog().set(true));
		context.waitTicks(10);
		set(blur, "strength", 30f);
		context.waitTicks(4);
		context.takeScreenshot("133-motion-blur-light-turning");
		// Walking sideways: the ground near the camera smears, the horizon doesn't.
		set(blur, "strength", 100f);
		blurTurnPerFrame = 0f;
		context.runOnClient(minecraft -> {
			minecraft.player.setYRot(0f);
			minecraft.player.setXRot(25f);
		});
		blurStrafePerFrame = 0.15f;
		context.waitTicks(4);
		context.takeScreenshot("133b-motion-blur-walking-sideways");
		blurStrafePerFrame = 0f;
		// In third person the camera follows the player, who stays sharp while the world smears.
		context.runOnClient(minecraft -> minecraft.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK));
		blurTurnPerFrame = 3f;
		context.waitTicks(4);
		check(blurApplied(), "it runs in third person too");
		context.takeScreenshot("133c-motion-blur-third-person-turning");
		blurTurnPerFrame = 0f;
		context.runOnClient(minecraft -> {
			minecraft.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
			minecraft.player.setXRot(5f);
			minecraft.player.setYRot(0f);
		});
		context.waitTicks(3);

		openMenu();
		filterTo("visual");
		settle();
		clickOn("card:motion-blur");
		settle();
		context.takeScreenshot("134-motion-blur-page");
		context.setScreen(() -> null);

		context.runOnClient(minecraft -> blur.enabled.set(false));
		context.waitTicks(5);
		check(!blurApplied(), "switched off again, the effect has left the frame");
		context.takeScreenshot("135-motion-blur-off-again");
		context.runOnClient(minecraft -> blur.settings().forEach(dev.glintclient.config.Setting::reset));
	}

	private long clientDayTime() {
		return context.computeOnClient(minecraft -> Math.floorMod(minecraft.level.getOverworldClockTime(), 24000L));
	}

	private int particlesAfter(TestSingleplayerContext singleplayer, Particles particles, String kind, int count) {
		context.runOnClient(minecraft -> minecraft.particleEngine.clearParticles());
		context.waitTicks(2);
		singleplayer.getServer().runCommand(
				"execute as @p at @s anchored eyes run particle minecraft:" + kind + " ^ ^ ^4 0.6 0.6 0.6 0.01 " + count + " force");
		context.waitTicks(4);
		return context.computeOnClient(minecraft -> particles.alive());
	}

	/**
	 * The time, weather and particles features: each changes what the client shows and
	 * leaves the level itself alone. Everything is put back afterwards.
	 */
	private void timeWeatherAndParticles(TestSingleplayerContext singleplayer) {
		TimeChanger time = (TimeChanger) feature("time");
		Weather weather = (Weather) feature("weather");
		Particles particles = (Particles) feature("particles");
		check(!time.isEnabled() && !weather.isEnabled() && !particles.isEnabled(), "time, weather and particles are off until turned on");
		context.runOnClient(minecraft -> {
			minecraft.player.setXRot(-15f);
			minecraft.player.setYRot(-90f);
		});
		singleplayer.getServer().runCommand("time set noon");
		singleplayer.getServer().runCommand("gamerule advance_time false");
		context.waitTicks(20);
		long serverTime = clientDayTime();
		context.takeScreenshot("110-noon-clear");

		// Time: a preset from the menu, without and then with the glide.
		openMenu();
		filterTo("visual");
		settle();
		context.takeScreenshot("111-visual-section");
		clickOn("card:time");
		settle();
		set(time, "smooth", false);
		clickOn("row:presets#Midnight");
		clickOn("header#toggle");
		check(time.isEnabled(), "the switch on the page turns the time feature on");
		context.waitTicks(4);
		context.takeScreenshot("112-time-page");
		context.setScreen(() -> null);
		context.waitTicks(10);
		check(clientDayTime() == 18000, "the Midnight preset shows midnight, got " + clientDayTime());
		context.takeScreenshot("113-time-midnight");
		set(time, "smooth", true);
		set(time, "fixed", 12000f);
		context.waitTicks(3);
		long gliding = clientDayTime();
		check(gliding != 18000 && gliding != 12000, "with smoothing the time glides, got " + gliding);
		context.waitTicks(80);
		check(clientDayTime() == 12000, "and arrives at sunset, got " + clientDayTime());
		context.takeScreenshot("114-time-sunset");
		set(time, "mode", TimeChanger.Mode.REAL.ordinal());
		context.waitTicks(80);
		context.takeScreenshot("115-time-real-world");
		context.runOnClient(minecraft -> time.enabled.set(false));
		context.waitTicks(3);
		check(clientDayTime() == serverTime, "switched off, the server time shows again");

		// Weather: what is shown changes, the answer to "is it raining" does not.
		context.runOnClient(minecraft -> weather.enabled.set(true));
		set(weather, "kind", Weather.Kind.RAIN.ordinal());
		context.waitTicks(40);
		check(context.computeOnClient(minecraft -> minecraft.level.getRainLevel(1f)) == 1f, "chosen rain is shown at full strength");
		check(!context.computeOnClient(minecraft -> minecraft.level.isRaining()), "but the game is still told it is not raining");
		context.takeScreenshot("116-weather-rain");
		set(weather, "intensity", 30f);
		set(weather, "kind", Weather.Kind.SNOW.ordinal());
		context.waitTicks(40);
		check(Math.abs(context.computeOnClient(minecraft -> minecraft.level.getRainLevel(1f)) - 0.3f) < 0.001f, "intensity sets how heavy it is");
		context.takeScreenshot("117-weather-light-snow");
		set(weather, "intensity", 100f);
		set(weather, "kind", Weather.Kind.THUNDER.ordinal());
		context.waitTicks(40);
		check(context.computeOnClient(minecraft -> minecraft.level.getThunderLevel(1f)) == 1f, "a chosen storm thunders");
		check(!context.computeOnClient(minecraft -> minecraft.level.isThundering()), "but the game is still told there is no storm");
		context.takeScreenshot("118-weather-thunderstorm");
		set(weather, "visuals", false);
		context.waitTicks(10);
		check(context.computeOnClient(minecraft -> minecraft.level.getRainLevel(1f)) == 0f, "with visuals off nothing is shown");
		set(weather, "visuals", true);
		// Real rain from the server, hidden by choosing clear.
		singleplayer.getServer().runCommand("weather rain");
		set(weather, "kind", Weather.Kind.CLEAR.ordinal());
		context.waitTicks(60);
		check(context.computeOnClient(minecraft -> minecraft.level.getRainLevel(1f)) == 0f, "choosing clear hides real rain");
		check(context.computeOnClient(minecraft -> minecraft.level.isRaining()), "while the game still knows it is raining");
		context.takeScreenshot("119-weather-clear-over-real-rain");
		context.runOnClient(minecraft -> weather.enabled.set(false));
		context.waitTicks(10);
		context.takeScreenshot("120-real-rain");
		singleplayer.getServer().runCommand("weather clear");
		context.waitTicks(60);

		// Particles.
		context.runOnClient(minecraft -> particles.enabled.set(true));
		int usual = particlesAfter(singleplayer, particles, "flame", 100);
		check(usual >= 90 && usual <= 130, "at 1x a hundred particles are about a hundred, got " + usual);
		context.takeScreenshot("121-particles-usual");
		set(particles, "multiplier", 3f);
		int tripled = particlesAfter(singleplayer, particles, "flame", 100);
		check(tripled >= 280 && tripled <= 340, "at 3x there are three times as many, got " + tripled);
		set(particles, "multiplier", 0f);
		int none = particlesAfter(singleplayer, particles, "flame", 100);
		check(none <= 10, "at 0x there are none, got " + none);
		set(particles, "multiplier", 1f);
		context.runOnClient(minecraft -> particles.kinds.setOn("flame", false));
		int off = particlesAfter(singleplayer, particles, "flame", 100);
		check(off <= 10, "a kind switched off is not made, got " + off);
		int other = particlesAfter(singleplayer, particles, "smoke", 100);
		check(other >= 90, "while other kinds still are, got " + other);
		context.runOnClient(minecraft -> {
			particles.kinds.setOn("flame", true);
			particles.kinds.setScale("flame", 3f);
		});
		set(particles, "cap", 500f);
		set(particles, "multiplier", 5f);
		int capped = particlesAfter(singleplayer, particles, "flame", 400);
		check(capped <= 520 && capped >= 400, "the ceiling holds at about 500, got " + capped);
		context.takeScreenshot("122-particles-large-and-capped");

		openMenu();
		clickOn("card:particles");
		settle();
		// The list is long: search brings the kind wanted to the top.
		clickOn("row:kinds#search");
		context.getInput().typeChars("crit");
		context.waitTicks(4);
		check(at("row:kinds#line:crit") != null && at("row:kinds#line:flame") == null, "search narrows the list");
		clickOn("row:kinds#toggle:crit");
		check(!context.computeOnClient(minecraft -> particles.kinds.on("crit")), "the list switches a kind off");
		clickOn("row:kinds#plus:crit");
		check(context.computeOnClient(minecraft -> particles.kinds.scale("crit")) == 1.25f, "and + makes it bigger");
		context.takeScreenshot("123-particles-page-searching");
		context.setScreen(() -> null);

		singleplayer.getServer().runCommand("gamerule advance_time true");
		context.runOnClient(minecraft -> {
			minecraft.particleEngine.clearParticles();
			for (Feature feature : new Feature[] {time, weather, particles}) {
				feature.enabled.set(false);
				for (dev.glintclient.config.Setting<?> setting : feature.settings()) {
					if (setting.persisted()) {
						setting.reset();
					}
				}
			}
		});
		context.waitTicks(20);
	}

	/**
	 * Hitboxes in the game's style and then Glint's, and name tags restyled, on a few
	 * entities held in front of the player. Everything is put back afterwards.
	 */
	private void hitboxesAndNametags(TestSingleplayerContext singleplayer) {
		Hitboxes hitboxes = (Hitboxes) feature("hitboxes");
		Nametags nametags = (Nametags) feature("nametags");
		check(!hitboxes.isEnabled() && !nametags.isEnabled(), "hitboxes and nametags are off until turned on");
		context.runOnClient(minecraft -> {
			minecraft.player.setXRot(10f);
			minecraft.player.setYRot(0f);
		});
		context.waitTicks(3);
		String at = "execute as @p at @s anchored eyes run summon ";
		String held = "NoAI:1b,NoGravity:1b,Tags:[\"glint\"]";
		singleplayer.getServer().runCommand(at + "minecraft:pig ^ ^-1 ^4 {" + held + ",CustomName:\"Glint pig\",CustomNameVisible:1b}");
		singleplayer.getServer().runCommand(at + "minecraft:cow ^2.2 ^-1 ^5 {" + held + "}");
		singleplayer.getServer().runCommand(at + "minecraft:armor_stand ^-2 ^-1 ^4 {NoGravity:1b,Tags:[\"glint\"]}");
		singleplayer.getServer().runCommand(at + "minecraft:item ^-1 ^-0.5 ^2.5 {NoGravity:1b,Tags:[\"glint\"],Item:{id:\"minecraft:diamond\",count:1}}");
		singleplayer.getServer().runCommand(at + "minecraft:pig ^3 ^-1 ^14 {" + held + ",CustomName:\"Far pig\",CustomNameVisible:1b}");
		context.waitTicks(20);
		context.takeScreenshot("94-entities-no-hitboxes");

		// The game's own hitboxes, with the feature off: F3+B is left alone.
		context.getInput().holdKey(InputConstants.KEY_F3);
		context.getInput().pressKey(InputConstants.KEY_B);
		context.getInput().releaseKey(InputConstants.KEY_F3);
		context.waitTicks(20);
		check(context.computeOnClient(minecraft -> hitboxes.showing(minecraft)), "F3+B turns the game's hitbox switch on");
		check(context.computeOnClient(minecraft -> hitboxes.boxesDrawn()) == 0, "switched off, Glint draws no hitboxes");
		context.takeScreenshot("95-vanilla-hitboxes");

		context.runOnClient(minecraft -> hitboxes.enabled.set(true));
		context.waitTicks(5);
		check(context.computeOnClient(minecraft -> hitboxes.boxesDrawn()) >= 4, "switched on, Glint draws a box for each entity in view");
		context.takeScreenshot("96-glint-hitboxes");
		set(hitboxes, "animals-fill", true);
		set(hitboxes, "animals-width", 4f);
		set(hitboxes, "eye-line", true);
		set(hitboxes, "look-line", true);
		set(hitboxes, "decor-color", 0xFFFF66CC);
		context.waitTicks(5);
		context.takeScreenshot("97-hitboxes-filled-with-lines");
		set(hitboxes, "items-show", false);
		set(hitboxes, "distance", 8f);
		context.waitTicks(5);
		int near = context.computeOnClient(minecraft -> hitboxes.boxesDrawn());
		check(near >= 2 && near <= 3, "hiding items and an 8 block limit leave the near entities, got " + near);
		context.takeScreenshot("98-hitboxes-near-only");
		// Glint's key flips the game's switch.
		context.runOnClient(hitboxes::toggleShown);
		context.waitTicks(5);
		check(context.computeOnClient(minecraft -> hitboxes.boxesDrawn()) == 0, "hidden again, nothing is drawn");
		check(!context.computeOnClient(minecraft -> hitboxes.showing(minecraft)), "the game's switch is off");

		// Name tags.
		context.takeScreenshot("99-vanilla-nametags");
		int styled = context.computeOnClient(minecraft -> nametags.styledTags());
		context.runOnClient(minecraft -> nametags.enabled.set(true));
		set(nametags, "background", 0xD0203A6B);
		set(nametags, "shadow", true);
		set(nametags, "scale", 1.5f);
		context.waitTicks(5);
		check(context.computeOnClient(minecraft -> nametags.styledTags()) > styled, "switched on, name tags are restyled");
		context.takeScreenshot("100-nametags-styled");
		set(nametags, "max-distance", 12f);
		set(nametags, "fade", true);
		set(nametags, "fade-start", 0f);
		context.waitTicks(5);
		context.takeScreenshot("101-nametags-near-only-fading");
		set(nametags, "max-distance", 64f);
		set(nametags, "fade", false);
		set(nametags, "own", true);
		context.runOnClient(minecraft -> minecraft.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK));
		context.waitTicks(8);
		context.takeScreenshot("102-own-nametag-third-person");
		// The Glint badge: this player plays with Glint, so their name has it; a stranger's doesn't.
		check(context.computeOnClient(minecraft -> dev.glintclient.cosmetics.GlintBadge.decorate(
						minecraft.getUser().getProfileId(), net.minecraft.network.chat.Component.literal("Player"))
				.getString().equals(dev.glintclient.cosmetics.GlintBadge.GLYPH + " Player")), "your own name tag has the Glint badge");
		check(context.computeOnClient(minecraft -> dev.glintclient.cosmetics.GlintBadge.decorate(
						java.util.UUID.randomUUID(), net.minecraft.network.chat.Component.literal("Stranger"))
				.getString().equals("Stranger")), "someone not using Glint has none");
		check(context.computeOnClient(minecraft -> {
			net.minecraft.network.chat.Component once = dev.glintclient.cosmetics.GlintBadge.decorate(
					minecraft.getUser().getProfileId(), net.minecraft.network.chat.Component.literal("Player"));
			return dev.glintclient.cosmetics.GlintBadge.decorate(minecraft.getUser().getProfileId(), once).getString().equals(once.getString());
		}), "and it is never added twice");
		context.runOnClient(minecraft -> GlintClient.get().settings().badges.set(false));
		context.waitTicks(3);
		check(context.computeOnClient(minecraft -> dev.glintclient.cosmetics.GlintBadge.decorate(
						minecraft.getUser().getProfileId(), net.minecraft.network.chat.Component.literal("Player"))
				.getString().equals("Player")), "switched off in Glint settings, there is no badge");
		context.takeScreenshot("102b-own-nametag-no-badge");
		context.runOnClient(minecraft -> GlintClient.get().settings().badges.set(true));
		context.waitTicks(3);
		context.runOnClient(minecraft -> minecraft.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON));

		openMenu();
		filterTo("pvp");
		settle();
		clickOn("card:hitboxes");
		settle();
		context.takeScreenshot("103-hitboxes-page");
		context.setScreen(() -> null);

		singleplayer.getServer().runCommand("kill @e[tag=glint]");
		singleplayer.getServer().runCommand("kill @e[type=item]");
		context.runOnClient(minecraft -> {
			for (Feature feature : new Feature[] {hitboxes, nametags}) {
				feature.enabled.set(false);
				for (dev.glintclient.config.Setting<?> setting : feature.settings()) {
					if (setting.persisted()) {
						setting.reset();
					}
				}
			}
		});
		context.waitTicks(30);
	}

	/**
	 * The menu's Capes page in a world: the capes to choose from arrive from the service,
	 * choosing one is refused without a real sign-in and says so, the wavy settings
	 * work, and the settings file shared with the launcher is written and read.
	 */
	private void capesPage() {
		Path shared = FabricLoader.getInstance().getGameDir().resolve("shared-test").resolve("capes.json");
		try {
			Files.deleteIfExists(shared);
		} catch (java.io.IOException e) {
			throw new AssertionError(e);
		}
		context.runOnClient(minecraft -> GlintCapes.get().shareSettingsAt(shared));

		context.getInput().pressKey(InputConstants.KEY_RSHIFT);
		context.waitTicks(10);
		settle();
		clickOn("nav:cosmetics");
		// The catalog and the player's record come over the network.
		boolean listed = false;
		for (int i = 0; i < 60 && !listed; i++) {
			context.waitTicks(10);
			listed = at("cape:glint") != null && context.computeOnClient(minecraft -> GlintCapes.get().account() != null);
		}
		check(listed, "the Capes page lists the catalog's capes once the service answers");
		check(at("cape:none") != null, "and offers wearing nothing");
		settle();
		context.takeScreenshot("60-capes-page");

		// The test's player isn't really signed in, so the service can't trust a change:
		// the cape goes on at once, then comes off again with the reason shown.
		clickOn("cape:glint");
		boolean answered = false;
		for (int i = 0; i < 60 && !answered; i++) {
			context.waitTicks(5);
			answered = context.computeOnClient(minecraft -> !GlintCapes.get().accountBusy());
		}
		check(answered, "a change of cape gets an answer");
		check(context.computeOnClient(minecraft -> GlintCapes.get().accountNote() != null && GlintCapes.get().account().cape() == null),
				"a change the service can't accept is undone and explained");
		context.takeScreenshot("61-capes-change-refused");

		// Wear one locally, as a signed-in player's choice would be, to see the rest.
		context.runOnClient(minecraft -> GlintCapes.get().equipLocally(minecraft.player.getUUID(),
				new CapeService.Equip("glint", CapeService.Style.WAVY)));
		context.waitTicks(40);
		check("Wearing Glint".equals(context.computeOnClient(minecraft -> "Wearing " + GlintCapes.get().account().cape().substring(0, 1).toUpperCase() + GlintCapes.get().account().cape().substring(1))),
				"the page shows the cape as worn");
		context.takeScreenshot("62-capes-worn");

		check(!wavySetting(), "wavy capes start off");
		clickOn("row:wavy#control");
		check(wavySetting(), "the switch turns wavy capes on");
		context.waitTicks(20);
		context.takeScreenshot("63-capes-wavy-on");
		check(readShared(shared).contains("\"wavy\":true"), "the change reaches the file shared with the launcher: " + readShared(shared));

		clickOn("row:flow#control");
		clickOn("row:wind#control");
		check(capeNumber("flow") == 50f && capeNumber("wind") == 50f, "clicking the middle of a slider sets it to half");
		clickOn("reset#first");
		check(capeNumber("flow") == 60f && capeNumber("wind") == 30f && wavySetting(), "Reset puts the sliders back and leaves the switch alone");

		// The launcher changes the file; the game picks it up.
		context.waitTicks(15);
		try {
			Files.writeString(shared, "{\"wavy\":true,\"flow\":20,\"wind\":80,\"wave\":40,\"others\":false,\"wavy_distance\":48}");
			Files.setLastModifiedTime(shared, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() + 2000));
		} catch (java.io.IOException e) {
			throw new AssertionError(e);
		}
		context.waitTicks(25);
		check(capeNumber("flow") == 20f && capeNumber("wind") == 80f && capeNumber("wavy-distance") == 48f,
				"a change in the shared file shows in the game: flow " + capeNumber("flow"));
		context.runOnClient(minecraft -> ((MenuScreen) minecraft.gui.screen()).reveal("row:others"));
		context.waitTicks(8);
		context.takeScreenshot("64-capes-settings-from-launcher");
		clickOn("row:others#control");
		context.waitTicks(20);
		check(readShared(shared).contains("\"others\":true") && readShared(shared).contains("\"flow\":20"),
				"and the game's next change is written back whole: " + readShared(shared));

		// Leave things as later scenarios expect: defaults, wavy off.
		context.runOnClient(minecraft -> {
			GlintCapes.get().resetLook();
			((dev.glintclient.config.BoolSetting) GlintCapes.get().settingById("wavy")).set(false);
		});
		context.setScreen(() -> null);
		context.waitTicks(2);
	}

	private boolean wavySetting() {
		return context.computeOnClient(minecraft -> ((dev.glintclient.config.BoolSetting) GlintCapes.get().settingById("wavy")).get());
	}

	private float capeNumber(String id) {
		return context.computeOnClient(minecraft -> ((dev.glintclient.config.FloatSetting) GlintCapes.get().settingById(id)).get());
	}

	private static String readShared(Path file) {
		try {
			return Files.exists(file) ? Files.readString(file) : "(no file)";
		} catch (java.io.IOException e) {
			return "(unreadable)";
		}
	}

	/**
	 * Put a Glint cape on the test player and look at it from behind. This exercises
	 * the real catalog and texture download, the frame split, and the render hook, first
	 * as the game's stiff cape and then as cloth through walking, sprinting, jumping,
	 * turning and standing still.
	 */
	private void glintCape() {
		context.runOnClient(minecraft -> GlintCapes.get().equipLocally(minecraft.player.getUUID(),
				new CapeService.Equip("glint", CapeService.Style.WAVY)));
		// The catalog and texture come over the network; allow a generous wait.
		boolean ready = false;
		for (int i = 0; i < 60 && !ready; i++) {
			context.waitTicks(10);
			ready = context.computeOnClient(minecraft -> GlintCapes.get().textureReady("glint"));
		}
		check(ready, "the Glint cape texture should download and register");

		// F5 once: third person, camera behind the player, so the cape is in view.
		context.getInput().pressKey(InputConstants.KEY_F5);
		context.waitTicks(10);
		context.takeScreenshot("38-glint-cape");
		check(simulatedCapes() == 0, "wavy capes are off by default, so nothing is simulated");

		wavyCapes(true);
		context.waitTicks(30);
		check(simulatedCapes() == 1, "with wavy capes on, the one cape in view is simulated");
		context.takeScreenshot("39-wavy-cape-standing");
		context.getInput().holdKey(InputConstants.KEY_W);
		context.waitTicks(14);
		context.takeScreenshot("40-wavy-cape-walking");
		context.getInput().holdKey(InputConstants.KEY_LCONTROL);
		context.waitTicks(16);
		context.takeScreenshot("41-wavy-cape-sprinting");
		context.getInput().pressKey(InputConstants.KEY_SPACE);
		context.waitTicks(5);
		context.takeScreenshot("42-wavy-cape-jumping");
		context.waitTicks(5);
		context.takeScreenshot("43-wavy-cape-falling");
		context.getInput().releaseKey(InputConstants.KEY_LCONTROL);
		context.getInput().releaseKey(InputConstants.KEY_W);
		context.waitTicks(4);
		context.takeScreenshot("44-wavy-cape-stopping");
		// A quick turn on the spot: the cape swings out to the side and comes back.
		for (int i = 0; i < 4; i++) {
			context.runOnClient(minecraft -> minecraft.player.setYRot(minecraft.player.getYRot() + 22f));
			context.waitTick();
		}
		context.takeScreenshot("45-wavy-cape-turning");
		context.getInput().holdKey(InputConstants.KEY_LSHIFT);
		context.waitTicks(12);
		context.takeScreenshot("46-wavy-cape-crouching");
		context.getInput().releaseKey(InputConstants.KEY_LSHIFT);
		context.waitTicks(60);
		context.takeScreenshot("47-wavy-cape-settled");

		// From the side, to see the cape's curve and that it stays off the back.
		context.runOnClient(minecraft -> minecraft.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK));
		context.runOnClient(minecraft -> {
			minecraft.player.yBodyRot = minecraft.player.getYRot() - 75f;
			minecraft.player.yBodyRotO = minecraft.player.yBodyRot;
		});
		context.waitTick();
		context.takeScreenshot("48-wavy-cape-from-the-side");

		runnerPast();

		wavyCapes(false);
		context.waitTicks(3);
		check(simulatedCapes() == 0, "turning wavy capes off stops the simulation");
		context.takeScreenshot("49-stiff-cape-again");
		context.getInput().pressKey(InputConstants.KEY_F5);
		context.getInput().pressKey(InputConstants.KEY_F5);
		context.waitTicks(2);
	}

	/**
	 * Another player sprints across the view, close by, so the cape is seen from the side:
	 * streaming out behind while they run, then swinging down as they stop.
	 */
	private void runnerPast() {
		java.util.UUID uuid = new java.util.UUID(0x676c696e74L, 9001);
		net.minecraft.client.player.RemotePlayer runner = context.computeOnClient(minecraft -> {
			float yaw = minecraft.player.getYRot();
			float sin = net.minecraft.util.Mth.sin(yaw * net.minecraft.util.Mth.DEG_TO_RAD);
			float cos = net.minecraft.util.Mth.cos(yaw * net.minecraft.util.Mth.DEG_TO_RAD);
			// Two blocks ahead of the test player and five to their left, facing right.
			double x = minecraft.player.getX() - sin * 2 + cos * 5;
			double z = minecraft.player.getZ() + cos * 2 + sin * 5;
			GlintCapes.get().equipLocally(uuid, new CapeService.Equip("glint", CapeService.Style.WAVY));
			return CapeBenchmark.spawn(minecraft, uuid, "Runner", -900, x, minecraft.player.getY(), z, yaw + 90f);
		});
		String[] shots = {"50-runner-starting", "51-runner-running", "52-runner-running-on", "53-runner-stopping", "54-runner-stopped"};
		for (int tick = 0; tick < 64; tick++) {
			boolean running = tick >= 6 && tick < 34;
			context.runOnClient(minecraft -> {
				if (running) {
					float yaw = runner.getYRot() * net.minecraft.util.Mth.DEG_TO_RAD;
					runner.setPos(runner.getX() - net.minecraft.util.Mth.sin(yaw) * 0.28, runner.getY(), runner.getZ() + net.minecraft.util.Mth.cos(yaw) * 0.28);
				}
			});
			context.waitTick();
			switch (tick) {
				case 8 -> context.takeScreenshot(shots[0]);
				case 18 -> context.takeScreenshot(shots[1]);
				case 22 -> context.takeScreenshot(shots[2]);
				case 37 -> context.takeScreenshot(shots[3]);
				case 63 -> context.takeScreenshot(shots[4]);
				default -> { }
			}
		}
		check(simulatedCapes() == 2, "both capes in view are simulated");
		context.runOnClient(minecraft -> minecraft.level.removeEntity(runner.getId(), net.minecraft.world.entity.Entity.RemovalReason.DISCARDED));
	}

	private int simulatedCapes() {
		return context.computeOnClient(minecraft -> GlintCapes.get().simulatedCapes());
	}

	private void wavyCapes(boolean on) {
		context.runOnClient(minecraft -> {
			for (dev.glintclient.config.Setting<?> setting : GlintCapes.get().settings()) {
				if (setting.id().equals("wavy")) {
					((dev.glintclient.config.BoolSetting) setting).set(on);
				}
			}
		});
	}

	// --------------------------------------------------------------- helpers

	private static void check(boolean condition, String what) {
		if (!condition) {
			throw new AssertionError("Expected: " + what);
		}
	}

	private Feature feature(String id) {
		for (Feature feature : GlintClient.get().features().all()) {
			if (feature.id.equals(id)) {
				return feature;
			}
		}
		throw new AssertionError("No feature " + id);
	}

	private Object screen() {
		return context.computeOnClient(minecraft -> minecraft.gui.screen());
	}

	private int[] guiSize() {
		return context.computeOnClient(minecraft -> new int[] {
				minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getGuiScaledHeight()});
	}

	/** An element's on-screen x, y, width and height. Measured on the client thread, as text widths need the game's font. */
	private int[] bounds(HudElement element) {
		return context.computeOnClient(minecraft -> {
			int screenWidth = minecraft.getWindow().getGuiScaledWidth();
			int screenHeight = minecraft.getWindow().getGuiScaledHeight();
			int w = element.scaledWidth();
			int h = element.scaledHeight();
			return new int[] {HudLayout.left(element.position, screenWidth, w), HudLayout.top(element.position, screenHeight, h), w, h};
		});
	}

	/**
	 * Toggle sprint and sneak through the game's own keys, the HUD line, the sprint toggle
	 * kept through a respawn, and the creative flight boost. Everything is put back after.
	 */
	private void sprintAndSneak(TestSingleplayerContext singleplayer) {
		SprintSneak sprint = (SprintSneak) feature("sprint");
		check(!sprint.isEnabled(), "sprint and sneak is off until turned on");
		double[] home = context.computeOnClient(minecraft -> new double[] {
				minecraft.player.getX(), minecraft.player.getY(), minecraft.player.getZ(),
				minecraft.player.getYRot(), minecraft.player.getXRot()});
		String mode = context.computeOnClient(minecraft -> minecraft.gameMode.getPlayerMode().getName());
		singleplayer.getServer().runCommand("gamemode creative @p");
		context.waitTicks(5);
		check(sprint.line().isEmpty(), "switched off, nothing is on the HUD");

		openMenu();
		filterTo("qol");
		settle();
		clickOn("card:sprint");
		settle();
		clickOn("header#toggle");
		check(sprint.isEnabled(), "the switch on the page turns it on");
		context.waitTicks(3);
		check(((Integer) 1).equals(context.computeOnClient(minecraft -> ((dev.glintclient.config.ChoiceSetting<?>) sprint.find("sprint-mode")).index())),
				"the page shows the game's sprint option, which starts as Hold");
		set(sprint, "sprint-mode", 0);
		set(sprint, "sneak-mode", 0);
		check(context.computeOnClient(minecraft -> minecraft.options.toggleSprint().get() && minecraft.options.toggleCrouch().get()),
				"choosing Toggle sets the game's own options");
		context.waitTicks(4);
		context.takeScreenshot("140-sprint-page");
		context.setScreen(() -> null);
		context.waitTicks(5);

		// Sprint: one press of the game's sprint key, then walk.
		context.getInput().pressKey(InputConstants.KEY_LCONTROL);
		context.waitTicks(2);
		check(context.computeOnClient(minecraft -> minecraft.options.keySprint.isDown()), "one press leaves sprint on");
		check("[Sprinting (Toggled)]".equals(sprint.line()), "the HUD says sprint is toggled, got " + sprint.line());
		context.getInput().holdKey(InputConstants.KEY_W);
		context.waitTicks(6);
		check(context.computeOnClient(minecraft -> minecraft.player.isSprinting()), "walking forward sprints");
		context.takeScreenshot("141-sprint-toggled");
		context.getInput().releaseKey(InputConstants.KEY_W);
		context.waitTicks(5);

		// Death and respawn. Through the death screen the game puts the toggle back by
		// itself; with immediate respawn it drops it. Glint makes both follow the setting.
		killAndRespawn(singleplayer);
		check(context.computeOnClient(minecraft -> minecraft.options.keySprint.isDown()), "sprint is still toggled after a respawn");
		singleplayer.getServer().runCommand("gamerule immediate_respawn true");
		singleplayer.getServer().runCommand("kill @p");
		context.waitTicks(40);
		check(screen() == null, "immediate respawn shows no death screen");
		check(context.computeOnClient(minecraft -> minecraft.options.keySprint.isDown()), "and after an immediate respawn");
		singleplayer.getServer().runCommand("gamerule immediate_respawn false");
		set(sprint, "keep-sprint", false);
		killAndRespawn(singleplayer);
		check(!context.computeOnClient(minecraft -> minecraft.options.keySprint.isDown()), "with the option off it is dropped");
		set(sprint, "keep-sprint", true);
		context.getInput().pressKey(InputConstants.KEY_LCONTROL);
		context.waitTicks(2);
		context.getInput().pressKey(InputConstants.KEY_LCONTROL);
		context.waitTicks(2);
		check(!context.computeOnClient(minecraft -> minecraft.options.keySprint.isDown()), "sprint is off before the sneak check");

		// Sneak, with the text changed.
		context.runOnClient(minecraft -> ((dev.glintclient.config.TextSetting) sprint.find("sneak-toggled-text")).set("Sneaky"));
		context.getInput().pressKey(InputConstants.KEY_LSHIFT);
		context.waitTicks(4);
		check(context.computeOnClient(minecraft -> minecraft.player.isShiftKeyDown()), "one press leaves sneak on");
		check("Sneaky".equals(sprint.line()), "the HUD shows the changed sneak text, got " + sprint.line());
		context.takeScreenshot("142-sneak-toggled");
		context.getInput().pressKey(InputConstants.KEY_LSHIFT);
		context.waitTicks(4);
		check(sprint.line().isEmpty(), "and nothing once sneak is off again, got " + sprint.line());
		context.runOnClient(minecraft -> sprint.find("sneak-toggled-text").reset());

		// Creative flight: the usual sprint-flying speed, then three times it.
		context.runOnClient(minecraft -> {
			minecraft.player.setXRot(0f);
			minecraft.player.getAbilities().flying = true;
			minecraft.player.onUpdateAbilities();
			minecraft.player.setPos(minecraft.player.getX(), minecraft.player.getY() + 30, minecraft.player.getZ());
		});
		context.getInput().pressKey(InputConstants.KEY_LCONTROL);
		context.getInput().holdKey(InputConstants.KEY_W);
		context.waitTicks(40);
		double usual = flySpeed();
		check("[Flying]".equals(sprint.line()), "the HUD says flying, got " + sprint.line());
		set(sprint, "fly-boost", true);
		set(sprint, "fly-multiplier", 3f);
		context.waitTicks(40);
		double boosted = flySpeed();
		check(boosted > usual * 2.5 && boosted < usual * 3.5, "the boost triples the flying speed: " + usual + " to " + boosted);
		check("[Flying (Boost)]".equals(sprint.line()), "the HUD says boosted, got " + sprint.line());
		context.takeScreenshot("143-fly-boost");
		context.getInput().releaseKey(InputConstants.KEY_W);
		context.getInput().pressKey(InputConstants.KEY_LCONTROL);

		// The switch keys: bound from the page, they flip the game's toggle or hold option.
		set(sprint, "fly-boost", false);
		context.runOnClient(minecraft -> ((dev.glintclient.config.KeySetting) sprint.find("sprint-key")).set("key.keyboard.g"));
		context.waitTicks(2);
		check(context.computeOnClient(minecraft -> minecraft.options.toggleSprint().get()), "sprint is on Toggle");
		context.getInput().pressKey(InputConstants.KEY_G);
		context.waitTicks(3);
		check(context.computeOnClient(minecraft -> !minecraft.options.toggleSprint().get() && !minecraft.options.keySprint.isDown()),
				"the switch key puts sprint on Hold and lets it go");
		check(((Integer) 1).equals(context.computeOnClient(minecraft -> ((dev.glintclient.config.ChoiceSetting<?>) sprint.find("sprint-mode")).index())),
				"and the page shows Hold");
		context.takeScreenshot("144-sprint-switched-to-hold");
		context.getInput().pressKey(InputConstants.KEY_G);
		context.waitTicks(3);
		check(context.computeOnClient(minecraft -> minecraft.options.toggleSprint().get()), "and again, back on Toggle");
		context.runOnClient(minecraft -> ((dev.glintclient.config.KeySetting) sprint.find("sprint-key")).set(dev.glintclient.config.KeySetting.NONE));

		// Put everything back.
		set(sprint, "fly-multiplier", 2f);
		set(sprint, "sprint-mode", 1);
		set(sprint, "sneak-mode", 1);
		check(context.computeOnClient(minecraft -> !minecraft.options.toggleSprint().get() && !minecraft.options.keySprint.isDown()),
				"back on Hold, the key is let go");
		context.runOnClient(minecraft -> {
			sprint.enabled.set(false);
			minecraft.player.getAbilities().flying = false;
			minecraft.player.onUpdateAbilities();
		});
		singleplayer.getServer().runCommand("gamemode " + mode + " @p");
		singleplayer.getServer().runCommand(String.format(java.util.Locale.ROOT, "tp @p %.3f %.3f %.3f %.1f %.1f",
				home[0], home[1], home[2], home[3], home[4]));
		context.waitTicks(20);
	}

	/**
	 * The performance tweaks must give exactly what the game would have: the air test
	 * against the game's own collision search, remembered text against text ordered
	 * afresh, and the F3 screen and rain drawn with them on.
	 */
	private void performanceTweaks(TestSingleplayerContext singleplayer) {
		dev.glintclient.features.Performance performance = (dev.glintclient.features.Performance) feature("performance");
		check(performance.isEnabled(), "the performance tweaks are on unless turned off");
		check(context.computeOnClient(minecraft -> dev.glintclient.perf.Tweaks.master), "and the switch reaches them");

		// A few awkward blocks beside the player: taller than a block, thinner, see-through, nothing to hit.
		int[] at = context.computeOnClient(minecraft -> new int[] {minecraft.player.getBlockX(), minecraft.player.getBlockY(), minecraft.player.getBlockZ()});
		String[] blocks = {"oak_fence", "stone_slab", "glass", "short_grass", "cobblestone_wall", "oak_stairs", "torch", "stone"};
		for (int i = 0; i < blocks.length; i++) {
			singleplayer.getServer().runCommand("setblock " + (at[0] + 2 + i % 4) + " " + (at[1] + i / 4) + " " + (at[2] + 2) + " minecraft:" + blocks[i]);
		}
		context.waitTicks(10);
		int[] counts = context.computeOnClient(minecraft -> {
			java.util.Random random = new java.util.Random(26);
			int clear = 0;
			int wrong = 0;
			for (int i = 0; i < 20000; i++) {
				double x = at[0] + random.nextDouble() * 8 - 1;
				double y = at[1] + random.nextDouble() * 5 - 1.5;
				double z = at[2] + random.nextDouble() * 5;
				double half = 0.05 + random.nextDouble() * 0.2;
				net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(x - half, y, z - half, x + half, y + half * 2, z + half);
				net.minecraft.world.phys.Vec3 movement = new net.minecraft.world.phys.Vec3(
						random.nextDouble() - 0.5, random.nextDouble() - 0.5, random.nextDouble() - 0.5);
				if (dev.glintclient.perf.Tweaks.onlyAir(minecraft.level, box, movement)) {
					clear++;
					net.minecraft.world.phys.Vec3 moved = net.minecraft.world.entity.Entity.collideBoundingBox(
							net.minecraft.world.phys.shapes.CollisionContext.positionContext(y), movement, box, minecraft.level, List.of());
					if (!moved.equals(movement)) {
						wrong++;
					}
				}
			}
			return new int[] {clear, wrong};
		});
		check(counts[1] == 0, "a box the air test lets through is never stopped by the game's own search: " + counts[1] + " of " + counts[0] + " were");
		check(counts[0] > 2000 && counts[0] < 19000, "and the test says both yes and no: " + counts[0] + " of 20000 clear");
		for (int i = 0; i < blocks.length; i++) {
			singleplayer.getServer().runCommand("setblock " + (at[0] + 2 + i % 4) + " " + (at[1] + i / 4) + " " + (at[2] + 2) + " minecraft:air");
		}
		singleplayer.getServer().runCommand("kill @e[type=item]");

		// Remembered text is the text the game would have ordered, right-to-left included.
		String[] texts = {"119 FPS", "", "\u05E9\u05DC\u05D5\u05DD world", "\u00A7aGreen \u00A7lbold\u00A7r plain", "\u0645\u0631\u062D\u0628\u0627 123"};
		for (String text : texts) {
			String[] drawn = context.computeOnClient(minecraft -> {
				net.minecraft.locale.Language language = net.minecraft.locale.Language.getInstance();
				net.minecraft.network.chat.FormattedText given = net.minecraft.network.chat.FormattedText.of(text);
				dev.glintclient.perf.Tweaks.TextOrder.of(language, text, given);
				return new String[] {spell(dev.glintclient.perf.Tweaks.TextOrder.of(language, text, given)), spell(language.getVisualOrder(given))};
			});
			check(drawn[0].equals(drawn[1]), "remembered text is drawn as the game orders it: " + drawn[0] + " and " + drawn[1]);
		}

		// Laid-out text: a HUD's strings are laid out once and handed out again, and none laid
		// out before the game rebuilt its fonts is ever handed out after.
		boolean fpsWasOn = context.computeOnClient(minecraft -> {
			boolean on = feature("fps").isEnabled();
			feature("fps").enabled.set(true);
			return on;
		});
		context.waitTicks(10);
		long reusedBefore = context.computeOnClient(minecraft -> dev.glintclient.perf.Tweaks.TextOrder.reused);
		context.waitTicks(10);
		long reusedAfter = context.computeOnClient(minecraft -> dev.glintclient.perf.Tweaks.TextOrder.reused);
		check(reusedAfter > reusedBefore, "text drawn again in the same place is not laid out again: " + reusedBefore + " then " + reusedAfter);
		context.takeScreenshot("169a-text-kept");
		Object[] kept = context.computeOnClient(minecraft -> {
			net.minecraft.locale.Language language = net.minecraft.locale.Language.getInstance();
			String text = "kept text";
			dev.glintclient.perf.Tweaks.TextOrder.Remembered remembered =
					(dev.glintclient.perf.Tweaks.TextOrder.Remembered) dev.glintclient.perf.Tweaks.TextOrder.of(language, text, net.minecraft.network.chat.FormattedText.of(text));
			Object layout = minecraft.font.prepareText(remembered, 3f, 4f, 0xFFFFFFFF, false, false, 0);
			remembered.keep(layout, minecraft.font, 3f, 4f, 0xFFFFFFFF, false, false, 0);
			boolean same = remembered.laidOut(minecraft.font, 3f, 4f, 0xFFFFFFFF, false, false, 0) == layout;
			boolean moved = remembered.laidOut(minecraft.font, 5f, 4f, 0xFFFFFFFF, false, false, 0) == null;
			boolean recolored = remembered.laidOut(minecraft.font, 3f, 4f, 0xFFFF0000, false, false, 0) == null;
			String coded = "\u00A7kscrambled";
			dev.glintclient.perf.Tweaks.TextOrder.Remembered withCode =
					(dev.glintclient.perf.Tweaks.TextOrder.Remembered) dev.glintclient.perf.Tweaks.TextOrder.of(language, coded, net.minecraft.network.chat.FormattedText.of(coded));
			withCode.keep(layout, minecraft.font, 3f, 4f, 0xFFFFFFFF, false, false, 0);
			boolean codeLeftOut = withCode.laidOut(minecraft.font, 3f, 4f, 0xFFFFFFFF, false, false, 0) == null;
			// The font option the game rebuilds its fonts for.
			minecraft.options.forceUnicodeFont().set(true);
			boolean dropped = remembered.laidOut(minecraft.font, 3f, 4f, 0xFFFFFFFF, false, false, 0) == null;
			return new Object[] {same, moved, recolored, codeLeftOut, dropped};
		});
		check((Boolean) kept[0], "a layout is handed out again for the same string, place, color and font");
		check((Boolean) kept[1] && (Boolean) kept[2], "and not for another place or another color");
		check((Boolean) kept[3], "text with a formatting code is never kept: its letters may be scrambled afresh each time");
		check((Boolean) kept[4], "and nothing kept is handed out once the game has rebuilt its fonts");
		context.waitTicks(10);
		context.takeScreenshot("169b-text-other-font");
		context.runOnClient(minecraft -> minecraft.options.forceUnicodeFont().set(false));
		context.waitTicks(10);
		context.takeScreenshot("169c-text-font-back");
		context.runOnClient(minecraft -> feature("fps").enabled.set(fpsWasOn));

		// The F3 screen and rain, drawn with the tweaks on.
		context.getInput().pressKey(InputConstants.KEY_F3);
		context.waitTicks(20);
		context.takeScreenshot("170-f3-with-tweaks");
		context.getInput().pressKey(InputConstants.KEY_F3);
		singleplayer.getServer().runCommand("weather rain");
		context.waitTicks(60);
		context.takeScreenshot("171-rain-with-tweaks");
		singleplayer.getServer().runCommand("weather clear");
		context.waitTicks(40);
	}

	/**
	 * Freecam: the camera flies while the player stands still and does nothing, it stops
	 * when the player is hurt, blocks can stop it; and on a server the question is asked
	 * first, with each of its three answers.
	 */
	private void freecam(TestSingleplayerContext singleplayer) {
		dev.glintclient.features.Freecam freecam = (dev.glintclient.features.Freecam) feature("freecam");
		dev.glintclient.permit.ServerPermissions permissions = dev.glintclient.permit.ServerPermissions.get();
		check(!freecam.isEnabled(), "freecam is off until turned on");
		singleplayer.getServer().runCommand("gamemode creative @p");
		context.runOnClient(minecraft -> {
			minecraft.player.setXRot(10f);
			minecraft.player.getInventory().setSelectedSlot(0);
		});
		double[] home = playerPlace();

		openMenu();
		filterTo("qol");
		settle();
		clickOn("card:freecam");
		settle();
		clickOn("header#toggle");
		check(freecam.isEnabled(), "the switch on the page turns it on");
		context.runOnClient(minecraft -> ((dev.glintclient.config.KeySetting) freecam.find("key")).set("key.keyboard.g"));
		context.waitTicks(4);
		context.takeScreenshot("180-freecam-page");
		context.setScreen(() -> null);
		context.waitTicks(4);

		// In singleplayer nothing is asked: the key starts it.
		context.getInput().pressKey(InputConstants.KEY_G);
		context.waitTicks(3);
		check(dev.glintclient.features.Freecam.flying() && screen() == null, "in singleplayer the key starts freecam without asking");
		check("[Freecam 10 b/s]".equals(freecam.line()), "the HUD says so, got " + freecam.line());
		// Straight back a little: the player is in front of the camera.
		context.getInput().holdKey(InputConstants.KEY_S);
		context.waitTicks(8);
		context.getInput().releaseKey(InputConstants.KEY_S);
		context.waitTicks(10);
		context.takeScreenshot("181-freecam-behind-the-player");
		// Then further back and up.
		context.getInput().holdKey(InputConstants.KEY_S);
		context.getInput().holdKey(InputConstants.KEY_SPACE);
		context.waitTicks(16);
		context.getInput().releaseKey(InputConstants.KEY_S);
		context.getInput().releaseKey(InputConstants.KEY_SPACE);
		context.waitTicks(10);
		double[] after = playerPlace();
		check(Math.abs(after[0] - home[0]) < 1e-6 && Math.abs(after[1] - home[1]) < 1e-6 && Math.abs(after[2] - home[2]) < 1e-6
				&& after[3] == home[3] && after[4] == home[4], "the player has not moved or turned");
		double away = context.computeOnClient(minecraft -> minecraft.gameRenderer.mainCamera().position().distanceTo(minecraft.player.getEyePosition()));
		check(away > 5, "the camera has flown off, " + away + " blocks");
		context.getInput().moveCursor(0, 60);
		context.waitTicks(3);
		check(playerPlace()[4] == home[4], "the mouse turns the camera, not the player");

		// Nothing the player could do gets through.
		check(context.computeOnClient(minecraft -> minecraft.hitResult.getType() == net.minecraft.world.phys.HitResult.Type.MISS),
				"the crosshair points at nothing");
		context.getInput().pressKey(InputConstants.KEY_3);
		context.getInput().scroll(1);
		context.waitTicks(3);
		check(context.computeOnClient(minecraft -> minecraft.player.getInventory().getSelectedSlot()) == 0, "slot keys and the wheel don't change the slot");
		check("[Freecam 11 b/s]".equals(freecam.line()), "the wheel changes the fly speed, got " + freecam.line());
		set(freecam, "speed", 10f);
		context.getInput().holdMouseFor(InputConstants.MOUSE_BUTTON_LEFT, 6);
		context.waitTicks(8);
		check(context.computeOnClient(minecraft -> !minecraft.player.isSwinging()), "and a click doesn't swing the arm");

		// Blocks: flown through, or stopped by them.
		context.getInput().holdKey(InputConstants.KEY_LSHIFT);
		context.waitTicks(40);
		context.getInput().releaseKey(InputConstants.KEY_LSHIFT);
		context.waitTicks(6);
		double under = context.computeOnClient(minecraft -> minecraft.gameRenderer.mainCamera().position().y);
		check(under < home[1] - 2, "it flies through the ground, down to " + under);
		context.getInput().pressKey(InputConstants.KEY_G);
		context.waitTicks(3);
		check(!dev.glintclient.features.Freecam.flying(), "the key stops it");
		check(context.computeOnClient(minecraft -> minecraft.gameRenderer.mainCamera().position().distanceTo(minecraft.player.getEyePosition())) < 0.01,
				"and the camera is back at the player's eyes");
		set(freecam, "blocks", 1);
		context.getInput().pressKey(InputConstants.KEY_G);
		context.waitTicks(3);
		context.getInput().holdKey(InputConstants.KEY_LSHIFT);
		context.waitTicks(40);
		context.getInput().releaseKey(InputConstants.KEY_LSHIFT);
		context.waitTicks(6);
		double above = context.computeOnClient(minecraft -> minecraft.gameRenderer.mainCamera().position().y);
		check(above > home[1] - 0.01 && above < home[1] + 0.5, "stopped by blocks, it rests on the ground at " + above);
		set(freecam, "blocks", 0);
		context.getInput().pressKey(InputConstants.KEY_LSHIFT);

		// Hurt: straight back.
		singleplayer.getServer().runCommand("gamemode survival @p");
		context.waitTicks(5);
		check(dev.glintclient.features.Freecam.flying(), "still flying before being hurt");
		singleplayer.getServer().runCommand("damage @p 2");
		context.waitTicks(10);
		check(!dev.glintclient.features.Freecam.flying(), "taking damage stops freecam");
		singleplayer.getServer().runCommand("gamemode creative @p");
		context.waitTicks(5);
		context.getInput().pressKey(InputConstants.KEY_3);
		context.waitTicks(3);
		check(context.computeOnClient(minecraft -> minecraft.player.getInventory().getSelectedSlot()) == 2, "and the slot keys work again");
		context.runOnClient(minecraft -> minecraft.player.getInventory().setSelectedSlot(0));

		// On a server: asked first. Not now, until the server is left.
		context.runOnClient(minecraft -> dev.glintclient.permit.ServerPermissions.pretendServer = "play.example.net");
		context.getInput().pressKey(InputConstants.KEY_G);
		context.waitTicks(4);
		check(screen() instanceof dev.glintclient.ui.PermissionScreen && !dev.glintclient.features.Freecam.flying(), "on a server the key asks first");
		context.takeScreenshot("182-permission-question");
		context.runOnClient(minecraft -> ((dev.glintclient.ui.PermissionScreen) minecraft.gui.screen()).answer(1));
		context.waitTicks(3);
		check(screen() == null && !dev.glintclient.features.Freecam.flying(), "Not now: nothing starts");
		context.getInput().pressKey(InputConstants.KEY_G);
		context.waitTicks(4);
		check(screen() == null && !dev.glintclient.features.Freecam.flying(), "and the key does nothing for the rest of the visit");
		check("Not allowed here".equals(context.computeOnClient(minecraft -> freecam.cardNote()))
				&& "Not allowed on this server.".equals(context.computeOnClient(minecraft -> freecam.notice())), "the card and the page say it is not allowed here");
		openMenu();
		filterTo("qol");
		settle();
		context.takeScreenshot("183-freecam-card-not-allowed");
		context.setScreen(() -> null);
		context.waitTicks(3);

		// Joined again: asked again. Escape is Not now too. Then Never.
		context.runOnClient(minecraft -> permissions.left());
		context.getInput().pressKey(InputConstants.KEY_G);
		context.waitTicks(4);
		check(screen() instanceof dev.glintclient.ui.PermissionScreen, "after rejoining it asks again");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(3);
		check(permissions.access("play.example.net") == dev.glintclient.permit.ServerPermissions.Access.NOT_NOW, "Escape is Not now");
		context.runOnClient(minecraft -> permissions.left());
		context.getInput().pressKey(InputConstants.KEY_G);
		context.waitTicks(4);
		context.runOnClient(minecraft -> ((dev.glintclient.ui.PermissionScreen) minecraft.gui.screen()).answer(2));
		context.waitTicks(3);
		context.runOnClient(minecraft -> permissions.left());
		context.getInput().pressKey(InputConstants.KEY_G);
		context.waitTicks(4);
		check(screen() == null && !dev.glintclient.features.Freecam.flying(), "Never: not asked again, even after rejoining");
		check(GlintClient.get().settings().neverServers.rules().size() == 1, "and the server is on the Never list");

		// The list is on the Settings page; taking the server off it means being asked again. Allow by the button.
		openMenu();
		clickOn("nav:settings");
		settle();
		clickOn("row:never-servers#text:0");
		context.waitTicks(4);
		context.takeScreenshot("184-settings-restricted-lists");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		clickOn("row:never-servers#remove:0");
		check(GlintClient.get().settings().neverServers.rules().isEmpty(), "the list can be edited in the menu");
		context.setScreen(() -> null);
		context.waitTicks(3);
		context.getInput().pressKey(InputConstants.KEY_G);
		context.waitTicks(4);
		check(screen() instanceof dev.glintclient.ui.PermissionScreen, "off the list, it asks again");
		int[] window = guiSize();
		click(window[0] / 2 - 106, window[1] / 2 + 24);
		context.waitTicks(4);
		check(screen() == null && dev.glintclient.features.Freecam.flying(), "Allow starts freecam at once");
		check(GlintClient.get().settings().allowedServers.rules().size() == 1
				&& GlintClient.get().settings().allowedServers.rules().get(0).text.equals("play.example.net"), "and the server is on the Allowed list");
		check(context.computeOnClient(minecraft -> freecam.cardNote()) == null, "the card has nothing to warn about");
		// Taken off the list while flying: it stops.
		context.runOnClient(minecraft -> GlintClient.get().settings().allowedServers.reset());
		context.waitTicks(3);
		check(!dev.glintclient.features.Freecam.flying(), "taken off the Allowed list while flying, freecam stops");

		// Put everything back.
		context.runOnClient(minecraft -> {
			dev.glintclient.permit.ServerPermissions.pretendServer = null;
			permissions.left();
			GlintClient.get().settings().allowedServers.reset();
			GlintClient.get().settings().neverServers.reset();
			((dev.glintclient.config.KeySetting) freecam.find("key")).set(dev.glintclient.config.KeySetting.NONE);
			freecam.enabled.set(false);
		});
		context.waitTicks(5);
	}

	/**
	 * The autoclicker: each way of switching it on, its paces, the attack cooldown, the
	 * pause while a screen is open, the item filter, the stop timer, and the permission
	 * question on a server. Also the keybind box: a mouse button binds, Escape unbinds.
	 */
	private void autoClicker(TestSingleplayerContext singleplayer) {
		dev.glintclient.features.AutoClicker clicker = (dev.glintclient.features.AutoClicker) feature("autoclicker");
		dev.glintclient.permit.ServerPermissions permissions = dev.glintclient.permit.ServerPermissions.get();
		dev.glintclient.config.KeySetting key = (dev.glintclient.config.KeySetting) clicker.find("key");
		check(!clicker.isEnabled(), "the autoclicker is off until turned on");
		singleplayer.getServer().runCommand("gamemode creative @p");
		singleplayer.getServer().runCommand("clear @p");
		context.runOnClient(minecraft -> {
			minecraft.player.setXRot(0f);
			minecraft.player.getInventory().setSelectedSlot(0);
		});
		context.waitTicks(5);

		// The keybind box, for every Glint key: a mouse button binds, Escape unbinds.
		openMenu();
		filterTo("qol");
		settle();
		clickOn("card:autoclicker");
		settle();
		clickOn("header#toggle");
		check(clicker.isEnabled(), "the switch on the page turns it on");
		clickOn("row:key#control");
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitTicks(2);
		check("key.mouse.right".equals(key.get()), "a mouse button pressed in the box becomes the binding, got " + key.get());
		clickOn("row:key#control");
		context.getInput().pressKey(InputConstants.KEY_H);
		context.waitTicks(2);
		check("key.keyboard.h".equals(key.get()), "a key does too, got " + key.get());
		context.waitTicks(4);
		context.takeScreenshot("190-autoclicker-page");
		clickOn("row:key#control");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(4);
		check(!key.isBound() && screen() instanceof MenuScreen, "Escape in the box unbinds it and stays in the menu, got " + key.get());
		check(context.computeOnClient(minecraft -> net.minecraft.client.KeyMapping.get("key.glintclient.autoclicker").isUnbound()), "and the game's binding is cleared with it");
		context.takeScreenshot("191-key-not-bound");
		context.runOnClient(minecraft -> key.set("key.keyboard.h"));
		context.setScreen(() -> null);
		context.waitTicks(4);

		// Held: clicks while the key is down, ten a second, and not otherwise.
		set(clicker, "cooldown", false);
		context.waitTicks(10);
		check(clicksMade(clicker) == 0 && !clicker.running(), "nothing is clicked until the key is held");
		context.getInput().holdKey(InputConstants.KEY_H);
		context.waitTicks(40);
		long held = clicksMade(clicker);
		check(held >= 18 && held <= 22, "ten clicks a second while the key is held: " + held + " in two seconds");
		check("[Autoclicker 10 CPS]".equals(clicker.line()), "the HUD says so, got " + clicker.line());
		check(context.computeOnClient(minecraft -> minecraft.player.isSwinging()), "and the arm swings as for a real click");
		context.takeScreenshot("192-autoclicker-held");
		// A screen open: paused.
		context.getInput().pressKey(InputConstants.KEY_E);
		context.waitTicks(6);
		long before = clicksMade(clicker);
		context.waitTicks(20);
		check(clicksMade(clicker) == before, "nothing is clicked while the inventory is open");
		context.setScreen(() -> null);
		context.getInput().releaseKey(InputConstants.KEY_H);
		context.waitTicks(6);
		before = clicksMade(clicker);
		context.waitTicks(20);
		check(clicksMade(clicker) == before && clicker.line().isEmpty(), "and stops when the key is let go");

		// Toggled by the key; the attack cooldown; the item filter.
		set(clicker, "activation", 1);
		set(clicker, "cps", 20f);
		set(clicker, "cooldown", true);
		context.getInput().pressKey(InputConstants.KEY_H);
		context.waitTicks(4);
		check(clicker.running(), "one press turns it on");
		context.getInput().pressKey(InputConstants.KEY_E);
		context.waitTicks(6);
		before = clicksMade(clicker);
		context.waitTicks(20);
		check(clicksMade(clicker) == before && "[Autoclicker paused]".equals(clicker.line()),
				"toggled on, it pauses while the inventory is open and says so, got " + clicker.line());
		context.setScreen(() -> null);
		context.waitTicks(6);
		check(clicker.running(), "and carries on when it closes");
		before = clicksMade(clicker);
		context.waitTicks(40);
		long cooled = clicksMade(clicker) - before;
		check(cooled >= 4 && cooled <= 14, "waiting for the attack meter, far fewer than twenty a second land: " + cooled + " in two seconds");
		set(clicker, "cooldown", false);
		set(clicker, "holding", 1);
		context.waitTicks(4);
		before = clicksMade(clicker);
		context.waitTicks(20);
		check(clicksMade(clicker) == before, "only while holding a sword: nothing with an empty hand");
		singleplayer.getServer().runCommand("give @p minecraft:iron_sword");
		context.waitTicks(10);
		before = clicksMade(clicker);
		context.waitTicks(20);
		check(clicksMade(clicker) - before >= 18, "and twenty a second with one in hand: " + (clicksMade(clicker) - before));
		set(clicker, "holding", 0);
		// Exceptions: the button lists the held item, and it never clicks with that in hand.
		dev.glintclient.config.RulesSetting exceptions = (dev.glintclient.config.RulesSetting) clicker.find("exceptions");
		context.runOnClient(minecraft -> ((dev.glintclient.config.ActionSetting) clicker.find("add-held")).press(0));
		context.waitTicks(4);
		check(context.computeOnClient(minecraft -> exceptions.rules().size() == 1 && "iron_sword".equals(exceptions.rules().get(0).text)),
				"\"Add the held item\" lists the sword in hand");
		before = clicksMade(clicker);
		context.waitTicks(20);
		check(clicksMade(clicker) == before && "[Autoclicker paused]".equals(clicker.line()),
				"nothing is clicked with an excepted item in hand, and the HUD says paused, got " + clicker.line());
		context.runOnClient(minecraft -> exceptions.setText(0, "Diamond Sword"));
		context.waitTicks(4);
		before = clicksMade(clicker);
		context.waitTicks(20);
		check(clicksMade(clicker) - before >= 18, "another item on the list doesn't stop it: " + (clicksMade(clicker) - before));
		context.runOnClient(minecraft -> exceptions.setText(0, "Iron Sword"));
		context.waitTicks(4);
		before = clicksMade(clicker);
		context.waitTicks(20);
		check(clicksMade(clicker) == before, "an exception by the item's name works too");
		context.runOnClient(minecraft -> exceptions.remove(0));
		context.waitTicks(4);
		check(clicker.running(), "and it carries on once the exception is removed");
		context.getInput().pressKey(InputConstants.KEY_H);
		context.waitTicks(4);
		check(!clicker.running(), "another press turns it off");

		// Always on, right clicks, one every half second: blocks get placed.
		singleplayer.getServer().runCommand("clear @p");
		singleplayer.getServer().runCommand("give @p minecraft:stone 64");
		context.runOnClient(minecraft -> minecraft.player.setXRot(70f));
		set(clicker, "clicks", 1);
		set(clicker, "pace", 1);
		set(clicker, "interval", 0.5f);
		context.waitTicks(10);
		before = clicksMade(clicker);
		set(clicker, "activation", 2);
		context.waitTicks(41);
		long slow = clicksMade(clicker) - before;
		check(slow >= 4 && slow <= 6, "always on, one click every half second: " + slow + " in two seconds");
		check("[Autoclicker every 0.5 s]".equals(clicker.line()), "the HUD gives the pace, got " + clicker.line());
		int stone = context.computeOnClient(minecraft -> {
			int found = 0;
			net.minecraft.core.BlockPos feet = minecraft.player.blockPosition();
			for (net.minecraft.core.BlockPos pos : net.minecraft.core.BlockPos.betweenClosed(feet.offset(-3, 0, -3), feet.offset(3, 4, 3))) {
				if (minecraft.level.getBlockState(pos).is(net.minecraft.world.level.block.Blocks.STONE)) {
					found++;
				}
			}
			return found;
		});
		check(stone >= 1, "the right clicks placed stone, as real ones would: " + stone + " blocks");
		context.takeScreenshot("193-autoclicker-placing");

		// The stop timer, with the smallest setting stood in for by its tick count.
		set(clicker, "pace", 0);
		set(clicker, "cps", 20f);
		set(clicker, "clicks", 0);
		set(clicker, "stop-after", true);
		check(context.computeOnClient(minecraft -> clicker.stopTicks()) == 12000, "ten minutes is twelve thousand ticks");
		set(clicker, "stop-after", false);
		set(clicker, "activation", 0);
		context.runOnClient(minecraft -> minecraft.player.setXRot(0f));
		singleplayer.getServer().runCommand("clear @p");
		singleplayer.getServer().runCommand("fill ~-4 ~ ~-4 ~4 ~5 ~4 minecraft:air replace minecraft:stone");

		fastClicksAndCombos(clicker);

		// On a server: the key asks first, and Never means nothing happens.
		context.runOnClient(minecraft -> dev.glintclient.permit.ServerPermissions.pretendServer = "play.example.net");
		context.getInput().pressKey(InputConstants.KEY_H);
		context.waitTicks(4);
		check(screen() instanceof dev.glintclient.ui.PermissionScreen, "on a server the key asks first");
		context.runOnClient(minecraft -> ((dev.glintclient.ui.PermissionScreen) minecraft.gui.screen()).answer(2));
		context.waitTicks(3);
		before = clicksMade(clicker);
		context.getInput().holdKey(InputConstants.KEY_H);
		context.waitTicks(20);
		context.getInput().releaseKey(InputConstants.KEY_H);
		check(clicksMade(clicker) == before && screen() == null, "Never: holding the key does nothing and nothing is asked");
		check("Not allowed on this server.".equals(context.computeOnClient(minecraft -> clicker.notice())), "and the page says so");
		context.runOnClient(minecraft -> permissions.allow("play.example.net"));
		context.getInput().holdKey(InputConstants.KEY_H);
		context.waitTicks(20);
		context.getInput().releaseKey(InputConstants.KEY_H);
		check(clicksMade(clicker) - before >= 18, "allowed, it clicks there");

		// Put everything back.
		context.runOnClient(minecraft -> {
			dev.glintclient.permit.ServerPermissions.pretendServer = null;
			permissions.left();
			GlintClient.get().settings().allowedServers.reset();
			GlintClient.get().settings().neverServers.reset();
			for (dev.glintclient.config.Setting<?> setting : clicker.settings()) {
				setting.reset();
			}
			clicker.enabled.set(false);
		});
		context.waitTicks(5);
	}

	/**
	 * Key combinations in the keybind box (a modifier with a key or a mouse button, or a
	 * modifier by itself), a dropdown as wide as its longest option, and the fast-click
	 * keys: on, holding the mouse button clicks; off, it doesn't; a combination needs its
	 * modifier.
	 */
	private void fastClicksAndCombos(dev.glintclient.features.AutoClicker clicker) {
		dev.glintclient.config.KeySetting fastLeft = (dev.glintclient.config.KeySetting) clicker.find("fast-left-key");
		dev.glintclient.config.KeySetting fastRight = (dev.glintclient.config.KeySetting) clicker.find("fast-right-key");
		openMenu();
		filterTo("qol");
		settle();
		clickOn("card:autoclicker");
		settle();

		// A dropdown shows every option in full, wider than its box where it has to be.
		clickOn("row:activation#control");
		context.waitTicks(4);
		int[] box = at("row:activation#control");
		int[] option = at("dropdown#1");
		int longest = context.computeOnClient(minecraft -> dev.glintclient.ui.Smooth.font(minecraft).width("The key turns it on and off"));
		// The box is 92 menu units wide, so its width in screen units gives the scale.
		check(option != null && option[2] * 92.0 / box[2] >= longest + 8 - 1,
				"the open dropdown fits its longest option: " + (option == null ? "none" : option[2] + " for a " + box[2] + " box, text " + longest));
		context.takeScreenshot("194-dropdown-full-width");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(3);

		// Alt held with a key: a combination.
		clickOn("row:fast-left-key#control");
		context.getInput().holdKey(InputConstants.KEY_LALT);
		context.waitTicks(2);
		context.getInput().pressKey(InputConstants.KEY_G);
		context.getInput().releaseKey(InputConstants.KEY_LALT);
		context.waitTicks(3);
		check("alt+key.keyboard.g".equals(fastLeft.get()), "Alt and G bind as a combination, got " + fastLeft.get());
		check("Alt + G".equals(fastLeft.describe(name -> context.computeOnClient(minecraft ->
				InputConstants.getKey(name).getDisplayName().getString()))), "and it reads Alt + G");
		// Ctrl held with a mouse button.
		clickOn("row:fast-right-key#control");
		context.getInput().holdKey(InputConstants.KEY_LCONTROL);
		context.waitTicks(2);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_MIDDLE);
		context.getInput().releaseKey(InputConstants.KEY_LCONTROL);
		context.waitTicks(3);
		check("ctrl+key.mouse.middle".equals(fastRight.get()), "Ctrl and a mouse button bind as a combination, got " + fastRight.get());
		context.takeScreenshot("195-key-combinations");
		// A modifier pressed and let go by itself is the binding on its own.
		clickOn("row:fast-right-key#control");
		context.getInput().pressKey(InputConstants.KEY_RSHIFT);
		context.waitTicks(3);
		check("key.keyboard.right.shift".equals(fastRight.get()), "a modifier alone binds by itself, got " + fastRight.get());
		check(screen() instanceof MenuScreen, "and the menu stays open");
		context.runOnClient(minecraft -> fastRight.set("key.keyboard.j"));
		context.setScreen(() -> null);
		context.waitTicks(4);
		check(context.computeOnClient(minecraft -> net.minecraft.client.KeyMapping.get("key.glintclient.fast_left_click").saveString()).equals("key.keyboard.g"),
				"the game's binding has the key, and the combination's Alt is checked by Glint");

		// Without Alt, G does nothing; with it, fast left clicking turns on.
		context.getInput().pressKey(InputConstants.KEY_G);
		context.waitTicks(3);
		check(!context.computeOnClient(minecraft -> clicker.fastClicking(true)), "G alone doesn't work a binding of Alt + G");
		context.getInput().holdKey(InputConstants.KEY_LALT);
		context.waitTicks(2);
		context.getInput().pressKey(InputConstants.KEY_G);
		context.waitTicks(2);
		context.getInput().releaseKey(InputConstants.KEY_LALT);
		context.waitTicks(2);
		check(context.computeOnClient(minecraft -> clicker.fastClicking(true)), "Alt + G turns fast left clicking on");
		long before = clicksMade(clicker);
		context.waitTicks(20);
		check(clicksMade(clicker) == before, "on, but nothing is clicked until the attack button is held");
		context.getInput().holdMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitTicks(40);
		long fast = clicksMade(clicker) - before;
		context.takeScreenshot("196-fast-left-click");
		context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_LEFT);
		check(fast >= 34 && fast <= 41, "holding left click, twenty clicks a second: " + fast + " in two seconds");
		context.waitTicks(4);
		before = clicksMade(clicker);
		context.waitTicks(20);
		check(clicksMade(clicker) == before, "and they stop when it is let go");
		context.getInput().holdKey(InputConstants.KEY_LALT);
		context.waitTicks(2);
		context.getInput().pressKey(InputConstants.KEY_G);
		context.waitTicks(2);
		context.getInput().releaseKey(InputConstants.KEY_LALT);
		context.waitTicks(2);
		check(!context.computeOnClient(minecraft -> clicker.fastClicking(true)), "Alt + G again turns it off");
		context.getInput().holdMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitTicks(20);
		context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_LEFT);
		check(clicksMade(clicker) == before, "off, holding left click is just a held click");

		// The right button the same way, with a plain key.
		context.getInput().pressKey(InputConstants.KEY_J);
		context.waitTicks(3);
		check(context.computeOnClient(minecraft -> clicker.fastClicking(false)), "J turns fast right clicking on");
		before = clicksMade(clicker);
		context.getInput().holdMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitTicks(20);
		context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		long right = clicksMade(clicker) - before;
		check(right >= 15 && right <= 21, "holding right click clicks fast too: " + right + " in a second");
		context.getInput().pressKey(InputConstants.KEY_J);
		context.waitTicks(3);
		check(!context.computeOnClient(minecraft -> clicker.fastClicking(false)), "and J turns it off");

		// Bound to Alt + Right Click itself: the automatic right clicks must not count as
		// presses of the binding and switch it straight back off while Alt is still held.
		context.runOnClient(minecraft -> fastRight.set("alt+key.mouse.right"));
		context.waitTicks(3);
		context.getInput().holdKey(InputConstants.KEY_LALT);
		context.waitTicks(2);
		before = clicksMade(clicker);
		context.getInput().holdMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitTicks(30);
		check(context.computeOnClient(minecraft -> clicker.fastClicking(false)),
				"Alt + Right Click turns fast right on, and its own clicks don't turn it back off");
		context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		long altRight = clicksMade(clicker) - before;
		check(altRight >= 20, "and holding the button with Alt still down clicks: " + altRight + " in a second and a half");
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitTicks(3);
		context.getInput().releaseKey(InputConstants.KEY_LALT);
		check(!context.computeOnClient(minecraft -> clicker.fastClicking(false)), "a second Alt + Right Click turns it off");

		// Sticky clicking: one key, then a click picks the button, which keeps clicking untouched.
		dev.glintclient.config.KeySetting sticky = (dev.glintclient.config.KeySetting) clicker.find("sticky-key");
		context.runOnClient(minecraft -> sticky.set("key.keyboard.k"));
		context.waitTicks(3);
		context.getInput().pressKey(InputConstants.KEY_K);
		context.waitTicks(3);
		check(context.computeOnClient(minecraft -> clicker.sticky()) == dev.glintclient.features.AutoClicker.Sticky.ARMED,
				"the sticky key waits for a mouse button");
		before = clicksMade(clicker);
		context.waitTicks(10);
		check(clicksMade(clicker) == before, "and clicks nothing until one is clicked");
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitTicks(3);
		check(context.computeOnClient(minecraft -> clicker.sticky()) == dev.glintclient.features.AutoClicker.Sticky.LEFT, "one left click picks the left button");
		before = clicksMade(clicker);
		context.waitTicks(20);
		long stuck = clicksMade(clicker) - before;
		check(stuck >= 17, "it keeps clicking left with nothing held: " + stuck + " in a second");
		context.takeScreenshot("197-sticky-click");
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitTicks(3);
		check(context.computeOnClient(minecraft -> clicker.sticky()) == dev.glintclient.features.AutoClicker.Sticky.RIGHT, "a right click switches it to the right button");
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitTicks(3);
		check(context.computeOnClient(minecraft -> clicker.sticky()) == dev.glintclient.features.AutoClicker.Sticky.OFF, "the same button again stops it");
		before = clicksMade(clicker);
		context.waitTicks(10);
		check(clicksMade(clicker) == before, "and nothing more is clicked");
		// Its key on a mouse button: that press arms it without also picking the button.
		context.runOnClient(minecraft -> sticky.set("alt+key.mouse.right"));
		context.waitTicks(3);
		context.getInput().holdKey(InputConstants.KEY_LALT);
		context.waitTicks(2);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitTicks(3);
		context.getInput().releaseKey(InputConstants.KEY_LALT);
		check(context.computeOnClient(minecraft -> clicker.sticky()) == dev.glintclient.features.AutoClicker.Sticky.ARMED,
				"Alt + Right Click as the sticky key arms it; that right click doesn't pick the button");
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitTicks(3);
		check(context.computeOnClient(minecraft -> clicker.sticky()) == dev.glintclient.features.AutoClicker.Sticky.RIGHT, "the next right click does");
		context.getInput().holdKey(InputConstants.KEY_LALT);
		context.waitTicks(2);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitTicks(3);
		context.getInput().releaseKey(InputConstants.KEY_LALT);
		check(context.computeOnClient(minecraft -> clicker.sticky()) == dev.glintclient.features.AutoClicker.Sticky.OFF, "and the key again stops it");
		context.runOnClient(minecraft -> {
			fastLeft.reset();
			fastRight.reset();
			sticky.reset();
		});
		context.waitTicks(3);
	}

	private long clicksMade(dev.glintclient.features.AutoClicker clicker) {
		return context.computeOnClient(minecraft -> clicker.clicksMade());
	}

	/** The player's position, yaw and pitch. */
	private double[] playerPlace() {
		return context.computeOnClient(minecraft -> new double[] {
				minecraft.player.getX(), minecraft.player.getY(), minecraft.player.getZ(), minecraft.player.getYRot(), minecraft.player.getXRot()});
	}

	/** What a piece of ordered text draws, letter by letter with each letter's style. */
	private static String spell(net.minecraft.util.FormattedCharSequence text) {
		StringBuilder out = new StringBuilder();
		text.accept((index, style, codePoint) -> {
			out.appendCodePoint(codePoint).append(style.isBold() ? "b" : "").append(style.getColor() == null ? "" : style.getColor().toString()).append('|');
			return true;
		});
		return out.toString();
	}

	/**
	 * Chat tweaks: a filter made in the menu, then messages put into the chat to be
	 * hidden, stacked, stamped and highlighted, and more than a hundred of them kept.
	 */
	private void chatTweaks() {
		ChatTweaks tweaks = (ChatTweaks) feature("chat-tweaks");
		check(!tweaks.isEnabled(), "chat tweaks is off until turned on");
		context.runOnClient(minecraft -> minecraft.gui.hud.getChat().clearMessages(true));
		say("same");
		say("same");
		check(chatLines().size() == 2, "switched off, repeats are left alone");

		openMenu();
		filterTo("qol");
		settle();
		clickOn("card:chat-tweaks");
		settle();
		clickOn("header#toggle");
		check(tweaks.isEnabled(), "the switch on the page turns it on");
		dev.glintclient.config.RulesSetting filters = (dev.glintclient.config.RulesSetting) tweaks.find("filters");
		clickOn("row:filters#add");
		context.getInput().typeChars("buy now");
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(2);
		check(filters.rules().size() == 1 && filters.rules().get(0).text.equals("buy now"), "a filter typed in the menu is kept");
		clickOn("row:filters#add");
		context.getInput().typeChars("gone");
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(2);
		clickOn("row:filters#remove:1");
		check(filters.rules().size() == 1, "and a rule can be removed");
		clickOn("row:filters#kind:0");
		context.waitTicks(4);
		context.takeScreenshot("150-chat-tweaks-filters");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(2);
		context.runOnClient(minecraft -> ((dev.glintclient.config.RulesSetting) tweaks.find("words")).add(
				dev.glintclient.config.RulesSetting.Kind.CONTAINS, "diamonds", ""));
		clickOn("row:words#text:0");
		context.waitTicks(4);
		context.takeScreenshot("151-chat-tweaks-words");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.setScreen(() -> null);
		context.waitTicks(4);

		// Filters and stacking.
		context.runOnClient(minecraft -> minecraft.gui.hud.getChat().clearMessages(true));
		int hidden = tweaks.hiddenCount();
		say("BUY NOW cheap swords");
		check(chatLines().isEmpty() && tweaks.hiddenCount() == hidden + 1, "a message that matches a filter is not shown");
		say("hello");
		say("hello");
		say("something else");
		say("hello");
		List<String> lines = chatLines();
		check(lines.size() == 2 && lines.get(0).equals("hello (x3)") && lines.get(1).equals("something else"),
				"repeats stack on the newest copy, got " + lines);
		set(tweaks, "consecutive", true);
		say("something else");
		say("something else");
		say("hello");
		lines = chatLines();
		check(lines.size() == 4 && lines.get(0).equals("hello") && lines.get(1).equals("something else (x2)")
				&& lines.get(2).equals("hello (x3)"),
				"only in a row: a repeat after something else starts again, got " + lines);
		set(tweaks, "consecutive", false);

		// The time in front, and a highlighted word.
		set(tweaks, "timestamps", true);
		say("<Steve> I found diamonds here");
		String newest = chatLines().get(0);
		check(newest.matches("\\[\\d\\d:\\d\\d\\] <Steve> I found diamonds here"), "the time goes in front, got " + newest);
		check(context.computeOnClient(minecraft -> {
			int[] colored = {0};
			chat(minecraft).get(0).content().visitWithoutResult((style, text) -> {
				if (text.equals("diamonds") && style.getColor() != null && style.getColor().getValue() == 0xF2C14E) {
					colored[0]++;
				}
				return java.util.Optional.empty();
			}, net.minecraft.network.chat.Style.EMPTY);
			return colored[0] == 1;
		}), "the chosen word is in the highlight color");
		say("<Steve> I found diamonds here");
		check(chatLines().get(0).endsWith("here (x2)"), "a stamped message still stacks, got " + chatLines().get(0));
		context.waitTicks(4);
		context.takeScreenshot("152-chat-tweaked");

		// The sender's name in its own color, apart from the words: the test player is in the tab list.
		set(tweaks, "name-color-on", true);
		String me = context.computeOnClient(minecraft -> minecraft.getUser().getName());
		say("<" + me + "> I also found diamonds");
		check(context.computeOnClient(minecraft -> {
			int[] colored = {0, 0};
			chat(minecraft).get(0).content().visitWithoutResult((style, text) -> {
				int color = style.getColor() == null ? -1 : style.getColor().getValue();
				if (text.equals(me) && color == 0x55C8FF) {
					colored[0]++;
				} else if (text.equals("diamonds") && color == 0xF2C14E) {
					colored[1]++;
				} else if (color == 0x55C8FF) {
					colored[0] += 10;
				}
				return java.util.Optional.empty();
			}, net.minecraft.network.chat.Style.EMPTY);
			return colored[0] == 1 && colored[1] == 1;
		}), "the sender's name has the name color, and only the name");
		say("<Nobody> hello");
		context.waitTicks(4);
		context.takeScreenshot("161-chat-name-color");
		set(tweaks, "name-color-on", false);

		// More than the game's hundred messages.
		set(tweaks, "timestamps", false);
		for (int i = 0; i < 150; i++) {
			say("line " + i);
		}
		check(chatLines().size() > 150, "more than a hundred messages are kept, got " + chatLines().size());

		// Put everything back.
		context.runOnClient(minecraft -> {
			tweaks.find("filters").reset();
			tweaks.find("words").reset();
			tweaks.enabled.set(false);
			minecraft.gui.hud.getChat().clearMessages(true);
		});
		say("after");
		say("after");
		check(chatLines().size() == 2, "switched off again, nothing is changed");

		// Leaving a world: the game empties the chat there; with the setting on it is kept.
		context.runOnClient(minecraft -> tweaks.enabled.set(true));
		say("said before leaving");
		context.runOnClient(minecraft -> minecraft.gui.hud.onDisconnected());
		check(chatLines().contains("said before leaving"), "the chat is kept through leaving a world");
		set(tweaks, "keep-on-leave", false);
		context.runOnClient(minecraft -> minecraft.gui.hud.onDisconnected());
		check(chatLines().isEmpty(), "with the setting off the game empties it as usual");
		set(tweaks, "keep-on-leave", true);
		context.runOnClient(minecraft -> tweaks.enabled.set(false));
		context.runOnClient(minecraft -> minecraft.gui.hud.getChat().clearMessages(true));
	}

	/**
	 * The chat feature: a tab made in the menu, the tab bar on the chat screen, a message
	 * sent with a shortcut and the tab's prefix, an alias, and
	 * the background color and width.
	 */
	private void chatTabsAndInput() {
		Chat chat = (Chat) feature("chat");
		check(!chat.isEnabled(), "chat is off until turned on");
		context.runOnClient(minecraft -> minecraft.gui.hud.getChat().clearMessages(true));

		openMenu();
		filterTo("qol");
		settle();
		clickOn("card:chat");
		settle();
		clickOn("header#toggle");
		check(chat.isEnabled(), "the switch on the page turns it on");
		dev.glintclient.config.RulesSetting tabs = (dev.glintclient.config.RulesSetting) chat.find("tabs");
		// A tab typed in: its name, Tab, what it is sent with, Tab, the text to match.
		clickOn("row:tabs#add");
		context.getInput().typeChars("Trade");
		context.getInput().pressKey(InputConstants.KEY_TAB);
		context.getInput().typeChars("/me [Trade]");
		context.getInput().pressKey(InputConstants.KEY_TAB);
		context.getInput().typeChars("[trade]");
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(2);
		check(tabs.rules().size() == 1 && tabs.rules().get(0).name.equals("Trade") && tabs.rules().get(0).extra.equals("/me [Trade]")
				&& tabs.rules().get(0).text.equals("[trade]"), "a tab typed in the menu is kept");
		context.runOnClient(minecraft -> {
			tabs.add(dev.glintclient.config.RulesSetting.Kind.REGEX, "joined|left", "", "Joins");
			((dev.glintclient.config.RulesSetting) chat.find("shortcuts")).add(dev.glintclient.config.RulesSetting.Kind.CONTAINS, ":gg:", "good game");
			((dev.glintclient.config.RulesSetting) chat.find("aliases")).add(dev.glintclient.config.RulesSetting.Kind.CONTAINS, "/wave", "/me waves");
		});
		context.waitTicks(4);
		context.takeScreenshot("153-chat-tabs-page");
		clickOn("row:shortcuts#text:0");
		context.waitTicks(4);
		context.takeScreenshot("154-chat-shortcuts-page");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.setScreen(() -> null);
		context.waitTicks(4);

		say("[Trade] selling a pickaxe");
		say("just chatting");
		say("Steve joined the game");
		check(shownChatLines() == 3, "All shows everything");

		// The tab bar on the chat screen.
		context.getInput().pressKey(InputConstants.KEY_T);
		context.waitTicks(6);
		check(screen() instanceof net.minecraft.client.gui.screens.ChatScreen, "T opens the chat");
		int[] trade = tabButton("Trade");
		check(trade != null && tabButton(null) != null && tabButton("Joins") != null, "the chat screen has a button for All and each tab");
		context.takeScreenshot("155-chat-tab-all");
		click(trade[0] + trade[2] / 2, trade[1] + trade[3] / 2);
		context.waitTicks(4);
		check("Trade".equals(chat.tab()) && shownChatLines() == 1, "the Trade tab shows only its messages, got " + shownChatLines() + " on tab " + chat.tab());
		say("another chat line");
		say("[trade] buying wood");
		check(shownChatLines() == 2, "a new message is drawn only if the tab has it");
		context.takeScreenshot("156-chat-tab-trade");

		// Sent from the tab: the shortcut is replaced and the tab's prefix goes in front.
		context.getInput().typeChars("hi :gg:");
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(20);
		check(chatLines().stream().anyMatch(line -> line.contains("[Trade] hi good game")),
				"the message went out with the shortcut and the prefix, got " + chatLines().get(0));
		check(context.computeOnClient(minecraft -> minecraft.gui.hud.getChat().getRecentChat().peekLast()).equals("hi :gg:"),
				"the input history has it as typed");

		// An alias, from All.
		context.getInput().pressKey(InputConstants.KEY_T);
		context.waitTicks(6);
		int[] all = tabButton(null);
		click(all[0] + all[2] / 2, all[1] + all[3] / 2);
		context.waitTicks(4);
		check(chat.tab() == null && shownChatLines() == chatLines().size(), "All shows everything again");
		context.getInput().typeChars("/wave hello");
		context.getInput().pressKey(InputConstants.KEY_RETURN);
		context.waitTicks(20);
		check(chatLines().get(0).contains("waves hello"), "the alias ran its command, got " + chatLines().get(0));

		// The look: a background color, and the game's own width.
		context.runOnClient(minecraft -> ((ColorSetting) chat.find("background")).set(0xC0203860));
		int widthBefore = context.computeOnClient(minecraft ->
				net.minecraft.client.gui.components.ChatComponent.getWidth(minecraft.options.chatWidth().get()));
		set(chat, "width", 200f);
		check(context.computeOnClient(minecraft ->
				net.minecraft.client.gui.components.ChatComponent.getWidth(minecraft.options.chatWidth().get())) == 200,
				"the width slider sets the game's chat width");
		say("a long line that has to wrap now that the chat is only two hundred pixels wide");
		context.waitTicks(4);
		context.takeScreenshot("157-chat-look");

		// Put everything back.
		set(chat, "width", (float) widthBefore);
		context.runOnClient(minecraft -> {
			chat.find("background").reset();
			chat.find("tabs").reset();
			chat.find("shortcuts").reset();
			chat.find("aliases").reset();
			chat.enabled.set(false);
			minecraft.gui.hud.getChat().clearMessages(true);
		});
	}

	/**
	 * The chat feature's extras: a new message fading in, the copy buttons and right-click
	 * on the chat screen, messages copied as a picture, and a player's head.
	 */
	private void chatCopyHeadsAndMotion() {
		Chat chat = (Chat) feature("chat");
		context.runOnClient(minecraft -> {
			minecraft.gui.hud.getChat().clearMessages(true);
			chat.enabled.set(true);
		});
		say("first line");
		say("second \u00A7acolored\u00A7r line");
		context.waitTicks(10);

		// Motion: the newest message starts faded and low, and settles.
		say("third line");
		float[] moving = context.computeOnClient(minecraft -> new float[] {chat.fade(chat(minecraft).get(0)), chat.slide()});
		check(moving[0] < 1f && moving[1] > 0f, "a new message starts faded and low, got " + moving[0] + " and " + moving[1]);
		context.waitTicks(10);
		check(context.computeOnClient(minecraft -> chat.fade(chat(minecraft).get(0)) == 1f && chat.slide() == 0f), "and has settled half a second later");

		// Copying, on the chat screen.
		context.getInput().pressKey(InputConstants.KEY_T);
		context.waitTicks(8);
		int[] second = messageBounds(1);
		check(second != null, "the chat says where its second message is");
		moveCursor(second[0] + 20, second[1] + second[3] / 2);
		context.waitTicks(3);
		context.takeScreenshot("158-chat-copy-buttons");
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
		context.waitTicks(2);
		check("second colored line".equals(clipboard()), "right-click copies the message without its codes, got " + clipboard());
		set(chat, "strip-codes", false);
		// The copy button is the second from the right end of the message.
		click(second[0] + second[2] - 16, second[1] + second[3] / 2);
		check("second \u00A7acolored\u00A7r line".equals(clipboard()), "the copy button copies it, codes and all when asked, got " + clipboard());
		set(chat, "strip-codes", true);

		// As a picture: the button at the right end.
		int before = context.computeOnClient(minecraft -> dev.glintclient.ui.ChatOverlay.pictures());
		moveCursor(second[0] + second[2] - 6, second[1] + second[3] / 2);
		context.waitTicks(3);
		context.takeScreenshot("159-chat-picture-button");
		click(second[0] + second[2] - 6, second[1] + second[3] / 2);
		context.waitTicks(10);
		check(context.computeOnClient(minecraft -> dev.glintclient.ui.ChatOverlay.pictures()) == before + 1, "the picture button takes a picture of the message");
		if (dev.glintclient.features.ImageClipboard.supported()) {
			check(dev.glintclient.features.ImageClipboard.holdsImage(), "and on Windows it is on the clipboard");
		}
		context.setScreen(() -> null);
		context.waitTicks(4);

		// Heads: the test player is in the tab list, so a message from them gets their face.
		set(chat, "heads", true);
		String me = context.computeOnClient(minecraft -> minecraft.getUser().getName());
		say("<" + me + "> hello from me");
		say("<Nobody> hello from someone unknown");
		check(context.computeOnClient(minecraft -> chat.head(chat(minecraft).get(1)) != null && chat.head(chat(minecraft).get(0)) == null),
				"a message from a player in the tab list has their head; others have none");
		context.waitTicks(10);
		context.takeScreenshot("160-chat-heads");

		// Put everything back.
		context.runOnClient(minecraft -> {
			chat.find("heads").reset();
			chat.enabled.set(false);
			minecraft.gui.hud.getChat().clearMessages(true);
		});
	}

	/** Where the chat draws a message (0 is the newest), in GUI pixels, or null if it is out of view. */
	private int[] messageBounds(int index) {
		return context.computeOnClient(minecraft -> {
			int[] out = new int[4];
			dev.glintclient.features.ChatView view = (dev.glintclient.features.ChatView) minecraft.gui.hud.getChat();
			return view.glintclient$bounds(chat(minecraft).get(index), minecraft.getWindow().getGuiScaledHeight(), out) ? out : null;
		});
	}

	private String clipboard() {
		return context.computeOnClient(minecraft -> minecraft.keyboardHandler.getClipboard());
	}

	/** Where the chat screen's button for a tab is (null for All), or null if there is none. */
	private int[] tabButton(String tab) {
		return context.computeOnClient(minecraft -> {
			for (net.minecraft.client.gui.components.events.GuiEventListener child : minecraft.gui.screen().children()) {
				if (child instanceof dev.glintclient.ui.ChatTabs.Tab button && java.util.Objects.equals(button.tab(), tab)) {
					return new int[] {button.getX(), button.getY(), button.getWidth(), button.getHeight()};
				}
			}
			return null;
		});
	}

	/** How many messages the chat is drawing: those whose last line is among the lines it keeps for that. */
	private int shownChatLines() {
		return context.computeOnClient(minecraft -> {
			try {
				java.lang.reflect.Field field = net.minecraft.client.gui.components.ChatComponent.class.getDeclaredField("trimmedMessages");
				field.setAccessible(true);
				List<?> lines = (List<?>) field.get(minecraft.gui.hud.getChat());
				return (int) lines.stream().filter(line -> ((net.minecraft.client.multiplayer.chat.GuiMessage.Line) line).endOfEntry()).count();
			} catch (ReflectiveOperationException e) {
				throw new AssertionError(e);
			}
		});
	}

	private void say(String text) {
		context.runOnClient(minecraft -> minecraft.gui.hud.getChat().addClientSystemMessage(net.minecraft.network.chat.Component.literal(text)));
	}

	/** The chat's messages, newest first. The game has no way to ask for them. */
	@SuppressWarnings("unchecked")
	private static List<net.minecraft.client.multiplayer.chat.GuiMessage> chat(net.minecraft.client.Minecraft minecraft) {
		try {
			java.lang.reflect.Field field = net.minecraft.client.gui.components.ChatComponent.class.getDeclaredField("allMessages");
			field.setAccessible(true);
			return (List<net.minecraft.client.multiplayer.chat.GuiMessage>) field.get(minecraft.gui.hud.getChat());
		} catch (ReflectiveOperationException e) {
			throw new AssertionError(e);
		}
	}

	private List<String> chatLines() {
		return context.computeOnClient(minecraft -> chat(minecraft).stream().map(message -> message.content().getString()).toList());
	}

	private double flySpeed() {
		return context.computeOnClient(minecraft -> minecraft.player.getDeltaMovement().horizontalDistance());
	}

	private void killAndRespawn(TestSingleplayerContext singleplayer) {
		singleplayer.getServer().runCommand("kill @p");
		context.waitTicks(30);
		check(screen() instanceof net.minecraft.client.gui.screens.DeathScreen, "the death screen shows");
		context.runOnClient(minecraft -> minecraft.player.respawn());
		context.waitTicks(30);
		if (screen() != null) {
			context.setScreen(() -> null);
		}
		context.waitTicks(10);
	}

	/** The Mods page, on one of its filters. */
	private void filterTo(String name) {
		clickOn("nav:mods");
		settle();
		clickOn("chip:" + name);
		settle();
	}

	/** The menu is a window over what it was opened from, in each of its looks. */
	private void looksAndWindow() {
		context.setScreen(() -> new net.minecraft.client.gui.screens.TitleScreen());
		context.waitTicks(6);
		// Glint's sounds are ones the game knows, and the title screen's music is Glint's track.
		for (dev.glintclient.ui.UiSounds.Effect effect : dev.glintclient.ui.UiSounds.Effect.values()) {
			String name = "ui." + effect.name().toLowerCase(java.util.Locale.ROOT);
			check(context.computeOnClient(minecraft -> minecraft.getSoundManager().getSoundEvent(GlintClient.id(name)) != null),
					"the game has Glint's sound " + name);
		}
		check(context.computeOnClient(minecraft -> minecraft.getSoundManager().getSoundEvent(GlintClient.id("music.title")) != null
				&& minecraft.getSoundManager().getSoundEvent(GlintClient.id("music.menu")) != null
				&& minecraft.getSituationalMusic() == null),
				"Glint's two tracks are known to the game, and its own menu music is held back");
		// The player's own setup: the game's Music slider at nothing. Glint's track plays all the same.
		context.runOnClient(minecraft -> minecraft.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MUSIC).set(0.0));
		context.waitTicks(60);
		float titleLevel = context.computeOnClient(minecraft -> dev.glintclient.ui.UiSounds.titleLevel());
		check(titleLevel > 0.3f, "the title screen's track is playing with the Music slider at nothing, level " + titleLevel);
		check(context.computeOnClient(minecraft -> dev.glintclient.ui.UiSounds.menuLevel()) < 0f, "no menu chord with the menu shut");
		check(dev.glintclient.ui.UiSounds.forLabel("selectWorld.delete", "Supprimer") == dev.glintclient.ui.UiSounds.Effect.REMOVE
				&& dev.glintclient.ui.UiSounds.forLabel("gui.back", "Back") == dev.glintclient.ui.UiSounds.Effect.CLOSE
				&& dev.glintclient.ui.UiSounds.forLabel("menu.returnToGame", "Back to Game") == dev.glintclient.ui.UiSounds.Effect.CLOSE
				&& dev.glintclient.ui.UiSounds.forLabel("menu.options", "Options...") == dev.glintclient.ui.UiSounds.Effect.OPEN
				&& dev.glintclient.ui.UiSounds.forLabel(null, "Open settings") == dev.glintclient.ui.UiSounds.Effect.OPEN
				&& dev.glintclient.ui.UiSounds.forLabel(null, "Reset to defaults") == dev.glintclient.ui.UiSounds.Effect.REMOVE
				&& dev.glintclient.ui.UiSounds.forLabel("selectServer.add", "Add Server") == dev.glintclient.ui.UiSounds.Effect.CONFIRM
				&& dev.glintclient.ui.UiSounds.forLabel(null, "Address") == dev.glintclient.ui.UiSounds.Effect.CLICK,
				"a button sounds like what it does");
		clickTitle("glint");
		settle();
		context.waitTicks(40);
		float menuLevel = context.computeOnClient(minecraft -> dev.glintclient.ui.UiSounds.menuLevel());
		float ducked = context.computeOnClient(minecraft -> dev.glintclient.ui.UiSounds.titleLevel());
		check(menuLevel > 0.2f, "the menu's chord plays while the menu is open, level " + menuLevel);
		check(ducked == 0f, "the title's track waits, silent, behind the menu's chord, level " + ducked);
		context.runOnClient(minecraft -> minecraft.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MUSIC).set(1.0));
		int[] screen = guiSize();
		int[] panel = menu(MenuScreen::panel);
		check(panel[2] < screen[0] && panel[3] < screen[1] && panel[0] > 0 && panel[1] > 0,
				"the menu is a window with the title screen showing around it, got " + java.util.Arrays.toString(panel)
						+ " in " + java.util.Arrays.toString(screen));
		check(glintTitleShown() || screen() instanceof MenuScreen, "over the title screen");
		clickOn("group:mods");
		context.waitTicks(3);
		check(at("nav:pinned") == null && at("nav:theme") != null, "a group of the sidebar folds away");
		clickOn("group:mods");
		context.waitTicks(3);
		check(at("nav:pinned") != null, "and comes back");
		// The pictures are taken in a window the size people play in; the test's own is the smallest the game allows.
		context.runOnClient(minecraft -> minecraft.getWindow().setWindowed(1600, 900));
		context.waitTicks(10);
		settle();
		screen = guiSize();
		panel = menu(MenuScreen::panel);
		check(panel[2] <= screen[0] * 0.75f && panel[3] <= screen[1] * 0.78f,
				"in a window of ordinary size the menu takes up about two thirds of it, got " + java.util.Arrays.toString(panel)
						+ " in " + java.util.Arrays.toString(screen));
		clickOn("nav:theme");
		settle();
		check(at("looks") != null && at("row:own-accent") != null && at("row:next-background") != null,
				"Theme has the looks, the accent and the backgrounds");
		for (dev.glintclient.theme.Theme.Look look : dev.glintclient.theme.Theme.Look.values()) {
			clickOn("looks#" + look.name().toLowerCase(java.util.Locale.ROOT));
			context.waitTicks(8);
			check(GlintClient.get().settings().menuTheme.get() == look, "a click on a look wears it: " + look);
			settle();
			context.takeScreenshot("06a-look-" + look.name().toLowerCase(java.util.Locale.ROOT) + "-theme");
			filterTo("all");
			context.takeScreenshot("06b-look-" + look.name().toLowerCase(java.util.Locale.ROOT) + "-mods");
			clickOn("nav:theme");
			settle();
		}
		clickOn("looks#dark");
		context.waitTicks(8);
		settle();
		// The text face: Inter unless Figtree is picked, and the menu is laid out in it at once.
		check(at("row:menu-font") != null, "Theme has the font");
		String sample = "The quick brown fox jumps over the lazy dog";
		int inter = context.computeOnClient(minecraft -> dev.glintclient.ui.Smooth.font(minecraft).width(sample));
		context.runOnClient(minecraft -> GlintClient.get().settings().menuFont.set(dev.glintclient.theme.Theme.Typeface.FIGTREE));
		context.waitTicks(8);
		settle();
		int figtree = context.computeOnClient(minecraft -> dev.glintclient.ui.Smooth.font(minecraft).width(sample));
		check(figtree != inter, "the menu measures in Figtree once it is picked, got " + inter + " and " + figtree);
		context.takeScreenshot("06c-font-figtree-theme");
		filterTo("all");
		context.takeScreenshot("06d-font-figtree-mods");
		clickOn("nav:theme");
		settle();
		clickOn("looks#minecraft");
		context.waitTicks(8);
		settle();
		check(at("row:menu-font") == null, "the game's own font leaves no face to pick");
		clickOn("looks#dark");
		context.waitTicks(8);
		settle();
		context.runOnClient(minecraft -> GlintClient.get().settings().menuFont.set(dev.glintclient.theme.Theme.Typeface.INTER));
		context.waitTicks(8);
		settle();
		// An accent of the game's own.
		int before = dev.glintclient.theme.Theme.ACCENT;
		clickOn("row:own-accent#control");
		context.waitTicks(3);
		context.runOnClient(minecraft -> GlintClient.get().settings().accent.set(0xFF4FD6CB));
		context.waitTicks(3);
		check(dev.glintclient.theme.Theme.ACCENT == 0xFF4FD6CB, "an accent picked in the game is used by the game");
		context.takeScreenshot("06c-own-accent");
		clickOn("row:own-accent#control");
		context.waitTicks(3);
		check(dev.glintclient.theme.Theme.ACCENT == before, "and switching it off goes back to the launcher's");
		// A click beside the window puts it away.
		click(2, 2);
		context.waitTicks(4);
		check(!(screen() instanceof MenuScreen), "a click outside the window closes it");
		context.runOnClient(minecraft -> minecraft.getWindow().setWindowed(854, 480));
		context.waitTicks(10);
	}

	/** Where a pause menu button is, or null. */
	private int[] pauseButton(String key) {
		return context.computeOnClient(minecraft -> dev.glintclient.ui.title.ScreenSkin.locate(minecraft.gui.screen(), key));
	}

	private void reopenPause() {
		context.setScreen(() -> new net.minecraft.client.gui.screens.PauseScreen(true));
		context.waitTicks(8);
	}

	/**
	 * The pause menu's layouts and what can be switched on each. Called with a world open,
	 * the layout on Centered and a feature pinned; leaves every setting as it found it.
	 */
	private void pauseStyles() {
		dev.glintclient.features.GlintSettings settings = GlintClient.get().settings();
		int middleX = context.computeOnClient(minecraft -> minecraft.getWindow().getGuiScaledWidth()) / 2;
		int middleY = context.computeOnClient(minecraft -> minecraft.getWindow().getGuiScaledHeight()) / 2;

		// Centered: one column, each button under the one before, the lesser ones small in the corner.
		reopenPause();
		int[] back = pauseButton("menu.returnToGame");
		int[] glint = pauseButton("glint");
		int[] options = pauseButton("menu.options");
		int[] leave = pauseButton("menu.returnToMenu");
		int[] advancements = pauseButton("gui.advancements");
		check(back != null && glint != null && options != null && leave != null
				&& back[0] == glint[0] && glint[0] == options[0] && options[0] == leave[0]
				&& back[1] < glint[1] && glint[1] < options[1] && options[1] < leave[1],
				"centered, the pause menu is one column: back, Glint mods, options, leave");
		check(advancements != null && advancements[3] < back[3] && advancements[0] > back[0] + back[2] && advancements[1] > leave[1],
				"and Advancements is a small button in the bottom right corner");
		check(pauseButton("pin:card:fps") != null, "with what is pinned at the top right");

		// Not under the cursor: the stack is in the middle as a whole.
		set(settings, "pause-leave-middle", false);
		reopenPause();
		back = pauseButton("menu.returnToGame");
		leave = pauseButton("menu.returnToMenu");
		check(back != null && leave != null && back[1] < middleY && leave[1] + leave[3] > middleY
				&& !(leave[1] <= middleY && middleY < leave[1] + leave[3] && back[1] + 3 * back[3] < middleY - leave[3]),
				"with the leave button not held under the cursor, the column sits around the middle");
		context.takeScreenshot("06e-pause-centered-group");
		set(settings, "pause-leave-middle", true);

		// Sizes: small is narrower and shorter than large.
		set(settings, "pause-size", 0);
		reopenPause();
		int[] smallBack = pauseButton("menu.returnToGame");
		context.takeScreenshot("06e-pause-centered-small");
		set(settings, "pause-size", 2);
		reopenPause();
		int[] largeBack = pauseButton("menu.returnToGame");
		context.takeScreenshot("06e-pause-centered-large");
		check(smallBack != null && largeBack != null && smallBack[2] < largeBack[2] && smallBack[3] < largeBack[3],
				"the button size setting makes the pause menu's buttons smaller and larger");
		set(settings, "pause-size", 1);

		// Each thing around the column can be taken away.
		set(settings, "pause-extras", false);
		set(settings, "pause-pins", false);
		set(settings, "pause-logo", false);
		set(settings, "pause-icons", false);
		set(settings, "pause-background", 2);
		reopenPause();
		check(pauseButton("gui.advancements") == null && pauseButton("pin:card:fps") == null
				&& pauseButton("menu.returnToGame") != null && pauseButton("menu.options") != null && pauseButton("glint") != null,
				"with the lesser buttons and pins switched off, only the four main buttons are left");
		context.takeScreenshot("06e-pause-centered-bare");
		set(settings, "pause-extras", true);
		set(settings, "pause-pins", true);
		set(settings, "pause-logo", true);
		set(settings, "pause-icons", true);
		set(settings, "pause-background", 0);
		reopenPause();
		check(pauseButton("gui.advancements") != null && pauseButton("pin:card:fps") != null, "switched back on, they return");

		// Compact: four small buttons, options beside Glint mods, leave under the cursor.
		set(settings, "pause-layout", 2);
		int scaleBefore = context.computeOnClient(minecraft -> minecraft.options.guiScale().get());
		for (int guiScale : new int[] {2, 3, 4}) {
			context.runOnClient(minecraft -> {
				minecraft.options.guiScale().set(guiScale);
				minecraft.resizeGui();
			});
			reopenPause();
			check(context.computeOnClient(minecraft -> {
				net.minecraft.client.gui.screens.Screen pause = minecraft.gui.screen();
				int[] out = dev.glintclient.ui.title.ScreenSkin.locate(pause, "menu.returnToMenu");
				int[] game = dev.glintclient.ui.title.ScreenSkin.locate(pause, "menu.returnToGame");
				int[] opts = dev.glintclient.ui.title.ScreenSkin.locate(pause, "menu.options");
				int[] mods = dev.glintclient.ui.title.ScreenSkin.locate(pause, "glint");
				return out != null && game != null && opts != null && mods != null
						&& opts[1] == mods[1] && opts[0] + opts[2] <= mods[0] && game[1] < opts[1] && opts[1] < out[1]
						&& out[0] <= pause.width / 2 && pause.width / 2 < out[0] + out[2]
						&& out[1] <= pause.height / 2 && pause.height / 2 < out[1] + out[3]
						&& dev.glintclient.ui.title.ScreenSkin.locate(pause, "gui.advancements") == null
						&& dev.glintclient.ui.title.ScreenSkin.locate(pause, "pin:card:fps") == null;
			}), "compact, the pause menu is four buttons with the one that leaves in the middle of the window at GUI scale " + guiScale);
			context.takeScreenshot("06e-pause-compact-" + guiScale);
		}
		context.runOnClient(minecraft -> {
			minecraft.options.guiScale().set(scaleBefore);
			minecraft.resizeGui();
		});
		// The compact menu still works: Glint mods opens the menu, and back to the game closes it.
		reopenPause();
		context.clickScreenButton("Glint mods");
		context.waitTicks(4);
		check(screen() instanceof MenuScreen, "the compact pause menu's Glint mods button opens the menu");
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitTicks(4);

		// Left, small, with nothing extra.
		set(settings, "pause-layout", 0);
		set(settings, "pause-size", 0);
		set(settings, "pause-extras", false);
		reopenPause();
		check(pauseButton("gui.advancements") == null && pauseButton("menu.options") != null, "the left column too can be only the main buttons");
		context.takeScreenshot("06e-pause-left-small-bare");
		set(settings, "pause-size", 1);
		set(settings, "pause-extras", true);

		// As it is really seen: a 2560 by 1440 window at GUI scale 4.
		context.runOnClient(minecraft -> {
			minecraft.getWindow().setWindowed(2560, 1440);
			minecraft.options.guiScale().set(4);
			minecraft.resizeGui();
		});
		context.waitTicks(10);
		String[] names = {"left", "centered", "compact"};
		for (int layout = 0; layout < 3; layout++) {
			set(settings, "pause-layout", layout);
			reopenPause();
			context.takeScreenshot("06f-pause-big-" + names[layout]);
		}
		context.runOnClient(minecraft -> {
			minecraft.getWindow().setWindowed(1600, 900);
			minecraft.options.guiScale().set(scaleBefore);
			minecraft.resizeGui();
		});
		context.waitTicks(10);
		set(settings, "pause-layout", 1);
		reopenPause();
	}

	/** The lists of worlds, servers and resource packs, in Glint's look. */
	private void restyledScreens() {
		context.runOnClient(minecraft -> minecraft.getWindow().setWindowed(1600, 900));
		context.waitTicks(10);
		// The list of worlds needs a world: with none the game goes straight to making one. The pause menu is seen on the way.
		try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
			singleplayer.getConnection().waitForChunksRender();
			context.waitTicks(10);
			context.runOnClient(minecraft -> GlintClient.get().settings().pinned().add("card:fps"));
			context.setScreen(() -> new net.minecraft.client.gui.screens.PauseScreen(true));
			context.waitTicks(12);
			check(context.computeOnClient(minecraft -> dev.glintclient.ui.title.ScreenSkin.locate(minecraft.gui.screen(), "menu.returnToGame") != null
					&& dev.glintclient.ui.title.ScreenSkin.locate(minecraft.gui.screen(), "pin:card:fps") != null),
					"the pause menu is Glint's, with what is pinned beside it");
			context.takeScreenshot("06d-glint-pause");
			context.clickScreenButton("Glint mods");
			context.waitTicks(4);
			settle();
			context.takeScreenshot("06d-menu-over-pause");
			context.getInput().pressKey(InputConstants.KEY_ESCAPE);
			context.waitTicks(4);
			check(screen() instanceof net.minecraft.client.gui.screens.PauseScreen, "closing the menu comes back to the pause menu");
			// Buttons in the middle: the one that leaves is where the cursor is put, at every GUI scale.
			set(GlintClient.get().settings(), "pause-layout", 1);
			int scaleBefore = context.computeOnClient(minecraft -> minecraft.options.guiScale().get());
			for (int guiScale : new int[] {2, 3, 4}) {
				context.runOnClient(minecraft -> {
					minecraft.options.guiScale().set(guiScale);
					minecraft.resizeGui();
				});
				context.setScreen(() -> new net.minecraft.client.gui.screens.PauseScreen(true));
				context.waitTicks(6);
				check(context.computeOnClient(minecraft -> {
					net.minecraft.client.gui.screens.Screen pause = minecraft.gui.screen();
					int[] leave = dev.glintclient.ui.title.ScreenSkin.locate(pause, "menu.returnToMenu");
					int[] back = dev.glintclient.ui.title.ScreenSkin.locate(pause, "menu.returnToGame");
					return leave != null && back != null && back[1] >= 0
							&& leave[0] <= pause.width / 2 && pause.width / 2 < leave[0] + leave[2]
							&& leave[1] <= pause.height / 2 && pause.height / 2 < leave[1] + leave[3];
				}), "with the pause menu's buttons centered, the one that leaves is in the middle of the window at GUI scale " + guiScale);
				context.takeScreenshot("06d-glint-pause-centered-" + guiScale);
			}
			context.runOnClient(minecraft -> {
				minecraft.options.guiScale().set(scaleBefore);
				minecraft.resizeGui();
			});
			pauseStyles();
			set(GlintClient.get().settings(), "pause-layout", 0);
			context.runOnClient(minecraft -> GlintClient.get().settings().pinned().remove("card:fps"));
			context.setScreen(() -> null);
			context.waitTicks(2);
		}
		context.waitTicks(10);
		net.minecraft.client.gui.screens.Screen title = (net.minecraft.client.gui.screens.Screen) screen();
		String[] names = {"worlds", "servers", "packs"};
		for (int i = 0; i < names.length; i++) {
			int which = i;
			context.setScreen(() -> switch (which) {
				case 0 -> new net.minecraft.client.gui.screens.worldselection.SelectWorldScreen(title);
				case 1 -> new net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen(title);
				default -> {
					net.minecraft.client.Minecraft minecraft = net.minecraft.client.Minecraft.getInstance();
					yield new net.minecraft.client.gui.screens.packs.PackSelectionScreen(minecraft.getResourcePackRepository(), repository -> { },
							minecraft.getResourcePackDirectory(), net.minecraft.network.chat.Component.translatable("resourcePack.title"));
				}
			});
			context.waitTicks(12);
			int standIns = context.computeOnClient(minecraft -> dev.glintclient.ui.title.ScreenSkin.standIns(minecraft.gui.screen()));
			check(standIns >= 2, "the " + names[i] + " screen's buttons are Glint's, got " + standIns);
			context.takeScreenshot("06d-glint-" + names[i]);
		}
		// With its switch off a screen is the game's own again.
		context.runOnClient(minecraft -> GlintClient.get().settings().customPacks.set(false));
		context.waitTicks(4);
		check(context.computeOnClient(minecraft -> dev.glintclient.ui.title.ScreenSkin.standIns(minecraft.gui.screen())) == 0,
				"switched off, the resource packs screen is the game's own");
		context.takeScreenshot("06e-packs-original");
		context.runOnClient(minecraft -> GlintClient.get().settings().customPacks.set(true));
		context.setScreen(() -> title);
		context.waitTicks(4);
		context.runOnClient(minecraft -> minecraft.getWindow().setWindowed(854, 480));
		context.waitTicks(10);
	}

	private void openMenu() {
		context.setScreen(() -> new MenuScreen(null));
		settle();
	}

	/** Ask the open menu something, on the client thread. */
	private <T> T menu(java.util.function.Function<MenuScreen, T> question) {
		return context.computeOnClient(minecraft -> question.apply((MenuScreen) minecraft.gui.screen()));
	}

	/** Wait for the menu's animations to finish, so positions are final and screenshots are sharp. */
	private void settle() {
		for (int i = 0; i < 40; i++) {
			context.waitTicks(2);
			if (menu(MenuScreen::settled)) {
				context.waitTicks(4);
				return;
			}
		}
		throw new AssertionError("the menu never finished animating");
	}

	/** Where the menu says something is, in GUI pixels, or null if it isn't shown. */
	private int[] at(String key) {
		return menu(m -> m.locate(key));
	}

	private void clickOn(String key) {
		// Bring it into view first: in a small window a settings page scrolls.
		context.runOnClient(minecraft -> ((MenuScreen) minecraft.gui.screen()).reveal(key));
		context.waitTick();
		int[] rect = at(key);
		check(rect != null, key + " should be on screen");
		click(rect[0] + rect[2] / 2, rect[1] + rect[3] / 2);
	}

	private void moveCursor(int guiX, int guiY) {
		int scale = context.computeOnClient(minecraft -> minecraft.getWindow().getGuiScale());
		context.getInput().setCursorPos(guiX * scale, guiY * scale);
		context.waitTick();
	}

	private void click(int guiX, int guiY) {
		moveCursor(guiX, guiY);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitTicks(2);
	}
}
