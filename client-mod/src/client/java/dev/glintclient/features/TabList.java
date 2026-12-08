package dev.glintclient.features;

import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ColorSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.ListSetting;
import dev.glintclient.config.Setting;
import dev.glintclient.feature.Category;
import dev.glintclient.feature.Feature;
import dev.glintclient.ui.Icon;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.PlayerInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * The player list the Tab key shows: how it opens, who is in it, how ping is shown and
 * what it looks like. The game still lays the list out and draws it; Glint changes what
 * it is given (the players, the colors, whether there is a header) at the points
 * {@code PlayerTabOverlayMixin} hooks.
 */
public final class TabList extends Feature {
	/** What the game leaves to the right of a name for its ping bars. */
	public static final int BARS_WIDTH = 13;
	/** The pings a color is picked for: under each of these, and then anything slower. */
	static final int[] PING_STEPS = {50, 100, 150, 300};

	private static final int HOLD = 0;
	private static final int TOGGLE = 1;
	private static final int BARS = 0;
	private static final int NUMBER = 1;
	private static final int NO_PING = 2;

	private static TabList instance;

	private final ListSetting mode;
	private final BoolSetting animate;
	private final FloatSetting duration;
	private final FloatSetting maxPlayers;
	private final BoolSetting selfFirst;
	private final ListSetting ping;
	private final BoolSetting hidePlaceholders;
	private final ColorSetting[] pingColors = new ColorSetting[PING_STEPS.length + 1];
	private final BoolSetting header;
	private final BoolSetting footer;
	private final BoolSetting heads;
	private final ColorSetting headerBackground;
	private final ColorSetting bodyBackground;
	private final ColorSetting rowBackground;
	private final ColorSetting footerBackground;
	private final BoolSetting shadow;

	/** Toggle mode: whether the list is switched on. */
	private boolean toggled;
	/** Whether presses of the key from before the card was on have been thrown away. */
	private boolean listening;
	/** How far open the list is, 0 to 1. */
	private float progress;
	private long lastFrame;
	/** The width of the widest ping number among the players shown now. */
	private int numberWidth;
	private int numbersDrawn;

	public TabList() {
		super("tab-list", "Tab List", "Restyle the player list: animation, toggle, ping numbers, colors.", Category.HUD, false);
		group("Opening");
		mode = setting(new ListSetting("mode", "Tab key", "Hold shows the list while the key is down. Toggle switches it on and off.",
				new String[] {"Hold", "Toggle"}, HOLD));
		animate = setting(new BoolSetting("animate", "Animate opening and closing", "", true));
		duration = setting(new FloatSetting("duration", "Animation length", "", 150f, 50f, 500f, 25f, " ms"));
		group("Players");
		maxPlayers = setting(new FloatSetting("max-players", "Players shown", "The game stops at 80.", 80f, 10f, 80f, 5f, ""));
		selfFirst = setting(new BoolSetting("self-first", "Put yourself first", "", false));
		heads = setting(new BoolSetting("heads", "Player heads", "", true));
		group("Ping");
		ping = setting(new ListSetting("ping", "Show ping as", "", new String[] {"Bars", "Number", "Nothing"}, BARS));
		hidePlaceholders = setting(new BoolSetting("hide-placeholders", "Hide placeholder pings",
				"Servers that hide ping send 0 or 1 for everyone. Leave those out.", false));
		String[] names = {"Under 50 ms", "50 to 99 ms", "100 to 149 ms", "150 to 299 ms", "300 ms and over"};
		int[] colors = {0xFF55FF55, 0xFFB8F05A, 0xFFFFE04D, 0xFFFFA033, 0xFFFF5555};
		for (int i = 0; i < pingColors.length; i++) {
			pingColors[i] = setting(new ColorSetting("ping-color-" + i, names[i], i == 0 ? "The number's color." : "", colors[i], false));
		}
		group("Header and footer");
		header = setting(new BoolSetting("header", "Header", "The text a server puts above the players.", true));
		footer = setting(new BoolSetting("footer", "Footer", "", true));
		group("Look");
		headerBackground = setting(new ColorSetting("header-background", "Header background", "", 0x80000000, true));
		bodyBackground = setting(new ColorSetting("body-background", "Body background", "", 0x80000000, true));
		rowBackground = setting(new ColorSetting("row-background", "Player rows", "", 0x20FFFFFF, true));
		footerBackground = setting(new ColorSetting("footer-background", "Footer background", "", 0x80000000, true));
		shadow = setting(new BoolSetting("shadow", "Text shadow", "", true));
		instance = this;
	}

	/** The feature, for the hooks. Null before the mod is initialized. */
	public static TabList get() {
		return instance;
	}

	@Override
	public Icon icon() {
		return Icon.TAB_LIST;
	}

	@Override
	protected void settingChanged(Setting<?> setting) {
		if (setting == mode) {
			toggled = false;
		}
	}

	@Override
	public void tick(Minecraft minecraft) {
		// Presses are counted by the game as they happen, so a tap between two frames
		// still counts. Nothing else reads this key's count.
		int presses = 0;
		while (minecraft.options.keyPlayerList.consumeClick()) {
			presses++;
		}
		if (listening && presses % 2 == 1) {
			toggled = !toggled;
		}
		listening = true;
		if (minecraft.level == null) {
			// A list left on doesn't follow you to the next server.
			toggled = false;
			progress = 0f;
		}
	}

	// ------------------------------------------------------------------ opening

	/**
	 * Whether the list is drawn this frame, given whether its key is down. Asked once a
	 * frame, so this is also where the animation moves on.
	 */
	public boolean shown(boolean down) {
		if (!isEnabled()) {
			listening = false;
			toggled = false;
			return down;
		}
		boolean open = mode.index() == TOGGLE ? toggled : down;
		long now = System.nanoTime();
		// A long gap is the HUD having been hidden, not a slow frame.
		float elapsed = Math.min((now - lastFrame) / 1_000_000f, 50f);
		lastFrame = now;
		progress = animate.get() ? step(progress, open, elapsed, duration.get()) : open ? 1f : 0f;
		return open || progress > 0f;
	}

	/** The animation one frame on: toward 1 while open, toward 0 while not. */
	public static float step(float progress, boolean open, float elapsedMs, float durationMs) {
		float change = elapsedMs / Math.max(1f, durationMs);
		return Math.clamp(open ? progress + change : progress - change, 0f, 1f);
	}

	/** How large the list is drawn for how far open it is: fast at first, settling at full size. */
	public static float ease(float progress) {
		float left = 1f - Math.clamp(progress, 0f, 1f);
		return 1f - left * left * left;
	}

	/** Draw the list, by running what the game does, at the size the animation is at. */
	public void draw(GuiGraphicsExtractor graphics, int screenWidth, Runnable game) {
		float size = isEnabled() && animate.get() ? ease(progress) : 1f;
		if (size >= 1f) {
			game.run();
			return;
		}
		// Grows out of the middle of its top edge, which the game puts 10 down.
		float x = screenWidth / 2f;
		graphics.pose().pushMatrix();
		try {
			graphics.pose().translate(x, 10f);
			graphics.pose().scale(size, size);
			graphics.pose().translate(-x, -10f);
			game.run();
		} finally {
			graphics.pose().popMatrix();
		}
	}

	// ------------------------------------------------------------------ players

	/** The players to list, given the game's. */
	public List<PlayerInfo> players(List<PlayerInfo> game, Minecraft minecraft) {
		if (!isEnabled()) {
			return game;
		}
		java.util.UUID own = minecraft.player == null ? null : minecraft.player.getUUID();
		List<PlayerInfo> players = arrange(game, info -> info.getProfile().id().equals(own), selfFirst.get(), Math.round(maxPlayers.get()));
		numberWidth = 0;
		if (ping.index() == NUMBER) {
			for (PlayerInfo info : players) {
				if (!placeholder(info.getLatency())) {
					numberWidth = Math.max(numberWidth, minecraft.font.width(Integer.toString(info.getLatency())));
				}
			}
		}
		return players;
	}

	/** A list with the one that is you moved to the front, if asked, and cut to a length. */
	public static <T> List<T> arrange(List<T> all, Predicate<T> self, boolean selfFirst, int limit) {
		List<T> out = new ArrayList<>(all);
		if (selfFirst) {
			for (int i = 1; i < out.size(); i++) {
				if (self.test(out.get(i))) {
					out.add(0, out.remove(i));
					break;
				}
			}
		}
		return out.size() > limit ? List.copyOf(out.subList(0, Math.max(0, limit))) : out;
	}

	public boolean heads(boolean game) {
		return game && (!isEnabled() || heads.get());
	}

	public boolean hidesHeader() {
		return isEnabled() && !header.get();
	}

	public boolean hidesFooter() {
		return isEnabled() && !footer.get();
	}

	// ------------------------------------------------------------------ ping

	/** How much room a row leaves to the right of the name. */
	public int pingWidth(int game) {
		if (!isEnabled()) {
			return game;
		}
		return switch (ping.index()) {
			// Wide enough that a score beside it doesn't read as part of the number.
			case NUMBER -> numberWidth == 0 ? 2 : numberWidth + 8;
			case NO_PING -> 2;
			default -> game;
		};
	}

	/** A ping that says nothing: unknown, or what a server sends in place of the real one. */
	public static boolean placeholder(int latency) {
		return latency <= 1;
	}

	/** Which of the five colors a ping gets. */
	public static int pingBand(int latency) {
		for (int i = 0; i < PING_STEPS.length; i++) {
			if (latency < PING_STEPS[i]) {
				return i;
			}
		}
		return PING_STEPS.length;
	}

	/**
	 * Draw a player's ping, in a row that starts at x and is this wide. False leaves it
	 * to the game, which draws its bars.
	 */
	public boolean drawPing(GuiGraphicsExtractor graphics, Font font, int slotWidth, int x, int y, int latency) {
		if (!isEnabled()) {
			return false;
		}
		int how = ping.index();
		if (how == NO_PING || hidePlaceholders.get() && placeholder(latency)) {
			return true;
		}
		if (how == BARS) {
			return false;
		}
		if (placeholder(latency)) {
			// Nothing worth a number.
			return true;
		}
		String text = Integer.toString(latency);
		graphics.text(font, text, x + slotWidth - 1 - font.width(text), y, pingColors[pingBand(latency)].get() | 0xFF000000, shadow.get());
		numbersDrawn++;
		return true;
	}

	// ------------------------------------------------------------------ look

	public int headerBackground(int game) {
		return isEnabled() ? headerBackground.get() : game;
	}

	public int bodyBackground(int game) {
		return isEnabled() ? bodyBackground.get() : game;
	}

	public int rowBackground(int game) {
		return isEnabled() ? rowBackground.get() : game;
	}

	public int footerBackground(int game) {
		return isEnabled() ? footerBackground.get() : game;
	}

	public boolean shadow() {
		return !isEnabled() || shadow.get();
	}

	// ------------------------------------------------------------------ for tests

	public float progress() {
		return progress;
	}

	public boolean toggledOn() {
		return toggled;
	}

	public int numbersDrawn() {
		return numbersDrawn;
	}
}
