package dev.glintclient.features;

import com.mojang.blaze3d.platform.NativeImage;
import dev.glintclient.GlintClient;
import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ColorSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.GridCode;
import dev.glintclient.config.GridSetting;
import dev.glintclient.config.GridSetting.Preset;
import dev.glintclient.config.Setting;
import dev.glintclient.feature.Category;
import dev.glintclient.feature.Feature;
import dev.glintclient.ui.Icon;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import org.joml.Matrix3x2fStack;

/**
 * A crosshair the player draws themself on a 15 by 15 grid, in place of the game's.
 *
 * <p>Each drawing (the usual one, and the one shown while aiming at something) is
 * baked into its own small texture when it changes, and drawn with a single textured quad where the game would have drawn its sprite ({@code HudMixin}).
 * The attack indicator under it stays the game's own. Nothing is allocated per frame.
 */
public final class Crosshair extends Feature {
	public static final int SIZE = 15;
	/** The texture has a one-pixel margin around the drawing, for the outline. */
	private static final int TEXTURE_SIZE = SIZE + 2;
	private static final Identifier TEXTURE = GlintClient.id("crosshair");
	private static final Identifier TARGET_TEXTURE = GlintClient.id("crosshair_target");
	/** The preset the on-target drawing starts as: the X. */
	private static final int TARGET_PRESET = 7;

	public static final Preset[] PRESETS = {
			new Preset("Cross", GridCode.fromArt(
					"...............",
					"...............",
					"...............",
					".......#.......",
					".......#.......",
					".......#.......",
					"...............",
					"...###...###...",
					"...............",
					".......#.......",
					".......#.......",
					".......#.......",
					"...............",
					"...............",
					"...............")),
			new Preset("Plus", GridCode.fromArt(
					"...............",
					"...............",
					"...............",
					".......#.......",
					".......#.......",
					".......#.......",
					".......#.......",
					"...#########...",
					".......#.......",
					".......#.......",
					".......#.......",
					".......#.......",
					"...............",
					"...............",
					"...............")),
			new Preset("Dot", GridCode.fromArt(
					"...............",
					"...............",
					"...............",
					"...............",
					"...............",
					"...............",
					"......###......",
					"......###......",
					"......###......",
					"...............",
					"...............",
					"...............",
					"...............",
					"...............",
					"...............")),
			new Preset("Small dot", GridCode.fromArt(
					"...............",
					"...............",
					"...............",
					"...............",
					"...............",
					"...............",
					"...............",
					".......#.......",
					"...............",
					"...............",
					"...............",
					"...............",
					"...............",
					"...............",
					"...............")),
			new Preset("Circle", GridCode.fromArt(
					"...............",
					"...............",
					"...............",
					".....#####.....",
					"....#.....#....",
					"...#.......#...",
					"...#.......#...",
					"...#...#...#...",
					"...#.......#...",
					"...#.......#...",
					"....#.....#....",
					".....#####.....",
					"...............",
					"...............",
					"...............")),
			new Preset("T", GridCode.fromArt(
					"...............",
					"...............",
					"...............",
					"...............",
					"...............",
					"...............",
					"...............",
					"...###.#.###...",
					"...............",
					".......#.......",
					".......#.......",
					".......#.......",
					"...............",
					"...............",
					"...............")),
			new Preset("Cross and dot", GridCode.fromArt(
					"...............",
					"...............",
					".......#.......",
					".......#.......",
					".......#.......",
					"...............",
					"...............",
					"..###..#..###..",
					"...............",
					"...............",
					".......#.......",
					".......#.......",
					".......#.......",
					"...............",
					"...............")),
			new Preset("X", GridCode.fromArt(
					"...............",
					"...............",
					"...............",
					"...#.......#...",
					"....#.....#....",
					".....#...#.....",
					"...............",
					"...............",
					"...............",
					".....#...#.....",
					"....#.....#....",
					"...#.......#...",
					"...............",
					"...............",
					"...............")),
			new Preset("Square", GridCode.fromArt(
					"...............",
					"...............",
					"...............",
					"...............",
					"....#######....",
					"....#.....#....",
					"....#.....#....",
					"....#..#..#....",
					"....#.....#....",
					"....#.....#....",
					"....#######....",
					"...............",
					"...............",
					"...............",
					"...............")),
			new Preset("Brackets", GridCode.fromArt(
					"...............",
					"...............",
					"...............",
					"...###...###...",
					"...#.......#...",
					"...#.......#...",
					"...............",
					".......#.......",
					"...............",
					"...#.......#...",
					"...#.......#...",
					"...###...###...",
					"...............",
					"...............",
					"...............")),
			new Preset("Arrow", GridCode.fromArt(
					"...............",
					"...............",
					"...............",
					"...............",
					"...............",
					"...............",
					"...............",
					".......#.......",
					"......#.#......",
					".....#...#.....",
					"....#.....#....",
					"...............",
					"...............",
					"...............",
					"...............")),
			new Preset("Wide", GridCode.fromArt(
					"...............",
					"...............",
					"...............",
					"...............",
					"...............",
					".......#.......",
					".......#.......",
					".####.....####.",
					".......#.......",
					".......#.......",
					"...............",
					"...............",
					"...............",
					"...............",
					"...............")),
	};

	private static Crosshair instance;

	public final GridSetting shape = setting(new GridSetting("shape", "Shape",
			"Click or drag to draw, right-click to erase.", SIZE, PRESETS[0].code(), PRESETS));

	private final ColorSetting color;
	private final FloatSetting scale;
	private final BoolSetting outline;
	private final BoolSetting blend;
	private final BoolSetting dynamic;
	private final BoolSetting reshape;
	public final GridSetting targetShape;
	private final ColorSetting entityColor;
	private final ColorSetting playerColor;
	private final BoolSetting hideThirdPerson;
	private final BoolSetting hideInGui;
	private final BoolSetting showSpyglass;
	private final BoolSetting showBow;

	// The settings as plain values, for drawing.
	private int plainColor;
	private float plainScale;
	private boolean invert;
	private boolean dynamicOn;
	private boolean reshapeOn;
	private int plainEntityColor;
	private int plainPlayerColor;
	private boolean thirdPersonHidden;
	private boolean guiHidden;
	private boolean spyglassShown;
	private boolean bowShown;

	private DynamicTexture texture;
	private DynamicTexture targetTexture;
	private boolean textureStale = true;
	private int drawn;

	public Crosshair() {
		super("crosshair", "Crosshair", "Draw your own crosshair, or pick a ready-made one.", Category.PVP, false);
		group("Look");
		color = setting(new ColorSetting("color", "Color", "", 0xFFFFFFFF, true));
		scale = setting(new FloatSetting("scale", "Scale", "", 1f, 0.5f, 4f, 0.25f, "x"));
		outline = setting(new BoolSetting("outline", "Outline", "A dark edge around the crosshair.", false));
		blend = setting(new BoolSetting("blend", "Invert against the background",
				"Like the game's crosshair: always the opposite of what is behind it. Colors are not used.", false));
		group("On a target");
		dynamic = setting(new BoolSetting("dynamic", "Change color on a target",
				"Use another color while you are aiming at something in reach.", false));
		entityColor = setting(new ColorSetting("entity-color", "Aiming at a mob or other entity", "", 0xFFF87171, true));
		playerColor = setting(new ColorSetting("player-color", "Aiming at a player", "", 0xFF4ADE80, true));
		reshape = setting(new BoolSetting("reshape", "Change shape on a target",
				"Show the drawing below while you are aiming at a player, mob or other entity in reach.", false));
		targetShape = setting(new GridSetting("target-shape", "Shape on a target",
				"Click or drag to draw, right-click to erase.", SIZE, PRESETS[TARGET_PRESET].code(), PRESETS));
		group("When to show");
		hideThirdPerson = setting(new BoolSetting("hide-third-person", "Hide in third person", "", true));
		hideInGui = setting(new BoolSetting("hide-in-gui", "Hide while a screen is open",
				"Inventories, chat and menus.", false));
		showSpyglass = setting(new BoolSetting("show-spyglass", "Show while using a spyglass", "", true));
		showBow = setting(new BoolSetting("show-bow", "Show while drawing a bow", "Bows and crossbows.", true));
		instance = this;
		readSettings();
	}

	/** The feature, for the HUD hook. Null before the mod is initialized. */
	public static Crosshair get() {
		return instance;
	}

	@Override
	public Icon icon() {
		return Icon.CROSSHAIR;
	}

	@Override
	protected void settingChanged(Setting<?> setting) {
		readSettings();
		if (setting == shape || setting == targetShape || setting == outline) {
			textureStale = true;
		}
	}

	private void readSettings() {
		plainColor = color.get();
		plainScale = scale.get();
		invert = blend.get();
		dynamicOn = dynamic.get();
		reshapeOn = reshape.get();
		plainEntityColor = entityColor.get();
		plainPlayerColor = playerColor.get();
		thirdPersonHidden = hideThirdPerson.get();
		guiHidden = hideInGui.get();
		spyglassShown = showSpyglass.get();
		bowShown = showBow.get();
	}

	/** Whether the crosshair should be drawn in third person too. */
	public boolean showsInThirdPerson() {
		return isEnabled() && !thirdPersonHidden;
	}

	/** Whether the crosshair, and the attack indicator with it, should be left out this frame. */
	public boolean hidden(Minecraft minecraft) {
		if (!isEnabled()) {
			return false;
		}
		if (guiHidden && minecraft.gui.screen() != null) {
			return true;
		}
		LocalPlayer player = minecraft.player;
		if (player == null) {
			return false;
		}
		if (!spyglassShown && player.isScoping()) {
			return true;
		}
		if (!bowShown && player.isUsingItem()) {
			Item item = player.getUseItem().getItem();
			return item instanceof BowItem || item instanceof CrossbowItem;
		}
		return false;
	}

	/**
	 * Draw the crosshair where the game's would go: {@code left} and {@code top} are the
	 * corner of the game's 15 by 15 sprite. False means the game should draw its own.
	 */
	public boolean draw(GuiGraphicsExtractor graphics, int left, int top) {
		if (!isEnabled()) {
			return false;
		}
		Minecraft minecraft = Minecraft.getInstance();
		if (textureStale) {
			bake(minecraft);
		}
		Entity target = dynamicOn || reshapeOn ? minecraft.crosshairPickEntity : null;
		int tint = 0xFFFFFFFF;
		if (!invert) {
			tint = plainColor;
			if (dynamicOn && target != null) {
				tint = target instanceof Player ? plainPlayerColor : plainEntityColor;
			}
			if (tint >>> 24 == 0) {
				return true;
			}
		}
		Matrix3x2fStack pose = graphics.pose();
		pose.pushMatrix();
		// Scaled about the middle of the center cell, which is where the game's center pixel is.
		pose.translate(left + SIZE / 2f, top + SIZE / 2f);
		pose.scale(plainScale, plainScale);
		pose.translate(-TEXTURE_SIZE / 2f, -TEXTURE_SIZE / 2f);
		graphics.blit(invert ? RenderPipelines.CROSSHAIR : RenderPipelines.GUI_TEXTURED,
				reshapeOn && target != null ? TARGET_TEXTURE : TEXTURE, 0, 0, 0f, 0f,
				TEXTURE_SIZE, TEXTURE_SIZE, TEXTURE_SIZE, TEXTURE_SIZE, tint);
		pose.popMatrix();
		drawn++;
		return true;
	}

	private void bake(Minecraft minecraft) {
		textureStale = false;
		if (texture == null) {
			texture = new DynamicTexture(() -> "glint crosshair", new NativeImage(TEXTURE_SIZE, TEXTURE_SIZE, true));
			targetTexture = new DynamicTexture(() -> "glint crosshair on a target", new NativeImage(TEXTURE_SIZE, TEXTURE_SIZE, true));
			minecraft.getTextureManager().register(TEXTURE, texture);
			minecraft.getTextureManager().register(TARGET_TEXTURE, targetTexture);
		}
		bake(texture, shape.cells());
		bake(targetTexture, targetShape.cells());
	}

	/** Write a drawing into a texture: white where it is on, and the dark outline around that. */
	private void bake(DynamicTexture texture, boolean[] cells) {
		NativeImage image = texture.getPixels();
		boolean edged = outline.get();
		for (int y = 0; y < TEXTURE_SIZE; y++) {
			for (int x = 0; x < TEXTURE_SIZE; x++) {
				image.setPixel(x, y, pixel(cells, edged, x - 1, y - 1));
			}
		}
		texture.upload();
	}

	/** The texture's color at a cell, which may be one outside the drawing. */
	public static int pixel(boolean[] cells, boolean outline, int x, int y) {
		if (on(cells, x, y)) {
			return 0xFFFFFFFF;
		}
		if (outline) {
			for (int dy = -1; dy <= 1; dy++) {
				for (int dx = -1; dx <= 1; dx++) {
					if (on(cells, x + dx, y + dy)) {
						return 0xFF000000;
					}
				}
			}
		}
		return 0;
	}

	private static boolean on(boolean[] cells, int x, int y) {
		return x >= 0 && y >= 0 && x < SIZE && y < SIZE && cells[y * SIZE + x];
	}

	/** Whether the last frame drew the on-target drawing, for tests. */
	public boolean showingTargetShape() {
		return reshapeOn && Minecraft.getInstance().crosshairPickEntity != null;
	}

	/** How many times the custom crosshair has been drawn, for tests. */
	public int drawnFrames() {
		return drawn;
	}
}
