package dev.glintclient.features;

import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ColorSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.RulesSetting;
import dev.glintclient.config.RulesSetting.Rule;
import dev.glintclient.config.Setting;
import dev.glintclient.feature.Category;
import dev.glintclient.feature.Feature;
import dev.glintclient.ui.Icon;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.world.entity.player.PlayerSkin;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;

/**
 * The chat itself: tabs that show only the messages matching their rules and can put a
 * command in front of what is sent from them, text shortcuts and command aliases,
 * copying messages as text or as a picture, player heads, a little motion, and how the
 * chat box looks.
 *
 * <p>The size options are the game's own (Chat Settings), shown here as well; the
 * background color is Glint's. Tabs filter with the list of lines the game already
 * keeps for drawing, rebuilt only when the tab changes, so nothing here runs per frame
 * except one color look-up while the chat is drawn.
 */
public final class Chat extends Feature {
	private static final int HEAD_INDENT = 10;
	private static final float SETTLE_SECONDS = 0.18f;
	private static Chat instance;

	private final BoolSetting tabsOn;
	private final RulesSetting tabs;
	private final RulesSetting shortcuts;
	private final RulesSetting aliases;
	private final BoolSetting copyButtons;
	private final BoolSetting stripCodes;
	private final BoolSetting heads;
	private final BoolSetting smoothMessages;
	private final BoolSetting smoothOpen;
	private final ColorSetting background;
	private final FloatSetting scale;
	private final FloatSetting width;
	private final FloatSetting heightFocused;
	private final FloatSetting heightUnfocused;

	/** The tab being shown, or null for All. Not saved: every session starts on All. */
	private String tab;
	/** Who sent each message that has a head, by the message itself. */
	private IdentityHashMap<Object, PlayerInfo> senders = new IdentityHashMap<>();
	/** The message that last arrived, and when, for its fade and the slide. */
	private Object newest;
	private long newestAt;
	private boolean newestSlides;
	private Options options;

	public Chat() {
		super("chat", "Chat", "Tabs, shortcuts, copying, player heads and the look of the chat box.", Category.QOL, false);
		group("Tabs");
		tabsOn = setting(new BoolSetting("tabs-on", "Show tabs", "Above the chat box while typing. All shows everything.", true));
		tabs = setting(new RulesSetting("tabs", "Tabs", "A tab shows the messages that match any rule with its name. Sent with: put in front of what you send from it.",
				true, "Text to match", "Sent with (/tc)", "Tab name"));
		group("Shortcuts");
		shortcuts = setting(new RulesSetting("shortcuts", "Text shortcuts", "Replaced wherever they appear in what you send.", false, "Typed (:gg:)", "Becomes"));
		aliases = setting(new RulesSetting("aliases", "Command aliases", "A short command that stands for a longer one.", false, "Alias (/h)", "Command (/home)"));
		group("Copying");
		copyButtons = setting(new BoolSetting("copy", "Copy messages", "Point at a message for its buttons: text, or a picture. Right-click copies the text; Ctrl+click marks several.", true));
		stripCodes = setting(new BoolSetting("strip-codes", "Leave out formatting codes", "Copied text has no color codes in it.", true));
		group("Heads");
		heads = setting(new BoolSetting("heads", "Player heads", "The sender's face in front of their message.", false));
		group("Animation");
		smoothMessages = setting(new BoolSetting("smooth-messages", "New messages slide in", "", true));
		smoothOpen = setting(new BoolSetting("smooth-open", "The chat opens smoothly", "", true));
		group("Look");
		background = setting(new ColorSetting("background", "Background", "The color and opacity behind messages.", 0x80000000, true));
		scale = setting(new FloatSetting("scale", "Scale", "The game's own Chat Text Size.", 100f, 10f, 100f, 5f, "%"));
		width = setting(new FloatSetting("width", "Width", "The game's own option.", 320f, 40f, 320f, 4f, "px"));
		heightFocused = setting(new FloatSetting("height-focused", "Height while typing", "The game's own option.", 180f, 20f, 180f, 4f, "px"));
		heightUnfocused = setting(new FloatSetting("height-unfocused", "Height otherwise", "The game's own option.", 92f, 20f, 180f, 4f, "px"));
		scale.notPersisted();
		width.notPersisted();
		heightFocused.notPersisted();
		heightUnfocused.notPersisted();
		instance = this;
	}

	/** The feature, for the hooks. Null before the mod is initialized. */
	public static Chat get() {
		return instance;
	}

	@Override
	public Icon icon() {
		return Icon.CHAT;
	}

	// ----------------------------------------------------------------- tabs

	/** Whether the tab bar should be on the chat screen. */
	public boolean showsTabs() {
		return isEnabled() && tabsOn.get() && !tabs.names().isEmpty();
	}

	/** The tabs after All, in order. */
	public List<String> tabNames() {
		return tabs.names();
	}

	/** The tab being shown, or null for All. */
	public String tab() {
		return tab;
	}

	/** Show a tab (null for All) and rebuild what the chat draws. */
	public void selectTab(String name) {
		if (name != null && name.equals(tab) || name == null && tab == null) {
			return;
		}
		tab = name;
		refresh();
	}

	/** Whether the tab being shown has this message. */
	public boolean shows(String plain) {
		return tab == null || !isEnabled() || !tabsOn.get() || tabs.matchesNamed(tab, plain);
	}

	private void refresh() {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft != null && minecraft.gui != null) {
			// Rebuilds the lines the chat draws, through the game's own filter and Glint's.
			minecraft.gui.hud.getChat().rescaleChat();
		}
	}

	// ------------------------------------------------- copying, heads, motion

	/** Whether the chat screen has the copy buttons, right-click copy and marking. */
	public boolean copying() {
		return isEnabled() && copyButtons.get();
	}

	/** A message's text as it goes to the clipboard. */
	public String copyText(String text) {
		return stripCodes.get() ? stripCodes(text) : text;
	}

	/** Without the game's old-style formatting codes: a section sign and the character after it. */
	public static String stripCodes(String text) {
		if (text.indexOf('\u00A7') < 0) {
			return text;
		}
		StringBuilder out = new StringBuilder(text.length());
		for (int i = 0; i < text.length(); i++) {
			if (text.charAt(i) == '\u00A7') {
				i++;
			} else {
				out.append(text.charAt(i));
			}
		}
		return out.toString();
	}

	/** How far right the chat's text starts to leave room for heads. */
	public int headIndent() {
		return isEnabled() && heads.get() ? HEAD_INDENT : 0;
	}

	/**
	 * The names a message's sender could be: the words before its first {@code >} or
	 * {@code :}, nearest that sign first. A message without either has no sender.
	 */
	public static List<String> senderWords(String message) {
		List<String> words = new ArrayList<>();
		int end = ChatTweaks.senderEnd(message) - 1;
		int wordEnd = -1;
		for (int i = Math.min(end, 80) - 1; i >= -1; i--) {
			boolean inWord = i >= 0 && (Character.isLetterOrDigit(message.charAt(i)) || message.charAt(i) == '_');
			if (inWord && wordEnd < 0) {
				wordEnd = i + 1;
			} else if (!inWord && wordEnd >= 0) {
				if (wordEnd - (i + 1) >= 2 && wordEnd - (i + 1) <= 16) {
					words.add(message.substring(i + 1, wordEnd));
				}
				wordEnd = -1;
			}
		}
		return words;
	}

	/** A message has arrived: if a player in the tab list sent it, remember them for its head. */
	public void noteSender(Object message, String arrived, List<?> kept) {
		if (headIndent() == 0) {
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.getConnection() == null) {
			return;
		}
		for (String word : senderWords(arrived)) {
			PlayerInfo player = minecraft.getConnection().getPlayerInfo(word);
			if (player != null) {
				if (senders.size() > kept.size() + 256) {
					IdentityHashMap<Object, PlayerInfo> still = new IdentityHashMap<>();
					for (Object one : kept) {
						PlayerInfo known = senders.get(one);
						if (known != null) {
							still.put(one, known);
						}
					}
					senders = still;
				}
				senders.put(message, player);
				return;
			}
		}
	}

	/** The skin of whoever sent this message, or null. */
	public PlayerSkin head(Object message) {
		PlayerInfo player = senders.get(message);
		return player == null ? null : player.getSkin();
	}

	/** A message has just been added to the lines on screen. */
	public void messageShown(Object message, boolean atBottom) {
		if (!isEnabled() || !smoothMessages.get()) {
			newest = null;
			return;
		}
		newest = message;
		newestAt = System.nanoTime();
		newestSlides = atBottom;
	}

	/** 0 when the newest message has just arrived, rising to 1 as it settles, then staying there. */
	private float settled() {
		if (newest == null) {
			return 1f;
		}
		float t = (System.nanoTime() - newestAt) / 1e9f / SETTLE_SECONDS;
		if (t >= 1f) {
			newest = null;
			return 1f;
		}
		return 1f - (1f - t) * (1f - t) * (1f - t);
	}

	/** How far down, in lines, the chat is drawn right now: 1 as a message arrives, easing to 0. */
	public float slide() {
		return newest != null && newestSlides ? 1f - settled() : 0f;
	}

	/** How visible this message is, 0 to 1: the newest fades in, every other is fully there. */
	public float fade(Object message) {
		return message == newest ? settled() : 1f;
	}

	/** Whether the chat screen slides up as it opens. */
	public boolean smoothOpening() {
		return isEnabled() && smoothOpen.get();
	}

	// -------------------------------------------------------------- sending

	/** What is really sent for a typed message: shortcuts, then an alias, then the tab's prefix. */
	public String outgoing(String typed) {
		if (!isEnabled()) {
			return typed;
		}
		String prefix = tab != null && tabsOn.get() ? tabs.extraOf(tab) : "";
		return prefixed(alias(expand(typed, shortcuts.rules()), aliases.rules()), prefix);
	}

	/** Replace every shortcut in a message. A message that is a command is left alone. */
	public static String expand(String message, List<Rule> shortcuts) {
		if (message.startsWith("/")) {
			return message;
		}
		String out = message;
		for (Rule rule : shortcuts) {
			if (!rule.text.isEmpty()) {
				out = out.replace(rule.text, rule.extra);
			}
		}
		return out;
	}

	/** Replace the command word if it is an alias; what follows it is kept. */
	public static String alias(String message, List<Rule> aliases) {
		if (!message.startsWith("/")) {
			return message;
		}
		int space = message.indexOf(' ');
		String word = space < 0 ? message.substring(1) : message.substring(1, space);
		String rest = space < 0 ? "" : message.substring(space);
		for (Rule rule : aliases) {
			String from = unslashed(rule.text);
			String to = unslashed(rule.extra);
			if (!from.isEmpty() && !to.isEmpty() && from.equalsIgnoreCase(word)) {
				return "/" + to + rest;
			}
		}
		return message;
	}

	private static String unslashed(String command) {
		String stripped = command.strip();
		return stripped.startsWith("/") ? stripped.substring(1) : stripped;
	}

	/** Put a tab's prefix in front of a message. Commands are sent as typed. */
	public static String prefixed(String message, String prefix) {
		String front = prefix.strip();
		return front.isEmpty() || message.startsWith("/") ? message : front + " " + message;
	}

	// ----------------------------------------------------------------- look

	/** The color behind a chat line, given the game's (black at the line's opacity). */
	public int backgroundColor(int usual) {
		if (!isEnabled()) {
			return usual;
		}
		int chosen = background.get();
		double gameOpacity = options == null ? 0.5 : options.textBackgroundOpacity().get();
		// How far this line has faded, which is all the game's alpha says beyond its own opacity option.
		double fade = gameOpacity <= 0 ? 1.0 : Math.min(1.0, (usual >>> 24) / (255.0 * gameOpacity));
		return (int) Math.round((chosen >>> 24) * fade) << 24 | chosen & 0x00FFFFFF;
	}

	/** Take the sizes from the game, in case they were changed in Chat Settings. */
	public void pull(Minecraft minecraft) {
		options = minecraft.options;
		if (options == null) {
			return;
		}
		scale.set((float) (options.chatScale().get() * 100.0));
		width.set((float) ChatComponent.getWidth(options.chatWidth().get()));
		heightFocused.set((float) ChatComponent.getHeight(options.chatHeightFocused().get()));
		heightUnfocused.set((float) ChatComponent.getHeight(options.chatHeightUnfocused().get()));
	}

	@Override
	protected void settingChanged(Setting<?> setting) {
		if (setting == heads) {
			// The text moves over; nothing else needs rebuilding.
			senders.clear();
			return;
		}
		if (setting == tabs || setting == tabsOn) {
			if (tab != null && !tabs.names().contains(tab)) {
				tab = null;
			}
			refresh();
			return;
		}
		if (options == null) {
			return;
		}
		// The game keeps each size as a fraction: of 280 pixels above 40 wide, of 160 above 20 high.
		if (setting == scale) {
			push(options.chatScale(), scale.get() / 100.0, Math.abs(options.chatScale().get() * 100.0 - scale.get()) >= 2.5);
		} else if (setting == width) {
			push(options.chatWidth(), (width.get() - 40.0) / 280.0, ChatComponent.getWidth(options.chatWidth().get()) != Math.round(width.get()));
		} else if (setting == heightFocused) {
			push(options.chatHeightFocused(), (heightFocused.get() - 20.0) / 160.0,
					ChatComponent.getHeight(options.chatHeightFocused().get()) != Math.round(heightFocused.get()));
		} else if (setting == heightUnfocused) {
			push(options.chatHeightUnfocused(), (heightUnfocused.get() - 20.0) / 160.0,
					ChatComponent.getHeight(options.chatHeightUnfocused().get()) != Math.round(heightUnfocused.get()));
		}
	}

	private void push(OptionInstance<Double> option, double value, boolean differs) {
		// Only a real change: the sliders move in steps and the game's values need not sit on one.
		if (differs) {
			option.set(Math.clamp(value, 0.0, 1.0));
			options.save();
			refresh();
		}
	}

	@Override
	public void tick(Minecraft minecraft) {
		pull(minecraft);
	}
}
