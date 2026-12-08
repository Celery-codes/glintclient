package dev.glintclient.features;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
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
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Style;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * A countdown above primed TNT, going from one color to another as the fuse runs down,
 * with an optional list on the HUD, a warning sound that speeds up, and an outline of
 * how far the blast reaches.
 *
 * <p>The TNT in the world is found once a tick. Each frame only places the labels of
 * the ones in view; a label's text is kept for each value it can show, so a frame makes
 * no strings.
 */
public final class TntTimer extends HudElement {
	public enum Source {
		TICKS("Game ticks"),
		CLOCK("System clock");

		private final String label;

		Source(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	public enum Outline {
		RING("Ring"),
		SPHERE("Sphere");

		private final String label;

		Outline(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	/** One primed TNT being followed. */
	private static final class Tracked {
		PrimedTnt entity;
		/** The longest fuse it has been seen with: what its color is measured against. */
		int fullFuse;
		int lastFuse;
		/** For the system clock: the fuse it had, and when. */
		int clockFuse;
		long clockNanos;
		boolean seen;
		// This frame.
		float x;
		float y;
		float z;
		double ticksLeft;
		double distanceSq;
		boolean inView;
	}

	/** A text a label or a list line can show, made once. */
	private record Label(String text, FormattedCharSequence sequence, int width) {
	}

	private static final int PADDING = 3;
	private static final int ROW_GAP = 1;
	private static final int BACKDROP = 0x90000000;
	private static final int MAX_LABELS = 128;
	private static final int MAX_OUTLINES = 16;
	private static final int SEGMENTS = 64;
	private static final float TNT_HEIGHT = 0.98f;
	private static final long NANOS_PER_TICK = 50_000_000L;

	private static TntTimer instance;

	{
		group("Countdown");
	}

	private final BoolSetting showLabel = setting(new BoolSetting("show-label", "Countdown above TNT", "", true));
	private final FloatSetting size = setting(new FloatSetting("size", "Text size", "", 1.5f, 0.5f, 4f, 0.25f, "x"));
	private final ColorSetting fullColor = setting(new ColorSetting("full-color", "Color at the start", "", 0xFF55FF55));
	private final ColorSetting emptyColor = setting(new ColorSetting("empty-color", "Color at the end", "The text goes from one to the other as the fuse runs down.", 0xFFFF5555));
	private final BoolSetting background = setting(new BoolSetting("background", "Background", "A plate behind the text.", true));
	private final ColorSetting backgroundColor = setting(new ColorSetting("background-color", "Background color", "", 0x66000000, true));
	private final BoolSetting shadow = setting(new BoolSetting("text-shadow", "Text shadow", "", false));
	private final BoolSetting throughBlocks = setting(new BoolSetting("through-blocks", "Show through blocks", "", false));
	private final FloatSetting distance = setting(new FloatSetting("distance", "Max distance", "TNT further away than this gets no countdown.", 48f, 8f, 128f, 4f, " blocks"));

	{
		group("Time");
	}

	private final ChoiceSetting<Source> source = setting(new ChoiceSetting<>(
			"source", "Timer runs on",
			"Game ticks match the server, and stall when it lags. The system clock counts down smoothly from when the TNT appeared, and can reach zero early if the server is behind.",
			Source.TICKS));
	private final ChoiceSetting<Speed.FuseUnit> unit = setting(new ChoiceSetting<>("unit", "Unit", "", Speed.FuseUnit.SECONDS));
	private final FloatSetting decimals = setting(new FloatSetting("decimals", "Decimal places", "", 1f, 0f, 3f, 1f, ""));
	private final BoolSetting suffix = setting(new BoolSetting("suffix", "Show the unit", "s, ms or t after the number.", false));

	{
		group("HUD list");
	}

	private final BoolSetting showList = setting(new BoolSetting("show-list", "List nearby TNT on the HUD", "Soonest first. Move it in the HUD editor.", false));
	private final FloatSetting listSize = setting(new FloatSetting("list-size", "Most to list", "", 5f, 1f, 10f, 1f, ""));
	private final BoolSetting listDistance = setting(new BoolSetting("list-distance", "Show how far away", "", true));

	{
		group("Warning sound");
	}

	private final BoolSetting sound = setting(new BoolSetting("sound", "Warning sound", "A tick that speeds up as the nearest fuse runs out.", false));
	private final FloatSetting soundSeconds = setting(new FloatSetting("sound-seconds", "Start with this much left", "", 4f, 1f, 10f, 0.5f, " s"));
	private final FloatSetting soundDistance = setting(new FloatSetting("sound-distance", "For TNT within", "", 16f, 4f, 64f, 2f, " blocks"));
	private final FloatSetting soundVolume = setting(new FloatSetting("sound-volume", "Volume", "", 100f, 10f, 100f, 10f, "%"));

	{
		group("Blast radius");
	}

	private final BoolSetting showRadius = setting(new BoolSetting("show-radius", "Blast radius outline", "", false));
	private final ChoiceSetting<Outline> outline = setting(new ChoiceSetting<>("outline", "Shape", "A ring level with the TNT, or three rings as a sphere.", Outline.RING));
	private final FloatSetting radius = setting(new FloatSetting(
			"radius", "Radius", "8 blocks is as far as ordinary TNT can hurt. The server doesn't say how strong a TNT is, so one with another strength needs this changed.",
			8f, 1f, 16f, 0.5f, " blocks"));
	private final ColorSetting radiusColor = setting(new ColorSetting("radius-color", "Outline color", "", 0xC0FF5555, true));

	private final Int2ObjectOpenHashMap<Tracked> byId = new Int2ObjectOpenHashMap<>();
	private final List<Tracked> tracked = new ArrayList<>();
	/** Nearest to exploding first; rebuilt each tick. */
	private final List<Tracked> soonest = new ArrayList<>();
	private final Long2ObjectOpenHashMap<Label> labels = new Long2ObjectOpenHashMap<>();
	private final SubmitNodeCollector.CustomGeometryRenderer outlineRenderer = this::renderOutlines;
	private final float[] ringSin = new float[SEGMENTS + 1];
	private final float[] ringCos = new float[SEGMENTS + 1];
	private final Quaternionf orientation = new Quaternionf();
	private boolean frameReady;
	private int labelsDrawn;
	private int outlinesDrawn;
	private int beepIn;
	private int beeps;

	// The list as drawn.
	private final Label[] listLabel = new Label[10];
	private final String[] listFar = new String[10];
	private final int[] listFarStep = new int[10];
	private final int[] listFarWidth = new int[10];
	private final int[] listColor = new int[10];
	private int listRows;
	private int width;
	private int height;

	public TntTimer() {
		super("tnt-timer", "TNT timer", "A countdown above primed TNT.", Category.PVP, false,
				new HudPosition(AnchorX.RIGHT, AnchorY.MIDDLE, 4, 0, 1f));
		for (int i = 0; i <= SEGMENTS; i++) {
			float angle = Mth.TWO_PI * i / SEGMENTS;
			ringSin[i] = Mth.sin(angle);
			ringCos[i] = Mth.cos(angle);
		}
		java.util.Arrays.fill(listFarStep, Integer.MIN_VALUE);
		instance = this;
	}

	public static TntTimer get() {
		return instance;
	}

	@Override
	public Icon icon() {
		return Icon.TNT;
	}

	@Override
	protected void settingChanged(Setting<?> setting) {
		// The texts depend on the unit, the decimals and the suffix.
		labels.clear();
	}

	// ------------------------------------------------------------ each tick

	@Override
	public void tick(Minecraft minecraft) {
		if (minecraft.level == null || minecraft.player == null) {
			clear();
			return;
		}
		for (int i = 0; i < tracked.size(); i++) {
			tracked.get(i).seen = false;
		}
		long now = System.nanoTime();
		for (Entity entity : minecraft.level.entitiesForRendering()) {
			if (!(entity instanceof PrimedTnt tnt)) {
				continue;
			}
			int fuse = tnt.getFuse();
			Tracked entry = byId.get(tnt.getId());
			if (entry == null || entry.entity != tnt) {
				entry = new Tracked();
				entry.entity = tnt;
				entry.fullFuse = Math.max(1, fuse);
				entry.clockFuse = fuse;
				entry.clockNanos = now;
				byId.put(tnt.getId(), entry);
				tracked.add(entry);
			} else if (fuse > entry.lastFuse) {
				// The fuse was set again: the clock starts over from it.
				entry.fullFuse = Math.max(entry.fullFuse, fuse);
				entry.clockFuse = fuse;
				entry.clockNanos = now;
			}
			entry.lastFuse = fuse;
			entry.seen = true;
		}
		for (Iterator<Tracked> it = tracked.iterator(); it.hasNext(); ) {
			Tracked entry = it.next();
			if (!entry.seen || entry.entity.isRemoved()) {
				byId.remove(entry.entity.getId());
				it.remove();
			}
		}
		Vec3 eye = minecraft.player.getEyePosition();
		soonest.clear();
		for (int i = 0; i < tracked.size(); i++) {
			Tracked entry = tracked.get(i);
			entry.distanceSq = entry.entity.distanceToSqr(eye);
			entry.ticksLeft = ticksLeft(entry, 0f, now);
			soonest.add(entry);
		}
		soonest.sort((a, b) -> Double.compare(a.ticksLeft, b.ticksLeft));
		warn(minecraft);
	}

	private void clear() {
		tracked.clear();
		soonest.clear();
		byId.clear();
		frameReady = false;
		beepIn = 0;
	}

	/** How many ticks a TNT has left, part-way through a tick. */
	private double ticksLeft(Tracked entry, float partial, long now) {
		if (source.get() == Source.CLOCK) {
			return Math.max(0, entry.clockFuse - (double) (now - entry.clockNanos) / NANOS_PER_TICK);
		}
		return Math.max(0, entry.lastFuse - partial);
	}

	/** The warning sound: a tick for the nearest fuse to running out that is close enough, faster as it does. */
	private void warn(Minecraft minecraft) {
		if (!sound.get()) {
			beepIn = 0;
			return;
		}
		double within = (double) soundDistance.get() * soundDistance.get();
		double startAt = soundSeconds.get() * Speed.TICKS_PER_SECOND;
		Tracked due = null;
		for (int i = 0; i < soonest.size(); i++) {
			Tracked entry = soonest.get(i);
			if (entry.distanceSq <= within) {
				due = entry;
				break;
			}
		}
		if (due == null || due.ticksLeft > startAt || minecraft.isPaused()) {
			beepIn = 0;
			return;
		}
		if (--beepIn > 0) {
			return;
		}
		float share = (float) (due.ticksLeft / startAt);
		beepIn = Speed.beepGap(share);
		beeps++;
		// Higher as it gets closer.
		minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_HAT.value(), 1f + (1f - share), soundVolume.get() / 100f));
	}

	// ------------------------------------------------------------ the frame

	/** Place this frame's countdowns. Called once the game has taken its own snapshot of the level. */
	public void extract(LevelExtractionContext context) {
		frameReady = false;
		labelsDrawn = 0;
		outlinesDrawn = 0;
		if (!isEnabled() || tracked.isEmpty() || !(showLabel.get() || showRadius.get())) {
			return;
		}
		Vec3 camera = context.camera().position();
		float partial = context.deltaTracker().getGameTimeDeltaPartialTick(false);
		Frustum frustum = context.levelState().cameraRenderState.cullFrustum;
		orientation.set(context.levelState().cameraRenderState.orientation);
		double maxSq = (double) distance.get() * distance.get();
		long now = System.nanoTime();
		for (int i = 0; i < tracked.size(); i++) {
			Tracked entry = tracked.get(i);
			PrimedTnt tnt = entry.entity;
			double x = Mth.lerp(partial, tnt.xo, tnt.getX());
			double y = Mth.lerp(partial, tnt.yo, tnt.getY());
			double z = Mth.lerp(partial, tnt.zo, tnt.getZ());
			entry.x = (float) (x - camera.x);
			entry.y = (float) (y - camera.y);
			entry.z = (float) (z - camera.z);
			double far = (double) entry.x * entry.x + (double) entry.y * entry.y + (double) entry.z * entry.z;
			entry.inView = far <= maxSq && (frustum == null || frustum.isVisible(tnt.getBoundingBox().inflate(0.5)));
			entry.ticksLeft = ticksLeft(entry, partial, now);
		}
		frameReady = true;
	}

	/** Hand this frame's countdowns and outlines to the game to draw. */
	public void submit(LevelRenderContext context) {
		if (!frameReady) {
			return;
		}
		PoseStack pose = context.poseStack();
		SubmitNodeCollector collector = context.submitNodeCollector();
		if (showLabel.get()) {
			Font font = Minecraft.getInstance().font;
			float scale = 0.025f * size.get();
			int plate = background.get() ? backgroundColor.get() : 0;
			Font.DisplayMode mode = throughBlocks.get() ? Font.DisplayMode.SEE_THROUGH : Font.DisplayMode.NORMAL;
			boolean dropShadow = shadow.get();
			for (int i = 0; i < tracked.size() && labelsDrawn < MAX_LABELS; i++) {
				Tracked entry = tracked.get(i);
				if (!entry.inView) {
					continue;
				}
				Label label = label(font, entry.ticksLeft);
				pose.pushPose();
				pose.translate(entry.x, entry.y + TNT_HEIGHT + 0.3f + 0.12f * size.get(), entry.z);
				pose.rotate(orientation);
				pose.scale(scale, -scale, scale);
				collector.submitText(pose, -label.width / 2f, -font.lineHeight / 2f, label.sequence, dropShadow, mode,
						LightCoordsUtil.FULL_BRIGHT, color(entry), plate, 0);
				pose.popPose();
				labelsDrawn++;
			}
		}
		if (showRadius.get()) {
			for (int i = 0; i < tracked.size(); i++) {
				if (tracked.get(i).inView) {
					outlinesDrawn = Math.min(MAX_OUTLINES, outlinesDrawn + 1);
				}
			}
			if (outlinesDrawn > 0) {
				collector.submitCustomGeometry(pose, RenderTypes.linesTranslucent(), outlineRenderer);
			}
		}
	}

	private int color(Tracked entry) {
		return Speed.fuseColor(fullColor.get(), emptyColor.get(), (float) (entry.ticksLeft / entry.fullFuse));
	}

	/** The text for a fuse, made the first time that value is shown. */
	private Label label(Font font, double ticksLeft) {
		int places = Math.round(decimals.get());
		long step = Speed.fuseStep(ticksLeft, unit.get(), places);
		Label label = labels.get(step);
		if (label == null) {
			if (labels.size() > 8192) {
				labels.clear();
			}
			String text = Speed.fuseText(step, unit.get(), places, suffix.get());
			label = new Label(text, FormattedCharSequence.forward(text, Style.EMPTY), font.width(text));
			labels.put(step, label);
		}
		return label;
	}

	private void renderOutlines(PoseStack.Pose pose, VertexConsumer buffer) {
		int argb = radiusColor.get();
		float reach = radius.get();
		boolean sphere = outline.get() == Outline.SPHERE;
		int drawn = 0;
		for (int i = 0; i < tracked.size() && drawn < MAX_OUTLINES; i++) {
			Tracked entry = tracked.get(i);
			if (!entry.inView) {
				continue;
			}
			drawn++;
			float cx = entry.x;
			float cy = entry.y + TNT_HEIGHT / 2f;
			float cz = entry.z;
			for (int s = 0; s < SEGMENTS; s++) {
				float a0 = ringCos[s] * reach;
				float b0 = ringSin[s] * reach;
				float a1 = ringCos[s + 1] * reach;
				float b1 = ringSin[s + 1] * reach;
				line(pose, buffer, cx + a0, cy, cz + b0, cx + a1, cy, cz + b1, argb);
				if (sphere) {
					line(pose, buffer, cx + a0, cy + b0, cz, cx + a1, cy + b1, cz, argb);
					line(pose, buffer, cx, cy + a0, cz + b0, cx, cy + a1, cz + b1, argb);
				}
			}
		}
	}

	private static void line(PoseStack.Pose pose, VertexConsumer buffer, float ax, float ay, float az, float bx, float by, float bz, int argb) {
		float dx = bx - ax;
		float dy = by - ay;
		float dz = bz - az;
		float length = Mth.sqrt(dx * dx + dy * dy + dz * dz);
		if (length < 1.0e-6f) {
			return;
		}
		dx /= length;
		dy /= length;
		dz /= length;
		buffer.addVertex(pose, ax, ay, az).setNormal(pose, dx, dy, dz).setColor(argb).setLineWidth(2f);
		buffer.addVertex(pose, bx, by, bz).setNormal(pose, dx, dy, dz).setColor(argb).setLineWidth(2f);
	}

	// ------------------------------------------------------------ the list

	@Override
	protected void update(Minecraft minecraft) {
		listRows = 0;
		width = 0;
		height = 0;
		if (!showList.get()) {
			return;
		}
		Font font = minecraft.font;
		boolean editing = minecraft.player == null || dev.glintclient.hud.HudManager.showingOff(minecraft);
		int most = Math.round(listSize.get());
		boolean far = listDistance.get();
		double maxSq = (double) distance.get() * distance.get();
		long now = System.nanoTime();
		float partial = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(false);
		for (int i = 0; i < soonest.size() && listRows < most; i++) {
			Tracked entry = soonest.get(i);
			if (entry.distanceSq > maxSq || entry.entity.isRemoved()) {
				continue;
			}
			double left = ticksLeft(entry, partial, now);
			row(font, left, (float) (left / entry.fullFuse), far ? (int) Math.round(Math.sqrt(entry.distanceSq)) : -1);
		}
		if (listRows == 0 && editing) {
			// Something to move in the HUD editor.
			row(font, 52, 0.65f, far ? 6 : -1);
			row(font, 71, 0.9f, far ? 14 : -1);
		}
		if (listRows > 0) {
			height = listRows * font.lineHeight + (listRows - 1) * ROW_GAP + PADDING * 2 - 1;
			width += PADDING * 2;
		}
	}

	private void row(Font font, double ticksLeft, float share, int blocks) {
		int row = listRows++;
		listLabel[row] = label(font, ticksLeft);
		listColor[row] = Speed.fuseColor(fullColor.get(), emptyColor.get(), share);
		if (blocks != listFarStep[row]) {
			listFarStep[row] = blocks;
			listFar[row] = blocks < 0 ? "" : blocks + "m";
			listFarWidth[row] = font.width(listFar[row]);
		}
		int rowWidth = font.width("TNT ") + listLabel[row].width + (blocks < 0 ? 0 : 6 + listFarWidth[row]);
		width = Math.max(width, rowWidth);
	}

	@Override
	public int width() {
		return width;
	}

	@Override
	public int height() {
		return height;
	}

	@Override
	protected void draw(GuiGraphicsExtractor graphics, Font font) {
		if (listRows == 0) {
			return;
		}
		graphics.fill(0, 0, width, height, BACKDROP);
		boolean dropShadow = shadow.get();
		int nameWidth = font.width("TNT ");
		int y = PADDING;
		for (int row = 0; row < listRows; row++) {
			graphics.text(font, "TNT", PADDING, y, 0xFFFFFFFF, dropShadow);
			graphics.text(font, listLabel[row].text, PADDING + nameWidth, y, listColor[row], dropShadow);
			if (!listFar[row].isEmpty()) {
				graphics.text(font, listFar[row], width - PADDING - listFarWidth[row], y, 0xFFB8B8B8, dropShadow);
			}
			y += font.lineHeight + ROW_GAP;
		}
	}

	// --------------------------------------------------------------- tests

	/** How many countdowns were drawn in the world last frame. */
	public int labelsDrawn() {
		return labelsDrawn;
	}

	public int outlinesDrawn() {
		return outlinesDrawn;
	}

	/** How many primed TNT are being followed. */
	public int following() {
		return tracked.size();
	}

	/** The text of the soonest TNT's countdown as of the last tick, or null with none. */
	public String soonestText() {
		if (soonest.isEmpty()) {
			return null;
		}
		int places = Math.round(decimals.get());
		return Speed.fuseText(Speed.fuseStep(soonest.get(0).ticksLeft, unit.get(), places), unit.get(), places, suffix.get());
	}

	/** The soonest TNT's color now. */
	public int soonestColor() {
		return soonest.isEmpty() ? 0 : color(soonest.get(0));
	}

	public int listRows() {
		return listRows;
	}

	/** How many warning ticks have been played. */
	public int beeps() {
		return beeps;
	}
}
