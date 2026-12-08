package dev.glintclient.ui.title;

import dev.glintclient.GlintClient;
import dev.glintclient.mixin.PlayerSkinWidgetAccessor;
import dev.glintclient.mixin.ScreenAccessor;
import dev.glintclient.theme.Theme;
import dev.glintclient.ui.Canvas;
import dev.glintclient.ui.Icon;
import dev.glintclient.ui.Smooth;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.PlainTextButton;
import net.minecraft.client.gui.components.PlayerSkinWidget;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.packs.PackSelectionScreen;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Glint's title screen: a picture of the game filling the screen, Glint's mark and a
 * short column of buttons on the left, a few shortcuts top right, and the player on the
 * right, watching the cursor.
 *
 * <p>It is not a screen of its own. The game's {@code TitleScreen} stays, so the game's
 * own logic (a banned account greying out Multiplayer, demo mode) carries on working;
 * Glint replaces what is drawn and which buttons show. Singleplayer, Multiplayer, Quit
 * and Options are {@link TitleButton}s that press the game's hidden ones. Everything
 * else the game or another mod put on the screen (Realms, Language, Accessibility, a
 * mod's button) is hidden here and reached through "Original main menu", which shows
 * the game's screen as it was, with one added button to come back.
 */
public final class GlintTitle {
	private static final Canvas CANVAS = new Canvas();
	private static final int LOGO_HEIGHT = 30;
	/** How tall the G of Glint's name is beside the mark. */
	private static final int LOGO_CAPITAL = 15;
	/** Degrees the body is turned from facing straight out, toward the buttons. */
	private static final float BODY_TURN = -16f;
	private static final float MAX_YAW = 0.75f;
	private static final float MAX_PITCH = 0.36f;

	/** The screen the arrangement below belongs to; null before the first frame and after it is rebuilt. */
	private static Screen arranged;
	private static final List<TitleButton> buttons = new ArrayList<>();
	/** The game's and mods' widgets that were hidden, to show again for the original menu. */
	private static final List<AbstractWidget> hidden = new ArrayList<>();
	/** While true, the game's own title screen is showing, by the player's choice. Not kept between runs. */
	private static boolean original;
	/** On the original menu: the way back. */
	private static Button comeBack;
	private static PlayerSkinWidget figure;
	private static Supplier<PlayerSkin> skin;
	private static long lastFrame;
	private static float shiftX;
	private static float shiftY;
	private static float headYaw;
	private static float headPitch;
	/** An unseen button over the figure: clicking the player opens the cosmetics screen. */
	private static TitleButton figureButton;
	private static float figureGlow;
	/** The speaker, top right: mutes the title screen's music. */
	private static TitleButton musicButton;

	/** How long drawing the title screen has taken in all, and over how many frames. For tests. */
	public static long drawNanos;
	public static int drawFrames;

	private GlintTitle() {
	}

	/** The shared canvas, pointed at this frame's graphics. */
	static Canvas canvas(GuiGraphicsExtractor graphics) {
		Minecraft minecraft = Minecraft.getInstance();
		CANVAS.g = graphics;
		CANVAS.font = Smooth.font(minecraft);
		CANVAS.smooth = Smooth.on();
		CANVAS.pixels = Math.max(1, minecraft.getWindow().getGuiScale());
		CANVAS.alpha = 1f;
		return CANVAS;
	}

	/** Seconds since the last frame Glint drew, capped so a pause can't make things jump. */
	static float frame() {
		long now = System.nanoTime();
		float dt = lastFrame == 0 ? 0f : Math.min(0.05f, (now - lastFrame) / 1_000_000_000f);
		lastFrame = now;
		return dt;
	}

	/** Whether Glint's title screen is what is showing. */
	public static boolean shown() {
		return arranged != null && arranged == Minecraft.getInstance().gui.screen();
	}

	/** Whether the game's own title screen is showing because the player asked for it. */
	public static boolean showingOriginal() {
		return original;
	}

	/** How far the figure's head is turned toward the cursor: negative to the left of the screen. For tests. */
	public static float headYaw() {
		return headYaw;
	}

	/** The player's skin, as the title screen looked it up. */
	public static Supplier<PlayerSkin> skin() {
		return skin;
	}

	/** Where a button is (x, y, width, height), by its key; null if there is no such button. For tests. */
	public static int[] locate(String key) {
		if (key.equals("come-back")) {
			return comeBack == null ? null : new int[] {comeBack.getX(), comeBack.getY(), comeBack.getWidth(), comeBack.getHeight()};
		}
		for (TitleButton button : buttons) {
			if (button.key.equals(key)) {
				return new int[] {button.getX(), button.getY(), button.getWidth(), button.getHeight()};
			}
		}
		return null;
	}

	/** The title screen is being built again: the last arrangement went with its old widgets. */
	public static void forget() {
		arranged = null;
		buttons.clear();
		hidden.clear();
		comeBack = null;
		figureButton = null;
		musicButton = null;
	}

	/** Keep the speaker button's tooltip and click sound in step with the music's state. */
	private static void describeMusic(GlintClient glint) {
		if (musicButton == null) {
			return;
		}
		dev.glintclient.features.GlintSettings settings = glint.settings();
		boolean muted = settings.titleMuted.get();
		musicButton.sound(muted ? dev.glintclient.ui.UiSounds.Effect.TOGGLE_ON : dev.glintclient.ui.UiSounds.Effect.TOGGLE_OFF);
		if (muted) {
			musicButton.tip("Menu music: muted");
		} else if (settings.titleMusic.get()) {
			musicButton.tip("Menu music: " + Math.round(settings.titleVolume.get()) + "% (scroll to change)");
		} else {
			musicButton.tip("Menu music: on");
		}
	}

	/** Put the game's title screen back as it was. */
	private static void restore(Screen screen) {
		Screens.getWidgets(screen).removeAll(buttons);
		for (AbstractWidget widget : hidden) {
			widget.visible = true;
		}
		forget();
	}

	private static String key(AbstractWidget widget) {
		return widget.getMessage().getContents() instanceof TranslatableContents contents ? contents.getKey() : "";
	}

	private static TitleButton add(TitleButton button) {
		buttons.add(button);
		return button;
	}

	/** How wide a column of buttons has to be for the longest of their names, with an icon before it. */
	static int widest(Minecraft minecraft, List<TitleButton> column) {
		net.minecraft.client.gui.Font wide = Smooth.wide(minecraft, Math.max(1, minecraft.getWindow().getGuiScale()));
		int widest = 0;
		for (TitleButton button : column) {
			widest = Math.max(widest, wide.width(button.getMessage().getString()));
		}
		return widest + 10 + Icon.SIZE + 7 + 10;
	}

	private static void place(TitleButton button, int x, int y, int width, int height) {
		button.setX(x);
		button.setY(y);
		button.setSize(width, height);
	}

	/**
	 * Hide what the game and other mods put on the screen and lay out Glint's. Done on the
	 * first frame rather than when the screen is built, because mods add their buttons
	 * after that.
	 */
	private static void arrange(Screen screen, Minecraft minecraft) {
		forget();
		arranged = screen;
		int width = screen.width;
		int height = screen.height;
		List<AbstractWidget> widgets = Screens.getWidgets(screen);

		AbstractButton singleplayer = null;
		AbstractButton multiplayer = null;
		AbstractButton options = null;
		AbstractButton quit = null;
		for (AbstractWidget widget : List.copyOf(widgets)) {
			if (!widget.visible || widget instanceof PlainTextButton) {
				// The copyright line stays where the game puts it.
				continue;
			}
			widget.visible = false;
			hidden.add(widget);
			if (widget instanceof AbstractButton button) {
				switch (key(widget)) {
					case "menu.singleplayer" -> singleplayer = button;
					case "menu.multiplayer" -> multiplayer = button;
					case "menu.options" -> options = button;
					case "menu.quit" -> quit = button;
					default -> { }
				}
			}
		}

		// The main column: under Glint's mark, a little above the middle of the left side.
		int margin = Math.max(18, width / 16);
		int column = Math.max(120, Math.min(168, width * 3 / 10));
		int buttonHeight = height < 250 ? 19 : 22;
		int gap = height < 250 ? 3 : 5;
		List<TitleButton> main = new ArrayList<>();
		if (singleplayer != null) {
			main.add(add(new TitleButton("singleplayer", Component.translatable("menu.singleplayer"),
					TitleButton.Style.PRIMARY, Icon.USER, singleplayer, pressed -> { })));
		}
		if (multiplayer != null) {
			main.add(add(new TitleButton("multiplayer", Component.translatable("menu.multiplayer"),
					TitleButton.Style.PLAIN, Icon.USERS, multiplayer, pressed -> { })));
		}
		main.add(add(new TitleButton("glint", Component.literal("Glint mods"), TitleButton.Style.PLAIN, Icon.GLINT, null,
				pressed -> GlintClient.get().openMenu(minecraft, screen))));
		main.add(add(new TitleButton("original", Component.literal("Original main menu"), TitleButton.Style.PLAIN, Icon.WINDOW, null,
				pressed -> original = true)));
		if (quit != null) {
			main.add(add(new TitleButton("quit", Component.translatable("menu.quit"), TitleButton.Style.PLAIN, Icon.POWER, quit, pressed -> { })));
		}
		// Wide enough that every name fits in the heading face: one in the narrower face would stand out.
		column = Math.min(Math.max(column, widest(minecraft, main)), width / 2);
		int block = LOGO_HEIGHT + 14 + main.size() * (buttonHeight + gap) - gap;
		int y = Math.max(10, (height - block) / 2 - height / 24) + LOGO_HEIGHT + 14;
		for (TitleButton button : main) {
			place(button, margin, y, column, buttonHeight);
			y += buttonHeight + gap;
		}

		// Shortcuts, top right: three squares and the player's name.
		String name = minecraft.getUser().getName();
		skin = dev.glintclient.cosmetics.Skins.mine();
		int square = 22;
		int top = 10;
		int right = width - 10;
		int accountWidth = Math.min(120, Smooth.font(minecraft).width(name) + 12 + 20);
		right -= accountWidth;
		place(add(new TitleButton("account", Component.literal(name), TitleButton.Style.ACCOUNT, Icon.USER, null,
				pressed -> minecraft.setScreenAndShow(new CosmeticsScreen(screen))).face(skin)), right, top, accountWidth, square);
		right -= square + 4;
		place(add(new TitleButton("resource-packs", Component.translatable("options.resourcepack"), TitleButton.Style.ICON, Icon.LAYERS, null,
				pressed -> minecraft.setScreenAndShow(new PackSelectionScreen(minecraft.getResourcePackRepository(), repository -> {
					minecraft.options.updateResourcePacks(repository);
					minecraft.setScreenAndShow(screen);
				}, minecraft.getResourcePackDirectory(), Component.translatable("resourcePack.title"))))), right, top, square, square);
		if (options != null) {
			right -= square + 4;
			place(add(new TitleButton("options", Component.translatable("options.title"), TitleButton.Style.ICON, Icon.SETTINGS, options,
					pressed -> { })), right, top, square, square);
		}
		right -= square + 4;
		place(add(new TitleButton("screenshots", Component.literal("Screenshots"), TitleButton.Style.ICON, Icon.CAMERA, null,
				pressed -> minecraft.setScreenAndShow(new ScreenshotsScreen(screen)))), right, top, square, square);
		// The music: a click silences it or brings it back, the wheel over the button is its volume.
		dev.glintclient.features.GlintSettings settings = GlintClient.get().settings();
		right -= square + 4;
		musicButton = add(new TitleButton("music", Component.literal("Menu music"), TitleButton.Style.ICON, Icon.SOUND, null,
				pressed -> settings.titleMuted.toggle())
				.icon(() -> settings.titleMuted.get() ? Icon.MUTED : Icon.SOUND)
				.wheel(notches -> {
					if (settings.titleMuted.get()) {
						// Turning it up is asking to hear it.
						if (notches > 0) {
							settings.titleMuted.set(false);
						}
					} else if (settings.titleMusic.get()) {
						// Never down to nothing: that is what the click is for, and at nothing the game's own music would take over.
						settings.titleVolume.set(Math.max(5f, settings.titleVolume.get() + notches * 5f));
					}
				}));
		place(musicButton, right, top, square, square);

		// With more than one picture to show, a way to move between them, out of the way.
		if (Backgrounds.names().size() > 1) {
			place(add(new TitleButton("background", Component.literal("Change background"), TitleButton.Style.ICON, Icon.IMAGE, null,
					pressed -> Backgrounds.next())), width - 10 - 18, height - 14 - 18, 18, 18);
		}

		// Last, so every other button is reached first by the keyboard. Placed each frame, with the figure.
		figureButton = add(new TitleButton("skin", Component.literal("Change skin and cape"), TitleButton.Style.UNSEEN, null, null,
				pressed -> minecraft.setScreenAndShow(new CosmeticsScreen(screen))));
		widgets.addAll(buttons);
		// Made when it is first drawn: this can run before the game has its models.
		figure = null;
	}

	/**
	 * The player figure, or null while the game has no player model to build it from. The
	 * title screen can be drawn before the game has finished loading (a mod that removes
	 * the loading screen does this), and asking for a model then crashes the game.
	 */
	private static PlayerSkinWidget figure(Minecraft minecraft) {
		if (figure == null) {
			try {
				figure = new PlayerSkinWidget(10, 10, minecraft.getEntityModels(), skin);
			} catch (IllegalArgumentException notLoaded) {
				return null;
			}
		}
		return figure;
	}

	/** The game's own screen is showing: make sure it has the button that leads back. */
	private static void offerWayBack(Screen screen) {
		List<AbstractWidget> widgets = Screens.getWidgets(screen);
		if (comeBack != null && widgets.contains(comeBack)) {
			return;
		}
		comeBack = Button.builder(Component.literal("Glint menu"), pressed -> {
			original = false;
			Screens.getWidgets(screen).remove(comeBack);
			comeBack = null;
		}).bounds(6, 6, 76, 20).build();
		widgets.add(comeBack);
	}

	/**
	 * Draw the title screen. Returns false when the game should draw its own: Glint's is
	 * switched off, or the player asked for the original.
	 */
	public static boolean draw(Screen screen, GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		GlintClient glint = GlintClient.get();
		boolean enabled = glint != null && glint.settings().customTitle.get();
		if (!enabled || original) {
			if (arranged == screen) {
				restore(screen);
			}
			if (enabled) {
				offerWayBack(screen);
			}
			return false;
		}
		long timed = System.nanoTime();
		try {
			drawGlint(screen, graphics, mouseX, mouseY, partialTick, glint);
			return true;
		} finally {
			drawNanos += System.nanoTime() - timed;
			drawFrames++;
		}
	}

	private static void drawGlint(Screen screen, GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, GlintClient glint) {
		Minecraft minecraft = Minecraft.getInstance();
		if (arranged != screen) {
			arrange(screen, minecraft);
		}
		float dt = frame();
		Canvas c = canvas(graphics);
		c.dt = dt;
		c.animate = glint.settings().animations.get();
		c.mouseX = mouseX;
		c.mouseY = mouseY;
		int width = screen.width;
		int height = screen.height;

		// The picture slides a little against the cursor, quickly enough to feel attached to it.
		shiftX = c.approach(shiftX, -((mouseX / (float) Math.max(1, width)) * 2f - 1f), 9f);
		shiftY = c.approach(shiftY, -((mouseY / (float) Math.max(1, height)) * 2f - 1f), 9f);
		if (!Backgrounds.draw(graphics, width, height, shiftX, shiftY, 0xFFFFFFFF)) {
			graphics.fillGradient(0, 0, width, height, Theme.BG, Theme.SURFACE);
		}

		// Darkened toward the left, where the buttons are, so they read on any picture. The
		// game only has top-to-bottom gradients, so this one is drawn turned on its side.
		graphics.pose().pushMatrix();
		graphics.pose().translate(0f, height);
		graphics.pose().rotate((float) -Math.PI / 2f);
		graphics.fillGradient(0, 0, height, width * 3 / 5, 0xA8060910, 0x00060910);
		graphics.pose().popMatrix();
		// And a little along the bottom, under the small print.
		graphics.fillGradient(0, height - 40, width, height, 0x00060910, 0x80060910);

		drawFigure(graphics, c, width, height, mouseX, mouseY, partialTick);

		// Glint's mark and name, over the column of buttons.
		int margin = Math.max(18, width / 16);
		int logoTop = (buttons.isEmpty() ? height / 3 : buttons.get(0).getY()) - 14 - LOGO_HEIGHT;
		float size = LOGO_HEIGHT / (float) Icon.SIZE;
		// The name in the launcher's heading face, its capital as tall as the mark's middle.
		if (c.smooth && Smooth.wordmark(graphics, margin + LOGO_HEIGHT + 6, logoTop + (LOGO_HEIGHT - LOGO_CAPITAL) / 2f, LOGO_CAPITAL, 0xFFFFFFFF, c.pixels)) {
			Smooth.mark(graphics, margin, logoTop, LOGO_HEIGHT, Theme.ACCENT, c.pixels);
		} else {
			graphics.pose().pushMatrix();
			graphics.pose().translate(margin, logoTop);
			graphics.pose().scale(size, size);
			c.icon(Icon.GLINT, 0, 0, Theme.ACCENT);
			c.text("Glint", Icon.SIZE + 3, 2, 0xFFFFFFFF);
			graphics.pose().popMatrix();
		}

		describeMusic(glint);
		// Everything the screen holds: Glint's buttons and the copyright line.
		for (Renderable renderable : ((ScreenAccessor) screen).glint$renderables()) {
			renderable.extractRenderState(graphics, mouseX, mouseY, partialTick);
		}

		c = canvas(graphics);
		c.text("Minecraft " + SharedConstants.getCurrentVersion().name(), margin, height - 22, 0xC8FFFFFF);
		c.text("Glint " + FabricLoader.getInstance().getModContainer(GlintClient.MOD_ID)
				.map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse(""), margin, height - 12, 0x96FFFFFF);
	}

	/** The player, standing on the right. The body faces a little toward the buttons; the head follows the cursor. */
	private static void drawFigure(GuiGraphicsExtractor graphics, Canvas c, int width, int height, int mouseX, int mouseY, float partialTick) {
		int figureHeight = Math.round(height * 0.66f);
		int figureWidth = Math.round(figureHeight * 0.62f);
		int figureX = Math.round(width * 0.74f) - figureWidth / 2;
		int figureY = Math.round(height * 0.92f) - figureHeight;
		PlayerSkinWidget figure = figure(Minecraft.getInstance());
		if (figure == null) {
			// Still loading: no figure and nothing to click yet.
			if (figureButton != null) {
				figureButton.setSize(0, 0);
			}
			return;
		}
		figure.setX(figureX);
		figure.setY(figureY);
		figure.setSize(figureWidth, figureHeight);
		PlayerSkinWidgetAccessor parts = (PlayerSkinWidgetAccessor) figure;
		parts.glint$setRotationY(BODY_TURN);
		parts.glint$setRotationX(-4f);

		// As if the cursor were on a pane of glass a little in front of the face.
		float headX = figureX + figureWidth / 2f;
		float headY = figureY + figureHeight * 0.14f;
		float depth = figureHeight * 0.9f;
		float yaw = Math.max(-MAX_YAW, Math.min(MAX_YAW, (float) Math.atan2(mouseX - headX, depth)));
		float pitch = Math.max(-MAX_PITCH, Math.min(MAX_PITCH, (float) Math.atan2(mouseY - headY, depth)));
		headYaw = c.approach(headYaw, yaw, 12f);
		headPitch = c.approach(headPitch, pitch, 12f);
		for (ModelPart root : new ModelPart[] {parts.glint$wideModel().root(), parts.glint$slimModel().root()}) {
			ModelPart head = root.getChild("head");
			// The figure is drawn facing out of the screen, so turning its head toward the
			// right of the screen is a turn to its own left: the angle is negative. The
			// body is already turned by BODY_TURN; the head turns the rest of the way.
			head.yRot = (float) Math.toRadians(BODY_TURN) - headYaw;
			head.xRot = headPitch;
		}

		// With the cursor (or the keyboard) on the figure: a rim around it, and what a click does.
		boolean pointed = figureButton != null && figureButton.isHoveredOrFocused();
		figureGlow = c.approach(figureGlow, pointed ? 1f : 0f, 14f);
		PlayerSkin worn = skin.get();
		if (figureButton != null) {
			int reach = Math.round(figureHeight * 0.26f);
			figureButton.setX(figureX + figureWidth / 2 - reach);
			figureButton.setY(figureY + Math.round(figureHeight * 0.03f));
			figureButton.setSize(reach * 2, Math.round(figureHeight * 0.94f));
		}
		if (figureGlow > 0.01f && worn != null) {
			Silhouette.draw(graphics, worn.model() == PlayerModelType.SLIM ? parts.glint$slimModel() : parts.glint$wideModel(),
					worn.body().texturePath(), 0.97f * figureHeight / 2.125f, -4f, BODY_TURN, -1.0625f,
					figureX, figureY, figureX + figureWidth, figureY + figureHeight, Theme.ACCENT, Math.max(1f, 2f / c.pixels * 1.5f), figureGlow);
		}
		figure.extractRenderState(graphics, -1, -1, partialTick);
		if (figureGlow > 0.01f) {
			String hint = "Change skin and cape";
			int hintWidth = c.font.width(hint) + 16;
			int hintX = figureX + figureWidth / 2 - hintWidth / 2;
			int hintY = Math.min(height - 30, figureY + figureHeight + 2);
			c.alpha = figureGlow;
			c.round(hintX, hintY, hintWidth, 15, 2, Theme.withAlpha(Theme.BG, 0xD0));
			c.outline(hintX, hintY, hintWidth, 15, 2, Theme.withAlpha(Theme.ACCENT, 0xA0));
			c.text(hint, hintX + 8, hintY + 4, Theme.TEXT);
			c.alpha = 1f;
		}
	}
}
