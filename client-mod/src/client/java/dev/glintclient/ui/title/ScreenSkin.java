package dev.glintclient.ui.title;

import dev.glintclient.GlintClient;
import dev.glintclient.feature.Feature;
import dev.glintclient.features.GlintSettings;
import dev.glintclient.mixin.SpriteIconButtonAccessor;
import dev.glintclient.mods.InstalledMods;
import dev.glintclient.mods.ModInfo;
import dev.glintclient.theme.Theme;
import dev.glintclient.ui.Canvas;
import dev.glintclient.ui.Icon;
import dev.glintclient.ui.MenuScreen;
import dev.glintclient.ui.Smooth;
import dev.glintclient.ui.UiSounds;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.AbstractSelectionList;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.PlainTextButton;
import net.minecraft.client.gui.components.ScaledWidgetSprites;
import net.minecraft.client.gui.components.SpriteIconButton;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.packs.PackSelectionScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Supplier;

/**
 * Glint's look on four of the game's screens: the pause menu, the lists of worlds and of
 * servers, and the resource packs screen.
 *
 * <p>None of them is replaced. The game's screen stays and goes on doing everything it
 * does (what a button does, when it is greyed out, the lists, drag and drop, what other
 * mods add); Glint changes what is seen. Each of the game's buttons is hidden and a
 * {@link TitleButton} put where it was, which presses it. The background is Glint's, the
 * lists sit on panels with a rounded highlight, text boxes are rounded, and the text is
 * in Glint's typeface. The pause menu is also laid out afresh: a column on the left, as
 * on the title screen, with what the player pinned on the right.
 *
 * <p>Each has a switch under Preferences, and with it off the screen is the game's own.
 */
public final class ScreenSkin {
	public enum Kind {
		PAUSE,
		WORLDS,
		SERVERS,
		PACKS
	}

	/** The buttons that are the point of their screen: filled with the accent. */
	private static final Set<String> PRIMARY = Set.of("menu.returnToGame", "selectWorld.select", "selectServer.select", "gui.done");
	/** Pressing these goes into a world, which has a sound of its own. */
	private static final Set<String> LAUNCH = Set.of("selectWorld.select", "selectServer.select");
	private static final Set<String> LEAVE = Set.of("menu.disconnect", "menu.returnToMenu", "menu.returnToRealms");
	private static final int MAX_PINS = 8;

	private static final WeakHashMap<Screen, ScreenSkin> SKINS = new WeakHashMap<>();
	/** Above zero while one of the list screens is being built or drawn in a world: its text is Glint's then. */
	private static int scope;

	/** The game's buttons and the ones standing in for them. */
	private final Map<AbstractWidget, TitleButton> standIns = new IdentityHashMap<>();
	/** Buttons of Glint's own on the screen: "Glint mods", and one per pin. */
	private final List<TitleButton> own = new ArrayList<>();
	private final List<TitleButton> pins = new ArrayList<>();
	private TitleButton glintButton;
	/** Text boxes Glint drew a field behind, with where the game had put them. */
	private final Map<EditBox, int[]> fields = new IdentityHashMap<>();
	/** Titles the game drew that Glint draws itself. */
	private final List<AbstractWidget> hiddenText = new ArrayList<>();
	private float shown;

	private ScreenSkin() {
	}

	/** Which of Glint's looks a screen gets, or null for none: not one of the four, or switched off. */
	public static Kind kind(Screen screen) {
		GlintClient glint = GlintClient.get();
		if (glint == null || screen == null) {
			return null;
		}
		GlintSettings settings = glint.settings();
		if (screen instanceof PauseScreen pause) {
			return pause.showsPauseMenu() && settings.customPause.get() ? Kind.PAUSE : null;
		}
		if (GlintTitle.showingOriginal() && Minecraft.getInstance().level == null) {
			// The player asked for the game's own main menu: what it leads to is the game's own too.
			return null;
		}
		if (screen instanceof SelectWorldScreen) {
			return settings.customWorlds.get() ? Kind.WORLDS : null;
		}
		if (screen instanceof JoinMultiplayerScreen) {
			return settings.customServers.get() ? Kind.SERVERS : null;
		}
		if (screen instanceof PackSelectionScreen) {
			return settings.customPacks.get() ? Kind.PACKS : null;
		}
		return null;
	}

	private static boolean listKind(Screen screen) {
		Kind kind = kind(screen);
		return kind != null && kind != Kind.PAUSE;
	}

	/** Whether the screen showing is one of the three with lists, in Glint's look. */
	public static boolean onListScreen() {
		Minecraft minecraft = Minecraft.getInstance();
		return minecraft != null && minecraft.gui != null && listKind(minecraft.gui.screen());
	}

	/**
	 * Whether the game's own text should be drawn in Glint's typeface right now. Outside a
	 * world that is for as long as one of the list screens is up, so everything on it is
	 * measured and drawn alike. In a world the HUD is still on screen behind, and keeps
	 * the game's font: there it is only while the screen itself is being built or drawn.
	 */
	public static boolean smoothFont() {
		if (scope > 0) {
			return true;
		}
		Minecraft minecraft = Minecraft.getInstance();
		return minecraft != null && minecraft.level == null && minecraft.gui != null && Smooth.on() && listKind(minecraft.gui.screen());
	}

	/** One of the list screens starts being built or drawn. Followed by {@link #leave}. */
	public static boolean enter(Screen screen) {
		if (Smooth.on() && listKind(screen)) {
			scope++;
			return true;
		}
		return false;
	}

	public static void leave() {
		scope = Math.max(0, scope - 1);
	}

	// ------------------------------------------------------------ background

	/**
	 * Draw the background of one of the four screens. Returns false for any other screen,
	 * which then draws its own.
	 */
	public static boolean background(Screen screen, GuiGraphicsExtractor graphics) {
		Kind kind = kind(screen);
		if (kind == null) {
			return false;
		}
		Minecraft minecraft = Minecraft.getInstance();
		int width = screen.width;
		int height = screen.height;
		boolean topmost = minecraft.gui.screen() == screen;
		if (minecraft.level == null) {
			// Before a world: the title screen's picture, darkened so lists read on it.
			if (!Backgrounds.draw(graphics, width, height, 0f, 0f, 0xFFFFFFFF)) {
				graphics.fillGradient(0, 0, width, height, Theme.BG, Theme.SURFACE);
			}
			graphics.fill(0, 0, width, height, 0x9C060910);
		} else {
			// In a world: the game, blurred and dimmed. Under Glint's menu the game stays sharp.
			GlintSettings.PauseBackground behind = kind == Kind.PAUSE
					? GlintClient.get().settings().pauseBackground.get() : GlintSettings.PauseBackground.BLUR;
			if (topmost && behind == GlintSettings.PauseBackground.BLUR && minecraft.options.getMenuBackgroundBlurriness() >= 1f) {
				graphics.blurBeforeThisStratum();
			}
			if (behind == GlintSettings.PauseBackground.NONE) {
				// The game as it is.
			} else if (kind == Kind.PAUSE && pauseLayout() == GlintSettings.PauseLayout.COMPACT) {
				// A few small buttons: a light dim is enough to set them off.
				graphics.fill(0, 0, width, height, 0x50060910);
			} else if (kind == Kind.PAUSE && pauseCentered()) {
				// The buttons are in the middle: the same all over.
				graphics.fill(0, 0, width, height, 0x80060910);
			} else if (kind == Kind.PAUSE) {
				// Darker toward the left, where the buttons are. The game only has top-to-bottom
				// gradients, so this one is drawn turned on its side.
				graphics.fill(0, 0, width, height, 0x38060910);
				graphics.pose().pushMatrix();
				graphics.pose().translate(0f, height);
				graphics.pose().rotate((float) -Math.PI / 2f);
				graphics.fillGradient(0, 0, height, width * 3 / 5, 0xB0060910, 0x00060910);
				graphics.pose().popMatrix();
			} else {
				graphics.fill(0, 0, width, height, 0x8C060910);
			}
		}
		minecraft.gui.hud.extractDeferredSubtitles();
		return true;
	}

	// ---------------------------------------------------------------- widgets

	private static String key(AbstractWidget widget) {
		return widget.getMessage().getContents() instanceof TranslatableContents contents ? contents.getKey() : "";
	}

	/**
	 * Called before one of the four screens draws its widgets: stand in for the game's
	 * buttons, lay the pause menu out, and draw what goes behind the widgets.
	 */
	public static void before(Screen screen, GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		Kind kind = kind(screen);
		ScreenSkin skin = SKINS.get(screen);
		if (kind == null) {
			if (skin != null) {
				skin.restore(screen);
				SKINS.remove(screen);
			}
			return;
		}
		if (skin == null) {
			skin = new ScreenSkin();
			SKINS.put(screen, skin);
		}
		Minecraft minecraft = Minecraft.getInstance();
		Canvas c = GlintTitle.canvas(graphics);
		c.dt = GlintTitle.frame();
		c.animate = GlintClient.get().settings().animations.get();
		c.mouseX = mouseX;
		c.mouseY = mouseY;
		skin.sync(screen, kind);
		if (kind == Kind.PAUSE) {
			skin.pause(screen, minecraft, c);
		} else {
			skin.lists(screen, c);
		}
	}

	/** Give every button of the game's a stand-in, and drop the stand-ins of buttons that are gone. */
	private void sync(Screen screen, Kind kind) {
		List<AbstractWidget> widgets = Screens.getWidgets(screen);
		for (AbstractWidget widget : List.copyOf(widgets)) {
			if (widget instanceof TitleButton) {
				continue;
			}
			if (kind == Kind.PAUSE && widget instanceof StringWidget) {
				// "Game Menu": Glint writes it over its column.
				if (widget.isVisible()) {
					widget.setVisible(false);
					hiddenText.add(widget);
				}
				continue;
			}
			if (widget instanceof EditBox box) {
				field(box);
				continue;
			}
			if (!(widget instanceof Button button) || widget instanceof PlainTextButton || drawsItself(button)) {
				continue;
			}
			TitleButton standIn = standIns.get(button);
			if (standIn == null) {
				if (!button.isVisible()) {
					// Hidden by the game itself.
					continue;
				}
				String key = key(button);
				if (pictureOnly(button)) {
					ScaledWidgetSprites picture = ((SpriteIconButtonAccessor) button).glint$sprite();
					standIn = new TitleButton(key, button.getMessage(), TitleButton.Style.ICON, Icon.WINDOW, button, pressed -> { })
							.sprite(picture.sprites(), picture.width(), picture.height());
				} else {
					standIn = new TitleButton(key, button.getMessage(),
							PRIMARY.contains(key) ? TitleButton.Style.PRIMARY : TitleButton.Style.PLAIN,
							kind == Kind.PAUSE ? pauseIcon(key) : null, button, pressed -> { });
				}
				if (kind != Kind.PAUSE) {
					standIn.centered();
				}
				if (LAUNCH.contains(key)) {
					standIn.sound(UiSounds.Effect.LAUNCH);
				}
				standIns.put(button, standIn);
				widgets.add(standIn);
			}
			button.setVisible(false);
			standIn.setMessage(button.getMessage());
			if (kind != Kind.PAUSE) {
				// Where the game put its button.
				standIn.setX(button.getX());
				standIn.setY(button.getY());
				standIn.setSize(button.getWidth(), button.getHeight());
			}
		}
		// The screen was rebuilt (resized, come back to): its old buttons went, and their stand-ins with them.
		standIns.entrySet().removeIf(entry -> {
			boolean gone = !widgets.contains(entry.getKey()) || !widgets.contains(entry.getValue());
			if (gone) {
				widgets.remove(entry.getValue());
			}
			return gone;
		});
		fields.keySet().removeIf(box -> !widgets.contains(box));
		if (!own.isEmpty() && !widgets.contains(own.get(0))) {
			own.clear();
			pins.clear();
			glintButton = null;
		}
	}

	/**
	 * Whether a button is left as it is. A stand-in shows a button's words, or the picture
	 * of one of the game's picture buttons; a button with neither is one that draws
	 * something of its own (another mod's icon button on the resource packs screen), and a
	 * stand-in for it would be a blank square.
	 */
	private static boolean drawsItself(Button button) {
		if (button instanceof SpriteIconButton) {
			return false;
		}
		return button instanceof net.minecraft.client.gui.components.ImageButton
				|| !button.getClass().getName().startsWith("net.minecraft.")
				|| button.getMessage().getString().isBlank();
	}

	/** The screen goes back to being the game's own: its switch was turned off. */
	private void restore(Screen screen) {
		List<AbstractWidget> widgets = Screens.getWidgets(screen);
		for (Map.Entry<AbstractWidget, TitleButton> entry : standIns.entrySet()) {
			entry.getKey().setVisible(true);
			widgets.remove(entry.getValue());
		}
		widgets.removeAll(own);
		for (AbstractWidget text : hiddenText) {
			text.setVisible(true);
		}
		for (Map.Entry<EditBox, int[]> entry : fields.entrySet()) {
			int[] at = entry.getValue();
			EditBox box = entry.getKey();
			box.setBordered(true);
			box.setX(at[0]);
			box.setY(at[1]);
			box.setWidth(at[2]);
		}
	}

	/** Take the game's frame off a text box and remember where it was: Glint draws a rounded field there. */
	private void field(EditBox box) {
		int[] at = fields.get(box);
		if (at == null) {
			at = new int[] {box.getX(), box.getY(), box.getWidth(), box.getHeight(), 0, 0};
			fields.put(box, at);
			box.setBordered(false);
		} else if (box.getX() != at[4] || box.getY() != at[5]) {
			// The game moved it (the window was resized): that is where it belongs now.
			at[0] = box.getX();
			at[1] = box.getY();
		}
		// Without its frame the box draws its text at its corner, so it sits inside the field.
		// Room on the left for a magnifying glass: these are all search boxes.
		at[4] = at[0] + 21;
		at[5] = at[1] + (at[3] - 8) / 2;
		box.setX(at[4]);
		box.setY(at[5]);
		box.setWidth(at[2] - 27);
	}

	// ------------------------------------------------------------------ lists

	/** Behind the widgets of a list screen: a panel under each list, a field under each text box. */
	private void lists(Screen screen, Canvas c) {
		// Every button on a list screen is in the text face's bolder weight (Inter), like the
		// rest of the screen's text. The wide heading face is kept for the title and pause screens.
		for (TitleButton button : standIns.values()) {
			button.narrow(true);
		}
		for (AbstractWidget widget : Screens.getWidgets(screen)) {
			if (widget instanceof AbstractSelectionList<?> list && list.isVisible()) {
				// As wide as the rows and the scroll bar beside them, not the whole window.
				int left = Math.max(list.getX(), list.getRowLeft() - 6);
				int right = Math.min(list.getRight(), list.getRowRight() + 14);
				c.round(left, list.getY() - 2, right - left, list.getHeight() + 4, 2, 0x8C080B12);
				c.outline(left, list.getY() - 2, right - left, list.getHeight() + 4, 2, 0x24FFFFFF);
			}
		}
		for (Map.Entry<EditBox, int[]> entry : fields.entrySet()) {
			EditBox box = entry.getKey();
			if (!box.isVisible()) {
				continue;
			}
			int[] at = entry.getValue();
			c.round(at[0], at[1], at[2], at[3], 1, 0xB4080B12);
			c.outline(at[0], at[1], at[2], at[3], 1, box.isFocused() ? Theme.ACCENT : 0x38FFFFFF);
			c.icon(Icon.SEARCH, at[0] + 5, at[1] + (at[3] - Icon.SIZE) / 2, box.isFocused() ? Theme.ACCENT : 0xB4FFFFFF);
		}
	}

	/** Whether a list's own background and the lines above and below it are left out: it sits on Glint's panel. */
	public static boolean plainLists() {
		return onListScreen();
	}

	/**
	 * Draw the highlight of a list's chosen row Glint's way. Returns false where the list
	 * is not on one of Glint's screens, and the game draws its own.
	 */
	public static boolean selection(GuiGraphicsExtractor graphics, int x, int y, int width, int height, boolean focused) {
		if (!onListScreen()) {
			return false;
		}
		Canvas c = GlintTitle.canvas(graphics);
		c.round(x, y, width, height, 1, Theme.withAlpha(Theme.ACCENT, 0x2E));
		c.outline(x, y, width, height, 1, focused ? Theme.ACCENT : Theme.withAlpha(Theme.ACCENT, 0x8C));
		return true;
	}

	// ------------------------------------------------------------- pause menu

	/** A small square button. The game's button for leaving can show a picture too, beside its name, and is not one. */
	private static boolean pictureOnly(Object button) {
		return button instanceof SpriteIconButton
				&& ((SpriteIconButtonAccessor) button).glint$displayState() == SpriteIconButton.DisplayState.ICON_ONLY;
	}

	private static Icon pauseIcon(String key) {
		return switch (key) {
			case "menu.returnToGame" -> Icon.BACK;
			case "gui.advancements" -> Icon.SPARKLE;
			case "gui.stats" -> Icon.TAB_LIST;
			case "menu.options" -> Icon.SETTINGS;
			case "options.worldOptions.button" -> Icon.SLIDERS;
			case "menu.disconnect", "menu.returnToMenu", "menu.returnToRealms" -> Icon.POWER;
			default -> null;
		};
	}

	private TitleButton add(Screen screen, TitleButton button) {
		own.add(button);
		Screens.getWidgets(screen).add(button);
		return button;
	}

	/** What the player pinned in Glint's menu, as buttons: each opens that feature's or mod's settings. */
	private void buildPins(Screen screen, Minecraft minecraft) {
		GlintClient glint = GlintClient.get();
		glintButton = add(screen, new TitleButton("glint", Component.literal("Glint mods"), TitleButton.Style.PLAIN, Icon.GLINT, null,
				pressed -> glint.openMenu(minecraft, screen)));
		for (String pin : glint.settings().pinned()) {
			if (pins.size() == MAX_PINS) {
				break;
			}
			String name = null;
			Icon icon = Icon.PIN;
			Supplier<Screen> target = null;
			if (pin.startsWith("card:")) {
				String id = pin.substring(5);
				for (Feature feature : glint.features().all()) {
					if (feature.id.equals(id)) {
						name = feature.name;
						icon = feature.icon();
						target = () -> new MenuScreen(screen, feature);
					}
				}
			} else if (pin.startsWith("mod:")) {
				String id = pin.substring(4);
				for (ModInfo mod : InstalledMods.get(screen)) {
					if (mod.id.equals(id)) {
						name = mod.name;
						icon = Icon.MODS;
						target = () -> new MenuScreen(screen, id);
					}
				}
			}
			if (target == null) {
				// Pinned once, gone now (a mod taken out): nothing to open.
				continue;
			}
			Supplier<Screen> open = target;
			pins.add(add(screen, new TitleButton("pin:" + pin, Component.literal(name), TitleButton.Style.PLAIN, icon, null,
					pressed -> minecraft.setScreenAndShow(open.get()))));
		}
	}

	private static GlintSettings.PauseLayout pauseLayout() {
		return GlintClient.get().settings().pauseLayout.get();
	}

	/** Whether the pause menu's buttons go in the middle of the screen rather than down the left. */
	private static boolean pauseCentered() {
		return pauseLayout() != GlintSettings.PauseLayout.LEFT;
	}

	/**
	 * Where a stack of rows starts. With the leave button under the cursor, its row is put
	 * exactly at the middle of the window, where the game puts the cursor as the menu
	 * opens, whatever the GUI scale: Escape and one click leaves. Otherwise the stack, with
	 * whatever is over it, is centered as a whole.
	 */
	private static int stackTop(int height, int rows, int buttonHeight, int gap, int over, boolean leaveMiddle) {
		if (leaveMiddle) {
			return height / 2 - buttonHeight / 2 - (rows - 1) * (buttonHeight + gap);
		}
		int block = over + rows * (buttonHeight + gap) - gap;
		return Math.max(6, (height - block) / 2) + over;
	}

	/**
	 * The pause menu as one column in the middle: Glint's logo, then back to the game,
	 * Glint mods, options and leaving, each with its icon beside its name. What matters
	 * less is out of the way: the game's other buttons small in the bottom right corner,
	 * its square ones along the top right. Nothing slides in: with the leave button under
	 * the cursor it has to be there from the first frame.
	 */
	private void pauseMiddle(Screen screen, Canvas c, List<TitleButton> main, List<TitleButton> lesser, List<TitleButton> small,
			int size, boolean logo, boolean icons, boolean leaveMiddle) {
		int width = screen.width;
		int height = screen.height;
		int columnWidth = Math.max(100, Math.min(new int[] {116, 148, 184}[size], width - 40));
		int buttonHeight = new int[] {17, 20, 24}[size];
		int gap = new int[] {4, 5, 6}[size];
		int logoHeight = new int[] {18, 22, 26}[size];
		int over = logo ? logoHeight + 10 : 0;
		int rows = main.size();
		int top = stackTop(height, rows, buttonHeight, gap, over, leaveMiddle);
		while (top < 6 && buttonHeight > 14) {
			buttonHeight--;
			gap = Math.max(2, gap - 1);
			top = stackTop(height, rows, buttonHeight, gap, over, leaveMiddle);
		}
		int left = (width - columnWidth) / 2;

		if (logo && top - over >= 4) {
			float capital = logoHeight / 2f;
			int logoTop = top - over;
			c.alpha = shown;
			float wordWidth = c.smooth ? Smooth.wordmarkWidth(capital) : 0f;
			float logoX = (width - (logoHeight + 6 + wordWidth)) / 2f;
			if (c.smooth && Smooth.wordmark(c.g, logoX + logoHeight + 6, logoTop + (logoHeight - capital) / 2f, capital, c.tint(0xFFFFFFFF), c.pixels)) {
				Smooth.mark(c.g, logoX, logoTop, logoHeight, c.tint(Theme.ACCENT), c.pixels);
			} else {
				int markX = (width - (logoHeight + 7 + c.headingWidth("Glint"))) / 2;
				c.g.pose().pushMatrix();
				c.g.pose().translate(markX, logoTop);
				c.g.pose().scale(logoHeight / (float) Icon.SIZE, logoHeight / (float) Icon.SIZE);
				c.icon(Icon.GLINT, 0, 0, Theme.ACCENT);
				c.g.pose().popMatrix();
				c.heading("Glint", markX + logoHeight + 7, logoTop + (logoHeight - 10) / 2, 0xFFFFFFFF);
			}
			c.alpha = 1f;
		}

		int y = top;
		for (TitleButton button : main) {
			button.bare(!icons);
			button.grouped(icons);
			place(button, left, y, columnWidth, buttonHeight);
			y += buttonHeight + gap;
		}
		oneFace(c, main);

		// The lesser buttons, bottom right, last one in the corner. A row that would reach the column starts another above.
		int edge = width - Math.max(10, width / 40);
		int limit = (width + columnWidth) / 2 + 8;
		int chipHeight = 14;
		int chipY = height - Math.max(10, height / 14) - chipHeight;
		int x = edge;
		for (int i = lesser.size() - 1; i >= 0; i--) {
			TitleButton button = lesser.get(i);
			button.quiet(true);
			int chipWidth = Math.min(button.quietWidth(c), edge - limit);
			if (x - chipWidth < limit && x != edge) {
				x = edge;
				chipY -= chipHeight + 3;
			}
			place(button, x - chipWidth, chipY, chipWidth, chipHeight);
			x -= chipWidth + 3;
		}

		// The game's square buttons, top right.
		int square = 18;
		x = edge;
		for (int i = small.size() - 1; i >= 0; i--) {
			place(small.get(i), x - square, Math.max(8, height / 14), square, square);
			x -= square + 3;
		}
	}

	/**
	 * The pause menu at its least: back to the game, options beside Glint mods, and
	 * leaving, as small buttons in the middle with nothing around them.
	 */
	private void pauseCompact(Screen screen, Canvas c, TitleButton back, TitleButton options, TitleButton leave, int size, boolean leaveMiddle) {
		int width = screen.width;
		int height = screen.height;
		int columnWidth = Math.min(new int[] {100, 124, 150}[size], width - 20);
		int buttonHeight = new int[] {14, 16, 20}[size];
		int gap = 3;
		int rows = (back != null ? 1 : 0) + 1 + (leave != null ? 1 : 0);
		int y = stackTop(height, rows, buttonHeight, gap, 0, leaveMiddle && leave != null);
		int left = (width - columnWidth) / 2;
		if (back != null) {
			place(back, left, y, columnWidth, buttonHeight);
			y += buttonHeight + gap;
		}
		if (options != null) {
			int half = (columnWidth - gap) / 2;
			place(options, left, y, half, buttonHeight);
			place(glintButton, left + columnWidth - half, y, half, buttonHeight);
		} else {
			place(glintButton, left, y, columnWidth, buttonHeight);
		}
		y += buttonHeight + gap;
		if (leave != null) {
			place(leave, left, y, columnWidth, buttonHeight);
		}
		List<TitleButton> all = new ArrayList<>(List.of(glintButton));
		for (TitleButton button : new TitleButton[] {back, options, leave}) {
			if (button != null) {
				all.add(button);
			}
		}
		oneFace(c, all);
	}

	/** One face for a stack of buttons: the wide one if every name fits in it, bold at the ordinary width if any does not. */
	private static void oneFace(Canvas c, List<TitleButton> buttons) {
		boolean wide = true;
		for (TitleButton button : buttons) {
			wide &= button.fitsWide(c);
		}
		for (TitleButton button : buttons) {
			button.narrow(!wide);
		}
	}

	private void pause(Screen screen, Minecraft minecraft, Canvas c) {
		if (own.isEmpty()) {
			buildPins(screen, minecraft);
		}
		GlintSettings settings = GlintClient.get().settings();
		GlintSettings.PauseLayout layout = settings.pauseLayout.get();
		boolean compact = layout == GlintSettings.PauseLayout.COMPACT;
		int size = settings.pauseSize.get().ordinal();
		boolean extras = !compact && settings.pauseExtras.get();
		boolean icons = !compact && settings.pauseIcons.get();
		boolean logo = !compact && settings.pauseLogo.get();
		boolean showPins = !compact && settings.pausePins.get();
		int width = screen.width;
		int height = screen.height;
		shown = c.approach(shown, 1f, 14f);

		// Back to the game, options and leaving are told apart; the rest are the lesser ones, in the game's order.
		List<TitleButton> column = new ArrayList<>();
		List<TitleButton> lesser = new ArrayList<>();
		List<TitleButton> small = new ArrayList<>();
		TitleButton leave = null;
		TitleButton back = null;
		TitleButton options = null;
		for (AbstractWidget widget : Screens.getWidgets(screen)) {
			if (!(widget instanceof TitleButton button) || button.target() == null || !standIns.containsValue(button)) {
				continue;
			}
			button.setVisible(true);
			button.narrow(false);
			button.quiet(false);
			button.grouped(false);
			button.bare(!icons);
			if (pictureOnly(button.target())) {
				small.add(button);
				button.setVisible(extras);
			} else if (LEAVE.contains(button.key)) {
				leave = button;
			} else if (button.key.equals("menu.returnToGame")) {
				back = button;
			} else if (button.key.equals("menu.options")) {
				options = button;
				column.add(button);
			} else {
				lesser.add(button);
				button.setVisible(extras);
				if (extras) {
					column.add(button);
				}
			}
		}
		glintButton.narrow(false);
		glintButton.quiet(false);
		glintButton.grouped(false);
		glintButton.bare(!icons);
		if (!extras) {
			lesser.clear();
			small.clear();
		}
		if (!showPins) {
			for (TitleButton pin : pins) {
				pin.setVisible(false);
			}
		}

		if (compact) {
			pauseCompact(screen, c, back, options, leave, size, settings.pauseLeaveMiddle.get());
			return;
		}
		if (layout == GlintSettings.PauseLayout.CENTER) {
			List<TitleButton> main = new ArrayList<>();
			if (back != null) {
				main.add(back);
			}
			main.add(glintButton);
			if (options != null) {
				main.add(options);
			}
			if (leave != null) {
				main.add(leave);
			}
			pauseMiddle(screen, c, main, lesser, small, size, logo, icons, settings.pauseLeaveMiddle.get() && leave != null);
			if (showPins) {
				pausePins(c, width, height, 0, small.isEmpty() ? 0 : 18 + 8);
			}
			return;
		}

		// Down the left: back to the game first, leaving last, everything else between in the game's order.
		if (back != null) {
			column.add(0, back);
		}
		column.add(glintButton);
		if (leave != null) {
			column.add(leave);
		}

		int margin = Math.max(18, width / 16);
		int columnWidth = Math.max(120, Math.min(168, width * 3 / 10)) * new int[] {82, 100, 120}[size] / 100;
		columnWidth = Math.min(Math.max(columnWidth, GlintTitle.widest(minecraft, column)), width / 2);
		int rows = column.size() + (small.isEmpty() ? 0 : 1);
		int over = logo ? 34 : 0;
		// Shorter buttons where there are many, or little room.
		int room = height - 24 - over;
		int buttonHeight = new int[] {18, 22, 26}[size];
		int gap = new int[] {4, 5, 6}[size];
		while (rows * (buttonHeight + gap) - gap > room && buttonHeight > 15) {
			buttonHeight--;
			gap = Math.max(2, gap - 1);
		}
		int block = over + rows * (buttonHeight + gap) - gap;
		int top = Math.max(8, (height - block) / 2 - height / 30);
		int slide = Math.round((1f - shown) * -10f);

		// Glint's mark and the screen's name over the column.
		if (logo) {
			c.alpha = shown;
			GuiGraphicsExtractor graphics = c.g;
			if (c.smooth) {
				Smooth.mark(graphics, margin + slide, top, 20, c.tint(Theme.ACCENT), c.pixels);
			} else {
				graphics.pose().pushMatrix();
				graphics.pose().translate(margin + slide, top);
				graphics.pose().scale(20f / Icon.SIZE, 20f / Icon.SIZE);
				c.icon(Icon.GLINT, 0, 0, Theme.ACCENT);
				graphics.pose().popMatrix();
			}
			c.heading(screen.getTitle().getString(), margin + slide + 27, top + 5, 0xFFFFFFFF);
			c.alpha = 1f;
		}

		int y = top + over;
		for (TitleButton button : column) {
			place(button, margin + slide, y, columnWidth, buttonHeight);
			y += buttonHeight + gap;
		}
		int x = margin + slide;
		for (TitleButton button : small) {
			place(button, x, y, buttonHeight, buttonHeight);
			x += buttonHeight + gap;
		}

		if (showPins) {
			pausePins(c, width, height, slide, 0);
		}
	}

	/** What the player pinned, top right, a little lower where something else is in the corner. */
	private void pausePins(Canvas c, int width, int height, int slide, int lower) {
		if (!pins.isEmpty()) {
			int pinWidth = Math.max(100, Math.min(150, width / 4));
			int right = width - Math.max(10, width / 40);
			int pinY = Math.max(8, height / 14) + lower;
			c.textRight("PINNED", right - 2, pinY, 0xB4FFFFFF);
			pinY += 13;
			for (TitleButton pin : pins) {
				boolean fits = pinY + 20 <= height - 8;
				pin.setVisible(fits);
				place(pin, right - pinWidth - slide, pinY, pinWidth, 20);
				pinY += 23;
			}
		}
	}

	private static void place(TitleButton button, int x, int y, int width, int height) {
		button.setX(x);
		button.setY(y);
		button.setSize(width, height);
	}

	// ------------------------------------------------------ for the game test

	/** Where a button of one of Glint's screens is (x, y, width, height), by its key; null if there is none. */
	public static int[] locate(Screen screen, String key) {
		ScreenSkin skin = SKINS.get(screen);
		if (skin == null) {
			return null;
		}
		List<TitleButton> all = new ArrayList<>(skin.standIns.values());
		all.addAll(skin.own);
		for (TitleButton button : all) {
			if (button.key.equals(key) && button.isVisible()) {
				return new int[] {button.getX(), button.getY(), button.getWidth(), button.getHeight()};
			}
		}
		return null;
	}

	/** How many of the game's buttons on a screen have a Glint button standing in for them. */
	public static int standIns(Screen screen) {
		ScreenSkin skin = SKINS.get(screen);
		return skin == null ? 0 : skin.standIns.size();
	}
}
