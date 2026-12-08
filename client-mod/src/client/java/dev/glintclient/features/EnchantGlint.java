package dev.glintclient.features;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import dev.glintclient.GlintClient;
import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ChoiceSetting;
import dev.glintclient.config.ColorSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.ItemPreviewSetting;
import dev.glintclient.config.Setting;
import dev.glintclient.feature.Category;
import dev.glintclient.feature.Feature;
import dev.glintclient.mixin.RenderSetupAccessor;
import dev.glintclient.mixin.RenderTypeAccessor;
import dev.glintclient.mixin.TextureBindingAccessor;
import dev.glintclient.ui.Icon;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.feature.ItemFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.TextureTransform;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Util;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.equipment.Equippable;
import org.joml.Matrix4f;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * The enchantment glint in the player's colors: a color (or a rainbow), a speed, a
 * strength and a size, set apart for weapons, tools, armor, books and everything else.
 *
 * <p>The game draws the glint from a glint texture, scrolled by a texture matrix, as
 * part of drawing the item itself. Glint changes neither the drawing nor the shader. For
 * each kind of item it makes a copy of the game's own glint render type that differs in
 * two things only: the glint texture is one of Glint's, with the color and strength
 * already in its pixels, and the matrix scrolls at the chosen speed and size. Whatever
 * draws the game's glint (the game, a shader pack through Iris, a resource pack's
 * model) is handed the same pipeline with another texture, so it draws Glint's.
 */
public final class EnchantGlint extends Feature {
	/** The kinds of item that are styled apart. */
	public enum Kind {
		WEAPONS("weapons", "Weapons"),
		TOOLS("tools", "Tools"),
		ARMOR("armor", "Armor (held and worn)"),
		BOOKS("books", "Books"),
		OTHER("other", "Other items");

		final String id;
		final String label;

		Kind(String id, String label) {
			this.id = id;
			this.label = label;
		}
	}

	public enum Show {
		CUSTOM("Custom"),
		GAME("The game's own"),
		NONE("No glint");

		private final String label;

		Show(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	public enum Tint {
		COLOR("One color"),
		RAINBOW("Rainbow"),
		TEXTURE("The texture's own colors");

		private final String label;

		Tint(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	/** The glint of items shown in slots: inventories, the hotbar and the armor HUD. */
	public enum InSlots {
		CUSTOM("Same as everywhere else"),
		GAME("The game's regular glint"),
		NONE("No glint");

		private final String label;

		InSlots(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	/** Where the color lies on worn armor. */
	public enum WornPattern {
		THIN("Thin lines (the game's)"),
		FULL("Wide bands, as on items (Classic Glint)");

		private final String label;

		WornPattern(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	/** Carries which kind of item something is drawn for, from where the item is known to where its glint is chosen. */
	public interface Carrier {
		int glintclient$glintKind();

		void glintclient$glintKind(int kind);
	}

	/** A game render type, holding Glint's copies of itself: one per kind, null until made. */
	public interface Copies {
		RenderType[] glintclient$copies();

		void glintclient$copies(RenderType[] copies);
	}

	private static final Kind[] KINDS = Kind.values();
	/** No kind: drawn by something Glint doesn't follow, and left as the game has it. */
	public static final int UNKNOWN = -1;
	private static final int ITEM = 0;
	private static final int WORN = 1;
	private static final Identifier[] SOURCES = {ItemFeatureRenderer.ENCHANTED_GLINT_ITEM, ItemFeatureRenderer.ENCHANTED_GLINT_ARMOR};
	private static final String[] SOURCE_NAMES = {"item", "armor"};
	/** How far the game's glint turns its texture, in radians. */
	private static final float TILT = 0.17453292f;

	private static EnchantGlint instance;
	/** The kind of item being submitted right now, for glint types chosen on the spot. */
	private static int current = UNKNOWN;
	/** The kind of the stack whose foil was last asked about, on its way to the layer it is drawn in. */
	private static int pending = UNKNOWN;
	/** The kind whose render type is being drawn right now. */
	private static int drawing = UNKNOWN;
	private static int askedWhileDrawing;

	private final ChoiceSetting<Show>[] show = array(KINDS.length);
	private final ChoiceSetting<Tint>[] tint = array(KINDS.length);
	private final ColorSetting[] color = new ColorSetting[KINDS.length];
	private final FloatSetting[] speed = new FloatSetting[KINDS.length];
	private final FloatSetting[] strength = new FloatSetting[KINDS.length];
	private final FloatSetting[] size = new FloatSetting[KINDS.length];
	private final BoolSetting packTexture;
	private final ChoiceSetting<InSlots> inSlots;
	private ChoiceSetting<WornPattern> wornPattern;
	private final FloatSetting[] across = new FloatSetting[KINDS.length];
	private final FloatSetting[] down = new FloatSetting[KINDS.length];
	private final FloatSetting rainbowSeconds;

	// The settings as plain values, for the frame.
	private final Show[] shown = new Show[KINDS.length];
	private final float[] speeds = new float[KINDS.length];
	private final float[] sizes = new float[KINDS.length];
	private final boolean[] rainbow = new boolean[KINDS.length];
	private final float[] offsetAcross = new float[KINDS.length];
	private final float[] offsetDown = new float[KINDS.length];
	private InSlots slotGlint = InSlots.CUSTOM;
	/** Whether an inventory or container screen is drawing its items right now. */
	private static boolean inInventory;
	private static int plainInInventory;
	private static int gameInInventory;

	/** The copies by name, which is what is left of a render type by the time it is drawn. */
	private final Map<String, Integer> kindByName = new java.util.HashMap<>();
	private final DynamicTexture[][] textures = new DynamicTexture[KINDS.length][SOURCES.length];
	private final NativeImage[] patterns = new NativeImage[SOURCES.length];
	private final boolean[] stale = new boolean[KINDS.length];
	private final int[] usedAt = new int[KINDS.length];
	private final int[] restyled = new int[KINDS.length];
	private boolean patternsStale = true;
	private Object packs;
	private int ticks;
	private boolean failed;

	@SuppressWarnings("unchecked")
	private static <T> T[] array(int length) {
		return (T[]) new ChoiceSetting[length];
	}

	public EnchantGlint() {
		super("enchant-glint", "Enchant glint", "The enchantment glint in your colors, set apart for weapons, tools, armor, books and other items.", Category.VISUAL, false);
		packTexture = setting(new BoolSetting(
				"pack-texture", "Use the resource pack's glint texture",
				"The pattern comes from your resource pack's glint texture (the game's, with no pack) instead of Glint's plain one.", false));
		rainbowSeconds = setting(new FloatSetting("rainbow-seconds", "Rainbow: time once round", "", 6f, 1f, 30f, 1f, " s"));
		inSlots = setting(new ChoiceSetting<>(
				"inventory-glint", "In inventories, the hotbar and the armor HUD",
				"The glint of items in the slots of your inventory, of containers and of the hotbar, on the cursor and in the Armor status HUD. The game's regular glint leaves them exactly as the game draws them. No glint takes it off them. In hand, worn and in the world items always have the look below.",
				InSlots.CUSTOM));
		for (Kind kind : KINDS) {
			int i = kind.ordinal();
			group(kind.label);
			show[i] = setting(new ChoiceSetting<>(kind.id + "-show", "Glint", "Custom is the look below. The game's own leaves these items as they are. No glint takes it off them.", Show.CUSTOM));
			if (kind == Kind.ARMOR) {
				wornPattern = setting(new ChoiceSetting<>("armor-pattern", "Where the color lies on worn armor",
						"The game puts thin, faint lines on worn armor and wide bright bands on items. Wide bands covers worn armor the way items are covered, which is what the Classic Glint resource pack does. For its exact look, also set Color from to The texture's own colors.",
						WornPattern.FULL));
			}
			tint[i] = setting(new ChoiceSetting<>(kind.id + "-tint", "Color from", "", Tint.COLOR));
			color[i] = setting(new ColorSetting(kind.id + "-color", "Color", "", 0xFF6316FF));
			speed[i] = setting(new FloatSetting(kind.id + "-speed", "Speed", "How fast it moves across. 0 holds it still.", 1f, 0f, 5f, 0.1f, "x"));
			strength[i] = setting(new FloatSetting(kind.id + "-strength", "Intensity", "How strongly it shows. The game's Glint Strength option still applies on top. Past 100% more of the pattern reaches the full color, so the glint covers more and glows more without changing color.", 100f, 0f, 1000f, 10f, "%"));
			size[i] = setting(new FloatSetting(kind.id + "-size", "Scale", "The size of the pattern.", 1f, 0.25f, 4f, 0.25f, "x"));
			// With the speed at 0 the pattern holds still, and where it holds is the player's to choose.
			java.util.function.BooleanSupplier still = () -> speed[i].get() == 0f;
			across[i] = setting(new FloatSetting(kind.id + "-across", "Held still: across", "Where the pattern stops, from side to side.", 0f, 0f, 100f, 1f, "%"));
			down[i] = setting(new FloatSetting(kind.id + "-down", "Held still: down", "Where the pattern stops, from top to bottom.", 0f, 0f, 100f, 1f, "%"));
			ItemPreviewSetting preview = setting(new ItemPreviewSetting(kind.id + "-preview", "Preview", "The pattern where it is held.", () -> sample(kind)));
			across[i].shownWhen(still);
			down[i].shownWhen(still);
			preview.shownWhen(still);
		}
		instance = this;
		readSettings();
	}

	/** The feature, for the hooks. Null before the mod is initialized. */
	public static EnchantGlint get() {
		return instance;
	}

	@Override
	public Icon icon() {
		return Icon.SPARKLE;
	}

	@Override
	public String notice() {
		return failed ? "Glint couldn't restyle the game's glint here, so it is left as the game draws it. The log says why." : null;
	}

	@Override
	protected void settingChanged(Setting<?> setting) {
		readSettings();
		java.util.Arrays.fill(stale, true);
		if (setting == packTexture) {
			patternsStale = true;
		}
	}

	private void readSettings() {
		for (int i = 0; i < KINDS.length; i++) {
			shown[i] = show[i].get();
			speeds[i] = speed[i].get();
			sizes[i] = size[i].get();
			rainbow[i] = tint[i].get() == Tint.RAINBOW;
			offsetAcross[i] = across[i].get() / 100f;
			offsetDown[i] = down[i].get() / 100f;
		}
		slotGlint = inSlots.get();
	}

	/** The switch this choice used to be: on meant no glint. */
	@Override
	public void readExtra(com.google.gson.JsonObject json) {
		if (json.get("settings") instanceof com.google.gson.JsonObject saved && !saved.has("inventory-glint")
				&& saved.get("plain-inventory") instanceof com.google.gson.JsonPrimitive old && old.isBoolean() && old.getAsBoolean()) {
			inSlots.set(InSlots.NONE);
		}
	}

	// ------------------------------------------------------------ which kind

	/** Which kind of item a stack is. */
	public static Kind kindOf(ItemStack stack) {
		if (stack.is(Items.ENCHANTED_BOOK) || stack.is(Items.BOOK) || stack.is(Items.WRITTEN_BOOK) || stack.is(Items.WRITABLE_BOOK)) {
			return Kind.BOOKS;
		}
		if (stack.is(ItemTags.SWORDS) || stack.is(ItemTags.SPEARS) || stack.is(Items.BOW) || stack.is(Items.CROSSBOW)
				|| stack.is(Items.TRIDENT) || stack.is(Items.MACE) || stack.is(Items.SHIELD)) {
			return Kind.WEAPONS;
		}
		if (stack.is(ItemTags.PICKAXES) || stack.is(ItemTags.AXES) || stack.is(ItemTags.SHOVELS) || stack.is(ItemTags.HOES)
				|| stack.is(Items.SHEARS) || stack.is(Items.FISHING_ROD) || stack.is(Items.FLINT_AND_STEEL) || stack.is(Items.BRUSH)) {
			return Kind.TOOLS;
		}
		Equippable equippable = stack.get(DataComponents.EQUIPPABLE);
		if (equippable != null && equippable.slot() != EquipmentSlot.MAINHAND && equippable.slot() != EquipmentSlot.OFFHAND) {
			return Kind.ARMOR;
		}
		return Kind.OTHER;
	}

	/**
	 * A stack is about to be drawn as an item and the game has said whether it glints.
	 * Returns whether it should, and remembers its kind for the layer it is drawn in.
	 */
	public static boolean foil(ItemStack stack, boolean vanilla, boolean gui) {
		EnchantGlint glint = instance;
		if (!vanilla || glint == null || !glint.isEnabled()) {
			pending = UNKNOWN;
			return vanilla;
		}
		if (gui && inInventory && glint.slotGlint != InSlots.CUSTOM) {
			// With no kind the item is drawn with the game's own glint, if any.
			pending = UNKNOWN;
			if (glint.slotGlint == InSlots.NONE) {
				plainInInventory++;
				return false;
			}
			gameInInventory++;
			return true;
		}
		int kind = kindOf(stack).ordinal();
		pending = kind;
		return glint.shown[kind] != Show.NONE;
	}

	/** An inventory or container screen, or the hotbar, starts or stops drawing its items. Returns what it was before, to put back after. */
	public static boolean inventory(boolean drawing) {
		boolean before = inInventory;
		inInventory = drawing;
		return before;
	}

	/** How many items in inventories have been drawn with the game's regular glint. */
	public int gameInInventory() {
		return gameInInventory;
	}

	/** How many items in inventories have been drawn without their glint. */
	public int plainInInventory() {
		return plainInInventory;
	}

	private final ItemStack[] samples = new ItemStack[KINDS.length];

	/** An item of a kind that glints, to show the kind's look on. */
	private ItemStack sample(Kind kind) {
		ItemStack stack = samples[kind.ordinal()];
		if (stack == null) {
			if (!Stacks.ready()) {
				return ItemStack.EMPTY;
			}
			stack = new ItemStack(switch (kind) {
				case WEAPONS -> Items.DIAMOND_SWORD;
				case TOOLS -> Items.DIAMOND_PICKAXE;
				case ARMOR -> Items.DIAMOND_CHESTPLATE;
				case BOOKS -> Items.ENCHANTED_BOOK;
				case OTHER -> Items.ENCHANTED_GOLDEN_APPLE;
			});
			stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
			samples[kind.ordinal()] = stack;
		}
		return stack;
	}

	/** The kind of the stack last passed to {@link #foil}. */
	public static int pending() {
		return pending;
	}

	/** Whether worn armor glints: the game's answer, unless armor is set to no glint. */
	public static boolean wornFoil(boolean vanilla) {
		EnchantGlint glint = instance;
		return vanilla && (glint == null || !glint.isEnabled() || glint.shown[Kind.ARMOR.ordinal()] != Show.NONE);
	}

	/** Something of this kind is being submitted from here on. Returns what was being submitted before, to put back after. */
	public static int enter(int kind) {
		int before = current;
		current = kind;
		return before;
	}

	public static void leave(int before) {
		current = before;
	}

	public static int current() {
		return current;
	}

	// -------------------------------------------------------- render types

	/**
	 * The render type to draw a glinting thing of a kind with: Glint's copy of the game's,
	 * or the game's own where that kind is left alone, the kind isn't known, or the copy
	 * can't be made.
	 */
	public static RenderType restyle(RenderType vanilla, int kind) {
		EnchantGlint glint = instance;
		if (glint == null || vanilla == null || kind < 0 || kind >= KINDS.length || !glint.isEnabled() || glint.shown[kind] != Show.CUSTOM || glint.failed) {
			return vanilla;
		}
		return glint.copy(vanilla, kind);
	}

	private RenderType copy(RenderType vanilla, int kind) {
		// The copies are kept on the game's render type itself (RenderTypeMixin): this runs for
		// every glinting thing drawn, and a field read is all it should cost.
		Copies holder = (Copies) (Object) vanilla;
		RenderType[] byKind = holder.glintclient$copies();
		if (byKind == null) {
			byKind = new RenderType[KINDS.length];
			holder.glintclient$copies(byKind);
		}
		RenderType copy = byKind[kind];
		if (copy == null) {
			try {
				copy = derive(vanilla, kind);
			} catch (RuntimeException e) {
				// Something about the game's render types is not as expected (another mod's, perhaps): leave the glint alone.
				failed = true;
				GlintClient.LOG.error("Couldn't restyle the enchantment glint; leaving it as the game draws it", e);
				return vanilla;
			}
			byKind[kind] = copy;
		}
		if (copy != vanilla) {
			usedAt[kind] = ticks;
			restyled[kind]++;
		}
		return copy;
	}

	/**
	 * A copy of one of the game's glint render types for a kind: the same pipeline and the
	 * same everything, except the glint texture and how it scrolls. A type with no glint
	 * texture in it comes back as it is.
	 */
	private RenderType derive(RenderType vanilla, int kind) {
		RenderSetupAccessor setup = (RenderSetupAccessor) (Object) ((RenderTypeAccessor) vanilla).glintclient$state();
		boolean found = false;
		for (Object binding : setup.glintclient$textures().values()) {
			Identifier location = ((TextureBindingAccessor) binding).glintclient$location();
			found |= location.equals(SOURCES[ITEM]) || location.equals(SOURCES[WORN]);
		}
		if (!found) {
			return vanilla;
		}
		RenderSetup.RenderSetupBuilder builder = RenderSetup.builder(setup.glintclient$pipeline());
		if (setup.glintclient$oitPipelineSet() != null) {
			builder.setOitPipelines(setup.glintclient$oitPipelineSet());
		}
		Supplier<GpuSampler> repeating = () -> RenderSystem.getSamplerCache().getRepeat(FilterMode.LINEAR);
		for (Map.Entry<String, ?> entry : setup.glintclient$textures().entrySet()) {
			TextureBindingAccessor binding = (TextureBindingAccessor) entry.getValue();
			Identifier location = binding.glintclient$location();
			if (location.equals(SOURCES[ITEM])) {
				builder.withTexture(entry.getKey(), textureId(kind, ITEM), repeating);
			} else if (location.equals(SOURCES[WORN])) {
				builder.withTexture(entry.getKey(), textureId(kind, WORN), repeating);
			} else {
				builder.withTexture(entry.getKey(), location, binding.glintclient$sampler());
			}
		}
		if (setup.glintclient$useLightmap()) {
			builder.useLightmap();
		}
		if (setup.glintclient$useOverlay()) {
			builder.useOverlay();
		}
		if (setup.glintclient$affectsCrumbling()) {
			builder.affectsCrumbling();
		}
		if (setup.glintclient$sortOnUpload()) {
			builder.sortOnUpload();
		}
		if (setup.glintclient$forceSolidModelPhase()) {
			builder.withForcedSolidModelPhase();
		}
		builder.setLayeringTransform(setup.glintclient$layeringTransform());
		if (setup.glintclient$outlineTextureName() != null) {
			builder.setOutline(setup.glintclient$outlineProperty(), setup.glintclient$outlineTextureName());
		} else {
			builder.setOutline(setup.glintclient$outlineProperty());
		}
		// How big the game draws the pattern with this type: the length its matrix gives a unit step.
		Matrix4f game = setup.glintclient$textureTransform().createMatrix();
		float gameScale = (float) Math.sqrt(game.m00() * game.m00() + game.m01() * game.m01());
		// A new matrix each time, as the game's own glint makes: the game keeps the last one it
		// was given to tell whether anything changed, so one matrix refilled would look unchanged
		// and the glint would stop moving.
		builder.setTextureTransform(new TextureTransform("glint_" + KINDS[kind].id, () -> matrix(kind, gameScale)));
		ensureTextures();
		String name = ((RenderTypeAccessor) vanilla).glintclient$name() + "_glint_" + KINDS[kind].id;
		kindByName.put(name, kind);
		return RenderTypeAccessor.glintclient$create(name, builder.createRenderSetup());
	}

	/** The game's own glint matrix, at this kind's speed and size. */
	private Matrix4f matrix(int kind, float gameScale) {
		double gameSpeed = Minecraft.getInstance().gameRenderer.gameRenderState().optionsRenderState.glintSpeed;
		long time = (long) (Util.getMillis() * gameSpeed * 8.0 * speeds[kind]);
		// The chosen place to hold still is simply where the scroll starts from.
		float across = time % 110000L / 110000f + offsetAcross[kind];
		float down = time % 30000L / 30000f + offsetDown[kind];
		return new Matrix4f().translation(-across, down, 0f).rotateZ(TILT).scale(gameScale / Math.max(0.05f, sizes[kind]));
	}

	// ------------------------------------------------------- shader packs

	/** Which kind a render type of this name is one of Glint's copies for, or {@link #UNKNOWN}. */
	public static int kindOfType(String name) {
		EnchantGlint glint = instance;
		// Off, nothing is handed Glint's copies, so there is nothing to look up.
		if (glint == null || glint.kindByName.isEmpty() || !glint.isEnabled()) {
			return UNKNOWN;
		}
		Integer kind = glint.kindByName.get(name);
		return kind == null ? UNKNOWN : kind;
	}

	/** A render type of this kind is being drawn from here on. Returns what was being drawn before, to put back after. */
	public static int draw(int kind) {
		int before = drawing;
		drawing = kind;
		return before;
	}

	/**
	 * The texture to answer with when the game's glint texture is asked for by name while
	 * one of Glint's render types is being drawn, or null for the game's own answer. The
	 * game never asks then; a shader pack's program does, as it is bound.
	 */
	/** Whether one of Glint's glint render types is being drawn right now. */
	public static boolean drawingGlint() {
		return drawing >= 0;
	}

	public static net.minecraft.client.renderer.texture.AbstractTexture whileDrawing(Identifier id) {
		int kind = drawing;
		if (kind < 0) {
			return null;
		}
		EnchantGlint glint = instance;
		if (glint == null) {
			return null;
		}
		int source = id.equals(SOURCES[ITEM]) ? ITEM : id.equals(SOURCES[WORN]) ? WORN : -1;
		if (source < 0 || glint.textures[kind][source] == null) {
			return null;
		}
		askedWhileDrawing++;
		return glint.textures[kind][source];
	}

	/** How many times a shader pack's program was handed one of Glint's textures. */
	public int handedToShaders() {
		return askedWhileDrawing;
	}

	// -------------------------------------------------------------- textures

	private static Identifier textureId(int kind, int source) {
		return GlintClient.id("glint/" + KINDS[kind].id + "_" + SOURCE_NAMES[source]);
	}

	/** Once a tick: repaint what a setting or the passing rainbow changed, and notice a change of resource packs. */
	@Override
	public void tick(Minecraft minecraft) {
		ticks++;
		if (ticks % 20 == 0) {
			// Kept as the game gives it (a set). It used to be kept as a list, which a set never
			// equals, so the packs looked changed every second: the patterns were read from disk
			// again and every texture repainted, once a second, for as long as the game ran.
			Object now = minecraft.getResourcePackRepository().getSelectedIds();
			if (packs != null && !now.equals(packs)) {
				patternsStale = true;
			}
			packs = now;
		}
		if (textures[0][0] == null) {
			return;
		}
		ensureTextures();
	}

	/** Make the textures if there are none yet, and repaint the ones that are out of date. */
	private void ensureTextures() {
		if (patternsStale) {
			loadPatterns();
			java.util.Arrays.fill(stale, true);
		}
		for (int kind = 0; kind < KINDS.length; kind++) {
			// A rainbow is repainted each tick, but only while something of its kind is being drawn.
			boolean turning = rainbow[kind] && ticks - usedAt[kind] < 40;
			if (!stale[kind] && !turning && textures[kind][0] != null) {
				continue;
			}
			stale[kind] = false;
			for (int source = 0; source < SOURCES.length; source++) {
				paint(kind, source);
			}
		}
	}

	/** The patterns the glint is painted from: the resource pack's glint textures, or the game's own for Glint's plain look. */
	private void loadPatterns() {
		patternsStale = false;
		Minecraft minecraft = Minecraft.getInstance();
		for (int source = 0; source < SOURCES.length; source++) {
			NativeImage read = null;
			try {
				if (packTexture.get()) {
					Optional<Resource> resource = minecraft.getResourceManager().getResource(SOURCES[source]);
					if (resource.isPresent()) {
						try (InputStream in = resource.get().open()) {
							read = NativeImage.read(in);
						}
					}
				}
				if (read == null) {
					IoSupplier<InputStream> game = minecraft.getVanillaPackResources().fullResources().getResource(PackType.CLIENT_RESOURCES, SOURCES[source]);
					if (game != null) {
						try (InputStream in = game.get()) {
							read = NativeImage.read(in);
						}
					}
				}
			} catch (IOException e) {
				GlintClient.LOG.warn("Couldn't read the glint texture {}", SOURCES[source], e);
			}
			if (read == null) {
				// Nothing to read: a plain soft band, so there is still a glint.
				read = new NativeImage(64, 64, false);
				for (int y = 0; y < 64; y++) {
					for (int x = 0; x < 64; x++) {
						int level = (int) (255 * Math.max(0.0, Math.sin((x + y) * Math.PI / 32.0)));
						read.setPixel(x, y, 0xFF000000 | level << 16 | level << 8 | level);
					}
				}
			}
			if (patterns[source] != null) {
				patterns[source].close();
			}
			patterns[source] = read;
		}
	}

	/** Paint one kind's texture from a pattern: its color and strength go into the pixels. */
	private void paint(int kind, int source) {
		// Worn armor can take the items' pattern, which covers far more of the piece.
		NativeImage pattern = patterns[source == WORN && wornPattern.get() == WornPattern.FULL ? ITEM : source];
		DynamicTexture texture = textures[kind][source];
		if (texture == null || texture.getPixels() == null
				|| texture.getPixels().getWidth() != pattern.getWidth() || texture.getPixels().getHeight() != pattern.getHeight()) {
			Identifier id = textureId(kind, source);
			texture = new DynamicTexture(id::toString, new NativeImage(pattern.getWidth(), pattern.getHeight(), false));
			// Registering over an old one closes it.
			Minecraft.getInstance().getTextureManager().register(id, texture);
			textures[kind][source] = texture;
		}
		Tint from = tint[kind].get();
		int argb = from == Tint.RAINBOW
				? dev.glintclient.ui.Canvas.hsv((float) (Util.getMillis() % (long) (rainbowSeconds.get() * 1000f)) / (rainbowSeconds.get() * 1000f), 1f, 1f)
				: color[kind].get();
		paint(pattern, texture.getPixels(), from == Tint.TEXTURE, argb, strength[kind].get() / 100f);
		texture.upload();
	}

	/**
	 * Fill a texture from a pattern. The game adds the square of the glint texture to the
	 * item, so a pixel holds the square root of what should be added: the pattern's
	 * brightness, in the color, times the strength.
	 */
	static void paint(NativeImage pattern, NativeImage out, boolean keepColors, int argb, float strength) {
		float root = (float) Math.sqrt(Math.max(0f, strength));
		float red = (float) Math.sqrt((argb >> 16 & 0xFF) / 255f) * root;
		float green = (float) Math.sqrt((argb >> 8 & 0xFF) / 255f) * root;
		float blue = (float) Math.sqrt((argb & 0xFF) / 255f) * root;
		for (int y = 0; y < pattern.getHeight(); y++) {
			for (int x = 0; x < pattern.getWidth(); x++) {
				int pixel = pattern.getPixel(x, y);
				int r = pixel >> 16 & 0xFF;
				int g = pixel >> 8 & 0xFF;
				int b = pixel & 0xFF;
				float fr;
				float fg;
				float fb;
				if (keepColors) {
					fr = r * root;
					fg = g * root;
					fb = b * root;
				} else {
					int bright = Math.max(r, Math.max(g, b));
					fr = bright * red;
					fg = bright * green;
					fb = bright * blue;
				}
				// Too bright to hold: bring all three down together, so the color stays the one chosen
				// instead of drifting toward white as each part hits its limit on its own.
				float most = Math.max(fr, Math.max(fg, fb));
				if (most > 255f) {
					float fit = 255f / most;
					fr *= fit;
					fg *= fit;
					fb *= fit;
				}
				out.setPixel(x, y, pixel & 0xFF000000 | Math.round(fr) << 16 | Math.round(fg) << 8 | Math.round(fb));
			}
		}
	}

	// --------------------------------------------------------------- tests

	/** How many times a glint of this kind has been given Glint's look. */
	public int restyled(Kind kind) {
		return restyled[kind.ordinal()];
	}

	/** Whether restyling was given up on because the game's render types were not as expected. */
	public boolean failed() {
		return failed;
	}

	/** The middle pixel of a kind's item glint texture, or 0 before it is made. Client thread. */
	public int texel(Kind kind, int x, int y) {
		DynamicTexture texture = textures[kind.ordinal()][ITEM];
		return texture == null ? 0 : texture.getPixels().getPixel(x, y);
	}

	/** How bright the glint texture for worn armor is on average, 0 to 255, or 0 before it is made. Client thread. */
	public double wornBrightness() {
		DynamicTexture texture = textures[Kind.ARMOR.ordinal()][WORN];
		if (texture == null) {
			return 0;
		}
		NativeImage pixels = texture.getPixels();
		long sum = 0;
		for (int y = 0; y < pixels.getHeight(); y++) {
			for (int x = 0; x < pixels.getWidth(); x++) {
				int pixel = pixels.getPixel(x, y);
				sum += Math.max(pixel >> 16 & 0xFF, Math.max(pixel >> 8 & 0xFF, pixel & 0xFF));
			}
		}
		return (double) sum / (pixels.getWidth() * pixels.getHeight());
	}

	/** The brightest pixel of a kind's item glint texture, as ARGB. Client thread. */
	public int brightest(Kind kind) {
		DynamicTexture texture = textures[kind.ordinal()][ITEM];
		if (texture == null) {
			return 0;
		}
		int best = 0;
		int bestSum = -1;
		NativeImage pixels = texture.getPixels();
		for (int y = 0; y < pixels.getHeight(); y++) {
			for (int x = 0; x < pixels.getWidth(); x++) {
				int pixel = pixels.getPixel(x, y);
				int sum = (pixel >> 16 & 0xFF) + (pixel >> 8 & 0xFF) + (pixel & 0xFF);
				if (sum > bestSum) {
					bestSum = sum;
					best = pixel;
				}
			}
		}
		return best;
	}
}
