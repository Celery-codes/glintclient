package dev.glintclient.features;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ColorSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.KeySetting;
import dev.glintclient.config.Setting;
import dev.glintclient.feature.Category;
import dev.glintclient.feature.Feature;
import dev.glintclient.ui.Icon;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.debug.DebugScreenEntries;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Entity hitboxes in Glint's style, in place of the game's: a color, line width and
 * optional fill per kind of entity, another color for the one being aimed at, and a
 * distance limit.
 *
 * <p>Whether hitboxes are showing is the game's own switch, the one F3+B flips; Glint's
 * key flips the same one. With this feature on, the game's drawing is skipped
 * ({@code EntityHitboxDebugRendererMixin}) and Glint draws instead.
 *
 * <p>Every box in view is written into arrays that are kept between frames, then drawn
 * as two pieces of geometry: all the lines, and all the fills. Nothing is allocated per
 * entity, and nothing at all once the arrays have grown to fit.
 */
public final class Hitboxes extends Feature {
	/** The kinds of entity that can be styled apart, in the order they are tested. */
	public enum Kind {
		PLAYERS("players", "Players", 0xFFFFFFFF),
		MOBS("mobs", "Hostile mobs", 0xFFF87171),
		ANIMALS("animals", "Animals and other mobs", 0xFF4ADE80),
		ITEMS("items", "Dropped items", 0xFFFBBF24),
		PROJECTILES("projectiles", "Projectiles", 0xFF22D3EE),
		DECOR("decor", "Item frames and armor stands", 0xFF9C9CAA),
		OTHER("other", "Everything else", 0xFFFFFFFF);

		final String id;
		final String label;
		final int color;

		Kind(String id, String label, int color) {
			this.id = id;
			this.label = label;
			this.color = color;
		}
	}

	private static final Kind[] KINDS = Kind.values();
	private static final int EYE_COLOR = 0xFFFF0000;
	private static final int LOOK_COLOR = 0xFF3B82F6;
	private static final float LOOK_LENGTH = 2f;
	private static final float EYE_HALF_HEIGHT = 0.01f;
	/** The 12 edges of a box, as pairs of corners; a corner's bits pick min or max on x, y and z. */
	private static final int[] EDGES = {0, 1, 2, 3, 4, 5, 6, 7, 0, 2, 1, 3, 4, 6, 5, 7, 0, 4, 1, 5, 2, 6, 3, 7};
	/** The 6 faces of a box, four corners each. */
	private static final int[] FACES = {0, 1, 3, 2, 4, 6, 7, 5, 0, 4, 5, 1, 2, 3, 7, 6, 0, 2, 6, 4, 1, 5, 7, 3};

	private static Hitboxes instance;

	private final BoolSetting[] show = new BoolSetting[KINDS.length];
	private final ColorSetting[] color = new ColorSetting[KINDS.length];
	private final FloatSetting[] width = new FloatSetting[KINDS.length];
	private final BoolSetting[] fill = new BoolSetting[KINDS.length];
	public final KeySetting key;
	private final FloatSetting distance;
	private final BoolSetting eyeLine;
	private final BoolSetting lookLine;
	private final BoolSetting markTarget;
	private final ColorSetting targetColor;
	private final FloatSetting fillOpacity;

	// The settings as plain values, for the frame.
	private final boolean[] shown = new boolean[KINDS.length];
	private final int[] lineColors = new int[KINDS.length];
	private final float[] lineWidths = new float[KINDS.length];
	private final boolean[] filled = new boolean[KINDS.length];
	private double maxDistanceSq;
	private boolean eyes;
	private boolean looks;
	private boolean target;
	private int targetArgb;
	private float fillAlpha;

	// This frame's geometry, relative to the camera. Grown when needed and kept.
	private float[] linePoints = new float[6 * 256];
	private int[] lineColor = new int[256];
	private float[] lineWidth = new float[256];
	private int lines;
	private float[] quadPoints = new float[12 * 96];
	private int[] quadColor = new int[96];
	private int quads;
	private int boxes;
	private final float[] corners = new float[24];
	private final SubmitNodeCollector.CustomGeometryRenderer lineRenderer = this::renderLines;
	private final SubmitNodeCollector.CustomGeometryRenderer quadRenderer = this::renderQuads;

	private KeyMapping mapping;

	public Hitboxes() {
		super("hitboxes", "Hitboxes", "Entity hitboxes in your colors. Shown with F3+B or the key below.", Category.PVP, false);
		key = setting(new KeySetting("key", "Toggle key", "Shows and hides hitboxes, like F3+B.", KeySetting.NONE));
		distance = setting(new FloatSetting("distance", "Max distance", "Entities further away than this get no hitbox.", 64f, 8f, 128f, 4f, " blocks"));
		group("Extras");
		markTarget = setting(new BoolSetting("mark-target", "Highlight what you aim at", "", true));
		targetColor = setting(new ColorSetting("target-color", "Aimed-at color", "", 0xFFF2C14E, true));
		eyeLine = setting(new BoolSetting("eye-line", "Eye height line", "A red line around the box at eye height.", false));
		lookLine = setting(new BoolSetting("look-line", "Look direction line", "A blue line showing where it is looking.", false));
		fillOpacity = setting(new FloatSetting("fill-opacity", "Fill opacity", "For the kinds below that have Fill on.", 20f, 5f, 60f, 5f, "%"));
		for (Kind kind : KINDS) {
			int i = kind.ordinal();
			group(kind.label);
			show[i] = setting(new BoolSetting(kind.id + "-show", "Show", "", true));
			color[i] = setting(new ColorSetting(kind.id + "-color", "Line color", "", kind.color, true));
			width[i] = setting(new FloatSetting(kind.id + "-width", "Line width", "", 2f, 1f, 6f, 0.5f, "px"));
			fill[i] = setting(new BoolSetting(kind.id + "-fill", "Fill", "Tint the inside of the box.", false));
		}
		instance = this;
		readSettings();
	}

	/** The feature, for the hooks. Null before the mod is initialized. */
	public static Hitboxes get() {
		return instance;
	}

	@Override
	public Icon icon() {
		return Icon.HITBOX;
	}

	// ------------------------------------------------------------- the key

	/** Tie the key setting to the game's key binding, which is also listed in Controls. */
	public void bind(KeyMapping toggle) {
		this.mapping = toggle;
		pull();
	}

	/** Take the binding's current key, in case it was changed in Controls. */
	public void pull() {
		if (mapping != null) {
			key.adoptMain(mapping.saveString());
		}
	}

	/** Show or hide hitboxes: the game's own switch, as F3+B flips it. */
	public void toggleShown(Minecraft minecraft) {
		minecraft.debugEntries.toggleStatus(DebugScreenEntries.ENTITY_HITBOXES);
	}

	public boolean showing(Minecraft minecraft) {
		return minecraft.debugEntries.isCurrentlyEnabled(DebugScreenEntries.ENTITY_HITBOXES);
	}

	@Override
	protected void settingChanged(Setting<?> setting) {
		readSettings();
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

	private void readSettings() {
		for (int i = 0; i < KINDS.length; i++) {
			shown[i] = show[i].get();
			lineColors[i] = color[i].get();
			lineWidths[i] = width[i].get();
			filled[i] = fill[i].get();
		}
		maxDistanceSq = (double) distance.get() * distance.get();
		eyes = eyeLine.get();
		looks = lookLine.get();
		target = markTarget.get();
		targetArgb = targetColor.get();
		fillAlpha = fillOpacity.get() / 100f;
	}

	// ----------------------------------------------------------- the frame

	/** Which kind of entity this is. */
	public static Kind kindOf(Entity entity) {
		if (entity instanceof Player) {
			return Kind.PLAYERS;
		}
		if (entity instanceof ArmorStand || entity instanceof ItemFrame) {
			return Kind.DECOR;
		}
		if (entity instanceof Enemy) {
			return Kind.MOBS;
		}
		if (entity instanceof LivingEntity) {
			return Kind.ANIMALS;
		}
		if (entity instanceof ItemEntity) {
			return Kind.ITEMS;
		}
		if (entity instanceof Projectile) {
			return Kind.PROJECTILES;
		}
		return Kind.OTHER;
	}

	/** Whether Glint is drawing hitboxes, so the game shouldn't. */
	public boolean replacesVanilla() {
		return isEnabled();
	}

	/**
	 * Gather the boxes for this frame. Called once the game has taken its own snapshot of
	 * the level for drawing, which is the last moment the entities may be read.
	 */
	public void extract(LevelExtractionContext context) {
		lines = 0;
		quads = 0;
		boxes = 0;
		Minecraft minecraft = Minecraft.getInstance();
		if (!isEnabled() || !showing(minecraft)) {
			return;
		}
		Vec3 camera = context.camera().position();
		float partial = context.deltaTracker().getGameTimeDeltaPartialTick(false);
		Frustum frustum = context.levelState().cameraRenderState.cullFrustum;
		Entity self = minecraft.options.getCameraType().isFirstPerson() ? minecraft.getCameraEntity() : null;
		Entity aimedAt = target ? minecraft.crosshairPickEntity : null;
		for (Entity entity : context.level().entitiesForRendering()) {
			if (entity == self || entity.isInvisible()) {
				continue;
			}
			int kind = kindOf(entity).ordinal();
			if (!shown[kind] || entity.distanceToSqr(camera.x, camera.y, camera.z) > maxDistanceSq) {
				continue;
			}
			AABB box = entity.getBoundingBox();
			if (frustum != null && !frustum.isVisible(box)) {
				continue;
			}
			// Where the entity is drawn this frame, between its last two ticks.
			double moveX = Mth.lerp(partial, entity.xo, entity.getX()) - entity.getX() - camera.x;
			double moveY = Mth.lerp(partial, entity.yo, entity.getY()) - entity.getY() - camera.y;
			double moveZ = Mth.lerp(partial, entity.zo, entity.getZ()) - entity.getZ() - camera.z;
			float x0 = (float) (box.minX + moveX);
			float y0 = (float) (box.minY + moveY);
			float z0 = (float) (box.minZ + moveZ);
			float x1 = (float) (box.maxX + moveX);
			float y1 = (float) (box.maxY + moveY);
			float z1 = (float) (box.maxZ + moveZ);
			// A box the camera is inside would only smear lines across the screen.
			if (x0 < 0.1f && x1 > -0.1f && y0 < 0.1f && y1 > -0.1f && z0 < 0.1f && z1 > -0.1f) {
				continue;
			}
			int argb = entity == aimedAt ? targetArgb : lineColors[kind];
			box(x0, y0, z0, x1, y1, z1, argb, lineWidths[kind]);
			if (filled[kind]) {
				fill(argb & 0x00FFFFFF | Math.round((argb >>> 24) * fillAlpha) << 24);
			}
			boxes++;
			if (entity instanceof LivingEntity) {
				float eye = y0 + entity.getEyeHeight();
				if (eyes) {
					box(x0, eye - EYE_HALF_HEIGHT, z0, x1, eye + EYE_HALF_HEIGHT, z1, EYE_COLOR, lineWidths[kind]);
				}
				if (looks) {
					float pitch = entity.getViewXRot(partial) * Mth.DEG_TO_RAD;
					float yaw = entity.getViewYRot(partial) * Mth.DEG_TO_RAD;
					float flat = Mth.cos(pitch) * LOOK_LENGTH;
					float midX = (x0 + x1) / 2f;
					float midZ = (z0 + z1) / 2f;
					line(midX, eye, midZ, midX - Mth.sin(yaw) * flat, eye - Mth.sin(pitch) * LOOK_LENGTH, midZ + Mth.cos(yaw) * flat,
							LOOK_COLOR, lineWidths[kind]);
				}
			}
		}
	}

	private void box(float x0, float y0, float z0, float x1, float y1, float z1, int argb, float lineWidth) {
		for (int corner = 0; corner < 8; corner++) {
			corners[corner * 3] = (corner & 1) == 0 ? x0 : x1;
			corners[corner * 3 + 1] = (corner & 2) == 0 ? y0 : y1;
			corners[corner * 3 + 2] = (corner & 4) == 0 ? z0 : z1;
		}
		for (int edge = 0; edge < EDGES.length; edge += 2) {
			int a = EDGES[edge] * 3;
			int b = EDGES[edge + 1] * 3;
			line(corners[a], corners[a + 1], corners[a + 2], corners[b], corners[b + 1], corners[b + 2], argb, lineWidth);
		}
	}

	/** Fill the box whose corners were last set by {@link #box}. */
	private void fill(int argb) {
		if (argb >>> 24 == 0) {
			return;
		}
		for (int face = 0; face < FACES.length; face += 4) {
			if (quads == quadColor.length) {
				quadPoints = java.util.Arrays.copyOf(quadPoints, quadPoints.length * 2);
				quadColor = java.util.Arrays.copyOf(quadColor, quadColor.length * 2);
			}
			for (int i = 0; i < 4; i++) {
				System.arraycopy(corners, FACES[face + i] * 3, quadPoints, quads * 12 + i * 3, 3);
			}
			quadColor[quads++] = argb;
		}
	}

	private void line(float ax, float ay, float az, float bx, float by, float bz, int argb, float lineWidth) {
		if (lines == lineColor.length) {
			linePoints = java.util.Arrays.copyOf(linePoints, linePoints.length * 2);
			lineColor = java.util.Arrays.copyOf(lineColor, lineColor.length * 2);
			this.lineWidth = java.util.Arrays.copyOf(this.lineWidth, this.lineWidth.length * 2);
		}
		int at = lines * 6;
		linePoints[at] = ax;
		linePoints[at + 1] = ay;
		linePoints[at + 2] = az;
		linePoints[at + 3] = bx;
		linePoints[at + 4] = by;
		linePoints[at + 5] = bz;
		lineColor[lines] = argb;
		this.lineWidth[lines++] = lineWidth;
	}

	/** Hand this frame's boxes to the game to draw, as one piece of geometry for lines and one for fills. */
	public void submit(LevelRenderContext context) {
		if (lines == 0) {
			return;
		}
		PoseStack pose = context.poseStack();
		if (quads > 0) {
			context.submitNodeCollector().submitCustomGeometry(pose, RenderTypes.debugQuads(), quadRenderer);
		}
		context.submitNodeCollector().submitCustomGeometry(pose, RenderTypes.linesTranslucent(), lineRenderer);
	}

	private void renderLines(PoseStack.Pose pose, VertexConsumer buffer) {
		for (int i = 0; i < lines; i++) {
			int at = i * 6;
			float ax = linePoints[at];
			float ay = linePoints[at + 1];
			float az = linePoints[at + 2];
			float bx = linePoints[at + 3];
			float by = linePoints[at + 4];
			float bz = linePoints[at + 5];
			float dx = bx - ax;
			float dy = by - ay;
			float dz = bz - az;
			float length = Mth.sqrt(dx * dx + dy * dy + dz * dz);
			if (length < 1.0e-6f) {
				continue;
			}
			dx /= length;
			dy /= length;
			dz /= length;
			buffer.addVertex(pose, ax, ay, az).setNormal(pose, dx, dy, dz).setColor(lineColor[i]).setLineWidth(lineWidth[i]);
			buffer.addVertex(pose, bx, by, bz).setNormal(pose, dx, dy, dz).setColor(lineColor[i]).setLineWidth(lineWidth[i]);
		}
	}

	private void renderQuads(PoseStack.Pose pose, VertexConsumer buffer) {
		for (int i = 0; i < quads; i++) {
			int at = i * 12;
			for (int corner = 0; corner < 4; corner++) {
				buffer.addVertex(pose, quadPoints[at + corner * 3], quadPoints[at + corner * 3 + 1], quadPoints[at + corner * 3 + 2])
						.setColor(quadColor[i]);
			}
		}
	}

	/** How many entities had a hitbox drawn last frame, for tests. */
	public int boxesDrawn() {
		return boxes;
	}
}
