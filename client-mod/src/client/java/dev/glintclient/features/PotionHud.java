package dev.glintclient.features;

import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ChoiceSetting;
import dev.glintclient.config.ColorSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.Setting;
import dev.glintclient.feature.Category;
import dev.glintclient.hud.HudElement;
import dev.glintclient.hud.HudPosition;
import dev.glintclient.hud.HudPosition.AnchorX;
import dev.glintclient.hud.HudPosition.AnchorY;
import dev.glintclient.ui.Icon;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * The effects on the player: icon, name, level and time left, in a column or a row. An
 * effect about to run out can blink or change color, and the game's own displays (the
 * icons in the corner, the list beside the inventory) can be hidden.
 */
public final class PotionHud extends HudElement {
	public enum Layout {
		VERTICAL("Vertical"),
		HORIZONTAL("Horizontal");

		private final String label;

		Layout(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	public enum Style {
		LIST("List"),
		TILES("Icons with timers");

		private final String label;

		Style(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	public enum Sort {
		TIME("Time left"),
		NAME("Name"),
		TYPE("Type (good first)");

		private final String label;

		Sort(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	public enum Warning {
		OFF("Off"),
		BLINK("Blink"),
		COLOR("Change color"),
		BOTH("Blink and change color");

		private final String label;

		Warning(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	/** One effect as drawn. Kept between ticks, so its texts are only rebuilt when they change. */
	static final class Entry {
		Identifier sprite;
		String baseName = "";
		boolean beneficial;
		boolean infinite;
		/** Ticks left. */
		int duration;
		int amplifier = -1;
		int seconds = -1;
		boolean named;
		boolean leveled;
		/** The name and level as shown, empty for neither. */
		String title = "";
		String time = "";
		int titleWidth;
		int timeWidth;
		/** Drawn as the game draws a beacon's effect: a different frame. */
		boolean ambient;
		// For the tiles: the time in a word (45, 3m, 2h) and the level alone, empty for level I.
		String shortTime = "";
		int shortTimeWidth;
		String numeral = "";
		int numeralWidth;
		boolean seen;
	}

	private static final int ICON = 18;
	/** The game's own effect frame, with the icon three pixels inside it. */
	private static final int TILE = 24;
	private static final int TILE_GAP = 1;
	private static final Identifier TILE_SPRITE = Identifier.withDefaultNamespace("hud/effect_background");
	private static final Identifier AMBIENT_TILE_SPRITE = Identifier.withDefaultNamespace("hud/effect_background_ambient");
	private static final int PADDING = 3;
	private static final int ICON_GAP = 4;
	private static final int ROW_GAP = 2;
	private static final int COLUMN_GAP = 6;
	private static final int BACKDROP = 0x90000000;
	private static final String[] ROMAN = {"I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};

	private static final Comparator<Entry> BY_TIME = (a, b) -> {
		if (a.infinite != b.infinite) {
			return a.infinite ? 1 : -1;
		}
		int byTime = Integer.compare(a.duration, b.duration);
		return byTime != 0 ? byTime : a.baseName.compareToIgnoreCase(b.baseName);
	};
	private static final Comparator<Entry> BY_NAME = (a, b) -> a.baseName.compareToIgnoreCase(b.baseName);
	private static final Comparator<Entry> BY_TYPE = (a, b) ->
			a.beneficial != b.beneficial ? (a.beneficial ? -1 : 1) : BY_TIME.compare(a, b);

	private static PotionHud instance;

	{
		group("Display");
	}

	private final ChoiceSetting<Style> style = setting(new ChoiceSetting<>(
			"style", "Style", "A list with names, or the game's own effect icons with the time on each and the level in its corner.", Style.LIST));
	private final BoolSetting showIcon = setting(new BoolSetting("show-icon", "Show icon", "In the list.", true));
	private final BoolSetting showName = setting(new BoolSetting("show-name", "Show name", "In the list.", true));
	private final BoolSetting showLevel = setting(new BoolSetting("show-level", "Show level", "As a numeral after the name: Speed II.", true));
	private final BoolSetting showTime = setting(new BoolSetting("show-time", "Show time left", "", true));
	private final ChoiceSetting<Layout> layout = setting(new ChoiceSetting<>("layout", "Layout", "", Layout.VERTICAL));
	private final ChoiceSetting<Sort> sort = setting(new ChoiceSetting<>("sort", "Sort by", "", Sort.TIME));
	private final BoolSetting background = setting(new BoolSetting("background", "Background", "Draw a dark backdrop behind the effects.", false));
	private final BoolSetting textShadow = setting(new BoolSetting("text-shadow", "Text shadow", "", true));

	{
		group("Colors");
	}

	private final ColorSetting nameColor = setting(new ColorSetting("name-color", "Name color", "", 0xFFFFFFFF));
	private final ColorSetting timeColor = setting(new ColorSetting("time-color", "Time color", "", 0xFFB8B8B8));

	{
		group("Running out");
	}

	private final ChoiceSetting<Warning> warning = setting(new ChoiceSetting<>(
			"warning", "Warn when running out", "", Warning.BLINK));
	private final FloatSetting warnSeconds = setting(new FloatSetting(
			"warn-seconds", "Warn with this much left", "", 10f, 1f, 60f, 1f, " s"));
	private final ColorSetting warnColor = setting(new ColorSetting("warn-color", "Warning color", "", 0xFFFF5555));

	{
		group("The game's own display");
	}

	private final BoolSetting hideVanillaHud = setting(new BoolSetting(
			"hide-vanilla-hud", "Hide the corner icons", "The effect icons the game draws in the top right.", true));
	private final BoolSetting hideVanillaInventory = setting(new BoolSetting(
			"hide-vanilla-inventory", "Hide the inventory list", "The effect list the game draws beside the inventory.", false));

	private final Map<Holder<MobEffect>, Entry> byEffect = new HashMap<>();
	private final List<Entry> entries = new ArrayList<>();
	private final List<Entry> sample = new ArrayList<>();
	private Entry[] samples;
	/** What is drawn: {@link #entries}, or {@link #sample} where there is nothing real to show. */
	private List<Entry> shown = entries;
	private boolean stale = true;
	private int lastTick = Integer.MIN_VALUE;
	private int width;
	private int height;
	private boolean lastEditing;

	public PotionHud() {
		super("potions", "Potion status", "Shows your active effects and how long they last.", Category.HUD, false,
				new HudPosition(AnchorX.LEFT, AnchorY.MIDDLE, 4, 0, 1f));
		instance = this;
	}

	public static PotionHud get() {
		return instance;
	}

	@Override
	public Icon icon() {
		return Icon.POTION;
	}

	/** Whether the game's effect icons in the corner of the HUD are left out. */
	public boolean hidesVanillaHud() {
		return isEnabled() && hideVanillaHud.get();
	}

	/** Whether the game's effect list beside the inventory is left out. */
	public boolean hidesVanillaInventory() {
		return isEnabled() && hideVanillaInventory.get();
	}

	@Override
	protected void settingChanged(Setting<?> setting) {
		stale = true;
	}

	// ------------------------------------------------------------------ wording

	/** Ticks as a time: 1:30, 0:08, 1:02:03. */
	public static String time(int ticks) {
		int total = Math.max(0, ticks) / 20;
		int hours = total / 3600;
		int minutes = total / 60 % 60;
		int seconds = total % 60;
		StringBuilder out = new StringBuilder(8);
		if (hours > 0) {
			out.append(hours).append(':');
			if (minutes < 10) {
				out.append('0');
			}
		}
		out.append(minutes).append(':');
		if (seconds < 10) {
			out.append('0');
		}
		return out.append(seconds).toString();
	}

	/** Ticks as one short word, to fit on an icon: seconds under a minute (45), then whole minutes (3m), then hours (2h). */
	public static String shortTime(int ticks) {
		int seconds = Math.max(0, ticks) / 20;
		if (seconds >= 3600) {
			return seconds / 3600 + "h";
		}
		return seconds >= 60 ? seconds / 60 + "m" : Integer.toString(seconds);
	}

	/** An effect's level as a numeral: amplifier 0 is I, 1 is II; past X it is a plain number. */
	public static String level(int amplifier) {
		return amplifier >= 0 && amplifier < ROMAN.length ? ROMAN[amplifier] : Integer.toString(amplifier + 1);
	}

	/**
	 * The name and level as shown. Level I goes unsaid after a name, as the game does it,
	 * but is shown when the level stands alone.
	 */
	public static String title(String name, int amplifier, boolean showName, boolean showLevel) {
		if (showName) {
			return showLevel && amplifier > 0 ? name + " " + level(amplifier) : name;
		}
		return showLevel ? level(amplifier) : "";
	}

	// ----------------------------------------------------------------- updating

	@Override
	protected void update(Minecraft minecraft) {
		LocalPlayer player = minecraft.player;
		int tick = player != null ? player.tickCount : -1;
		// With nothing real to show, the HUD editor still needs something to move.
		boolean editing = player == null || dev.glintclient.hud.HudManager.showingOff(minecraft);
		if (!stale && tick == lastTick && editing == lastEditing) {
			return;
		}
		stale = false;
		lastTick = tick;
		lastEditing = editing;
		Font font = minecraft.font;

		entries.clear();
		if (player != null) {
			for (Entry entry : byEffect.values()) {
				entry.seen = false;
			}
			for (MobEffectInstance effect : player.getActiveEffects()) {
				if (!effect.showIcon()) {
					continue;
				}
				Entry entry = byEffect.get(effect.getEffect());
				if (entry == null) {
					entry = new Entry();
					entry.sprite = Hud.getMobEffectSprite(effect.getEffect());
					entry.baseName = effect.getEffect().value().getDisplayName().getString();
					entry.beneficial = effect.getEffect().value().isBeneficial();
					byEffect.put(effect.getEffect(), entry);
				}
				entry.seen = true;
				entry.ambient = effect.isAmbient();
				fill(entry, font, effect.getAmplifier(), effect.getDuration(), effect.isInfiniteDuration());
				entries.add(entry);
			}
			for (Iterator<Entry> it = byEffect.values().iterator(); it.hasNext(); ) {
				if (!it.next().seen) {
					it.remove();
				}
			}
		}

		if (entries.isEmpty() && editing) {
			if (samples == null) {
				samples = new Entry[] {
						sampleEntry("speed", "Speed", true),
						sampleEntry("regeneration", "Regeneration", true),
						sampleEntry("poison", "Poison", false)};
			}
			fill(samples[0], font, 1, 90 * 20, false);
			fill(samples[1], font, 0, 8 * 20, false);
			fill(samples[2], font, 0, 45 * 20, false);
			// The list is sorted below, so it is put together again each time.
			sample.clear();
			sample.addAll(java.util.Arrays.asList(samples));
			shown = sample;
		} else {
			shown = entries;
		}
		shown.sort(switch (sort.get()) {
			case TIME -> BY_TIME;
			case NAME -> BY_NAME;
			case TYPE -> BY_TYPE;
		});
		measure(font);
	}

	private static Entry sampleEntry(String id, String name, boolean beneficial) {
		Entry entry = new Entry();
		entry.sprite = Identifier.withDefaultNamespace("mob_effect/" + id);
		entry.baseName = name;
		entry.beneficial = beneficial;
		return entry;
	}

	private void fill(Entry entry, Font font, int amplifier, int duration, boolean infinite) {
		boolean named = showName.get();
		boolean leveled = showLevel.get();
		if (amplifier != entry.amplifier || named != entry.named || leveled != entry.leveled) {
			entry.amplifier = amplifier;
			entry.named = named;
			entry.leveled = leveled;
			entry.title = title(entry.baseName, amplifier, named, leveled);
			entry.titleWidth = font.width(entry.title);
			entry.numeral = leveled && amplifier > 0 ? level(amplifier) : "";
			entry.numeralWidth = font.width(entry.numeral);
		}
		entry.duration = duration;
		int seconds = infinite ? -2 : duration / 20;
		if (seconds != entry.seconds || infinite != entry.infinite) {
			entry.seconds = seconds;
			entry.infinite = infinite;
			entry.time = infinite ? "∞" : time(duration);
			entry.timeWidth = font.width(entry.time);
			entry.shortTime = infinite ? "∞" : shortTime(duration);
			entry.shortTimeWidth = font.width(entry.shortTime);
		}
	}

	private int textWidth(Entry entry) {
		return Math.max(entry.title.isEmpty() ? 0 : entry.titleWidth, showTime.get() ? entry.timeWidth : 0);
	}

	/** How many lines of text an entry has: the title and the time, where shown. */
	private int textLines(Entry entry) {
		return (entry.title.isEmpty() ? 0 : 1) + (showTime.get() ? 1 : 0);
	}

	private int textHeight(Entry entry, Font font) {
		int lines = textLines(entry);
		return lines == 0 ? 0 : lines * font.lineHeight + (lines - 1) - 1;
	}

	private boolean tiles() {
		return style.get() == Style.TILES;
	}

	private int entryWidth(Entry entry) {
		if (tiles()) {
			return TILE;
		}
		int icon = showIcon.get() ? ICON : 0;
		int text = textWidth(entry);
		if (layout.get() == Layout.VERTICAL) {
			return icon + (icon > 0 && text > 0 ? ICON_GAP : 0) + text;
		}
		return Math.max(icon, text);
	}

	private int entryHeight(Entry entry, Font font) {
		if (tiles()) {
			return TILE;
		}
		int icon = showIcon.get() ? ICON : 0;
		int text = textHeight(entry, font);
		if (layout.get() == Layout.VERTICAL) {
			return Math.max(icon, text);
		}
		return icon + (icon > 0 && text > 0 ? 2 : 0) + text;
	}

	private void measure(Font font) {
		int across = 0;
		int down = 0;
		boolean vertical = layout.get() == Layout.VERTICAL;
		int rowGap = tiles() ? TILE_GAP : ROW_GAP;
		int columnGap = tiles() ? TILE_GAP : COLUMN_GAP;
		for (int i = 0; i < shown.size(); i++) {
			Entry entry = shown.get(i);
			int entryWidth = entryWidth(entry);
			int entryHeight = entryHeight(entry, font);
			if (vertical) {
				across = Math.max(across, entryWidth);
				down += entryHeight + (i > 0 ? rowGap : 0);
			} else {
				across += entryWidth + (i > 0 ? columnGap : 0);
				down = Math.max(down, entryHeight);
			}
		}
		boolean empty = shown.isEmpty() || across == 0 || down == 0;
		width = empty ? 0 : across + PADDING * 2;
		height = empty ? 0 : down + PADDING * 2;
	}

	@Override
	public int width() {
		return width;
	}

	@Override
	public int height() {
		return height;
	}

	// ------------------------------------------------------------------ drawing

	private boolean warned(Entry entry) {
		return warning.get() != Warning.OFF && !entry.infinite && entry.duration <= Math.round(warnSeconds.get()) * 20;
	}

	/** Whether an entry is in the dim half of its blink right now. */
	private boolean dimmed(Entry entry) {
		Warning mode = warning.get();
		return (mode == Warning.BLINK || mode == Warning.BOTH) && warned(entry) && entry.duration / 10 % 2 == 0;
	}

	private static int faded(int color, boolean dim) {
		return dim ? color & 0x00FFFFFF | 0x59000000 : color;
	}

	@Override
	protected void draw(GuiGraphicsExtractor graphics, Font font) {
		if (width == 0 || height == 0) {
			return;
		}
		if (background.get()) {
			graphics.fill(0, 0, width, height, BACKDROP);
		}
		boolean vertical = layout.get() == Layout.VERTICAL;
		boolean icons = showIcon.get();
		boolean times = showTime.get();
		boolean shadow = textShadow.get();
		Warning mode = warning.get();
		boolean recolor = mode == Warning.COLOR || mode == Warning.BOTH;
		int x = PADDING;
		int y = PADDING;
		boolean tiles = tiles();
		for (int i = 0; i < shown.size(); i++) {
			Entry entry = shown.get(i);
			boolean dim = dimmed(entry);
			boolean warn = recolor && warned(entry);
			int title = faded(warn ? warnColor.get() : nameColor.get(), dim);
			int time = faded(warn ? warnColor.get() : timeColor.get(), dim);
			if (tiles) {
				// The game's frame and icon, the time across the bottom and the level in the top right corner.
				graphics.blitSprite(RenderPipelines.GUI_TEXTURED, entry.ambient ? AMBIENT_TILE_SPRITE : TILE_SPRITE, x, y, TILE, TILE);
				graphics.blitSprite(RenderPipelines.GUI_TEXTURED, entry.sprite, x + 3, y + 3, ICON, ICON, dim ? 0x59FFFFFF : 0xFFFFFFFF);
				if (times) {
					graphics.text(font, entry.shortTime, x + 13 - entry.shortTimeWidth / 2, y + 14, time, shadow);
				}
				if (!entry.numeral.isEmpty()) {
					graphics.text(font, entry.numeral, x + 22 - entry.numeralWidth, y + 3, title, shadow);
				}
				if (vertical) {
					y += TILE + TILE_GAP;
				} else {
					x += TILE + TILE_GAP;
				}
				continue;
			}
			int entryWidth = entryWidth(entry);
			int entryHeight = entryHeight(entry, font);
			int textHeight = textHeight(entry, font);
			if (vertical) {
				int textX = x;
				if (icons) {
					graphics.blitSprite(RenderPipelines.GUI_TEXTURED, entry.sprite, x, y, ICON, ICON, dim ? 0x59FFFFFF : 0xFFFFFFFF);
					textX += ICON + ICON_GAP;
				}
				int textY = y + (entryHeight - textHeight) / 2;
				if (!entry.title.isEmpty()) {
					graphics.text(font, entry.title, textX, textY, title, shadow);
					textY += font.lineHeight + 1;
				}
				if (times) {
					graphics.text(font, entry.time, textX, textY, time, shadow);
				}
				y += entryHeight + ROW_GAP;
			} else {
				int textY = y;
				if (icons) {
					graphics.blitSprite(RenderPipelines.GUI_TEXTURED, entry.sprite, x + (entryWidth - ICON) / 2, y, ICON, ICON, dim ? 0x59FFFFFF : 0xFFFFFFFF);
					textY += ICON + 2;
				}
				if (!entry.title.isEmpty()) {
					graphics.text(font, entry.title, x + (entryWidth - entry.titleWidth) / 2, textY, title, shadow);
					textY += font.lineHeight + 1;
				}
				if (times) {
					graphics.text(font, entry.time, x + (entryWidth - entry.timeWidth) / 2, textY, time, shadow);
				}
				x += entryWidth + COLUMN_GAP;
			}
		}
	}

	/** What is shown, one effect a line as "title|time", for the in-game test. */
	public String shown() {
		StringBuilder out = new StringBuilder();
		for (Entry entry : shown) {
			if (out.length() > 0) {
				out.append('\n');
			}
			if (tiles()) {
				out.append(entry.numeral).append('|').append(showTime.get() ? entry.shortTime : "");
			} else {
				out.append(entry.title).append('|').append(showTime.get() ? entry.time : "");
			}
		}
		return out.toString();
	}
}
