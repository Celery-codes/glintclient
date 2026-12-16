package dev.glintclient.features;

import dev.glintclient.GlintClient;
import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ChoiceSetting;
import dev.glintclient.config.ColorSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.RulesSetting;
import dev.glintclient.config.RulesSetting.Rule;
import dev.glintclient.feature.Category;
import dev.glintclient.feature.Feature;
import dev.glintclient.ui.Icon;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Small changes to chat messages as they arrive: hide the ones that match a filter,
 * color your name and words you choose (with a sound), put the time in front, and fold
 * a repeated message into the earlier one with a counter. Also a longer chat history.
 *
 * <p>Everything happens once, when a message is added ({@code ChatComponentMixin}); the
 * game then stores and draws the result as it would any message, so nothing here runs
 * per frame.
 */
public final class ChatTweaks extends Feature {
	public enum Clock {
		H24("14:05", "HH:mm"),
		H24_SECONDS("14:05:09", "HH:mm:ss"),
		H12("2:05 PM", "h:mm a"),
		H12_SECONDS("2:05:09 PM", "h:mm:ss a");

		private final String label;
		final DateTimeFormatter format;

		Clock(String label, String pattern) {
			this.label = label;
			this.format = DateTimeFormatter.ofPattern(pattern, Locale.ROOT);
		}

		@Override
		public String toString() {
			return label;
		}
	}

	public enum Sound {
		NONE("None"),
		PLING("Pling"),
		BELL("Bell"),
		CHIME("Chime"),
		ORB("Experience orb");

		private final String label;

		Sound(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	/** How far back a repeat is looked for when not only the last message counts. */
	static final int LOOK_BACK = 50;
	private static final int COUNTER_COLOR = 0xFF9C9CAA;
	private static ChatTweaks instance;

	private final BoolSetting compact;
	private final BoolSetting consecutive;
	private final BoolSetting timestamps;
	private final ChoiceSetting<Clock> clock;
	private final ColorSetting stampColor;
	private final BoolSetting highlightName;
	private final RulesSetting words;
	private final ColorSetting highlightColor;
	private final ChoiceSetting<Sound> sound;
	private final RulesSetting filters;
	private final FloatSetting history;
	private final BoolSetting keepOnLeave;
	private final BoolSetting nameColorOn;
	private final ColorSetting nameColor;

	private final Compactor<Object> compactor = new Compactor<>();
	private java.util.IdentityHashMap<Object, String> originals = new java.util.IdentityHashMap<>();
	private final List<int[]> ranges = new ArrayList<>();
	private int hidden;

	public ChatTweaks() {
		super("chat-tweaks", "Chat tweaks", "Stack repeats, timestamps, highlights, name colors, filters and a longer history.", Category.QOL, false);
		group("Compact chat");
		compact = setting(new BoolSetting("compact", "Stack repeated messages", "A repeat joins the earlier message, with a counter: (x2).", true));
		consecutive = setting(new BoolSetting("consecutive", "Only in a row", "Stack only when nothing else was said in between.", false));
		group("Timestamps");
		timestamps = setting(new BoolSetting("timestamps", "Show the time", "In front of each message.", false));
		clock = setting(new ChoiceSetting<>("clock", "Format", "", Clock.H24));
		stampColor = setting(new ColorSetting("stamp-color", "Time color", "", 0xFF9C9CAA));
		group("Highlights");
		highlightName = setting(new BoolSetting("highlight-name", "Highlight my name", "When someone else says it.", true));
		words = setting(new RulesSetting("words", "Words to highlight", "Colored wherever they appear in a message.", true, "Word or phrase", null));
		highlightColor = setting(new ColorSetting("highlight-color", "Highlight color", "", 0xFFF2C14E));
		sound = setting(new ChoiceSetting<>("sound", "Sound", "Played when a message has a highlight.", Sound.PLING));
		group("Player names");
		nameColorOn = setting(new BoolSetting("name-color-on", "Color player names", "The name of whoever sent a message, apart from what they said.", false));
		nameColor = setting(new ColorSetting("name-color", "Name color", "", 0xFF55C8FF));
		group("Filters");
		filters = setting(new RulesSetting("filters", "Hide messages", "A message that matches any of these is not shown. It still goes to the log.", true, "Text to match", null));
		group("History");
		history = setting(new FloatSetting("history", "Messages kept", "The game keeps 100.", 500f, 100f, 5000f, 100f, ""));
		keepOnLeave = setting(new BoolSetting("keep-on-leave", "Keep chat after leaving", "Leaving a world or server doesn't empty the chat. The game empties it.", true));
		instance = this;
	}

	/** The feature, for the hooks. Null before the mod is initialized. */
	public static ChatTweaks get() {
		return instance;
	}

	@Override
	public Icon icon() {
		return Icon.CHAT;
	}

	/** How many messages and lines the chat keeps. */
	public int historyLimit(int usual) {
		return isEnabled() ? Math.round(history.get()) : usual;
	}

	/** How many messages the filters have hidden, for tests. */
	public int hiddenCount() {
		return hidden;
	}

	// --------------------------------------------------------- a message

	/**
	 * A message is about to be added to the chat. Returns what to add in its place, or
	 * null to add nothing.
	 *
	 * @param remove takes an earlier message (as given to {@link #added}) out of the chat,
	 *               and says whether it was still there
	 */
	public Component incoming(Component content, Predicate<Object> remove) {
		String plain = content.getString();
		if (filters.matchesAny(plain)) {
			hidden++;
			GlintClient.LOG.info("[CHAT] (hidden by a Glint filter) {}", plain);
			return null;
		}
		Component out = content;
		ranges.clear();
		for (Rule rule : words.rules()) {
			rule.ranges(plain, ranges);
		}
		if (highlightName.get()) {
			nameRanges(plain, Minecraft.getInstance().getUser().getName(), ranges);
		}
		if (!ranges.isEmpty()) {
			out = recolor(content, ranges, highlightColor.get());
			play(sound.get());
		}
		if (nameColorOn.get()) {
			net.minecraft.client.multiplayer.ClientPacketListener connection = Minecraft.getInstance().getConnection();
			int[] name = connection == null ? null : senderRange(plain, word -> connection.getPlayerInfo(word) != null);
			if (name != null) {
				ranges.clear();
				ranges.add(name);
				// After the word highlights, so a highlighted word inside a name keeps the name's color.
				out = recolor(out, ranges, nameColor.get());
			}
		}
		if (timestamps.get()) {
			out = Component.empty()
					.append(Component.literal(stamp(clock.get(), LocalTime.now()) + " ").withColor(stampColor.get() & 0xFFFFFF))
					.append(out);
		}
		if (compact.get()) {
			int count = compactor.next(plain, consecutive.get(), remove);
			if (count > 1) {
				out = Component.empty().append(out).append(Component.literal(" (x" + count + ")").withColor(COUNTER_COLOR & 0xFFFFFF));
			}
		} else {
			compactor.clear();
		}
		return out;
	}

	/** The message {@link #incoming} returned is now in the chat as this. */
	public void added(Object message) {
		compactor.added(message);
	}

	/**
	 * Remember a message's text as it arrived, before the time and counter were added,
	 * so chat tabs match on what was said.
	 *
	 * @param kept every message the chat still holds; texts of the others are forgotten now and then
	 */
	public void remember(Object message, String arrived, List<?> kept) {
		if (message == null) {
			return;
		}
		if (originals.size() > kept.size() + 256) {
			java.util.IdentityHashMap<Object, String> still = new java.util.IdentityHashMap<>();
			for (Object one : kept) {
				String text = originals.get(one);
				if (text != null) {
					still.put(one, text);
				}
			}
			originals = still;
		}
		originals.put(message, arrived);
	}

	/** A message's text as it arrived, or null if it was never changed. */
	public String arrived(Object message) {
		return originals.get(message);
	}

	public static String stamp(Clock clock, LocalTime time) {
		return "[" + clock.format.format(time) + "]";
	}

	private static void play(Sound sound) {
		Minecraft minecraft = Minecraft.getInstance();
		SimpleSoundInstance instance = switch (sound) {
			case NONE -> null;
			case PLING -> ui(SoundEvents.NOTE_BLOCK_PLING, 1.5f);
			case BELL -> ui(SoundEvents.NOTE_BLOCK_BELL, 1.5f);
			case CHIME -> ui(SoundEvents.NOTE_BLOCK_CHIME, 1.2f);
			case ORB -> ui(Holder.direct(SoundEvents.EXPERIENCE_ORB_PICKUP), 1f);
		};
		if (instance != null) {
			minecraft.getSoundManager().play(instance);
		}
	}

	private static SimpleSoundInstance ui(Holder<SoundEvent> sound, float pitch) {
		return SimpleSoundInstance.forUI(sound, pitch, 0.25f);
	}

	// ------------------------------------------------------- highlighting

	/**
	 * Where the player's name is said in a message. A name before the first {@code >}
	 * or {@code :} is the sender's, the player talking, and is left alone; without
	 * either sign the whole message counts.
	 */
	public static void nameRanges(String message, String name, List<int[]> out) {
		if (name == null || name.isEmpty()) {
			return;
		}
		int from = senderEnd(message);
		int length = name.length();
		for (int at = from; at + length <= message.length(); at++) {
			if (message.regionMatches(true, at, name, 0, length) && !wordChar(message, at - 1) && !wordChar(message, at + length)) {
				out.add(new int[] {at, at + length});
				at += length - 1;
			}
		}
	}

	/**
	 * Where the sender's name is in a message: the word before its first {@code >} or
	 * {@code :}, nearest that sign first, that is a player's name. Null if there is none,
	 * so server lines and the like are left alone.
	 */
	public static int[] senderRange(String message, Predicate<String> isPlayer) {
		int end = Math.min(senderEnd(message) - 1, 80);
		int wordEnd = -1;
		for (int i = end - 1; i >= -1; i--) {
			boolean inWord = i >= 0 && wordChar(message, i);
			if (inWord && wordEnd < 0) {
				wordEnd = i + 1;
			} else if (!inWord && wordEnd >= 0) {
				int length = wordEnd - (i + 1);
				if (length >= 2 && length <= 16 && isPlayer.test(message.substring(i + 1, wordEnd))) {
					return new int[] {i + 1, wordEnd};
				}
				wordEnd = -1;
			}
		}
		return null;
	}

	/** Whether the chat is kept when the player leaves a world or server. */
	public boolean keepsChat() {
		return isEnabled() && keepOnLeave.get();
	}

	/** The index after the sender part of a message: after the first {@code >} or {@code :}, or 0. */
	static int senderEnd(String message) {
		for (int i = 0; i < message.length(); i++) {
			char ch = message.charAt(i);
			if (ch == '>' || ch == ':') {
				return i + 1;
			}
		}
		return 0;
	}

	private static boolean wordChar(String text, int index) {
		if (index < 0 || index >= text.length()) {
			return false;
		}
		char ch = text.charAt(index);
		return Character.isLetterOrDigit(ch) || ch == '_';
	}

	/** Whether this index is inside any of the ranges. */
	static boolean inRanges(List<int[]> ranges, int index) {
		for (int i = 0; i < ranges.size(); i++) {
			int[] range = ranges.get(i);
			if (index >= range[0] && index < range[1]) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The same message with the text inside the ranges in another color. The message is
	 * rebuilt from its styled pieces, so hover and click actions stay on their text.
	 */
	private static Component recolor(Component content, List<int[]> ranges, int color) {
		MutableComponent out = Component.empty();
		int[] offset = {0};
		content.visitWithoutResult((style, text) -> {
			int start = 0;
			while (start < text.length()) {
				boolean marked = inRanges(ranges, offset[0] + start);
				int end = start + 1;
				while (end < text.length() && inRanges(ranges, offset[0] + end) == marked) {
					end++;
				}
				out.append(Component.literal(text.substring(start, end)).setStyle(marked ? style.withColor(color & 0xFFFFFF) : style));
				start = end;
			}
			offset[0] += text.length();
			return Optional.empty();
		}, Style.EMPTY);
		return out;
	}

	// ----------------------------------------------------------- stacking

	/**
	 * Counts repeats. It remembers the last messages by their text and by whatever the
	 * chat holds them as, so a repeat can take the earlier copy out and carry its count.
	 */
	public static final class Compactor<T> {
		private static final class Entry<T> {
			final String text;
			final int count;
			T message;

			Entry(String text, int count) {
				this.text = text;
				this.count = count;
			}
		}

		/** Newest first. */
		private final ArrayDeque<Entry<T>> recent = new ArrayDeque<>();
		private Entry<T> pending;

		public void clear() {
			recent.clear();
			pending = null;
		}

		/**
		 * A message with this text is arriving. Returns how many times it has now been
		 * said: 1, or more when an earlier copy was found and removed.
		 *
		 * @param remove takes the earlier copy out of the chat; false if it had already gone
		 */
		public int next(String text, boolean consecutiveOnly, Predicate<T> remove) {
			int count = 1;
			Iterator<Entry<T>> entries = recent.iterator();
			while (entries.hasNext()) {
				Entry<T> entry = entries.next();
				if (entry.text.equals(text)) {
					entries.remove();
					if (entry.message != null && remove.test(entry.message)) {
						count = entry.count + 1;
					}
					break;
				}
				if (consecutiveOnly) {
					break;
				}
			}
			pending = new Entry<>(text, count);
			return count;
		}

		/** The message announced with {@link #next} is in the chat as this. */
		public void added(T message) {
			if (pending == null) {
				return;
			}
			pending.message = message;
			recent.addFirst(pending);
			pending = null;
			while (recent.size() > LOOK_BACK) {
				recent.removeLast();
			}
		}
	}
}
