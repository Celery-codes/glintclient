package dev.glintclient.features;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ChoiceSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.KeySetting;
import dev.glintclient.config.Setting;
import dev.glintclient.feature.Category;
import dev.glintclient.feature.Feature;
import dev.glintclient.ui.Icon;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/**
 * Zoom: a key narrows the field of view, held or toggled. While zoomed the scroll wheel
 * zooms further in and out, the change glides, and the mouse slows down to match. The
 * hand's own field of view is the game's fixed one, so the hand does not grow.
 *
 * <p>The default glide moves the way the Zoomify mod's does with its default settings
 * (worked out from how that mod behaves; none of its code is here): see {@link #zoomify}.
 */
public final class Zoom extends Feature {
	public enum Mode {
		HOLD("Hold"),
		TOGGLE("Toggle");

		private final String label;

		Mode(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	public enum Easing {
		ZOOMIFY("Zoomify"),
		INSTANT("Instant"),
		LINEAR("Linear"),
		EASE_OUT("Ease out"),
		EASE_IN_OUT("Ease in and out");

		private final String label;

		Easing(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	/** How much one notch of the wheel changes the zoom, unless set otherwise. */
	public static final double SCROLL_STEP = 1.5;
	/** The Zoomify glide: a second to zoom in, half a second to zoom out. */
	public static final double ZOOMIFY_IN = 1.0;
	public static final double ZOOMIFY_OUT = 0.5;
	/** The Zoomify glide: the share of the way to the wheel's zoom covered each second (0.37 of it every twentieth of one). */
	public static final double ZOOMIFY_SCROLL = 0.37 / 0.05;
	private static final double LOG2 = Math.log(2.0);

	private static Zoom instance;

	private final KeySetting key = setting(new KeySetting("key", "Zoom key", "", "key.keyboard.c"));
	private final ChoiceSetting<Mode> mode = setting(new ChoiceSetting<>("mode", "Key", "Hold it down, or press once to zoom and again to stop.", Mode.HOLD));
	private final FloatSetting level = setting(new FloatSetting("level", "Zoom level", "", 4f, 1.5f, 20f, 0.5f, "x"));

	{
		group("Scroll wheel");
	}

	private final BoolSetting scroll = setting(new BoolSetting(
			"scroll", "Scroll to zoom", "While zoomed the wheel zooms in and out instead of changing the hotbar slot.", true));
	private final FloatSetting scrollStep = setting(new FloatSetting(
			"scroll-step", "Each notch", "How much one notch of the wheel multiplies the zoom by.", (float) SCROLL_STEP, 1.05f, 2f, 0.05f, "x"));
	private final FloatSetting minLevel = setting(new FloatSetting("min-level", "Furthest out", "", 1f, 1f, 10f, 0.5f, "x"));
	private final FloatSetting maxLevel = setting(new FloatSetting("max-level", "Furthest in", "", 50f, 2f, 250f, 1f, "x"));
	private final BoolSetting keepLevel = setting(new BoolSetting(
			"keep-level", "Remember the scrolled level", "Otherwise every zoom starts at the zoom level above.", false));

	{
		group("Transition");
	}

	private final ChoiceSetting<Easing> easing = setting(new ChoiceSetting<>(
			"easing", "Animation", "Zoomify: fast at first and settling over a second, half a second back out, the wheel's steps smoothed. The others take the duration below.", Easing.ZOOMIFY));
	private final FloatSetting duration = setting(new FloatSetting("duration", "Duration", "Not used by the Zoomify animation.", 0.15f, 0.05f, 1f, 0.05f, " s"));

	{
		group("While zoomed");
	}

	private final BoolSetting slowMouse = setting(new BoolSetting(
			"slow-mouse", "Lower mouse sensitivity", "By as much as the view is zoomed.", true));
	private final BoolSetting cinematic = setting(new BoolSetting("cinematic", "Cinematic camera", "The game's smooth camera.", false));
	private final BoolSetting hideHand = setting(new BoolSetting("hide-hand", "Hide hand", "", false));
	private final BoolSetting spyglass = setting(new BoolSetting("spyglass", "Spyglass overlay", "In first person.", false));
	private final BoolSetting noBobbing = setting(new BoolSetting("no-bobbing", "No view bobbing", "", true));

	private KeyMapping mapping;
	/** Toggle mode: whether the key has left the zoom on. */
	private boolean toggled;
	private boolean active;
	/** How far the wheel has the zoom now. */
	private double wanted = 4;
	// The glide: from one zoom to another, and how far along it is (0 to 1).
	private double from = 1;
	private double to = 1;
	private double progress = 1;
	/** The zoom shown this frame; 1 is none. */
	private double current = 1;
	// The Zoomify glide: how far in (0 to 1), which way it was last going, how far the wheel's
	// zoom has been followed (as a logarithm), and, coming back out from a scrolled zoom,
	// the share of the view that the way out is measured from.
	private double inward;
	private boolean rising;
	private double followed;
	private boolean justLeft;
	private boolean returning;
	private double leftShare = 1;
	private long lastFrame;

	public Zoom() {
		super("zoom", "Zoom", "Zoom in with a key, and further with the scroll wheel.", Category.QOL, false);
		instance = this;
	}

	public static Zoom get() {
		return instance;
	}

	@Override
	public Icon icon() {
		return Icon.ZOOM;
	}

	public KeySetting key() {
		return key;
	}

	/** Tie the key setting to the game's key binding, which is also listed in Controls. */
	public void bind(KeyMapping zoom) {
		this.mapping = zoom;
	}

	/** Take the binding's current key, in case it was changed in Controls. */
	public void pull() {
		if (mapping != null) {
			key.adoptMain(mapping.saveString());
		}
	}

	@Override
	protected void settingChanged(Setting<?> setting) {
		if (setting == mode) {
			toggled = false;
		}
		if (setting == easing) {
			// Start the other kind of glide from where things stand.
			inward = active ? 1 : 0;
			rising = active;
			followed = 0;
			returning = false;
			justLeft = false;
			from = current;
			to = current;
			progress = 1;
		}
		if (setting != key || mapping == null || mapping.saveString().equals(key.main())) {
			return;
		}
		try {
			mapping.setKey(InputConstants.getKey(key.main()));
		} catch (RuntimeException e) {
			// Not a key name the game knows: leave the binding as it was.
			pull();
			return;
		}
		KeyMapping.resetMapping();
		Minecraft.getInstance().options.save();
	}

	// ------------------------------------------------------------------ the sums

	/** How far along a glide looks at a moment from 0 to 1. */
	public static double ease(Easing easing, double t) {
		double x = Math.clamp(t, 0.0, 1.0);
		return switch (easing) {
			case ZOOMIFY -> expOut(x);
			case INSTANT -> 1.0;
			case LINEAR -> x;
			case EASE_OUT -> 1.0 - (1.0 - x) * (1.0 - x) * (1.0 - x);
			case EASE_IN_OUT -> x < 0.5 ? 4.0 * x * x * x : 1.0 - Math.pow(-2.0 * x + 2.0, 3) / 2.0;
		};
	}

	/**
	 * The zoom part-way between two. Worked out on the ratio rather than the difference,
	 * so going from 1x to 4x passes 2x half-way and looks even.
	 */
	public static double between(double from, double to, double eased) {
		return from * Math.pow(to / from, eased);
	}

	/** The zoom after the wheel turns: a step per notch, kept between the two limits whichever way round they are set. */
	public static double scrolled(double zoom, double notches, double step, double limitA, double limitB) {
		double low = Math.min(limitA, limitB);
		double high = Math.max(limitA, limitB);
		return Math.clamp(zoom * Math.pow(step, notches), low, high);
	}

	/** Exponential ease out: most of the way in the first tenth, then settling. 0 at 0 and 1 at 1. */
	public static double expOut(double t) {
		double x = Math.clamp(t, 0.0, 1.0);
		return 1024.0 / 1023.0 * (1.0 - Math.pow(2.0, -10.0 * x));
	}

	/** The moment {@link #expOut} has this value. */
	public static double expOutInverse(double value) {
		double v = Math.clamp(value, 0.0, 1.0);
		return Math.clamp(-Math.log(1.0 - 1023.0 * v / 1024.0) / (10.0 * LOG2), 0.0, 1.0);
	}

	/** Exponential ease in, the mirror image: hardly moving, then all at once. 0 at 0 and 1 at 1. */
	public static double expIn(double t) {
		double x = Math.clamp(t, 0.0, 1.0);
		return (Math.pow(2.0, 10.0 * x) - 1.0) / 1023.0;
	}

	/** The moment {@link #expIn} has this value. */
	public static double expInInverse(double value) {
		double v = Math.clamp(value, 0.0, 1.0);
		return Math.clamp(Math.log(1023.0 * v + 1.0) / (10.0 * LOG2), 0.0, 1.0);
	}

	// ----------------------------------------------------------------- the state

	/** The key was pressed (asked once a tick). In toggle mode that switches the zoom. */
	public void pressed() {
		if (mode.get() == Mode.TOGGLE) {
			toggled = !toggled;
		}
	}

	private boolean wants(Minecraft minecraft) {
		if (!isEnabled() || minecraft.player == null) {
			toggled = false;
			return false;
		}
		if (mode.get() == Mode.TOGGLE) {
			return toggled;
		}
		return mapping != null && minecraft.gui.screen() == null && key.held(mapping);
	}

	/**
	 * Advance the zoom by a frame and return how much the field of view is divided by.
	 * Called once a frame, where the game works out the field of view.
	 */
	public float frame(Minecraft minecraft) {
		long now = System.nanoTime();
		double seconds = lastFrame == 0 ? 0 : Math.min(0.25, (now - lastFrame) / 1e9);
		lastFrame = now;
		return (float) advance(wants(minecraft), seconds);
	}

	/** {@link #frame} with the question of whether to zoom and the time already answered, for testing. */
	public double advance(boolean zoom, double seconds) {
		if (zoom && !active) {
			if (!keepLevel.get()) {
				wanted = level.get();
			}
			returning = false;
		}
		if (!zoom && active) {
			justLeft = true;
		}
		if (zoom) {
			wanted = scrolled(wanted, 0, scrollStep.get(), minLevel.get(), maxLevel.get());
		}
		active = zoom;
		if (easing.get() == Easing.ZOOMIFY) {
			current = zoomify(zoom, seconds);
			return current;
		}
		double target = zoom ? wanted : 1.0;
		if (target != to) {
			from = current;
			to = target;
			progress = 0;
		}
		if (progress < 1) {
			progress = easing.get() == Easing.INSTANT ? 1 : Math.min(1, progress + seconds / duration.get());
			current = progress >= 1 ? to : between(from, to, ease(easing.get(), progress));
		}
		return current;
	}

	/**
	 * The Zoomify glide, a frame further on. Three things make it what it is:
	 *
	 * <p>The key's part runs on a clock from 0 to 1, a second going in and half a second
	 * coming out, and it is the field of view that follows the curve, not the
	 * magnification: at 4x the view narrows from the whole to a quarter along an
	 * exponential ease out, so nearly all of the zoom happens in the first fifth of a
	 * second and the rest is a long settle. Coming out runs the mirror curve backwards,
	 * which is the same shape again: a fast start and a soft landing. Turning round
	 * part-way moves the clock to where the other curve has the same value, so nothing
	 * jumps.
	 *
	 * <p>The wheel's part is separate: its zoom is followed a fixed share of the
	 * remaining way each moment, so a notch starts quickly and eases in, and several
	 * notches run together.
	 *
	 * <p>Letting go drops the wheel's part at once and the way out starts from the zoom
	 * the view had at that moment.
	 */
	private double zoomify(boolean zoom, double seconds) {
		if (zoom != rising && inward > 0 && inward < 1) {
			inward = zoom ? expOutInverse(expIn(inward)) : expInInverse(expOut(inward));
		}
		rising = zoom;
		if (justLeft) {
			justLeft = false;
			// Let go with the wheel's zoom in play: the way out is measured so that it starts from the zoom shown now.
			double now = expIn(inward);
			if (!zoom && followed != 0 && now > 0) {
				returning = true;
				leftShare = 1.0 + (1.0 / Math.max(1.0, current) - 1.0) / now;
			}
		}
		inward = Math.clamp(inward + (zoom ? seconds / ZOOMIFY_IN : -seconds / ZOOMIFY_OUT), 0.0, 1.0);
		double eased = zoom ? expOut(inward) : expIn(inward);
		double base = level.get();
		// The share of the normal field of view that is left: 1 is all of it.
		double narrowest = returning ? leftShare : 1.0 / base;
		double share = 1.0 + (narrowest - 1.0) * eased;
		if (returning) {
			followed = 0;
		} else {
			double target = zoom ? Math.log(wanted / base) : 0.0;
			followed += (target - followed) * Math.min(1.0, ZOOMIFY_SCROLL * seconds);
		}
		if (inward == 0) {
			returning = false;
		}
		return Math.clamp(Math.exp(followed) / share, 1.0, 500.0);
	}

	/** Whether the zoom is on (or still gliding in), as opposed to off or gliding back out. */
	public boolean zooming() {
		return active;
	}

	/** The zoom shown right now; 1 is none. */
	public double current() {
		return current;
	}

	/** The zoom the wheel has asked for. */
	public double wanted() {
		return wanted;
	}

	/** The wheel turned while zoomed. Returns true if the zoom took it, so the hotbar doesn't. */
	public boolean scroll(double notches) {
		if (!active || !scroll.get() || notches == 0) {
			return false;
		}
		// A notch a step; a fast flick that arrives as one event still counts its notches.
		double steps = Math.abs(notches) < 1 ? Math.signum(notches) : Math.rint(notches);
		wanted = scrolled(wanted, steps, scrollStep.get(), minLevel.get(), maxLevel.get());
		return true;
	}

	/** What mouse movement is multiplied by: less the further in, so the view turns as far on screen as before. */
	public double mouseScale() {
		return slowMouse.get() && current > 1 ? 1.0 / current : 1.0;
	}

	public boolean cinematic() {
		return active && cinematic.get();
	}

	public boolean hidesHand() {
		return active && hideHand.get();
	}

	public boolean spyglass() {
		return active && spyglass.get();
	}

	public boolean stopsBobbing() {
		return active && noBobbing.get();
	}
}
