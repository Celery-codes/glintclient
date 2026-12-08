package dev.glintclient.ui;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import dev.glintclient.GlintClient;
import dev.glintclient.config.Setting;
import dev.glintclient.feature.Category;
import dev.glintclient.feature.Feature;
import dev.glintclient.hud.HudElement;
import dev.glintclient.setup.SetupPlan;
import dev.glintclient.theme.Theme;
import dev.glintclient.ui.title.Backgrounds;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.joml.Matrix3x2fStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntConsumer;

/**
 * The first-time setup: what a new instance opens on in place of the title screen. A
 * screen of its own, over the title screen's picture, that goes through a few slides.
 *
 * <p>The first slide asks how much to set up. <b>Quick setup</b> is one slide: pick a way
 * of playing and Glint turns on the mods that suit it ({@link SetupPlan.Playstyle}).
 * <b>Full setup</b> is a list of every mod with a switch, then a slide for each one that
 * is on: a preview on one side ({@link SetupPreview}), its few most useful settings on
 * the other, and the rest behind "All settings". <b>Skip setup</b> leaves everything as
 * it is. Whichever way, the last slide says where to change things later, and the
 * instance isn't asked again.
 *
 * <p>Escape does not close it: a stray key shouldn't lose a new player the setup, and
 * Skip setup is on every slide. The settings rows are the menu's own ({@link Rows}),
 * which is why this is a {@link RowHost}.
 */
public final class SetupScreen extends Screen implements RowHost {
	/** The slides. {@code MOD} is shown once for each mod that is on. */
	public enum Slide {
		WELCOME,
		QUICK,
		MODS,
		MOD,
		DONE
	}

	private static final int TOP = 36;
	private static final int FOOT = 38;
	private static final int MAX_WIDTH = 720;

	private final Screen parent;
	private final GlintClient glint = GlintClient.get();
	private final Canvas canvas = new Canvas();
	/** Which mods were on when the setup opened, so picking another way of playing starts from there again. */
	private final Map<String, Boolean> before = new HashMap<>();

	// Where the setup is.
	private Slide slide = Slide.WELCOME;
	/** Whether the last slide was reached through Quick setup. */
	private boolean quick;
	private SetupPlan.Playstyle playstyle;
	/** The mods that get a slide, in order. */
	private List<Feature> chosen = List.of();
	private int index;
	/** Whether the slide's mod is showing all of its settings. */
	private boolean allSettings;
	private SetupPreview preview;

	// What is on the slide: pieces placed by hand each frame, and a scrolling column.
	private final List<Widget> fixed = new ArrayList<>();
	private Page page = new Page();
	private boolean hasPage;
	private SetupParts.Title title;
	private SetupParts.Words words;
	private final List<SetupParts.Option> options = new ArrayList<>();
	private SetupParts.Check newInstances;
	private SetupParts.Button back;
	private SetupParts.Button next;
	private SetupParts.Button arrange;
	private SetupParts.Link skip;
	private SetupParts.ModHeader modHeader;

	// Animation.
	private long lastFrame;
	private float shown;
	private float slideAnim = 1f;
	private int slideDir;
	private float progress;
	private float shiftX;
	private float shiftY;
	private Widget lastHot;
	private int lastMouseX = -1;
	private int lastMouseY = -1;

	// Input.
	private Widget focused;
	private boolean keyboard;
	private Widget pressed;
	private Widget capture;
	private Dropdown dropdown;
	private boolean swallowChar;

	// Geometry in the setup's own pixels, set in init().
	private float scale = 1f;
	private int viewWidth;
	private int viewHeight;
	private int cx;
	private int cw;
	private int top;
	private int bottom;
	// The preview's rectangle on a mod's slide.
	private int previewX;
	private int previewY;
	private int previewW;
	private int previewH;
	// The scrolling column's rectangle.
	private int pageX;
	private int pageY;
	private int pageW;
	private int pageH;

	public SetupScreen(Screen parent) {
		super(Component.literal("Glint setup"));
		this.parent = parent;
		for (Feature feature : glint.features().all()) {
			before.put(feature.id, feature.isEnabled());
		}
	}

	// ----------------------------------------------------------------- layout

	/** How many screen pixels one of the setup's units is. */
	private int pixels() {
		Window window = minecraft.getWindow();
		return MenuScale.popout(window.getWidth(), window.getHeight());
	}

	private Font text() {
		return Smooth.font(minecraft, pixels());
	}

	@Override
	protected void init() {
		Window window = minecraft.getWindow();
		scale = pixels() / (float) Math.max(1, window.getGuiScale());
		viewWidth = (int) (width / scale);
		viewHeight = (int) (height / scale);
		int side = Math.clamp(viewWidth / 14, 12, 60);
		cw = Math.min(viewWidth - side * 2, MAX_WIDTH);
		cx = (viewWidth - cw) / 2;
		top = TOP;
		bottom = viewHeight - FOOT;
		build(0);
		// Coming back from the HUD editor or a resize shouldn't replay the slide's arrival.
		slideAnim = 1f;
	}

	/** The mods in the order the list shows them: what is drawn on the HUD first, then by kind. */
	private List<Feature> listed(int group) {
		List<Feature> found = new ArrayList<>();
		for (Feature feature : glint.features().all()) {
			if (!feature.toggleable() || feature.category == Category.GENERAL) {
				continue;
			}
			boolean hud = feature instanceof HudElement;
			boolean here = switch (group) {
				case 0 -> hud || feature.category == Category.HUD;
				case 1 -> !hud && feature.category == Category.PVP;
				case 2 -> !hud && feature.category == Category.QOL;
				default -> !hud && feature.category == Category.VISUAL;
			};
			if (here) {
				found.add(feature);
			}
		}
		return found;
	}

	private static final String[] GROUPS = {"HUD", "PvP", "Quality of life", "Visual"};

	/** The mods that are on and have something to set, which is what gets a slide. */
	private List<Feature> withSlides() {
		List<Feature> found = new ArrayList<>();
		for (int group = 0; group < GROUPS.length; group++) {
			for (Feature feature : listed(group)) {
				if (feature.isEnabled() && !feature.settings().isEmpty()) {
					found.add(feature);
				}
			}
		}
		return found;
	}

	private int enabledCount() {
		int count = 0;
		for (int group = 0; group < GROUPS.length; group++) {
			for (Feature feature : listed(group)) {
				count += feature.isEnabled() ? 1 : 0;
			}
		}
		return count;
	}

	private boolean anyHud() {
		for (HudElement hud : glint.features().hudElements()) {
			if (hud.isEnabled()) {
				return true;
			}
		}
		return false;
	}

	private static String names(List<Feature> features) {
		StringBuilder names = new StringBuilder();
		for (Feature feature : features) {
			names.append(names.isEmpty() ? "" : ", ").append(feature.name);
		}
		return names.toString();
	}

	/** Make the pieces of the slide the setup is on. {@code direction} is which way it arrives from. */
	private void build(int direction) {
		dropdown = null;
		captureKeys(null);
		pressed = null;
		focused = null;
		fixed.clear();
		options.clear();
		page = new Page();
		hasPage = false;
		title = null;
		words = null;
		newInstances = null;
		back = null;
		next = null;
		arrange = null;
		skip = null;
		preview = null;
		slideDir = direction;
		slideAnim = 0f;

		switch (slide) {
			case WELCOME -> {
				title = new SetupParts.Title("Welcome to Glint",
						"Set this instance up the way you play. Nothing here is final: all of it can be changed later from Glint's menu.");
				options.add(new SetupParts.Option("option:quick", Icon.SPARKLE, "Quick setup",
						"Say how you play, and Glint turns on the mods that suit it.", null, "About ten seconds", true, null,
						() -> go(Slide.QUICK, 1)));
				options.add(new SetupParts.Option("option:full", Icon.SLIDERS, "Full setup",
						"Choose your mods from the whole list, then set each one up with a preview beside it.", null, "A slide for each mod", false, null,
						() -> go(Slide.MODS, 1)));
				options.add(new SetupParts.Option("option:skip", Icon.FORWARD, "Skip setup",
						"Go straight to the game as it is. The setup can be run again from Glint's settings.", null, "Nothing changes", false, null,
						this::endSetup));
				newInstances = new SetupParts.Check("new-instances", glint.settings().setupNewInstances, "Show this in every new instance");
				fixed.add(title);
				fixed.addAll(options);
				fixed.add(newInstances);
			}
			case QUICK -> {
				title = new SetupParts.Title("How do you play?",
						"Pick the closest. Glint turns on the mods that suit it, with their usual settings.");
				for (SetupPlan.Playstyle style : SetupPlan.Playstyle.values()) {
					Icon icon = switch (style) {
						case PVP -> Icon.PVP;
						case SURVIVAL -> Icon.ARMOR;
						case BUILDING -> Icon.BUILDER;
						case ALL_ROUND -> Icon.ALL;
					};
					options.add(new SetupParts.Option("style:" + style.name().toLowerCase(Locale.ROOT), icon, style.label, style.blurb, style.brief,
							style.features(glint.features().all()).size() + " mods", false, () -> playstyle == style, () -> pick(style)));
				}
				words = new SetupParts.Words(turnsOn(), false);
				words.key = "turns-on";
				back = new SetupParts.Button("back", "Back", false, UiSounds.Effect.CLOSE, null, () -> go(Slide.WELCOME, -1));
				next = new SetupParts.Button("next", "Continue", true, UiSounds.Effect.CONFIRM, () -> playstyle != null, () -> {
					quick = true;
					go(Slide.DONE, 1);
				});
				fixed.add(title);
				fixed.addAll(options);
				fixed.add(words);
			}
			case MODS -> {
				title = new SetupParts.Title("Choose your mods", "Switch on what you want. Each one that is on gets a slide of its own next.");
				for (int group = 0; group < GROUPS.length; group++) {
					List<Feature> features = listed(group);
					if (features.isEmpty()) {
						continue;
					}
					page.items.add(new Parts.GroupLabel(GROUPS[group]));
					for (Feature feature : features) {
						page.items.add(new SetupParts.ModSwitch(feature, () -> { }));
					}
				}
				hasPage = true;
				words = new SetupParts.Words("", true);
				words.key = "count";
				back = new SetupParts.Button("back", "Back", false, UiSounds.Effect.CLOSE, null, () -> go(Slide.WELCOME, -1));
				next = new SetupParts.Button("next", "Continue", true, UiSounds.Effect.TAB, null, () -> {
					quick = false;
					chosen = withSlides();
					index = 0;
					allSettings = false;
					go(chosen.isEmpty() ? Slide.DONE : Slide.MOD, 1);
				});
				fixed.add(title);
				fixed.add(words);
			}
			case MOD -> {
				Feature feature = chosen.get(index);
				preview = new SetupPreview(feature);
				modHeader = new SetupParts.ModHeader(feature);
				if (stacked()) {
					// Beside the preview, which leaves the whole width under them for the settings.
					fixed.add(modHeader);
				} else {
					page.header = modHeader;
				}
				String notice = feature.notice();
				if (notice != null) {
					page.items.add(new Parts.Note(notice));
				}
				List<Setting<?>> key = SetupPlan.keySettings(feature);
				int rows = 0;
				for (Setting<?> setting : key) {
					Rows.Row row = Rows.forSetting(this, setting);
					if (row != null) {
						page.items.add(row);
						rows++;
					}
				}
				int others = 0;
				for (Setting<?> setting : feature.settings()) {
					others += key.contains(setting) ? 0 : 1;
				}
				if (others > 0) {
					page.items.add(new SetupParts.More(() -> allSettings, others, () -> {
						allSettings = !allSettings;
						refresh();
					}));
				}
				if (allSettings) {
					String group = null;
					for (Setting<?> setting : feature.settings()) {
						if (key.contains(setting)) {
							continue;
						}
						Rows.Row row = Rows.forSetting(this, setting);
						if (row == null) {
							continue;
						}
						if (!setting.group().equals(group)) {
							group = setting.group();
							if (!group.isEmpty()) {
								page.items.add(new Parts.GroupLabel(group));
							}
						}
						page.items.add(row);
					}
				}
				if (feature instanceof HudElement) {
					page.items.add(new Parts.Note("It can be moved and resized on screen at the end of the setup."));
				} else if (rows == 0 && others == 0) {
					page.items.add(new Parts.Note("Nothing to set here."));
				}
				hasPage = true;
				back = new SetupParts.Button("back", "Back", false, UiSounds.Effect.CLOSE, null, () -> step(-1));
				next = new SetupParts.Button("next", index == chosen.size() - 1 ? "Continue" : "Next", true, UiSounds.Effect.TAB, null, () -> step(1));
			}
			case DONE -> {
				String key = glint.settings().menuKey.describe(name -> InputConstants.getKey(name).getDisplayName().getString());
				title = new SetupParts.Title("You're all set",
						"Press " + key + " in game to open Glint's menu and change any of it. It is also on the pause menu and in Options.");
				if (quick && playstyle != null) {
					words = new SetupParts.Words("Turned on: " + names(playstyle.features(glint.features().all())) + ".", false);
					words.key = "turned-on";
					fixed.add(words);
				}
				if (anyHud()) {
					arrange = new SetupParts.Button("arrange", "Arrange the HUD", false, UiSounds.Effect.OPEN, null,
							() -> minecraft.setScreenAndShow(MenuScreen.arrangeHud(this)));
					fixed.add(arrange);
				}
				back = new SetupParts.Button("back", "Back", false, UiSounds.Effect.CLOSE, null,
						() -> go(quick ? Slide.QUICK : chosen.isEmpty() ? Slide.MODS : Slide.MOD, -1));
				next = new SetupParts.Button("next", "Finish", true, UiSounds.Effect.CONFIRM, null, this::endSetup);
				fixed.add(title);
			}
		}
		if (back != null) {
			fixed.add(back);
		}
		if (next != null) {
			fixed.add(next);
		}
		if (slide != Slide.WELCOME && slide != Slide.DONE) {
			skip = new SetupParts.Link("skip", "Skip setup", this::endSetup);
			fixed.add(skip);
		}
		place(canvasForLayout());
	}

	/** The same slide again where it stands: its contents changed, not the place the player is in. */
	private void refresh() {
		Page old = page;
		float anim = slideAnim;
		int dir = slideDir;
		build(0);
		slideAnim = anim;
		slideDir = dir;
		page.scrollLike(old);
		place(canvasForLayout());
	}

	private String turnsOn() {
		return playstyle == null ? "Nothing is turned on until you pick one."
				: "Turns on: " + names(playstyle.features(glint.features().all())) + ".";
	}

	/** The canvas as it is between frames, for placing things straight away. */
	private Canvas canvasForLayout() {
		canvas.font = text();
		canvas.smooth = Smooth.on();
		canvas.pixels = pixels();
		canvas.dt = 0f;
		return canvas;
	}

	/** A row of pieces side by side, evenly, starting at {@code y}. Returns the height of the row. */
	private int row(Canvas c, List<? extends SetupParts.Option> row, int left, int width, int y) {
		int gap = 8;
		int each = (width - gap * (row.size() - 1)) / row.size();
		int tallest = 0;
		for (SetupParts.Option option : row) {
			option.w = each;
			option.atLeast = 0;
			option.update(c);
			tallest = Math.max(tallest, option.natural);
		}
		for (int i = 0; i < row.size(); i++) {
			SetupParts.Option option = row.get(i);
			option.atLeast = tallest;
			option.update(c);
			option.x = left + i * (each + gap);
			option.y = y;
		}
		return tallest;
	}

	/** A line of small print between the two buttons along the bottom. */
	private void footnote(Canvas c, int footY) {
		words.w = Math.max(40, cw - Math.max(back.w, next.w) * 2 - 24);
		words.update(c);
		words.x = viewWidth / 2 - words.w / 2;
		words.y = footY + Math.max(0, (20 - words.h) / 2) + 1;
	}

	/** Put every piece of the slide where it goes. Done each frame, so what is drawn and what a click hits agree. */
	private void place(Canvas c) {
		int center = viewWidth / 2;
		int footY = viewHeight - FOOT + 10;
		if (back != null) {
			back.w = back.natural(c);
			back.x = cx;
			back.y = footY;
		}
		if (next != null) {
			next.w = Math.max(72, next.natural(c));
			next.x = cx + cw - next.w;
			next.y = footY;
		}
		if (skip != null) {
			skip.w = skip.natural(c);
			skip.x = cx + cw - skip.w;
			skip.y = 12;
		}
		int room = bottom - top;
		switch (slide) {
			case WELCOME -> {
				boolean markShown = markSize() > 0;
				int width = Math.min(cw, 600);
				int left = center - width / 2;
				title.w = width;
				title.update(c);
				boolean across = width >= 366;
				// Measure first, to put the whole block in the middle of the slide.
				int cards;
				if (across) {
					cards = row(c, options, left, width, 0);
				} else {
					cards = 0;
					for (SetupParts.Option option : options) {
						option.w = width;
						option.atLeast = 0;
						option.update(c);
						cards += option.h + 6;
					}
					cards -= 6;
				}
				int block = (markShown ? markSize() + 10 : 0) + title.h + 14 + cards + 12 + newInstances.h;
				int y = top + Math.max(0, (room + FOOT - 12 - block) / 2);
				markY = y;
				y += markShown ? markSize() + 10 : 0;
				title.x = left;
				title.y = y;
				y += title.h + 14;
				if (across) {
					row(c, options, left, width, y);
					y += cards;
				} else {
					for (SetupParts.Option option : options) {
						option.x = left;
						option.y = y;
						y += option.h + 6;
					}
					y -= 6;
				}
				y += 12;
				newInstances.w = newInstances.natural(c);
				newInstances.x = center - newInstances.w / 2;
				newInstances.y = y;
			}
			case QUICK -> {
				int width = Math.min(cw, 680);
				int left = center - width / 2;
				title.w = width;
				title.update(c);
				words.w = Math.min(width, 460);
				words.update(c);
				boolean across = width >= 560;
				for (SetupParts.Option option : options) {
					option.flat = false;
				}
				title.brief = false;
				title.update(c);
				words.say(turnsOn());
				words.update(c);
				int cards;
				if (across) {
					cards = row(c, options, left, width, 0);
				} else {
					cards = row(c, options.subList(0, 2), left, width, 0) + 8 + row(c, options.subList(2, 4), left, width, 0);
				}
				// Room for three lines of what gets turned on, so the cards don't move as the choice changes.
				int block = title.h + 14 + cards + 12 + Math.max(30, words.h);
				if (block > room) {
					// Too short a window for cards: a row each, and what gets turned on said briefly between the buttons.
					title.brief = true;
					title.update(c);
					int rows = Math.min(width, 480);
					int rowY = top + Math.max(0, (room - (title.h + 8 + options.size() * 36 - 4)) / 2);
					title.x = left;
					title.y = rowY;
					rowY += title.h + 8;
					for (SetupParts.Option option : options) {
						option.flat = true;
						option.w = rows;
						option.atLeast = 0;
						option.update(c);
						option.x = center - rows / 2;
						option.y = rowY;
						rowY += option.h + 4;
					}
					words.say(playstyle == null ? "Pick one to go on" : "Turns on " + playstyle.featureIds().size() + " mods");
					footnote(c, footY);
					break;
				}
				int y = top + Math.max(0, (room - block) / 2);
				title.x = left;
				title.y = y;
				y += title.h + 14;
				if (across) {
					row(c, options, left, width, y);
				} else {
					int first = row(c, options.subList(0, 2), left, width, y);
					row(c, options.subList(2, 4), left, width, y + first + 8);
				}
				y += cards + 12;
				words.x = center - words.w / 2;
				words.y = y;
			}
			case MODS -> {
				title.brief = room < 230;
				title.w = cw;
				title.update(c);
				title.x = cx;
				title.y = top;
				pageX = cx;
				pageY = top + title.h + 10;
				pageW = cw;
				pageH = bottom - pageY;
				int count = enabledCount();
				int slides = withSlides().size();
				words.say(count == 0 ? "Nothing is on" : count + (count == 1 ? " mod on" : " mods on") + ", "
						+ slides + (slides == 1 ? " slide" : " slides") + " to go");
				footnote(c, footY);
			}
			case MOD -> {
				if (!stacked()) {
					// Side by side: the preview in the shape of the game's window, the settings beside it.
					previewW = Math.round(cw * 0.52f) - 8;
					previewH = Math.min(room, Math.round(previewW * 9f / 16f));
					previewX = cx;
					previewY = top;
					pageX = cx + previewW + 16;
					pageY = top;
					pageW = cw - previewW - 16;
					pageH = room;
				} else {
					previewW = Math.round(cw * 0.42f);
					previewH = Math.min(Math.round(room * 0.45f), Math.round(previewW * 9f / 16f));
					previewX = cx;
					previewY = top;
					modHeader.w = cw - previewW - 12;
					modHeader.update(c);
					modHeader.x = cx + previewW + 12;
					modHeader.y = top + Math.max(0, (previewH - modHeader.h) / 2);
					pageX = cx;
					pageY = top + previewH + 8;
					pageW = cw;
					pageH = bottom - pageY;
				}
			}
			case DONE -> {
				int width = Math.min(cw, 460);
				int left = center - width / 2;
				title.w = width;
				title.update(c);
				int block = (markSize() > 0 ? markSize() + 10 : 0) + title.h;
				if (words != null) {
					words.w = width;
					words.update(c);
					block += 12 + words.h;
				}
				if (arrange != null) {
					arrange.w = arrange.natural(c);
					block += 16 + arrange.h;
				}
				int y = top + Math.max(0, (room - block) / 2);
				markY = y;
				y += markSize() > 0 ? markSize() + 10 : 0;
				title.x = left;
				title.y = y;
				y += title.h;
				if (words != null) {
					words.x = left;
					words.y = y + 12;
					y += 12 + words.h;
				}
				if (arrange != null) {
					arrange.x = center - arrange.w / 2;
					arrange.y = y + 16;
				}
			}
		}
		if (hasPage) {
			page.layout(c, pageX, pageY, pageW, pageH);
		}
	}

	/** Whether a mod's slide has its preview above its settings: the window is too narrow for them side by side. */
	private boolean stacked() {
		return cw < 470;
	}

	/** Where Glint's mark is drawn on the first and last slides. */
	private int markY;

	/** How large Glint's mark is on the first and last slides; none where the window is too short for it. */
	private int markSize() {
		return viewHeight >= 300 ? 34 : 0;
	}

	// ------------------------------------------------------------- navigation

	private void go(Slide to, int direction) {
		slide = to;
		if (to == Slide.MOD && direction < 0) {
			index = chosen.size() - 1;
		}
		allSettings = false;
		build(direction);
	}

	/** On to the next mod's slide, or back to the one before; off either end of them to the slide beyond. */
	private void step(int by) {
		int to = index + by;
		allSettings = false;
		if (to < 0) {
			go(Slide.MODS, -1);
		} else if (to >= chosen.size()) {
			go(Slide.DONE, 1);
		} else {
			index = to;
			build(by);
		}
	}

	/** Choose a way of playing: the mods go back to how the setup found them, and this one's are turned on. */
	private void pick(SetupPlan.Playstyle style) {
		playstyle = style;
		List<Feature> all = glint.features().all();
		for (Feature feature : all) {
			Boolean was = before.get(feature.id);
			if (was != null && feature.toggleable()) {
				feature.enabled.set(was);
			}
		}
		style.apply(all);
	}

	/** Finished or skipped: either way this instance isn't asked again. */
	private void endSetup() {
		glint.settings().setupDone(true);
		glint.saveConfig();
		minecraft.setScreenAndShow(parent);
	}

	// ------------------------------------------------- services for the rows

	@Override
	public void openDropdown(Widget owner, int boxX, int boxY, int boxW, int boxH, String[] labels, int current, IntConsumer pick) {
		dropdown = new Dropdown(owner, text(), boxX, boxY, boxW, boxH, cx, cx + cw, viewHeight - 4, labels, current, pick);
	}

	@Override
	public Widget dropdownOwner() {
		return dropdown == null ? null : dropdown.owner;
	}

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

	// ---------------------------------------------------------------- drawing

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		if (minecraft.level != null) {
			// Run again from a world: the game behind it, blurred as behind any screen.
			super.extractBackground(graphics, mouseX, mouseY, partialTick);
			graphics.fill(0, 0, width, height, 0x9C080B12);
			return;
		}
		// The title screen's picture, moving a little with the cursor as it does there, and well dimmed.
		if (!Backgrounds.draw(graphics, width, height, shiftX, shiftY, 0xFFFFFFFF)) {
			graphics.fillGradient(0, 0, width, height, Theme.BG, Theme.SURFACE);
		}
		graphics.nextStratum();
		if (minecraft.options.getMenuBackgroundBlurriness() >= 1f) {
			try {
				graphics.blurBeforeThisStratum();
			} catch (IllegalStateException e) {
				// Already blurred this frame: the dimming alone will do.
			}
		}
		graphics.fill(0, 0, width, height, 0xA8080B12);
		graphics.fillGradient(0, height / 2, width, height, 0x00080B12, 0x70080B12);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		long now = System.nanoTime();
		Canvas c = canvas;
		c.dt = lastFrame == 0 ? 0f : Math.min(0.05f, (now - lastFrame) / 1_000_000_000f);
		lastFrame = now;
		c.g = graphics;
		c.font = text();
		c.smooth = Smooth.on();
		c.pixels = pixels();
		c.animate = glint.settings().animations.get();
		c.mouseX = (int) (mouseX / scale);
		c.mouseY = (int) (mouseY / scale);
		c.alpha = 1f;
		shown = c.approach(shown, 1f, 10f);
		slideAnim = c.approach(slideAnim, 1f, 16f);
		shiftX = c.approach(shiftX, -((mouseX / (float) Math.max(1, width)) * 2f - 1f), 9f);
		shiftY = c.approach(shiftY, -((mouseY / (float) Math.max(1, height)) * 2f - 1f), 9f);

		// Typed characters only arrive while text input is on, and a mod's slide can have a box to type in.
		if (slide == Slide.MOD) {
			minecraft.textInputManager().startTextInput(this);
		} else {
			minecraft.textInputManager().stopTextInput(this);
		}

		place(c);
		Widget hot = dropdown != null ? null : pressed != null ? pressed : pick(c.mouseX, c.mouseY);
		Widget ringed = keyboard ? focused : null;
		boolean moved = c.mouseX != lastMouseX || c.mouseY != lastMouseY;
		if (hot != null && hot != lastHot && moved && pressed == null && lastMouseX >= 0 && shown > 0.9f) {
			UiSounds.hover();
		}
		if (moved || hot == null) {
			lastHot = hot;
		}
		lastMouseX = c.mouseX;
		lastMouseY = c.mouseY;

		Matrix3x2fStack pose = graphics.pose();
		pose.pushMatrix();
		pose.scale(scale, scale);

		// Along the top: Glint's mark and name, how far through the setup this is, and the way out.
		c.alpha = shown;
		c.icon(Icon.GLINT, cx, 12, Theme.ACCENT);
		c.wideText("Glint", cx + 17, 14, Theme.TEXT);
		float target = fraction();
		progress = c.approach(progress, target, 10f);
		if (slide != Slide.WELCOME) {
			int barW = Math.min(180, cw / 3);
			int barX = viewWidth / 2 - barW / 2;
			c.round(barX, 16, barW, 3, 1, Theme.withAlpha(0xFFFFFFFF, 0x30));
			c.round(barX, 16, Math.max(3, Math.round(barW * progress)), 3, 1, Theme.ACCENT);
			if (slide == Slide.MOD) {
				c.text((index + 1) + " of " + chosen.size(), barX + barW + 7, 13, Theme.FAINT);
			}
		}
		if (skip != null) {
			skip.draw(c, skip == hot, skip == ringed);
		}
		if (back != null) {
			back.draw(c, back == hot, back == ringed);
		}
		if (next != null) {
			next.draw(c, next == hot, next == ringed);
		}

		// The slide itself arrives from the side it was asked for from.
		pose.pushMatrix();
		float settle = 1f - slideAnim;
		pose.translate(slideDir * settle * 14f, slideDir == 0 ? settle * 4f : 0f);
		c.alpha = shown * slideAnim;
		if ((slide == Slide.WELCOME || slide == Slide.DONE) && markSize() > 0) {
			int size = markSize();
			if (c.smooth) {
				Smooth.mark(graphics, viewWidth / 2f - size / 2f, markY, size, c.tint(Theme.ACCENT), c.pixels);
			} else {
				float grown = size / (float) Icon.SIZE;
				pose.pushMatrix();
				pose.translate(viewWidth / 2f - size / 2f, markY);
				pose.scale(grown, grown);
				c.icon(Icon.GLINT, 0, 0, Theme.ACCENT);
				pose.popMatrix();
			}
		}
		if (slide == Slide.MODS || slide == Slide.MOD) {
			// A panel behind the long slides, so their rows read on any picture.
			c.round(cx - 12, top - 10, cw + 24, bottom - top + 16, 2, Theme.withAlpha(Theme.BG, 0xC4));
			c.outline(cx - 12, top - 10, cw + 24, bottom - top + 16, 2, Theme.withAlpha(Theme.BORDER, 0xB0));
		}
		for (int i = 0; i < fixed.size(); i++) {
			Widget widget = fixed.get(i);
			if (widget != back && widget != next && widget != skip) {
				widget.draw(c, widget == hot, widget == ringed);
			}
		}
		if (preview != null) {
			preview.draw(c, previewX, previewY, previewW, previewH, viewWidth, viewHeight);
		}
		if (hasPage) {
			page.draw(c, hot, ringed);
		}
		pose.popMatrix();

		c.alpha = shown;
		if (dropdown != null) {
			dropdown.draw(c);
		}
		pose.popMatrix();
	}

	/** How far through the setup this slide is, from 0 to 1. */
	private float fraction() {
		return switch (slide) {
			case WELCOME -> 0f;
			case QUICK -> 0.5f;
			case MODS -> 1f / (withSlides().size() + 2f);
			case MOD -> (index + 2f) / (chosen.size() + 2f);
			case DONE -> 1f;
		};
	}

	// ------------------------------------------------------------------ mouse

	private Widget pick(double mouseX, double mouseY) {
		for (int i = fixed.size() - 1; i >= 0; i--) {
			Widget widget = fixed.get(i);
			if (!(widget instanceof SetupParts.Title) && !(widget instanceof SetupParts.Words) && widget.contains(mouseX, mouseY)) {
				return widget;
			}
		}
		return hasPage ? page.pick(mouseX, mouseY) : null;
	}

	private boolean present(Widget widget) {
		return fixed.contains(widget) || page.items.contains(widget) || widget == page.header;
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		double mouseX = event.x() / scale;
		double mouseY = event.y() / scale;
		if (dropdown != null) {
			if (!dropdown.contains(mouseX, mouseY)) {
				dropdown = null;
				UiSounds.play(UiSounds.Effect.CLOSE);
			} else if (dropdown.click(mouseY)) {
				dropdown = null;
				UiSounds.next(UiSounds.Effect.SELECT);
				UiSounds.click();
			}
			return true;
		}
		Widget hit = pick(mouseX, mouseY);
		if (capture != null && capture != hit) {
			captureKeys(null);
		}
		if (hit != null && hit.mouseDown(mouseX, mouseY, event.button())) {
			keyboard = false;
			// The click may have changed the slide, and this piece with it.
			if (present(hit)) {
				pressed = hit;
				focused = hit.focusable() ? hit : null;
			}
			UiSounds.click();
			return true;
		}
		return false;
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
		if (pressed != null) {
			pressed.mouseDrag(event.x() / scale, event.y() / scale);
			return true;
		}
		return false;
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		if (pressed != null) {
			pressed.mouseUp();
			pressed = null;
		}
		return true;
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		dropdown = null;
		if (hasPage) {
			page.scrollBy((float) (-scrollY * Page.WHEEL_STEP));
		}
		return true;
	}

	// --------------------------------------------------------------- keyboard

	/** Everything the keyboard can select, in Tab order: the slide, then the buttons under it. */
	private List<Widget> focusables() {
		List<Widget> all = new ArrayList<>();
		for (Widget widget : fixed) {
			if (widget.focusable() && widget != back && widget != next && widget != skip) {
				all.add(widget);
			}
		}
		if (hasPage) {
			for (Widget item : page.items) {
				if (item.focusable() && !item.hidden) {
					all.add(item);
				}
			}
		}
		for (Widget widget : new Widget[] {next, back, skip}) {
			if (widget != null && widget.focusable()) {
				all.add(widget);
			}
		}
		return all;
	}

	private void focus(Widget widget) {
		focused = widget;
		keyboard = true;
		if (page.items.contains(widget)) {
			page.reveal(widget);
		}
	}

	private void cycleFocus(boolean backwards) {
		List<Widget> all = focusables();
		if (all.isEmpty()) {
			return;
		}
		int current = all.indexOf(focused);
		focus(all.get(current < 0 ? (backwards ? all.size() - 1 : 0) : Math.floorMod(current + (backwards ? -1 : 1), all.size())));
	}

	/** Arrow keys: the nearest selectable thing in that direction. */
	private void moveFocus(int dx, int dy) {
		List<Widget> all = focusables();
		if (focused == null || !all.contains(focused)) {
			if (!all.isEmpty()) {
				focus(all.get(0));
			}
			return;
		}
		Widget from = focused;
		Widget best = null;
		int bestScore = Integer.MAX_VALUE;
		for (Widget to : all) {
			if (to == from) {
				continue;
			}
			int along = dy != 0 ? ((to.y + to.h / 2) - (from.y + from.h / 2)) * dy : ((to.x + to.w / 2) - (from.x + from.w / 2)) * dx;
			int across = dy != 0 ? gap(from.x, from.w, to.x, to.w) : gap(from.y, from.h, to.y, to.h);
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
		}
	}

	private static int gap(int startA, int sizeA, int startB, int sizeB) {
		return Math.max(0, Math.max(startA - (startB + sizeB), startB - (startA + sizeA)));
	}

	@Override
	public boolean shouldCloseOnEsc() {
		return false;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		swallowChar = false;
		if (capture != null) {
			Widget had = capture;
			capture.keyDown(event);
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
			// Not a way out: Skip setup is. The key is pointed at it instead.
			if (skip != null) {
				focus(skip);
			} else if (!options.isEmpty()) {
				focus(options.get(options.size() - 1));
			}
			return true;
		}
		if (event.isCycleFocus()) {
			cycleFocus(event.hasShiftDown());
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
		return false;
	}

	@Override
	public boolean keyReleased(KeyEvent event) {
		swallowChar = false;
		if (capture != null && capture.keyUp(event)) {
			return true;
		}
		return super.keyReleased(event);
	}

	@Override
	public boolean charTyped(CharacterEvent event) {
		if (!swallowChar && capture != null) {
			capture.typed(event.codepointAsString());
		}
		return true;
	}

	// -------------------------------------------------------------- lifecycle

	@Override
	public void onClose() {
		// Reached only by something other than Escape closing the screen: "not now", and the setup returns next start.
		glint.saveConfig();
		minecraft.setScreenAndShow(parent);
	}

	@Override
	public void removed() {
		captureKeys(null);
		glint.saveConfig();
		SetupPreview.release();
	}

	@Override
	public boolean isPauseScreen() {
		return parent != null && parent.isPauseScreen();
	}

	// ------------------------------------------------------ for the game test

	/** The slide the setup is on, lower case. */
	public String slide() {
		return slide.name().toLowerCase(Locale.ROOT);
	}

	/** Id of the mod whose slide this is, or null on any other slide. */
	public String modId() {
		return slide == Slide.MOD ? chosen.get(index).id : null;
	}

	/** What kind of preview the slide's mod has, lower case, or null. */
	public String previewKind() {
		return preview == null ? null : preview.kind().name().toLowerCase(Locale.ROOT);
	}

	/** What the preview drew last frame: "hud", "crosshair", "plain" or a photograph's name. */
	public String previewShowing() {
		return preview == null ? null : preview.showing();
	}

	/** True once the slide has arrived. */
	public boolean settled() {
		return shown >= 1f && slideAnim >= 1f;
	}

	/**
	 * Where something is on screen, in the game's GUI pixels: x, y, width, height. Keys
	 * are {@code option:quick}, {@code style:pvp}, {@code mod:fps}, {@code row:layout},
	 * {@code next}, {@code back}, {@code skip}, {@code arrange}, {@code more},
	 * {@code new-instances}, {@code preview} or {@code dropdown}; add {@code #part} for a
	 * piece of it. Null if it isn't shown.
	 */
	public int[] locate(String key) {
		int hash = key.indexOf('#');
		String id = hash < 0 ? key : key.substring(0, hash);
		String part = hash < 0 ? null : key.substring(hash + 1);
		int[] rect = null;
		if (id.equals("preview")) {
			rect = preview == null ? null : new int[] {previewX, previewY, previewW, previewH};
		} else if (id.equals("dropdown")) {
			rect = dropdown == null || part == null ? null : dropdown.item(Integer.parseInt(part));
		} else {
			Widget widget = hasPage ? page.find(id) : null;
			if (widget != null && !page.visible(widget) && widget != page.header) {
				widget = null;
			}
			for (Widget each : fixed) {
				if (id.equals(each.key)) {
					widget = each;
				}
			}
			if (widget != null && !widget.hidden) {
				rect = part == null ? new int[] {widget.x, widget.y, widget.w, widget.h} : widget.part(part);
			}
		}
		if (rect == null) {
			return null;
		}
		return new int[] {Math.round(rect[0] * scale), Math.round(rect[1] * scale), Math.round(rect[2] * scale), Math.round(rect[3] * scale)};
	}

	/** Scroll the slide so the named piece is in view, as the keyboard would. */
	public void reveal(String key) {
		Widget widget = hasPage ? page.find(key) : null;
		if (widget != null && page.items.contains(widget)) {
			page.jumpTo(widget);
			place(canvasForLayout());
		}
	}

	/** Whether the slide has a piece by this name, such as the words "turned-on". */
	public boolean has(String key) {
		for (Widget each : fixed) {
			if (key.equals(each.key)) {
				return true;
			}
		}
		return false;
	}
}
