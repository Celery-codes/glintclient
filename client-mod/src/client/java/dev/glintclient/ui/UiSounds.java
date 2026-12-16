package dev.glintclient.ui;

import dev.glintclient.GlintClient;
import dev.glintclient.features.GlintSettings;
import java.util.Locale;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;

/**
 * The sounds of Glint's menus and screens: the same short ones as the launcher's, its
 * quiet track for the title screen, and a held chord behind Glint's menu while it is
 * open. All of it plays as the game's interface sounds do (under its Master and UI
 * sliders), with volumes of its own in Glint's Preferences.
 *
 * <p>The two tracks are not the game's music: they are not under its Music slider, which
 * many players keep at nothing, and the game's own menu music is held back while Glint's
 * track is on.
 *
 * <p>With Glint's sounds switched off a click is the game's own click and nothing else
 * makes a sound.
 */
public final class UiSounds {
	public enum Effect {
		HOVER("ui.hover"),
		CLICK("ui.click"),
		TOGGLE_ON("ui.toggle_on"),
		TOGGLE_OFF("ui.toggle_off"),
		/** Going to another page of the same place. */
		TAB("ui.tab"),
		/** Going into a world. */
		LAUNCH("ui.launch"),
		/** Something comes forward: the menu, a settings page, a list of choices, another screen. */
		OPEN("ui.open"),
		/** It goes away again: back, cancel, done, close. */
		CLOSE("ui.close"),
		/** One out of several is chosen. */
		SELECT("ui.select"),
		/** A slider moved a notch. */
		SLIDE("ui.slide"),
		/** A section unfolds, or folds away. */
		EXPAND("ui.expand"),
		COLLAPSE("ui.collapse"),
		/** Something is saved, added or applied. */
		CONFIRM("ui.confirm"),
		/** Something is deleted, removed or put back to how it was. */
		REMOVE("ui.remove");

		final SoundEvent event;
		/** When it last started (nanoTime). */
		long playedAt;

		Effect(String name) {
			this.event = SoundEvent.createVariableRangeEvent(GlintClient.id(name));
		}
	}

	/** The launcher's ambient track, for the title screen and the menus around it. */
	public static final SoundEvent TITLE_TRACK = SoundEvent.createVariableRangeEvent(GlintClient.id("music.title"));
	/** The held chord behind Glint's menu. */
	public static final SoundEvent MENU_TRACK = SoundEvent.createVariableRangeEvent(GlintClient.id("music.menu"));

	/** Pointing sounds never start closer together than this, however fast the cursor moves. */
	private static final long HOVER_GAP_NANOS = 90_000_000L;
	/** Nor a slider's notches, however fast it is dragged. */
	private static final long SLIDE_GAP_NANOS = 45_000_000L;
	/** The same sound twice in one moment is only louder, never clearer. */
	private static final long SAME_GAP_NANOS = 120_000_000L;
	private static long hoverFreeAt;
	private static long slideFreeAt;
	/** What the click being handled should sound like, when whatever was clicked knows better than "a click". */
	private static Effect next;

	private UiSounds() {
	}

	private static GlintSettings settings() {
		GlintClient glint = GlintClient.get();
		return glint == null ? null : glint.settings();
	}

	public static boolean on() {
		GlintSettings settings = settings();
		return settings != null && settings.uiSounds.get() && settings.uiVolume.get() > 0f;
	}

	/** Whether the title screen and the menus before a world play Glint's track. */
	public static boolean titleMusic() {
		GlintSettings settings = settings();
		return settings != null && settings.titleMusic.get() && settings.titleVolume.get() > 0f;
	}

	/** Whether the player silenced the title screen's music with its speaker button. */
	public static boolean titleMuted() {
		GlintSettings settings = settings();
		return settings != null && settings.titleMuted.get();
	}

	/** Whether the game's own menu music is kept from playing: Glint's track is in its place, or the music is muted. */
	public static boolean holdsMenuMusic() {
		return titleMusic() || titleMuted();
	}

	/** Whether Glint's menu has its held chord behind it. */
	public static boolean menuAmbient() {
		GlintSettings settings = settings();
		return settings != null && settings.menuAmbient.get() && settings.menuAmbientVolume.get() > 0f;
	}

	public static void play(Effect effect) {
		play(effect, 1f);
	}

	/** Play one of the short sounds, higher or lower than it was made (1 is as made). */
	public static void play(Effect effect, float pitch) {
		if (!on()) {
			return;
		}
		long now = System.nanoTime();
		if (effect.playedAt != 0 && now - effect.playedAt < SAME_GAP_NANOS && effect != Effect.SLIDE && effect != Effect.HOVER) {
			return;
		}
		effect.playedAt = now;
		// Squared, so the low end of the slider is usable; the launcher does the same.
		float volume = settings().uiVolume.get() / 100f;
		Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(net.minecraft.core.Holder.direct(effect.event), pitch, volume * volume));
	}

	/** Said by a control while it handles a click: this click is a switch going on, a tab changing. */
	public static void next(Effect effect) {
		next = effect;
	}

	/** A switch was clicked and is now in this state. */
	public static void toggled(boolean on) {
		next = on ? Effect.TOGGLE_ON : Effect.TOGGLE_OFF;
	}

	/** A section was clicked and is now folded away, or not. */
	public static void folded(boolean folded) {
		next = folded ? Effect.COLLAPSE : Effect.EXPAND;
	}

	/** A button with words on it was clicked: it sounds like what the words say it does. */
	public static void labelled(String key, String label) {
		next = forLabel(key, label);
	}

	/** Something was clicked. Plays what the control asked for, or a plain click. */
	public static void click() {
		Effect effect = next == null ? Effect.CLICK : next;
		next = null;
		if (on()) {
			play(effect);
		} else {
			Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK));
		}
	}

	/** The cursor came onto a control. */
	public static void hover() {
		long now = System.nanoTime();
		if (now < hoverFreeAt) {
			return;
		}
		hoverFreeAt = now + HOVER_GAP_NANOS;
		play(Effect.HOVER);
	}

	/** A slider was dragged to a new value, this far along (0 to 1): a notch, higher the further along. */
	public static void slide(float fraction) {
		long now = System.nanoTime();
		if (now < slideFreeAt) {
			return;
		}
		slideFreeAt = now + SLIDE_GAP_NANOS;
		play(Effect.SLIDE, 0.8f + 0.5f * Math.max(0f, Math.min(1f, fraction)));
	}

	// ------------------------------------------------- what a button's words mean

	private static final Pattern REMOVES = words("delete|remove|reset|clear|discard|uninstall|forget");
	private static final Pattern CLOSES = words("back|cancel|close|done|skip|quit|disconnect|leave|return|exit|no");
	private static final Pattern CONFIRMS = words(
			"save|apply|add|create|recreate|import|export|confirm|finish|start|use|wear|copy|turn|proceed|yes|ok");
	private static final Pattern TURNS = words("next|previous|older|newer|refresh|page");
	private static final Pattern OPENS = words(
			"open|edit|change|browse|settings|options|arrange|move|singleplayer|multiplayer|screenshots|mods|pack|packs"
					+ "|resourcepack|advancements|stats|statistics|lan|direct|background|feedback|bugs|report|links|realms");

	private static Pattern words(String any) {
		return Pattern.compile("\\b(" + any + ")\\b");
	}

	/**
	 * The sound for a button, from its name: the game's own name for it where it has one
	 * (`selectWorld.delete`, so it works in every language), and the words on it.
	 */
	public static Effect forLabel(String key, String label) {
		// selectWorld.delete -> "select world delete"
		String named = key == null ? "" : key.replaceAll("([a-z])([A-Z])", "$1 $2").replaceAll("[._:\\-]", " ");
		String text = (named + " " + (label == null ? "" : label)).toLowerCase(Locale.ROOT);
		if (REMOVES.matcher(text).find()) {
			return Effect.REMOVE;
		}
		if (CLOSES.matcher(text).find()) {
			return Effect.CLOSE;
		}
		if (TURNS.matcher(text).find()) {
			return Effect.TAB;
		}
		if (OPENS.matcher(text).find()) {
			return Effect.OPEN;
		}
		if (CONFIRMS.matcher(text).find()) {
			return Effect.CONFIRM;
		}
		return Effect.CLICK;
	}

	// ------------------------------------------------------------ the two tracks

	/**
	 * One of the two tracks: it goes round for as long as it is wanted, and comes and goes
	 * by fading. An interface sound, so it keeps playing while the game is paused.
	 */
	private static final class Track extends AbstractSoundInstance {
		/** How far faded in, 0 to 1. */
		float fade;

		Track(SoundEvent event) {
			super(event, SoundSource.UI, SoundInstance.createUnseededRandom());
			this.looping = true;
			this.relative = true;
			this.attenuation = SoundInstance.Attenuation.NONE;
			this.volume = 0f;
		}

		float volume() {
			return volume;
		}

		void set(float volume) {
			this.volume = volume;
		}

		@Override
		public boolean canStartSilent() {
			return true;
		}
	}

	private static Track title;
	private static Track menu;
	/** Ticks until a track that would not start is tried again. */
	private static int titleWait;
	private static int menuWait;
	private static boolean menuWasOpen;
	private static boolean wasOutside;

	/** Once a tick: start, fade and stop the two tracks, and say the menu opening and closing. */
	public static void tick(Minecraft minecraft) {
		GlintSettings settings = settings();
		if (settings == null) {
			return;
		}
		SoundManager sounds = minecraft.getSoundManager();
		Screen screen = minecraft.gui.screen();
		boolean menuOpen = screen instanceof MenuScreen;
		if (menuOpen != menuWasOpen) {
			menuWasOpen = menuOpen;
			// Not when the menu only made way for another screen of Glint's, or came back from one.
			play(menuOpen ? Effect.OPEN : Effect.CLOSE);
		}

		boolean outside = minecraft.level == null && minecraft.gui.overlay() == null;
		boolean titleWanted = outside && titleMusic();
		boolean menuWanted = menuOpen && menuAmbient();
		boolean muted = titleMuted();
		boolean held = outside && holdsMenuMusic();
		if (held && !wasOutside) {
			// Whatever of the game's music was still playing: from the world just left, or
			// the game's menu music when it has just been muted.
			minecraft.getMusicManager().stopPlaying();
		}
		wasOutside = held;

		// Behind the menu its own chord, and the title's track waits, silent, where it was.
		float titleVolume = squared(settings.titleVolume.get());
		float menuVolume = squared(settings.menuAmbientVolume.get());
		boolean changed = false;

		if (titleWait > 0) {
			titleWait--;
		}
		if (title != null && !sounds.isActive(title)) {
			title = null;
		}
		if (titleWanted && title == null && titleWait == 0) {
			title = start(sounds, TITLE_TRACK);
			titleWait = title == null ? 20 : 0;
		}
		if (title != null) {
			// Muted, it waits silent where it was, as it does behind the menu.
			float to = titleWanted && !menuWanted && !muted ? 1f : 0f;
			float before = title.volume();
			title.fade = approach(title.fade, to, to > title.fade ? 1f / 40f : 1f / 12f);
			title.set(title.fade * titleVolume);
			changed |= before != title.volume();
			if (!titleWanted && title.fade == 0f) {
				sounds.stop(title);
				title = null;
			}
		}

		if (menuWait > 0) {
			menuWait--;
		}
		if (menu != null && !sounds.isActive(menu)) {
			menu = null;
		}
		if (menuWanted && menu == null && menuWait == 0) {
			menu = start(sounds, MENU_TRACK);
			menuWait = menu == null ? 20 : 0;
		}
		if (menu != null) {
			float to = menuWanted ? 1f : 0f;
			float before = menu.volume();
			menu.fade = approach(menu.fade, to, to > menu.fade ? 1f / 24f : 1f / 10f);
			menu.set(menu.fade * menuVolume);
			changed |= before != menu.volume();
			if (!menuWanted && menu.fade == 0f) {
				sounds.stop(menu);
				menu = null;
			}
		}

		if (changed) {
			// The engine only works a playing sound's loudness out again when asked to.
			sounds.refreshCategoryVolume(SoundSource.UI);
		}
	}

	private static Track start(SoundManager sounds, SoundEvent event) {
		Track track = new Track(event);
		return sounds.play(track) == SoundEngine.PlayResult.NOT_STARTED ? null : track;
	}

	private static float squared(float percent) {
		float v = Math.max(0f, Math.min(100f, percent)) / 100f;
		return v * v;
	}

	private static float approach(float from, float to, float step) {
		return from < to ? Math.min(to, from + step) : Math.max(to, from - step);
	}

	/** For the in-game test: whether the title's track is playing, and how loud Glint has it (0 to 1). */
	public static float titleLevel() {
		return title == null ? -1f : title.volume();
	}

	/** For the in-game test: whether the menu's chord is playing, and how loud Glint has it (0 to 1). */
	public static float menuLevel() {
		return menu == null ? -1f : menu.volume();
	}
}
