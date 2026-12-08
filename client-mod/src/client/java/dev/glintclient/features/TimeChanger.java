package dev.glintclient.features;

import dev.glintclient.config.ActionSetting;
import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ChoiceSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.Setting;
import dev.glintclient.feature.Category;
import dev.glintclient.feature.Feature;
import dev.glintclient.ui.Icon;

import java.util.TimeZone;

/**
 * The time of day as you see it: a fixed time, your real local time, or the server's
 * time running faster or slower.
 *
 * <p>The game keeps a clock per dimension, set by the server. Glint leaves those alone
 * and changes only the answer the client gets when it reads one
 * ({@code ClientClockInstanceMixin}), which is what the sky, the light and the sun and
 * moon are drawn from. Nothing is sent to the server, and the day count (and so the
 * moon's phase) stays the server's.
 */
public final class TimeChanger extends Feature {
	public static final int DAY = 24000;
	/** Sunrise, noon, sunset and midnight, as the game counts the day. */
	private static final int[] PRESETS = {23000, 6000, 12000, 18000};
	/** Closer than this to where it should be, the time is simply set: too small a step to see. */
	private static final double SNAP = 40;
	/** How quickly a change of time is caught up with; most of the way in about a second. */
	private static final double CATCH_UP = 3.0;

	public enum Mode {
		FIXED("Fixed time"),
		REAL("Your local time"),
		SERVER("Server time");

		private final String label;

		Mode(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	private static TimeChanger instance;

	private final ChoiceSetting<Mode> mode;
	private final FloatSetting fixed;
	private final FloatSetting speed;
	private final BoolSetting smooth;

	private Mode plainMode = Mode.FIXED;
	private double plainFixed;
	private double plainSpeed = 1;
	private boolean plainSmooth = true;

	/** The time of day being shown, 0 to 24000. */
	private double display;
	private boolean started;
	/** Server time running at another speed: where it has got to, and whether it is running. */
	private double flow;
	private boolean flowing;
	private long lastNanos;
	private final TimeZone zone = TimeZone.getDefault();

	public TimeChanger() {
		super("time", "Time", "See the world at any time of day. Only you see it; the server's time is untouched.", Category.VISUAL, false);
		mode = setting(new ChoiceSetting<>("mode", "Show", "", Mode.FIXED));
		group("Fixed time");
		fixed = setting(new FloatSetting("fixed", "Time of day", "0 is sunrise, 6000 noon, 12000 sunset, 18000 midnight.",
				6000f, 0f, 23750f, 250f, ""));
		setting(new ActionSetting("presets", "Presets", "", this::preset, "Sunrise", "Noon", "Sunset", "Midnight"));
		group("Server time");
		speed = setting(new FloatSetting("speed", "Speed", "How fast the day passes when showing server time. 1x follows the server exactly.",
				1f, 0f, 10f, 0.25f, "x"));
		group("Changes");
		smooth = setting(new BoolSetting("smooth", "Smooth transitions", "The sky glides to a new time instead of jumping.", true));
		instance = this;
		readSettings();
	}

	/** The feature, for the hook. Null before the mod is initialized. */
	public static TimeChanger get() {
		return instance;
	}

	@Override
	public Icon icon() {
		return Icon.TIME;
	}

	private void preset(int index) {
		fixed.set((float) PRESETS[index]);
		mode.set(Mode.FIXED);
	}

	@Override
	protected void settingChanged(Setting<?> setting) {
		readSettings();
		if (setting == speed || setting == mode) {
			// Another speed carries on from the time now showing.
			flowing = false;
		}
	}

	private void readSettings() {
		plainMode = mode.get();
		plainFixed = fixed.get();
		plainSpeed = speed.get();
		plainSmooth = smooth.get();
	}

	/** The time of day (0 to 24000) for a moment of the real day, given in milliseconds since local midnight. */
	public static double realWorld(long millisOfDay) {
		// The game's day starts at 6 in the morning.
		return Math.floorMod(Math.round(millisOfDay / 86_400_000.0 * DAY) - 6000, DAY);
	}

	/**
	 * Move the shown time toward where it should be, the short way round the day.
	 * Without smoothing, or once close, it is simply there.
	 */
	public static double approach(double shown, double goal, double seconds, boolean smooth) {
		double difference = ((goal - shown) % DAY + DAY * 1.5) % DAY - DAY / 2.0;
		if (!smooth || Math.abs(difference) < SNAP) {
			return ((goal % DAY) + DAY) % DAY;
		}
		double next = shown + difference * (1 - Math.exp(-CATCH_UP * seconds));
		return ((next % DAY) + DAY) % DAY;
	}

	/** What a clock should say, given what the server says ({@code real}, in ticks since the world began). */
	public long shown(long real) {
		if (!isEnabled()) {
			started = false;
			flowing = false;
			return real;
		}
		long now = System.nanoTime();
		double seconds = Math.min((now - lastNanos) / 1.0e9, 0.25);
		// Read many times a frame: only move on when time has passed.
		if (!started || seconds >= 0.001) {
			lastNanos = now;
			double serverDay = Math.floorMod(real, (long) DAY);
			double goal;
			switch (plainMode) {
				case FIXED -> goal = plainFixed;
				case REAL -> {
					long millis = System.currentTimeMillis();
					goal = realWorld(Math.floorMod(millis + zone.getOffset(millis), 86_400_000L));
				}
				default -> {
					if (plainSpeed == 1) {
						flowing = false;
						goal = serverDay;
					} else {
						if (!flowing) {
							flowing = true;
							flow = started ? display : serverDay;
						}
						flow = (flow + seconds * 20 * plainSpeed) % DAY;
						goal = flow;
					}
				}
			}
			// Switched on: glide from the server's time rather than from wherever it was last left.
			if (!started) {
				started = true;
				display = serverDay;
			}
			display = approach(display, goal, seconds, plainSmooth);
		}
		return Math.floorDiv(real, (long) DAY) * DAY + (long) display;
	}

	/** The time of day being shown, for tests. */
	public double display() {
		return display;
	}
}
