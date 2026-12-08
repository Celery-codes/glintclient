package dev.glintclient.ui;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import dev.glintclient.GlintClient;
import dev.glintclient.config.Setting;
import dev.glintclient.cosmetics.GlintCapes;
import dev.glintclient.feature.Category;
import dev.glintclient.feature.Feature;
import dev.glintclient.hud.HudElement;
import dev.glintclient.mods.InstalledMods;
import dev.glintclient.mods.ModIcons;
import dev.glintclient.mods.ModInfo;
import dev.glintclient.mods.NativeSettings;
import dev.glintclient.theme.Theme;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.joml.Matrix3x2fStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;

/**
 * Glint's menu: a window over the game, not a screen of its own. Whatever it was
 * opened from (the title screen, the pause menu, the game) stays in view behind it.
 *
 * <p>A sidebar lists its pages in two groups that fold: Mods &amp; Options (Glint's
 * features, what is pinned, other mods, keybind profiles) and Personalization (theme,
 * cosmetics, preferences), with the HUD editor and Glint's remaining settings at the
 * bottom. Across the top are the page's name and a small search box that reaches every
 * setting; under them, on the Mods page, a row of filters.
 *
 * <p>The screen owns the frame and what the keyboard and mouse are attached to. What
 * fills the main area is a {@link Page} of {@link Widget}s, rebuilt whenever the page,
 * the search text or the open feature changes.
 *
 * <p>The HUD editor is part of this screen: while it is open the menu steps aside and
 * {@link HudEditor} gets the frame and the input, and Escape comes back here.
 *
 * <p>Everything is drawn in "menu pixels", scaled by {@link MenuScale} so the window is
 * a sensible size at any GUI scale. Mouse positions from the game are converted on the
 * way in. Nothing here runs while the menu is closed.
 */
public final class MenuScreen extends Screen implements RowHost {
	/** The sidebar's pages, in order: the first four are Mods &amp; Options, the rest Personalization. */
	public enum Section {
		MODS("Mods", Icon.ALL),
		PINNED("Pinned", Icon.PIN),
		OTHER("Other mods", Icon.MODS),
		PROFILES("Profiles", Icon.KEYS),
		THEME("Theme", Icon.SPARKLE),
		COSMETICS("Cosmetics", Icon.CAPE),
		PREFERENCES("Preferences", Icon.SLIDERS);

		final String label;
		final Icon icon;

		Section(String label, Icon icon) {
			this.label = label;
			this.icon = icon;
		}

		boolean personal() {
			return ordinal() >= THEME.ordinal();
		}
	}

	/** The filters across the top of the Mods page. */
	public enum Filter {
		ALL("All"),
		HUD("HUD"),
		PVP("PvP"),
		QOL("QoL"),
		VISUAL("Visual");

		final String label;

		Filter(String label) {
			this.label = label;
		}

		/** Whether a feature passes this filter. HUD passes every HUD element, whatever else it is. */
		boolean shows(Feature feature) {
			return switch (this) {
				case ALL -> feature.category != Category.GENERAL;
				case HUD -> feature instanceof HudElement;
				case PVP -> feature.category == Category.PVP;
				case QOL -> feature.category == Category.QOL;
				case VISUAL -> feature.category == Category.VISUAL;
			};
		}
	}

	private static final int MAX_WIDTH = 560;
	private static final int MAX_HEIGHT = 330;
	private static final int SIDEBAR = 108;
	private static final int SIDEBAR_COMPACT = 30;
	private static final int PAD = 12;
	private static final int SEARCH_HEIGHT = 18;
	private static final int SEARCH_WIDTH = 132;
	/** Glint's own settings that have a page of their own, by the heading they are under, and so are not on the Settings page. */
	private static final java.util.Map<String, Section> HOMES = java.util.Map.of(
			"Menu", Section.PREFERENCES, "Sounds", Section.PREFERENCES, "Screens", Section.PREFERENCES,
			"Theme", Section.THEME, "Font", Section.THEME, "Backgrounds", Section.THEME, "Keybinds", Section.PROFILES);

	/** The page the menu was last on, so reopening it returns there. */
	private static Section remembered = Section.MODS;
	/** The filter the Mods page was last on. */
	private static Filter rememberedFilter = Filter.ALL;
	/** Whether Other mods also lists libraries. Kept while the game runs. */
	private static boolean showLibraries;

	private final Screen parent;
	private final GlintClient glint = GlintClient.get();
	private final Canvas canvas = new Canvas();
	/** The sidebar: its entries, and the names of its two groups. */
	private final List<Widget> nav = new ArrayList<>();

	// What is shown.
	private Section section = remembered;
	private Filter filter = rememberedFilter;
	/** What is said after the page's name at the top: how many things it lists. */
	private String titleNote = "";
	/** The feature whose settings are open, or null. */
	private Feature open;
	/** The installed mod whose page is open, or null. Never set together with {@link #open}. */
	private ModInfo openMod;
	/** The open mod's options, where Glint shows them itself; they are saved when the page is left. */
	private NativeSettings openSettings;
	/** Id of the setting to point out after search jumped to it. */
	private String highlight;
	private String query = "";
	private Page page = new Page();
	/** Which list of capes the Capes page was built from. */
	private int capesRevision;

	// Animation.
	private long lastFrame;
	private float openAnim;
	private float pageAnim = 1f;
	/** Which way the page slides in: 1 going deeper, -1 coming back, 0 for a plain fade. */
	private int pageDir;
	private float indicatorY = Float.NaN;
	/** What the cursor was over last frame, and where it was: a sound when it comes onto something. */
	private Widget lastHot;
	private int lastMouseX = -1;
	private int lastMouseY = -1;

	// Input.
	private EditBox search;
	/** What the keyboard has selected, or null. The ring is drawn only once the keyboard is in use. */
	private Widget focused;
	private boolean keyboard;
	/** The widget a mouse button went down on, which gets the drag and the release. */
	private Widget pressed;
	/** A widget that has taken over the keyboard: a key binding waiting for a key, a hex field. */
	private Widget capture;
	private Dropdown dropdown;
	/** The HUD editor, while it has taken over from the menu; null otherwise. */
	private HudEditor editor;
	/** Set when a key press was used up, so the character it also types isn't sent to search. */
	private boolean swallowChar;
	/** Tracked from key events, because a drag doesn't always report the modifiers held during it. */
	private boolean shiftHeld;

	// Geometry in menu pixels, set in init().
	private float scale = 1f;
	private int viewWidth;
	private int viewHeight;
	private int px;
	private int py;
	private int pw;
	private int ph;
	private int sidebar;
	private int searchX;
	private int searchY;
	private int searchW;
	private int contentX;
	private int contentY;
	private int contentW;
	private int contentH;

	public MenuScreen(Screen parent) {
		super(Component.literal("Glint"));
		this.parent = parent;
	}

	/** The menu, opened on the Capes section. */
	public static MenuScreen capes(Screen parent) {
		MenuScreen menu = new MenuScreen(parent);
		menu.section = Section.COSMETICS;
		return menu;
	}

	/** The menu, opened on one installed mod's page. */
	public MenuScreen(Screen parent, String modId) {
		this(parent);
		this.modToOpen = modId;
	}

	/** The menu, opened on one feature's settings page. */
	public MenuScreen(Screen parent, Feature feature) {
		this(parent);
		this.featureToOpen = feature;
	}

	/**
	 * Only the HUD editor: it opens straight away, and finishing in it goes back to
	 * {@code parent} without showing the menu. For the first-time setup's last slide.
	 */
	public static MenuScreen arrangeHud(Screen parent) {
		MenuScreen menu = new MenuScreen(parent);
		menu.editorOnly = true;
		return menu;
	}

	/** Set when this menu is only here to run the HUD editor ({@link #arrangeHud}). */
	private boolean editorOnly;

	/** What this menu was opened over. */
	public Screen parent() {
		return parent;
	}

	/** A feature whose page to show as soon as the menu is laid out; null once shown. */
	private Feature featureToOpen;

	/** A mod whose page to show as soon as the menu is laid out; null once shown. */
	private String modToOpen;

	// ----------------------------------------------------------------- layout

	/** The font in the chosen menu style. Everything in the menu draws and measures with the screen's font, so it is swapped there. */
	private void useStyleFont() {
		net.minecraft.client.gui.Font wanted = Smooth.font(minecraft, menuPixels());
		if (wanted != font) {
			((dev.glintclient.mixin.ScreenAccessor) (Object) this).glint$setFont(wanted);
		}
	}

	/** How many screen pixels one of the menu's units is. Its text is made for exactly that many. */
	private int menuPixels() {
		Window window = minecraft.getWindow();
		return MenuScale.popout(window.getWidth(), window.getHeight());
	}

	@Override
	protected void init() {
		useStyleFont();
		Window window = minecraft.getWindow();
		int guiScale = Math.max(1, window.getGuiScale());
		scale = MenuScale.popout(window.getWidth(), window.getHeight()) / (float) guiScale;
		viewWidth = (int) (width / scale);
		viewHeight = (int) (height / scale);
		// What the menu is over is drawn behind it, so it has to fit the window as it is now.
		if (parent != null && (parent.width != width || parent.height != height)) {
			parent.resize(width, height);
		}

		// A window over the game: about two thirds of it, more only where the game's window is small.
		pw = Math.min(MAX_WIDTH, Math.max(Math.round(viewWidth * 0.8f), Math.min(viewWidth - 12, 400)));
		ph = Math.min(MAX_HEIGHT, Math.max(Math.round(viewHeight * 0.84f), Math.min(viewHeight - 12, 250)));
		px = (viewWidth - pw) / 2;
		py = (viewHeight - ph) / 2;
		boolean compact = pw < 380;
		sidebar = compact ? SIDEBAR_COMPACT : SIDEBAR;

		int mainX = px + sidebar + 1;
		int mainW = pw - sidebar - 1;
		searchW = Math.min(SEARCH_WIDTH, mainW / 2 - PAD);
		searchX = px + pw - PAD - searchW;
		searchY = py + 8;
		contentX = mainX + PAD;
		contentY = searchY + SEARCH_HEIGHT + 8;
		contentW = mainW - PAD * 2;
		contentH = py + ph - 1 - contentY;

		boolean wasFocused = search != null && search.isFocused();
		// The game's own text box, unframed, on a field this screen draws: typing,
		// selection and paste all behave as they do everywhere else in the game.
		// A pixel lower than the hint is drawn, and the hint a pixel higher than the middle: the
		// caret, an underscore, then blinks clear of the hint's first letter instead of touching it.
		search = new EditBox(font, searchX + 21, searchY + 6, searchW - 26, 9, Component.literal("Search"));
		search.setBordered(false);
		search.setTextShadow(false);
		search.setMaxLength(60);
		search.setValue(query);
		search.setResponder(this::onQuery);
		search.setFocused(wasFocused);

		buildNav(compact);
		rebuild(0);
		if (modToOpen != null) {
			String wanted = modToOpen;
			modToOpen = null;
			for (ModInfo mod : mods()) {
				if (mod.id.equals(wanted)) {
					openMod(mod, null);
				}
			}
		}
		if (featureToOpen != null) {
			Feature wanted = featureToOpen;
			featureToOpen = null;
			openFeature(wanted, null);
		}
		if (editorOnly && editor == null) {
			openHudEditor(null);
		}
		// Returning from the HUD editor or resizing shouldn't replay the page change.
		pageAnim = 1f;
	}

	private void buildNav(boolean compact) {
		nav.clear();
		int y = py + 34;
		// A little tighter where the window is short, so both groups and the two entries at the bottom fit.
		int step = ph < 262 ? 17 : 19;
		java.util.Set<String> folded = glint.settings().folded();
		for (int group = 0; group < 2; group++) {
			boolean personal = group == 1;
			String fold = personal ? "nav/personalization" : "nav/mods";
			Parts.NavGroup heading = new Parts.NavGroup(personal ? "Personalization" : "Mods & Options", compact,
					() -> folded.contains(fold), () -> {
						if (!folded.remove(fold)) {
							folded.add(fold);
						}
						glint.settings().foldedChanged();
						buildNav(compact);
					});
			heading.key = personal ? "group:personalization" : "group:mods";
			place(heading, y + (personal ? 4 : 0));
			y += heading.h + (personal ? 6 : 2);
			if (folded.contains(fold)) {
				continue;
			}
			for (Section each : Section.values()) {
				if (each.personal() != personal) {
					continue;
				}
				Parts.Nav item = new Parts.Nav(each.icon, each.label, compact,
						() -> section == each && open != glint.settings(), () -> select(each));
				item.key = "nav:" + each.name().toLowerCase(Locale.ROOT);
				place(item, y);
				y += step;
			}
		}
		Parts.Nav editHud = new Parts.Nav(Icon.MOVE, "Edit HUD", compact, () -> false, () -> openHudEditor(null));
		editHud.key = "nav:edit-hud";
		place(editHud, py + ph - 8 - 18 - step);
		Parts.Nav settings = new Parts.Nav(Icon.SETTINGS, "Settings", compact,
				() -> open == glint.settings(), () -> openFeature(glint.settings(), null));
		settings.key = "nav:settings";
		place(settings, py + ph - 8 - 18);
		if (!nav.contains(focused) && focused != null && !page.items.contains(focused) && focused != page.header) {
			focused = null;
		}
	}

	private void place(Widget item, int y) {
		item.x = px + 6;
		item.y = y;
		item.w = sidebar - 12;
		nav.add(item);
	}

	// ------------------------------------------------------------- navigation

	private void select(Section chosen) {
		section = chosen;
		remembered = chosen;
		// A page in a folded group can still be gone to (from a search, the title screen): its group opens for it.
		if (glint.settings().folded().remove(chosen.personal() ? "nav/personalization" : "nav/mods")) {
			glint.settings().foldedChanged();
			buildNav(sidebar == SIDEBAR_COMPACT);
		}
		open = null;
		openMod = null;
		highlight = null;
		query = "";
		search.setValue("");
		rebuild(0);
	}
	private void onQuery(String text) {
		if (text.equals(query)) {
			return;
		}
		query = text;
		// Typing always searches, even from inside a feature's settings.
		open = null;
		openMod = null;
		highlight = null;
		rebuild(0);
	}

	/** Show a filter of the Mods page. */
	private void selectFilter(Filter chosen) {
		filter = chosen;
		rememberedFilter = chosen;
		rebuild(0);
	}

	/** The page a setting of Glint's own is on, or null for the Settings page. */
	private Section homeOf(String settingId) {
		for (Setting<?> setting : glint.settings().settings()) {
			if (setting.id().equals(settingId)) {
				return HOMES.get(setting.group());
			}
		}
		return null;
	}

	void openFeature(Feature feature, String settingToHighlight) {
		Section home = feature == glint.settings() && settingToHighlight != null ? homeOf(settingToHighlight) : null;
		if (home != null) {
			// One of Glint's settings that lives on a page of the sidebar.
			section = home;
			remembered = home;
			open = null;
			openMod = null;
			query = "";
			search.setValue("");
			highlight = settingToHighlight;
			rebuild(1);
			return;
		}
		open = feature;
		openMod = null;
		highlight = settingToHighlight;
		rebuild(1);
	}

	/** Show an installed mod's page: what it is, and a way into its settings. */
	private void openMod(ModInfo mod, String settingToHighlight) {
		open = null;
		openMod = mod;
		highlight = settingToHighlight;
		rebuild(1);
	}

	/** Have the open mod's config library write its file, if anything on the page was changed. */
	private void saveModSettings() {
		if (openSettings != null) {
			openSettings.flush();
		}
	}

	void back() {
		String left = open != null ? "card:" + open.id : openMod != null ? "mod:" + openMod.id : null;
		open = null;
		openMod = null;
		highlight = null;
		rebuild(-1);
		if (keyboard && left != null) {
			Widget card = page.find(left);
			if (card != null) {
				focus(card);
			}
		}
	}

	/** Hand over to a mod's own config screen. It returns here when it closes. */
	private void openConfigScreen(ModInfo mod) {
		saveModSettings();
		Screen screen = mod.openConfigScreen(this);
		if (screen != null) {
			glint.saveConfig();
			minecraft.setScreenAndShow(screen);
		} else {
			// It turned out not to have one after all: redraw without the offer.
			rebuild(0);
		}
	}

	private List<ModInfo> mods() {
		return InstalledMods.get(this);
	}

	/** Step aside for the HUD editor, with one element already selected if given. */
	private void openHudEditor(HudElement select) {
		dropdown = null;
		captureKeys(null);
		pressed = null;
		editor = new HudEditor(minecraft, glint.features().hudElements(), select, this::closeHudEditor);
	}

	private void closeHudEditor() {
		editor = null;
		glint.saveConfig();
		if (editorOnly) {
			minecraft.setScreenAndShow(parent);
			return;
		}
		// The menu fades back in.
		openAnim = 0f;
	}

	/** Whether the HUD editor is showing. While it is, it draws the HUD itself. */
	public boolean editingHud() {
		return editor != null;
	}

	// --------------------------------------------------------------- building

	/** Replace the page with one for the current section, search text or open feature. */
	private void rebuild(int direction) {
		dropdown = null;
		captureKeys(null);
		pressed = null;
		if (!nav.contains(focused)) {
			focused = null;
		}
		// Leaving a mod's page (or redrawing it) is when its changes are written to disk.
		saveModSettings();
		openSettings = null;
		if (open != null) {
			page = settingsPage(open);
		} else if (openMod != null) {
			page = modPage(openMod);
		} else if (!query.isBlank()) {
			page = resultsPage();
		} else {
			page = sectionPage();
		}
		pageDir = direction;
		pageAnim = 0f;
		layoutPage();

		if (highlight != null && page.find("row:" + highlight) instanceof Rows.Row row) {
			row.flash();
			page.jumpTo(row);
			if (keyboard) {
				focused = row;
			}
		} else if (keyboard && direction > 0) {
			// Opened with the keyboard: carry on from the first thing on the new page.
			for (Widget item : page.items) {
				if (item.focusable() && !item.hidden) {
					focused = item;
					break;
				}
			}
		}
	}

	/**
	 * Build the current page again where it stands, without the slide-in or losing the
	 * scroll position: its contents changed (the list of capes arrived, say), not the
	 * place the player is in.
	 */
	void refreshPage() {
		Page old = page;
		String focusedKey = focused != null && !nav.contains(focused) ? focused.key : null;
		float anim = pageAnim;
		int dir = pageDir;
		rebuild(0);
		pageAnim = anim;
		pageDir = dir;
		page.scrollLike(old);
		layoutPage();
		if (focusedKey != null) {
			focused = page.find(focusedKey);
		}
	}

	private boolean showingCapes() {
		return section == Section.COSMETICS && open == null && openMod == null && query.isBlank();
	}

	/** Place the page's widgets now, outside a frame, so they can be found and scrolled to straight away. */
	private void layoutPage() {
		canvas.font = font;
		canvas.smooth = Smooth.on();
		canvas.pixels = menuPixels();
		canvas.dt = 0f;
		page.layout(canvas, contentX, contentY, contentW, contentH);
	}

	private Card card(Feature feature) {
		String kind = feature instanceof HudElement && feature.category != Category.HUD
				? feature.category.label + " · HUD"
				: feature.category.label;
		Card card = new Card(Picture.of(feature.icon()), feature.name, kind, feature.description,
				feature.toggleable() ? feature::isEnabled : null, feature.enabled::toggle, () -> openFeature(feature, null));
		card.key = "card:" + feature.id;
		pinnable(card);
		String note = feature.cardNote();
		if (note != null) {
			card.badge(note, false);
		}
		return card;
	}

	private static Picture picture(ModInfo mod) {
		return Picture.of(() -> ModIcons.get(mod), ModIcons.SIZE, Icon.MODS);
	}

	private Card card(ModInfo mod) {
		Card card = new Card(picture(mod), mod.name, mod.version,
				mod.description.isEmpty() ? "No description." : mod.description, null, () -> { }, () -> openMod(mod, null));
		if (mod.settings() != null) {
			// Its options are drawn in Glint's own style, on its page.
			card.badge("Glint settings", true);
		} else if (mod.hasConfigScreen()) {
			// The settings button goes straight to the mod's own screen.
			card.badge("Own screen", false).settings(() -> openConfigScreen(mod));
		} else {
			card.badge("No settings", false);
		}
		card.key = "mod:" + mod.id;
		pinnable(card);
		return card;
	}

	/** Give a card its pin. A pinned card is listed under Pinned and has a button of its own on the pause menu. */
	private void pinnable(Card card) {
		java.util.Set<String> pinned = glint.settings().pinned();
		String key = card.key;
		card.pin(() -> pinned.contains(key), () -> {
			if (!pinned.remove(key)) {
				pinned.add(key);
			}
			glint.settings().pinnedChanged();
			if (section == Section.PINNED && open == null && openMod == null && query.isBlank()) {
				refreshPage();
			}
		});
	}

	private static String count(int number, String one, String many) {
		return number == 1 ? "1 " + one : number + " " + many;
	}

	private Page sectionPage() {
		titleNote = "";
		return switch (section) {
			case MODS -> modsPage();
			case PINNED -> pinnedPage();
			case OTHER -> otherModsPage();
			case PROFILES -> profilesPage();
			case THEME -> themePage();
			case COSMETICS -> cosmeticsPage();
			case PREFERENCES -> groupsPage("Menu", "Sounds", "Screens");
		};
	}

	/** Glint's own features, under a row of filters that stays put while the cards scroll. */
	private Page modsPage() {
		Page built = new Page();
		Filter[] filters = Filter.values();
		String[] labels = new String[filters.length];
		for (int i = 0; i < filters.length; i++) {
			labels[i] = filters[i].label;
		}
		built.header = new Parts.Chips(labels, () -> filter.ordinal(), index -> selectFilter(filters[index]));
		int count = 0;
		for (Feature feature : glint.features().all()) {
			if (filter.shows(feature)) {
				built.items.add(card(feature));
				count++;
			}
		}
		titleNote = count(count, "feature", "features");
		if (count == 0) {
			built.items.add(new Parts.Empty(Icon.ALL, filter.label, "Nothing here yet."));
		}
		return built;
	}

	private Page pinnedPage() {
		Page built = new Page();
		int count = 0;
		for (Feature feature : glint.features().all()) {
			if (glint.settings().pinned().contains("card:" + feature.id)) {
				built.items.add(card(feature));
				count++;
			}
		}
		for (ModInfo mod : mods()) {
			if (glint.settings().pinned().contains("mod:" + mod.id)) {
				built.items.add(card(mod));
				count++;
			}
		}
		if (count == 0) {
			built.items.add(new Parts.Empty(Icon.PIN, "Pinned",
					"Pin a feature or a mod with the pin on its card. It is listed here, and gets a button of its own on the pause menu."));
		} else {
			titleNote = count + " pinned";
		}
		return built;
	}

	/** Every other mod that is installed. Libraries only on request. */
	private Page otherModsPage() {
		Page built = new Page();
		List<ModInfo> shown = new ArrayList<>();
		int libraries = 0;
		for (ModInfo mod : mods()) {
			if (mod.library) {
				libraries++;
				if (!showLibraries) {
					continue;
				}
			}
			shown.add(mod);
		}
		if (shown.isEmpty() && libraries == 0) {
			built.items.add(new Parts.Empty(Icon.MODS, "Other mods", "No other mods are installed."));
			return built;
		}
		titleNote = count(shown.size(), "mod", "mods");
		if (!InstalledMods.modMenuPresent() && !shown.isEmpty()) {
			built.items.add(new Parts.Note("Glint finds other mods' settings screens through Mod Menu, which isn't installed. "
					+ "Add it from this instance's Mods tab in the Glint launcher."));
		}
		for (ModInfo mod : shown) {
			built.items.add(card(mod));
		}
		if (libraries > 0) {
			int hiddenCount = libraries;
			Parts.Buttons toggle = new Parts.Buttons(font).add(
					showLibraries ? "Hide libraries" : "Show " + count(hiddenCount, "library", "libraries"), false, () -> {
						showLibraries = !showLibraries;
						rebuild(0);
					});
			toggle.key = "libraries";
			built.items.add(toggle);
		}
		return built;
	}

	/** The keybind profiles saved in the launcher, each with a button that switches to it. */
	private Page profilesPage() {
		Page built = new Page();
		dev.glintclient.config.ProfileSetting setting = glint.settings().keybindProfile;
		List<dev.glintclient.profiles.KeybindProfile> profiles = glint.keybindProfiles().list();
		if (profiles.isEmpty()) {
			built.items.add(new Parts.Empty(Icon.KEYS, "No profiles yet",
					"Save a set of keybinds on the Profiles page of the Glint launcher and it is listed here, ready to switch to."));
			return built;
		}
		titleNote = count(profiles.size(), "profile", "profiles");
		built.items.add(new Parts.Note("Sets of keybinds saved in the Glint launcher. Switching to one changes the game's keys and Glint's straight away."));
		for (int i = 0; i < profiles.size(); i++) {
			dev.glintclient.profiles.KeybindProfile profile = profiles.get(i);
			int index = i + 1;
			int keys = profile.game().size();
			for (java.util.Map<String, String> each : profile.glint().values()) {
				keys += each.size();
			}
			boolean inUse = profile.id().equals(setting.get());
			Parts.Choice row = new Parts.Choice(Icon.KEYS, profile.name(), count(keys, "keybind", "keybinds"),
					() -> profile.id().equals(setting.get()), inUse ? "Apply again" : "Switch", () -> {
						setting.select(index);
						refreshPage();
					});
			row.key = "profile:" + profile.id();
			built.items.add(row);
		}
		return built;
	}

	/** How the menu looks: its theme, the game's own accent, and the pictures behind Glint's screens. */
	private Page themePage() {
		Page built = new Page();
		dev.glintclient.features.GlintSettings settings = glint.settings();
		built.items.add(new Parts.GroupLabel("Menu theme"));
		built.items.add(new Parts.Looks(settings.menuTheme::get, settings.menuTheme::set));
		addGroup(built, "Font", null);
		addGroup(built, "Theme", settings.menuTheme);
		addGroup(built, "Backgrounds", null);
		return built;
	}

	/** Capes, with the way to skins at the top. */
	private Page cosmeticsPage() {
		capesRevision = GlintCapes.get().listRevision();
		Page built = CapesPage.build(this, font);
		Parts.Buttons skins = new Parts.Buttons(font).add("Change skin", false,
				() -> minecraft.setScreenAndShow(new dev.glintclient.ui.title.CosmeticsScreen(this)));
		skins.key = "skins";
		built.items.add(0, skins);
		return built;
	}

	/** A page made of some of the headings of Glint's own settings. */
	private Page groupsPage(String... groups) {
		Page built = new Page();
		for (String group : groups) {
			addGroup(built, group, null);
		}
		return built;
	}

	/** Add one heading of Glint's own settings to a page: the heading, then its rows. */
	private void addGroup(Page built, String group, Setting<?> except) {
		dev.glintclient.features.GlintSettings settings = glint.settings();
		boolean headed = false;
		for (Setting<?> setting : settings.settings()) {
			if (!setting.group().equals(group) || setting == except) {
				continue;
			}
			Rows.Row row = Rows.forSetting(this, setting);
			if (row == null) {
				continue;
			}
			if (!headed) {
				headed = true;
				built.items.add(section(group.equals("Theme") ? "Accent" : group, settings.id));
			}
			if (setting.id().equals(highlight)) {
				settings.folded().remove(settings.id + "/" + (group.equals("Theme") ? "Accent" : group));
			}
			built.items.add(row);
		}
	}

	/** Installed mods whose name, id or description match the search. Libraries included: a search is asking. */
	private List<ModInfo> matchingMods() {
		String[] words = Search.words(query);
		List<ModInfo> found = new ArrayList<>();
		for (ModInfo mod : mods()) {
			if (Search.matches(words, mod.name, mod.id, mod.description)) {
				found.add(mod);
			}
		}
		return found;
	}

	private Page resultsPage() {
		Page built = new Page();
		titleNote = "";
		List<Feature> all = glint.features().all();
		List<Feature> features = Search.features(all, query, feature -> feature.category != Category.GENERAL);
		List<ModInfo> found = matchingMods();
		List<Search.SettingHit> hits = Search.settings(all, query);
		List<ModHit> modHits = matchingModSettings();
		if (features.isEmpty() && found.isEmpty() && hits.isEmpty() && modHits.isEmpty()) {
			built.items.add(new Parts.Empty(Icon.SEARCH, "Nothing found",
					"No feature, mod or setting matches \"" + query.trim() + "\"."));
			return built;
		}
		titleNote = count(features.size() + found.size() + hits.size() + modHits.size(), "match", "matches");
		for (Feature feature : features) {
			built.items.add(card(feature));
		}
		for (ModInfo mod : found) {
			built.items.add(card(mod));
		}
		if (!hits.isEmpty() || !modHits.isEmpty()) {
			built.items.add(new Parts.GroupLabel("Settings"));
			int index = 0;
			for (Search.SettingHit hit : hits) {
				Feature owner = hit.feature();
				Setting<?> setting = hit.setting();
				Parts.Result result = new Parts.Result(owner.icon(), owner.name, setting.name(), setting.description(),
						() -> openFeature(owner, setting.id()));
				result.key = "result:" + index++;
				built.items.add(result);
			}
			for (ModHit hit : modHits) {
				Parts.Result result = new Parts.Result(Icon.MODS, hit.mod().name, hit.setting().name(), hit.setting().description(),
						() -> openMod(hit.mod(), hit.setting().id()));
				result.key = "result:" + index++;
				built.items.add(result);
			}
		}
		return built;
	}

	private Page modPage(ModInfo mod) {
		Page built = new Page();
		String byline = mod.authors.isEmpty() ? "Version " + mod.version : "Version " + mod.version + " \u00b7 by " + mod.authors;
		built.header = new Parts.PageHeader(picture(mod), mod.name, byline, null, () -> { }, this::back);

		// Read now, not when the list was made: the mod's own screen may have changed things since.
		NativeSettings settings = mod.readSettings(this);
		openSettings = settings;
		if (settings != null) {
			String group = "";
			for (Setting<?> setting : settings.settings()) {
				Rows.Row row = Rows.forSetting(this, setting);
				if (row == null) {
					continue;
				}
				if (!setting.group().equals(group)) {
					group = setting.group();
					if (!group.isEmpty()) {
						built.items.add(section(group, "mod:" + mod.id));
					}
				}
				if (setting.id().equals(highlight)) {
					glint.settings().folded().remove("mod:" + mod.id + "/" + group);
				}
				built.items.add(row);
			}
			if (mod.hasConfigScreen()) {
				built.items.add(section("More", "mod:" + mod.id + "/page"));
				if (!settings.complete()) {
					built.items.add(new Parts.Note("Some of this mod's settings can't be shown here. They are in its own screen."));
				}
				Parts.Buttons buttons = new Parts.Buttons(font).add("Open its own screen", false, () -> openConfigScreen(mod));
				buttons.key = "buttons";
				built.items.add(buttons);
			}
		} else if (mod.hasConfigScreen()) {
			Parts.Buttons buttons = new Parts.Buttons(font).add("Open settings", true, () -> openConfigScreen(mod));
			buttons.key = "buttons";
			built.items.add(buttons);
			built.items.add(new Parts.Note("This mod's settings open in its own screen. Closing it brings you back here."));
		} else if (InstalledMods.modMenuPresent()) {
			built.items.add(new Parts.Note("This mod has no settings screen."));
		} else {
			built.items.add(new Parts.Note("Glint finds other mods' settings screens through Mod Menu, which isn't installed. "
					+ "Add it from this instance's Mods tab in the Glint launcher."));
		}
		if (!mod.description.isEmpty()) {
			built.items.add(section("Description", "mod:" + mod.id + "/page"));
			built.items.add(new Parts.Note(mod.description));
		}
		built.items.add(section("About", "mod:" + mod.id + "/page"));
		built.items.add(new Parts.Info("Version", mod.version));
		built.items.add(new Parts.Info("Mod ID", mod.id));
		if (!mod.authors.isEmpty()) {
			built.items.add(new Parts.Info("Authors", mod.authors));
		}
		if (!mod.license.isEmpty()) {
			built.items.add(new Parts.Info("License", mod.license));
		}
		if (settings != null) {
			built.items.add(new Parts.Info("Settings read from", settings.library));
		}
		return built;
	}

	/** A setting of an installed mod that search found. */
	private record ModHit(ModInfo mod, Setting<?> setting) {
	}

	/** Settings of installed mods that match the search, among those Glint can show itself. */
	private List<ModHit> matchingModSettings() {
		String[] words = Search.words(query);
		List<ModHit> found = new ArrayList<>();
		for (ModInfo mod : mods()) {
			if (mod.settings() == null) {
				continue;
			}
			for (Setting<?> setting : mod.settings().settings()) {
				if (Search.settingMatches(words, setting, mod.name)) {
					found.add(new ModHit(mod, setting));
				}
			}
		}
		return found;
	}

	private Page settingsPage(Feature feature) {
		Page built = new Page();
		built.header = new Parts.PageHeader(Picture.of(feature.icon()), feature.name,
				feature == glint.settings() ? "Setup, other players and restricted features." : feature.description,
				feature.toggleable() ? feature::isEnabled : null, feature.enabled::toggle, this::back);
		if (feature instanceof HudElement hud) {
			Parts.Buttons buttons = new Parts.Buttons(font)
					.add("Move on screen", true, () -> openHudEditor(hud))
					.add("Reset position", false, hud::resetPosition);
			buttons.key = "buttons";
			built.items.add(buttons);
		}
		String notice = feature.notice();
		if (notice != null) {
			Parts.Note note = new Parts.Note(notice);
			note.key = "notice";
			built.items.add(note);
		}
		String group = "";
		for (Setting<?> setting : feature.settings()) {
			if (feature == glint.settings() && HOMES.containsKey(setting.group())) {
				// On a page of its own in the sidebar.
				continue;
			}
			Rows.Row row = Rows.forSetting(this, setting);
			if (row == null) {
				continue;
			}
			if (!setting.group().equals(group)) {
				group = setting.group();
				if (!group.isEmpty()) {
					built.items.add(section(group, feature.id));
				}
			}
			if (setting.id().equals(highlight)) {
				// Search is pointing at this setting: its section opens for it.
				glint.settings().folded().remove(feature.id + "/" + group);
			}
			built.items.add(row);
		}
		return built;
	}

	/** A heading on a settings page that folds what is under it away, and remembers that. */
	private Parts.GroupLabel section(String label, String pageId) {
		dev.glintclient.features.GlintSettings settings = glint.settings();
		return new Parts.GroupLabel(label, pageId + "/" + label, settings.folded(), settings::foldedChanged);
	}

	// ------------------------------------------------- services for widgets

	/** Show the list for a choice box. */
	@Override
	public void openDropdown(Widget owner, int boxX, int boxY, int boxW, int boxH, String[] labels, int current, IntConsumer pick) {
		dropdown = new Dropdown(owner, font, boxX, boxY, boxW, boxH, px + 4, px + pw - 4, py + ph - 4, labels, current, pick);
	}

	/** The row whose dropdown is open, or null. */
	@Override
	public Widget dropdownOwner() {
		return dropdown == null ? null : dropdown.owner;
	}

	/** Give one widget every key until it lets go (pass null). */
	@Override
	public void captureKeys(Widget widget) {
		Widget previous = capture;
		capture = widget;
		if (previous != null && previous != widget) {
			previous.blur();
		}
	}

	@Override
	public String clipboard() {
		return minecraft.keyboardHandler.getClipboard();
	}

	@Override
	public void copy(String text) {
		minecraft.keyboardHandler.setClipboard(text);
	}

	private void click() {
		UiSounds.click();
	}

	// ---------------------------------------------------------------- drawing

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		if (editor != null) {
			if (minecraft.level != null) {
				// Editing the HUD in a world: dim only slightly and don't blur, so elements
				// can be placed against the real game view.
				graphics.fill(0, 0, width, height, 0x55000000);
			} else {
				super.extractBackground(graphics, mouseX, mouseY, partialTick);
			}
			return;
		}
		// The menu is a window over whatever it was opened from, which goes on being shown
		// behind it (without the cursor, so nothing there lights up). The game does the
		// same for its own overlays.
		boolean blurredAlready = false;
		if (parent != null) {
			parent.extractBackground(graphics, -1, -1, partialTick);
			graphics.nextStratum();
			parent.extractRenderState(graphics, -1, -1, partialTick);
			graphics.nextStratum();
			// The game's ordinary screens blur what is behind them; the two Glint opens over most don't.
			blurredAlready = !(parent instanceof net.minecraft.client.gui.screens.PauseScreen
					|| parent instanceof net.minecraft.client.gui.screens.TitleScreen);
		} else if (minecraft.level == null) {
			super.extractBackground(graphics, mouseX, mouseY, partialTick);
			blurredAlready = true;
		}
		if (GlintLook.current() == Theme.Look.GLASS && !blurredAlready && minecraft.options.getMenuBackgroundBlurriness() >= 1f) {
			try {
				graphics.blurBeforeThisStratum();
			} catch (IllegalStateException e) {
				// Something behind the menu has blurred the frame already, which is all the glass needs.
			}
		}
		minecraft.gui.hud.extractDeferredSubtitles();
	}

	/** How long drawing the menu has taken in all, and over how many frames. For tests. */
	public static long drawNanos;
	public static int drawFrames;

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		long timed = System.nanoTime();
		// The menu's own colors, for as long as it is drawing. The HUD editor shows the HUD, which keeps its own.
		if (editor == null) {
			Theme.enter(GlintLook.current());
		}
		try {
			drawMenu(graphics, mouseX, mouseY, partialTick);
		} finally {
			Theme.leave();
			drawNanos += System.nanoTime() - timed;
			drawFrames++;
		}
	}

	private void drawMenu(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		long now = System.nanoTime();
		Canvas c = canvas;
		c.dt = lastFrame == 0 ? 0f : Math.min(0.05f, (now - lastFrame) / 1_000_000_000f);
		lastFrame = now;
		if (font != Smooth.font(minecraft, menuPixels())) {
			// The menu style was changed (on this very page, most likely): lay everything out again in the other font.
			init();
		}
		c.g = graphics;
		c.font = font;
		c.smooth = Smooth.on();
		c.pixels = scale * Math.max(1, minecraft.getWindow().getGuiScale());
		c.animate = glint.settings().animations.get();
		ModIcons.newFrame();
		if (editor != null) {
			// The editor works in the game's own GUI pixels, like the HUD it arranges.
			c.pixels = Math.max(1, minecraft.getWindow().getGuiScale());
			c.font = Smooth.font(minecraft, c.pixels);
			c.mouseX = mouseX;
			c.mouseY = mouseY;
			editor.draw(c, width, height);
			return;
		}
		c.mouseX = (int) (mouseX / scale);
		c.mouseY = (int) (mouseY / scale);
		openAnim = c.approach(openAnim, 1f, 16f);
		pageAnim = c.approach(pageAnim, 1f, 18f);

		// While something is being dragged it stays "hovered"; under a dropdown nothing is.
		Widget hot = dropdown != null ? null : pressed != null ? pressed : pick(c.mouseX, c.mouseY);
		Widget ringed = keyboard ? focused : null;
		// The cursor coming onto something is heard, softly. Something sliding under a still cursor is not.
		boolean moved = c.mouseX != lastMouseX || c.mouseY != lastMouseY;
		if (hot != null && hot != lastHot && moved && pressed == null && lastMouseX >= 0 && openAnim > 0.9f) {
			UiSounds.hover();
		}
		if (moved || hot == null) {
			lastHot = hot;
		}
		lastMouseX = c.mouseX;
		lastMouseY = c.mouseY;

		Theme.Look look = GlintLook.current();
		Matrix3x2fStack pose = graphics.pose();
		pose.pushMatrix();
		pose.scale(scale, scale);
		c.alpha = 1f;
		// What is behind dims a little, so the window reads as in front of it.
		c.rect(0, 0, viewWidth + 1, viewHeight + 1, Theme.withAlpha(0xFF000000, (int) ((look == Theme.Look.GLASS ? 0x38 : 0x50) * openAnim)));
		// The window pops out: it grows the last few percent and fades in.
		float grown = 0.96f + 0.04f * openAnim;
		pose.translate(px + pw / 2f, py + ph / 2f);
		pose.scale(grown, grown);
		pose.translate(-(px + pw / 2f), -(py + ph / 2f));
		c.alpha = openAnim;

		// A soft shadow, then the window.
		for (int ring = 3; ring >= 1; ring--) {
			c.round(px - ring, py - ring + 2, pw + ring * 2, ph + ring * 2, 2, Theme.withAlpha(0xFF000000, 0x16));
		}
		c.round(px, py, pw, ph, 2, Theme.BG);
		c.outline(px, py, pw, ph, 2, Theme.BORDER);
		if (look.pixel()) {
			// The game's own panels: lit from the top left.
			int lit = look == Theme.Look.MINECRAFT ? 0xFFFFFFFF : 0xFF5C5C5C;
			int shaded = look == Theme.Look.MINECRAFT ? 0xFF7B7B7B : 0xFF1C1C1C;
			c.rect(px + 2, py + 1, pw - 4, 1, lit);
			c.rect(px + 1, py + 2, 1, ph - 4, lit);
			c.rect(px + 2, py + ph - 2, pw - 4, 1, shaded);
			c.rect(px + pw - 2, py + 2, 1, ph - 4, shaded);
		}
		c.rect(px + sidebar, py + 1, 1, ph - 2, Theme.BORDER);

		boolean compact = sidebar == SIDEBAR_COMPACT;
		c.icon(Icon.GLINT, px + (compact ? 9 : 12), py + 11, Theme.ACCENT);
		if (!compact) {
			c.wideText("Glint", px + 29, py + 13, Theme.TEXT);
		}
		for (int i = 0; i < nav.size(); i++) {
			Widget item = nav.get(i);
			item.draw(c, item == hot, item == ringed);
			if (item instanceof Parts.Nav entry && entry.isSelected()) {
				// A marker that slides between entries.
				indicatorY = Float.isNaN(indicatorY) ? item.y : c.approach(indicatorY, item.y, 22f);
			}
		}
		if (!Float.isNaN(indicatorY)) {
			pose.pushMatrix();
			pose.translate(px + 1, indicatorY + 4f);
			c.rect(0, 0, 2, 10, Theme.ACCENT);
			pose.popMatrix();
		}

		// The page's name, and how much is on it.
		boolean deeper = open != null || openMod != null;
		String title = open == glint.settings() ? "Settings" : !query.isBlank() ? "Results" : section.label;
		int titleX = contentX;
		int titleRoom = searchX - 8 - titleX;
		net.minecraft.client.gui.Font heading = c.wide();
		c.wideText(Canvas.fit(heading, title, titleRoom), titleX, searchY + 5, deeper ? Theme.MUTED : Theme.TEXT);
		if (!deeper && !titleNote.isEmpty() && heading.width(title) + 8 + font.width(titleNote) <= titleRoom) {
			c.text(titleNote, titleX + heading.width(title) + 7, searchY + 5, Theme.FAINT);
		}

		// The game only passes on typed characters while text input is switched on, which it
		// does for its own text fields. Glint's boxes (a list's search, a name, a hex color)
		// are not those, and typing anywhere in the menu is a search, so it is kept on for
		// as long as the menu is up. The game switches it off again when the screen closes.
		if (editor == null) {
			minecraft.textInputManager().startTextInput(this);
		} else {
			minecraft.textInputManager().stopTextInput(this);
		}

		boolean searching = search.isFocused();
		boolean overSearch = dropdown == null && overSearch(c.mouseX, c.mouseY);
		int field = searching ? Theme.ACCENT : overSearch ? Theme.FAINT : Theme.BORDER;
		if (c.smooth) {
			// A pill, like the filters under it.
			Smooth.fill(graphics, searchX, searchY, searchW, SEARCH_HEIGHT, SEARCH_HEIGHT / 2f, c.tint(Theme.SURFACE), c.pixels);
			Smooth.outline(graphics, searchX, searchY, searchW, SEARCH_HEIGHT, SEARCH_HEIGHT / 2f, 1f, c.tint(field), c.pixels);
		} else {
			c.round(searchX, searchY, searchW, SEARCH_HEIGHT, 2, Theme.SURFACE);
			c.outline(searchX, searchY, searchW, SEARCH_HEIGHT, 2, field);
		}
		c.icon(Icon.SEARCH, searchX + 6, searchY + 3, searching ? Theme.ACCENT : Theme.MUTED);
		search.setTextColor(Theme.TEXT);
		search.extractRenderState(graphics, c.mouseX, c.mouseY, partialTick);

		// The capes to choose from arrive from the service after the page is first built.
		if (showingCapes() && pressed == null && capesRevision != GlintCapes.get().listRevision()) {
			refreshPage();
		}
		page.layout(c, contentX, contentY, contentW, contentH);
		pose.pushMatrix();
		float settle = 1f - pageAnim;
		pose.translate(pageDir * settle * 8f, pageDir == 0 ? settle * 4f : 0f);
		c.alpha = openAnim * pageAnim;
		page.draw(c, hot, ringed);
		pose.popMatrix();

		c.alpha = openAnim;
		if (dropdown != null) {
			dropdown.draw(c);
		}
		pose.popMatrix();
	}

	// ------------------------------------------------------------------ mouse

	private boolean overSearch(double mouseX, double mouseY) {
		return Widget.inside(mouseX, mouseY, searchX, searchY, searchW, SEARCH_HEIGHT);
	}

	/** The sidebar entry or page widget under the cursor, or null. */
	private Widget pick(double mouseX, double mouseY) {
		if (!Widget.inside(mouseX, mouseY, px, py, pw, ph)) {
			return null;
		}
		for (int i = 0; i < nav.size(); i++) {
			if (nav.get(i).contains(mouseX, mouseY)) {
				return nav.get(i);
			}
		}
		return page.pick(mouseX, mouseY);
	}

	private boolean present(Widget widget) {
		return widget == page.header || page.items.contains(widget) || nav.contains(widget);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (editor != null) {
			return editor.mouseDown(event.x(), event.y(), event.button());
		}
		double mouseX = event.x() / scale;
		double mouseY = event.y() / scale;
		if (dropdown != null) {
			if (!dropdown.contains(mouseX, mouseY)) {
				dropdown = null;
				UiSounds.play(UiSounds.Effect.CLOSE);
			} else if (dropdown.click(mouseY)) {
				dropdown = null;
				UiSounds.next(UiSounds.Effect.SELECT);
				click();
			}
			return true;
		}
		if (!Widget.inside(mouseX, mouseY, px, py, pw, ph)) {
			// A click on what is behind the window puts the window away.
			onClose();
			return true;
		}
		Widget hit = pick(mouseX, mouseY);
		if (capture != null && capture != hit) {
			captureKeys(null);
		}
		if (overSearch(mouseX, mouseY)) {
			focusSearch();
			search.mouseClicked(new MouseButtonEvent(mouseX, mouseY, event.buttonInfo()), doubleClick);
			return true;
		}
		if (hit != null && hit.mouseDown(mouseX, mouseY, event.button())) {
			keyboard = false;
			search.setFocused(false);
			// The click may have replaced the page, and this widget with it.
			if (present(hit)) {
				pressed = hit;
				focused = hit.focusable() ? hit : null;
			}
			if (hit instanceof Parts.Nav || hit instanceof Parts.NavGroup) {
				UiSounds.next(UiSounds.Effect.TAB);
			}
			click();
			return true;
		}
		return false;
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
		if (editor != null) {
			editor.mouseDrag(event.x(), event.y(), event.hasShiftDown() || shiftHeld);
			return true;
		}
		if (pressed != null) {
			pressed.mouseDrag(event.x() / scale, event.y() / scale);
			return true;
		}
		return false;
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		if (editor != null) {
			editor.mouseUp();
			return true;
		}
		if (pressed != null) {
			pressed.mouseUp();
			pressed = null;
		}
		return true;
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (editor != null) {
			return editor.mouseScrolled(mouseX, mouseY, scrollY);
		}
		dropdown = null;
		page.scrollBy((float) (-scrollY * Page.WHEEL_STEP));
		return true;
	}

	// --------------------------------------------------------------- keyboard

	private void focusSearch() {
		captureKeys(null);
		focused = null;
		search.setFocused(true);
	}

	private void focus(Widget widget) {
		search.setFocused(false);
		focused = widget;
		keyboard = true;
		if (page.items.contains(widget)) {
			page.reveal(widget);
		}
	}

	/** Everything the keyboard can select, in Tab order: sidebar, then the page. */
	private List<Widget> focusables() {
		List<Widget> all = new ArrayList<>(nav);
		if (page.header != null && page.header.focusable()) {
			all.add(page.header);
		}
		for (Widget item : page.items) {
			if (item.focusable() && !item.hidden) {
				all.add(item);
			}
		}
		return all;
	}

	/** Tab and Shift+Tab: search, the sidebar, the page, and round again. */
	private void cycleFocus(boolean backwards) {
		List<Widget> all = focusables();
		// Stop 0 is the search box; the widgets follow. Nothing selected counts as the search box.
		int current = search.isFocused() ? 0 : all.indexOf(focused) + 1;
		int next = Math.floorMod(current + (backwards ? -1 : 1), all.size() + 1);
		if (next == 0) {
			focusSearch();
		} else {
			focus(all.get(next - 1));
		}
	}

	/** Arrow keys: the nearest selectable thing in that direction. */
	private void moveFocus(int dx, int dy) {
		List<Widget> all = focusables();
		if (focused == null || !all.contains(focused)) {
			// Nothing selected yet: start at the top of the page, or the sidebar if it is empty.
			for (Widget widget : all) {
				if (!nav.contains(widget) && widget != page.header) {
					focus(widget);
					return;
				}
			}
			if (!all.isEmpty()) {
				focus(all.get(0));
			}
			return;
		}
		Widget from = focused;
		boolean fromNav = nav.contains(from);
		Widget best = null;
		int bestScore = Integer.MAX_VALUE;
		for (Widget to : all) {
			if (to == from) {
				continue;
			}
			int along;
			int across;
			if (dy != 0) {
				// Up and down stay within the sidebar or within the page.
				if (nav.contains(to) != fromNav) {
					continue;
				}
				along = ((to.y + to.h / 2) - (from.y + from.h / 2)) * dy;
				across = gap(from.x, from.w, to.x, to.w);
			} else {
				along = ((to.x + to.w / 2) - (from.x + from.w / 2)) * dx;
				across = gap(from.y, from.h, to.y, to.h);
			}
			if (along <= 0) {
				continue;
			}
			int score = along + across * 4;
			if (score < bestScore) {
				bestScore = score;
				best = to;
			}
		}
		if (best != null) {
			focus(best);
		} else if (dy < 0 && !fromNav) {
			focusSearch();
		}
	}

	/** How far apart two spans are; 0 if they overlap. */
	private static int gap(int startA, int sizeA, int startB, int sizeB) {
		return Math.max(0, Math.max(startA - (startB + sizeB), startB - (startA + sizeA)));
	}

	/** Enter in the search box: go straight to the best match. */
	private void openFirstResult() {
		if (query.isBlank()) {
			return;
		}
		List<Feature> all = glint.features().all();
		List<Feature> features = Search.features(all, query, feature -> feature.category != Category.GENERAL);
		if (!features.isEmpty()) {
			openFeature(features.get(0), null);
			return;
		}
		List<ModInfo> found = matchingMods();
		if (!found.isEmpty()) {
			openMod(found.get(0), null);
			return;
		}
		List<Search.SettingHit> hits = Search.settings(all, query);
		if (!hits.isEmpty()) {
			openFeature(hits.get(0).feature(), hits.get(0).setting().id());
			return;
		}
		List<ModHit> modHits = matchingModSettings();
		if (!modHits.isEmpty()) {
			openMod(modHits.get(0).mod(), modHits.get(0).setting().id());
		}
	}

	/** Escape undoes one step: leave a settings page, then clear the search, then close. */
	private void escape() {
		if (open != null || openMod != null) {
			back();
			UiSounds.play(UiSounds.Effect.CLOSE);
		} else if (!query.isEmpty()) {
			search.setValue("");
		} else {
			onClose();
		}
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		swallowChar = false;
		if (isShift(event)) {
			shiftHeld = true;
		}
		if (editor != null) {
			// Escape goes back to the menu, as it does from a settings page.
			if (event.isEscape()) {
				closeHudEditor();
			} else {
				editor.key(event);
			}
			swallowChar = true;
			return true;
		}
		if (capture != null) {
			Widget had = capture;
			capture.keyDown(event);
			// The character this key types belongs to the box that has the keyboard. Only when the
			// key ended that (a key being bound, say) is the character dropped, so it isn't typed into search.
			swallowChar = capture != had;
			return true;
		}
		if (dropdown != null) {
			if (dropdown.key(event)) {
				dropdown = null;
				UiSounds.play(event.isSelection() ? UiSounds.Effect.SELECT : UiSounds.Effect.CLOSE);
			}
			swallowChar = true;
			return true;
		}
		if (event.isEscape()) {
			escape();
			return true;
		}
		if (event.isCycleFocus()) {
			cycleFocus(event.hasShiftDown());
			return true;
		}
		if (search.isFocused()) {
			if (event.isDown()) {
				focused = null;
				moveFocus(0, 1);
				return true;
			}
			if (event.isConfirmation()) {
				openFirstResult();
				return true;
			}
			search.keyPressed(event);
			return true;
		}
		if (keyboard && focused != null && focused.keyDown(event)) {
			swallowChar = true;
			return true;
		}
		if (event.isUp() || event.isDown() || event.isLeft() || event.isRight()) {
			moveFocus(event.isLeft() ? -1 : event.isRight() ? 1 : 0, event.isUp() ? -1 : event.isDown() ? 1 : 0);
			return true;
		}
		if (event.input() == InputConstants.KEY_SLASH || (event.hasControlDown() && event.input() == InputConstants.KEY_F)) {
			focusSearch();
			swallowChar = true;
			return true;
		}
		return false;
	}

	private static boolean isShift(KeyEvent event) {
		return event.input() == InputConstants.KEY_LSHIFT || event.input() == InputConstants.KEY_RSHIFT;
	}

	@Override
	public boolean keyReleased(KeyEvent event) {
		// The character a used-up key press types has arrived by now.
		swallowChar = false;
		if (isShift(event)) {
			shiftHeld = false;
		}
		if (capture != null && capture.keyUp(event)) {
			return true;
		}
		return super.keyReleased(event);
	}

	@Override
	public boolean charTyped(CharacterEvent event) {
		if (swallowChar) {
			return true;
		}
		if (capture != null) {
			capture.typed(event.codepointAsString());
			return true;
		}
		// Typing anywhere is a search.
		if (!search.isFocused()) {
			focusSearch();
		}
		search.charTyped(event);
		return true;
	}

	// -------------------------------------------------------------- lifecycle

	@Override
	public void onClose() {
		saveModSettings();
		glint.saveConfig();
		minecraft.setScreenAndShow(parent);
	}

	@Override
	public void removed() {
		saveModSettings();
		glint.saveConfig();
	}

	@Override
	public boolean isPauseScreen() {
		// Opened from a paused game (the pause menu, or Options from it), the game stays paused.
		return parent != null && parent.isPauseScreen();
	}

	// ------------------------------------------------------ for the game test

	/**
	 * Where something is on screen, in the game's GUI pixels: x, y, width, height. Keys
	 * are {@code nav:hud}, {@code card:fps}, {@code row:layout}, {@code result:0},
	 * {@code header}, {@code search} or {@code dropdown}; add {@code #part} for a piece of
	 * it, such as {@code card:fps#toggle} or {@code dropdown#1}. Null if it isn't shown.
	 */
	public int[] locate(String key) {
		int hash = key.indexOf('#');
		String id = hash < 0 ? key : key.substring(0, hash);
		String part = hash < 0 ? null : key.substring(hash + 1);
		if (editor != null) {
			// Already in GUI pixels.
			return editor.locate(id, part);
		}
		int[] rect = null;
		if (id.equals("search")) {
			rect = new int[] {searchX, searchY, searchW, SEARCH_HEIGHT};
		} else if (id.equals("dropdown")) {
			rect = dropdown == null || part == null ? null : dropdown.item(Integer.parseInt(part));
		} else {
			Widget widget = page.find(id);
			for (Widget item : nav) {
				if (id.equals(item.key)) {
					widget = item;
				}
			}
			if (id.startsWith("chip:") && page.header instanceof Parts.Chips chips) {
				// A filter of the Mods page, by its name.
				widget = chips;
				part = id.substring(5);
			}
			if (widget != null && !widget.hidden) {
				rect = part == null ? new int[] {widget.x, widget.y, widget.w, widget.h} : widget.part(part);
			}
		}
		if (rect == null) {
			return null;
		}
		return new int[] {Math.round(rect[0] * scale), Math.round(rect[1] * scale),
				Math.round(rect[2] * scale), Math.round(rect[3] * scale)};
	}

	/** Scroll the page so the named widget is in view, as the keyboard would. */
	public void reveal(String key) {
		Widget widget = page.find(key.contains("#") ? key.substring(0, key.indexOf('#')) : key);
		if (editor == null && widget != null && page.items.contains(widget)) {
			page.jumpTo(widget);
			layoutPage();
			// A piece of a row taller than the view (a line far down a long list) is brought into view itself.
			int[] piece = key.contains("#") ? widget.part(key.substring(key.indexOf('#') + 1)) : null;
			if (piece != null) {
				page.jumpToPiece(widget, piece[1] - widget.y, piece[3]);
				layoutPage();
			}
		}
	}

	/** How many times a settings page has drawn an item preview. */
	public static int previewsDrawn() {
		return Rows.ItemPreview.drawn;
	}

	/** Id of the element selected in the HUD editor, or null. */
	public String selectedHudId() {
		return editor == null ? null : editor.selectedId();
	}

	/** The label on a card ("Own screen", "No settings"), or null. */
	public String badgeOf(String key) {
		return page.find(key) instanceof Card card ? card.badge() : null;
	}

	/** True once the opening and page animations have finished. */
	public boolean settled() {
		return editor != null || (openAnim >= 1f && pageAnim >= 1f);
	}

	/** Id of the feature whose settings are open, or null. */
	public String openFeatureId() {
		return open != null ? open.id : openMod != null ? "mod:" + openMod.id : null;
	}

	public Section section() {
		return section;
	}

	/** The filter the Mods page is on. */
	public Filter filter() {
		return filter;
	}

	/** The window's rectangle in the game's GUI pixels: x, y, width, height. For tests. */
	public int[] panel() {
		return new int[] {Math.round(px * scale), Math.round(py * scale), Math.round(pw * scale), Math.round(ph * scale)};
	}
}
