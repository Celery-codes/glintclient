package dev.glintclient.features;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.config.ActionSetting;
import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ChoiceSetting;
import dev.glintclient.config.ColorSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.KeySetting;
import dev.glintclient.config.Setting;
import dev.glintclient.feature.Category;
import dev.glintclient.hud.HudPosition;
import dev.glintclient.hud.HudPosition.AnchorX;
import dev.glintclient.hud.HudPosition.AnchorY;
import dev.glintclient.hud.TextHudElement;
import dev.glintclient.ui.Icon;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * How fast the player is moving: across the ground, up and down, or both together, with
 * the fastest so far, a graph of the last few seconds, and the speed of whatever entity
 * is being looked at.
 *
 * <p>Speed is how far the player moved in the last game tick, so it is right however
 * they are moving: on foot, flying, gliding, or carried by a boat, minecart or mount.
 */
public final class VelocityHud extends TextHudElement {
	public enum Unit {
		BLOCKS("Blocks per second", "b/s"),
		KMH("Kilometres per hour", "km/h");

		private final String label;
		final String suffix;

		Unit(String label, String suffix) {
			this.label = label;
			this.suffix = suffix;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	public enum Measure {
		HORIZONTAL("Horizontal"),
		VERTICAL("Vertical"),
		TOTAL("Total");

		private final String label;

		Measure(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	private static final Measure[] MEASURES = Measure.values();
	private static final int PEAK_LINE = 3;
	private static final int TARGET_LINE = 4;
	private static final int LINES = 5;
	private static final int GRAPH_WIDTH = 84;
	private static final int GRAPH_HEIGHT = 22;
	private static final int GRAPH_GAP = 2;
	private static final long NEVER = Long.MIN_VALUE;

	{
		group("Display");
	}

	private final ChoiceSetting<Unit> unit = setting(new ChoiceSetting<>("unit", "Unit", "", Unit.BLOCKS));
	private final BoolSetting showHorizontal = setting(new BoolSetting(
			"show-horizontal", "Horizontal speed", "Across the ground, leaving out rising and falling.", true));
	private final BoolSetting showVertical = setting(new BoolSetting(
			"show-vertical", "Vertical speed", "Up and down: below zero while falling.", false));
	private final BoolSetting showTotal = setting(new BoolSetting(
			"show-total", "Total speed", "Both together, the real speed through the air.", false));
	private final BoolSetting labels = setting(new BoolSetting("labels", "Show labels", "A word in front of each speed saying which it is.", true));
	private final FloatSetting decimals = setting(new FloatSetting("decimals", "Decimal places", "", 1f, 0f, 2f, 1f, ""));
	private final FloatSetting smoothing = setting(new FloatSetting(
			"smoothing", "Smoothing", "How long the number takes to follow a change, so it doesn't jitter. 0 shows every tick as it is.",
			0.3f, 0f, 2f, 0.05f, " s"));

	{
		group("Peak and graph");
	}

	private final ChoiceSetting<Measure> follow = setting(new ChoiceSetting<>(
			"follow", "Peak and graph follow", "Which speed the peak and the graph are of.", Measure.HORIZONTAL));
	private final BoolSetting showPeak = setting(new BoolSetting("show-peak", "Peak speed", "The fastest since it was last reset.", false));
	private final ActionSetting resetPeak = setting(new ActionSetting("reset-peak", "Peak", "", index -> resetPeak(), "Reset peak"));
	private final KeySetting resetKey = setting(new KeySetting("reset-key", "Reset peak key", "Starts the peak again from the speed now.", KeySetting.NONE));
	private final BoolSetting showGraph = setting(new BoolSetting("show-graph", "Speed graph", "A small graph of the last few seconds under the numbers.", false));
	private final FloatSetting graphSeconds = setting(new FloatSetting("graph-seconds", "Graph length", "", 5f, 2f, 30f, 1f, " s"));
	private final ColorSetting graphColor = setting(new ColorSetting("graph-color", "Graph color", "", 0xFF4ADE80));

	{
		group("Target speed");
	}

	private final BoolSetting showTarget = setting(new BoolSetting(
			"show-target", "Speed of what you look at",
			"A player, mob, boat, minecart or other entity under the crosshair: its total speed, worked out from how it moves on your screen.", false));
	private final FloatSetting targetDistance = setting(new FloatSetting("target-distance", "Target distance", "How far away an entity can be looked at.", 64f, 8f, 128f, 4f, " blocks"));

	private final Speed.Track[] tracks = {new Speed.Track(), new Speed.Track(), new Speed.Track()};
	private final Speed.Track targetTrack = new Speed.Track();
	private final long[] lastStep = new long[LINES];
	private final String[] text = new String[LINES];
	private final int[] columns = new int[GRAPH_WIDTH];
	private Entity target;
	private String targetName = "";
	private boolean stale = true;
	private KeyMapping mapping;

	public VelocityHud() {
		super("velocity", "Velocity", "Shows how fast you are moving.", Category.HUD, false,
				new HudPosition(AnchorX.LEFT, AnchorY.TOP, 4, 44, 1f), LINES);
		java.util.Arrays.fill(lastStep, NEVER);
		java.util.Arrays.fill(text, "");
	}

	@Override
	public Icon icon() {
		return Icon.SPEED;
	}

	// ------------------------------------------------------------- the key

	public KeySetting resetKey() {
		return resetKey;
	}

	/** Tie the key setting to the game's key binding, which is also listed in Controls. */
	public void bind(KeyMapping reset) {
		this.mapping = reset;
		pull();
	}

	/** Take the binding's current key, in case it was changed in Controls. */
	public void pull() {
		if (mapping != null) {
			resetKey.adoptMain(mapping.saveString());
		}
	}

	/** Start the peak again from the speed now. */
	public void resetPeak() {
		for (Speed.Track track : tracks) {
			track.resetPeak();
		}
		stale = true;
	}

	@Override
	protected void settingChanged(Setting<?> setting) {
		stale = true;
		if (setting != resetKey || mapping == null || mapping.saveString().equals(resetKey.main())) {
			return;
		}
		try {
			mapping.setKey(InputConstants.getKey(resetKey.main()));
		} catch (RuntimeException e) {
			// Not a key name the game knows: leave the binding as it was.
			pull();
			return;
		}
		KeyMapping.resetMapping();
		Minecraft.getInstance().options.save();
	}

	// ------------------------------------------------------------ each tick

	@Override
	public void tick(Minecraft minecraft) {
		LocalPlayer player = minecraft.player;
		if (player == null || minecraft.level == null) {
			for (Speed.Track track : tracks) {
				track.clear();
			}
			dropTarget();
			return;
		}
		if (minecraft.isPaused()) {
			return;
		}
		double smooth = smoothing.get();
		int remembered = showGraph.get() ? Math.round(graphSeconds.get()) * Speed.TICKS_PER_SECOND : 0;
		double dx = player.getX() - player.xo;
		double dy = player.getY() - player.yo;
		double dz = player.getZ() - player.zo;
		for (Speed.Track track : tracks) {
			track.remember(remembered);
		}
		tracks[Measure.HORIZONTAL.ordinal()].add(Speed.perSecond(Speed.horizontal(dx, dz)), smooth);
		tracks[Measure.VERTICAL.ordinal()].add(Speed.perSecond(dy), smooth);
		tracks[Measure.TOTAL.ordinal()].add(Speed.perSecond(Speed.total(dx, dy, dz)), smooth);
		if (remembered > 0) {
			graph(tracks[follow.get().ordinal()]);
		}

		if (!showTarget.get()) {
			dropTarget();
			return;
		}
		Entity seen = lookedAt(minecraft, player, targetDistance.get());
		if (seen != target) {
			dropTarget();
			target = seen;
			targetName = seen == null ? "" : seen.getName().getString();
		}
		if (seen != null) {
			targetTrack.add(Speed.perSecond(Speed.total(seen.getX() - seen.xo, seen.getY() - seen.yo, seen.getZ() - seen.zo)), smooth);
		}
	}

	private void dropTarget() {
		if (target != null || targetTrack.samples() > 0 || !targetName.isEmpty()) {
			target = null;
			targetName = "";
			targetTrack.clear();
			stale = true;
		}
	}

	/** The entity under the crosshair within a distance, unless a block is in the way. */
	private static Entity lookedAt(Minecraft minecraft, LocalPlayer player, double distance) {
		Vec3 from = player.getEyePosition();
		Vec3 view = player.getViewVector(1f);
		Vec3 to = from.add(view.x * distance, view.y * distance, view.z * distance);
		HitResult block = player.pick(distance, 1f, false);
		if (block.getType() != HitResult.Type.MISS) {
			to = block.getLocation();
		}
		AABB search = player.getBoundingBox().expandTowards(to.subtract(from)).inflate(1.0);
		Entity vehicle = player.getVehicle();
		Entity root = player.getRootVehicle();
		EntityHitResult hit = ProjectileUtil.getEntityHitResult(player, from, to, search,
				entity -> !entity.isSpectator() && entity.isPickable() && entity != vehicle && entity != root,
				from.distanceToSqr(to));
		return hit == null ? null : hit.getEntity();
	}

	/** Work out the graph's columns from a track's history: each column the fastest of the ticks it covers. */
	private void graph(Speed.Track track) {
		int samples = track.samples();
		float highest = Math.max(1f, track.highest());
		int span = Math.round(graphSeconds.get()) * Speed.TICKS_PER_SECOND;
		for (int column = 0; column < GRAPH_WIDTH; column++) {
			// The newest tick is at the right edge; the left is empty until the history fills.
			int first = samples - span + column * span / GRAPH_WIDTH;
			int last = samples - span + (column + 1) * span / GRAPH_WIDTH;
			float value = 0;
			for (int i = Math.max(0, first); i < Math.max(first + 1, last) && i < samples; i++) {
				if (i >= 0) {
					value = Math.max(value, track.sample(i));
				}
			}
			columns[column] = Math.round(value / highest * GRAPH_HEIGHT);
		}
	}

	// ------------------------------------------------------------- drawing

	@Override
	protected void update(Minecraft minecraft) {
		Unit shownUnit = unit.get();
		int places = Math.round(decimals.get());
		boolean labeled = labels.get();
		int line = 0;
		for (Measure measure : MEASURES) {
			boolean shown = switch (measure) {
				case HORIZONTAL -> showHorizontal.get();
				case VERTICAL -> showVertical.get();
				case TOTAL -> showTotal.get();
			};
			if (shown) {
				setLine(line++, line(measure.ordinal(), labeled ? measure.label : "", tracks[measure.ordinal()].value(), shownUnit, places));
			}
		}
		if (showPeak.get()) {
			setLine(line++, line(PEAK_LINE, "Peak", tracks[follow.get().ordinal()].peak(), shownUnit, places));
		}
		if (showTarget.get() && target != null) {
			setLine(line++, line(TARGET_LINE, targetName, targetTrack.value(), shownUnit, places));
		}
		setLineCount(line);
		stale = false;
	}

	/** A line's text, built again only when what it says changes. */
	private String line(int slot, String label, double blocksPerSecond, Unit shownUnit, int places) {
		double value = shownUnit == Unit.KMH ? Speed.kilometresPerHour(blocksPerSecond) : blocksPerSecond;
		long step = Speed.step(value, places);
		if (stale || step != lastStep[slot]) {
			lastStep[slot] = step;
			String number = Speed.number(step, places) + " " + shownUnit.suffix;
			text[slot] = label.isEmpty() ? number : label + " " + number;
		}
		return text[slot];
	}

	private boolean graphShown() {
		return showGraph.get();
	}

	@Override
	public int width() {
		return graphShown() ? Math.max(super.width(), GRAPH_WIDTH + PADDING * 2) : super.width();
	}

	@Override
	public int height() {
		return graphShown() ? super.height() + GRAPH_GAP + GRAPH_HEIGHT : super.height();
	}

	@Override
	protected void draw(GuiGraphicsExtractor graphics, Font font) {
		super.draw(graphics, font);
		if (!graphShown()) {
			return;
		}
		int bottom = height() - PADDING;
		int color = graphColor.get();
		// A faint floor line, so an empty graph still shows where it is.
		graphics.fill(PADDING, bottom - 1, PADDING + GRAPH_WIDTH, bottom, color & 0x00FFFFFF | 0x40000000);
		for (int column = 0; column < GRAPH_WIDTH; column++) {
			int tall = columns[column];
			if (tall > 0) {
				graphics.fill(PADDING + column, bottom - tall, PADDING + column + 1, bottom, color);
			}
		}
	}

	// --------------------------------------------------------------- tests

	/** What is shown, a line each, for the in-game test. */
	public String shown() {
		StringBuilder out = new StringBuilder();
		Unit shownUnit = unit.get();
		int places = Math.round(decimals.get());
		for (Measure measure : MEASURES) {
			boolean shown = switch (measure) {
				case HORIZONTAL -> showHorizontal.get();
				case VERTICAL -> showVertical.get();
				case TOTAL -> showTotal.get();
			};
			if (shown) {
				out.append(line(measure.ordinal(), labels.get() ? measure.label : "", tracks[measure.ordinal()].value(), shownUnit, places)).append('\n');
			}
		}
		if (showPeak.get()) {
			out.append(line(PEAK_LINE, "Peak", tracks[follow.get().ordinal()].peak(), shownUnit, places)).append('\n');
		}
		if (showTarget.get() && target != null) {
			out.append(line(TARGET_LINE, targetName, targetTrack.value(), shownUnit, places)).append('\n');
		}
		return out.toString().trim();
	}

	/** One of the speeds as followed, in blocks a second, for the in-game test. */
	public double speed(Measure measure) {
		return tracks[measure.ordinal()].value();
	}

	public double peak() {
		return tracks[follow.get().ordinal()].peak();
	}

	/** How many columns of the graph have something in them. */
	public int graphColumns() {
		int filled = 0;
		for (int column : columns) {
			if (column > 0) {
				filled++;
			}
		}
		return filled;
	}
}
