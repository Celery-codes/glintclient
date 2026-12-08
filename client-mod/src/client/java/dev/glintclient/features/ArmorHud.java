package dev.glintclient.features;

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
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ProjectileWeaponItem;

/**
 * The armor worn and the items in both hands, each with its durability as a number, a
 * percentage or a bar, colored from green to red as it wears, and a count for things that
 * stack. Which of the six are shown is chosen on the settings page or by clicking them in
 * the HUD editor.
 */
public final class ArmorHud extends HudElement {
	public enum Layout {
		VERTICAL("Vertical"),
		HORIZONTAL("Horizontal");

		private final String label;

		Layout(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	public enum Durability {
		NUMBER("Number"),
		PERCENT("Percent"),
		BAR("Bar"),
		NONE("None");

		private final String label;

		Durability(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	public enum TextSide {
		AUTO("Automatic"),
		RIGHT("Right of the item"),
		LEFT("Left of the item");

		private final String label;

		TextSide(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	public enum Start {
		AUTO("Automatic"),
		START("Left (or top)"),
		END("Right (or bottom)");

		private final String label;

		Start(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	/** The six things shown, in the order they are listed. */
	public enum Part {
		HEAD("head", "Helmet", "H", EquipmentSlot.HEAD),
		CHEST("chest", "Chestplate", "C", EquipmentSlot.CHEST),
		LEGS("legs", "Leggings", "L", EquipmentSlot.LEGS),
		FEET("feet", "Boots", "B", EquipmentSlot.FEET),
		MAINHAND("mainhand", "Main hand", "M", EquipmentSlot.MAINHAND),
		OFFHAND("offhand", "Offhand", "O", EquipmentSlot.OFFHAND);

		final String id;
		final String label;
		final String letter;
		final EquipmentSlot slot;

		Part(String id, String label, String letter, EquipmentSlot slot) {
			this.id = id;
			this.label = label;
			this.letter = letter;
			this.slot = slot;
		}
	}

	private static final Part[] PARTS = Part.values();
	private static final int COUNT = PARTS.length;
	private static final int ICON = 16;
	private static final int PADDING = 2;
	private static final int ROW_GAP = 2;
	private static final int COLUMN_GAP = 4;
	private static final int TEXT_GAP = 3;
	private static final int BACKDROP = 0x90000000;

	{
		group("Display");
	}

	private final ChoiceSetting<Layout> layout = setting(new ChoiceSetting<>("layout", "Layout", "", Layout.VERTICAL));
	private final ChoiceSetting<TextSide> textSide = setting(new ChoiceSetting<>(
			"text-side", "Durability text", "In the vertical layout. Automatic keeps the text on the side away from the screen's edge.", TextSide.AUTO));
	private final ChoiceSetting<Start> start = setting(new ChoiceSetting<>(
			"start", "Start from", "Which end the items gather at when only some are shown. Left and right keep the room for all six, as the HUD editor shows it, so what is shown doesn't move as things are put on. Automatic takes only the room it needs, from wherever the HUD is anchored.", Start.AUTO));
	private final BoolSetting hideEmpty = setting(new BoolSetting("hide-empty", "Hide empty slots", "", true));
	private final BoolSetting counts = setting(new BoolSetting(
			"counts", "Item counts", "For things that stack, how many are in the inventory. With a bow or crossbow in hand, how many arrows.", true));
	private final BoolSetting background = setting(new BoolSetting("background", "Background", "Draw a dark backdrop behind the items.", false));
	private final BoolSetting textShadow = setting(new BoolSetting("text-shadow", "Text shadow", "", true));

	{
		group("Durability");
	}

	private final BoolSetting colorByDurability = setting(new BoolSetting(
			"color-by-durability", "Color by durability", "From green when new to red when nearly broken.", true));
	private final ColorSetting textColor = setting(new ColorSetting(
			"text-color", "Text color", "Used when not colored by durability.", 0xFFFFFFFF));
	private final BoolSetting warning = setting(new BoolSetting(
			"warning", "Low durability warning", "The durability blinks in the warning color.", true));
	private final FloatSetting warnPercent = setting(new FloatSetting(
			"warn-percent", "Warn below", "", 10f, 1f, 50f, 1f, "%"));
	private final ColorSetting warnColor = setting(new ColorSetting("warn-color", "Warning color", "", 0xFFFF5555));

	private final BoolSetting[] show = new BoolSetting[COUNT];
	@SuppressWarnings("unchecked")
	private final ChoiceSetting<Durability>[] style = new ChoiceSetting[COUNT];

	// What each part holds, refreshed once a tick.
	private final ItemStack[] stacks = new ItemStack[COUNT];
	/** Durability left as a fraction, or -1 for something that doesn't wear. */
	private final float[] fraction = new float[COUNT];
	private final int[] remaining = new int[COUNT];
	private final int[] total = new int[COUNT];
	private final Durability[] textStyle = new Durability[COUNT];
	private final String[] text = new String[COUNT];
	private final int[] textWidth = new int[COUNT];
	private final String[] countText = new String[COUNT];
	private final int[] countWidth = new int[COUNT];
	/** Whether the part is drawn, and for the editor whether it is drawn as a switched-off box. */
	private final boolean[] drawn = new boolean[COUNT];
	private final boolean[] off = new boolean[COUNT];
	// Where each drawn part is, in unscaled pixels from the element's corner.
	private final int[] slotX = new int[COUNT];
	private final int[] slotY = new int[COUNT];
	private final int[] slotW = new int[COUNT];
	private final int[] slotH = new int[COUNT];
	private ItemStack[] samples;	private boolean textOnLeft;
	private boolean stale = true;
	private boolean editing;
	private boolean lastEditing;
	private AnchorX lastAnchor;
	private int lastTick = Integer.MIN_VALUE;
	private int width;
	private int height;
	// The part of the element the shown items cover, which is what the backdrop is drawn behind.
	private int coverX;
	private int coverY;
	private int coverW;
	private int coverH;

	public ArmorHud() {
		super("armor", "Armor status", "Shows your armor and held items with their durability.", Category.PVP, false,
				new HudPosition(AnchorX.RIGHT, AnchorY.MIDDLE, 4, 0, 1f));
		for (Part part : PARTS) {
			group(part.label);
			int i = part.ordinal();
			show[i] = setting(new BoolSetting("show-" + part.id, "Show", "Also switched by clicking it in the HUD editor.", true));
			style[i] = setting(new ChoiceSetting<>("durability-" + part.id, "Durability as", "", Durability.NUMBER));
			stacks[i] = ItemStack.EMPTY;
			text[i] = "";
			countText[i] = "";
		}
	}

	@Override
	public Icon icon() {
		return Icon.ARMOR;
	}

	@Override
	protected void settingChanged(Setting<?> setting) {
		stale = true;
	}

	// ------------------------------------------------------------------ wording

	/** Durability left as text: the uses left, or how much of the whole that is. */
	public static String durabilityText(Durability style, int remaining, int total) {
		return switch (style) {
			case NUMBER -> Integer.toString(remaining);
			case PERCENT -> percent(remaining, total) + "%";
			default -> "";
		};
	}

	/** Durability left as a whole percentage; anything not yet broken is at least 1. */
	public static int percent(int remaining, int total) {
		if (total <= 0 || remaining <= 0) {
			return 0;
		}
		return Math.clamp(Math.round(remaining * 100f / total), 1, 100);
	}

	/** Green at full, through yellow at half, to red at nothing. */
	public static int durabilityColor(float fraction) {
		float left = Math.clamp(fraction, 0f, 1f);
		int red = Math.round(255 * Math.min(1f, 2f * (1f - left)));
		int green = Math.round(255 * Math.min(1f, 2f * left));
		return 0xFF000000 | red << 16 | green << 8 | 0x20;
	}

	/** Whether durability this low sets off the warning: at or under the threshold, in percent. */
	public static boolean low(float fraction, float thresholdPercent) {
		return fraction >= 0f && fraction * 100f <= thresholdPercent;
	}

	// ----------------------------------------------------------------- updating

	@Override
	protected void update(Minecraft minecraft) {
		LocalPlayer player = minecraft.player;
		int tick = player != null ? player.tickCount : -1;
		// In the HUD editor every part is drawn, so each can be clicked on and off.
		editing = player == null || dev.glintclient.hud.HudManager.showingOff(minecraft);
		if (!stale && tick == lastTick && editing == lastEditing && position.anchorX == lastAnchor) {
			return;
		}
		stale = false;
		lastTick = tick;
		lastEditing = editing;
		lastAnchor = position.anchorX;
		Font font = minecraft.font;

		for (int i = 0; i < COUNT; i++) {
			ItemStack stack = player != null ? player.getItemBySlot(PARTS[i].slot) : ItemStack.EMPTY;
			if (stack.isEmpty() && editing) {
				// Something to look at where nothing is worn or held.
				stack = sample(i);
			}
			fill(i, stack, player, font);
			boolean on = show[i].get();
			off[i] = editing && !on;
			drawn[i] = editing || on && !(hideEmpty.get() && stack.isEmpty());
		}
		measure();
	}

	private ItemStack sample(int index) {
		if (samples == null) {
			if (!Stacks.ready()) {
				// Too early for the game to make items: nothing this time, and look again next frame.
				stale = true;
				return ItemStack.EMPTY;
			}
			samples = new ItemStack[] {
					new ItemStack(Items.DIAMOND_HELMET), new ItemStack(Items.DIAMOND_CHESTPLATE), new ItemStack(Items.DIAMOND_LEGGINGS),
					new ItemStack(Items.DIAMOND_BOOTS), new ItemStack(Items.DIAMOND_SWORD), new ItemStack(Items.SHIELD)};
			samples[1].setDamageValue(samples[1].getMaxDamage() / 2);
			samples[3].setDamageValue(samples[3].getMaxDamage() * 19 / 20);
		}
		return samples[index];
	}

	private void fill(int i, ItemStack stack, LocalPlayer player, Font font) {
		stacks[i] = stack;
		Durability wanted = style[i].get();
		boolean wears = !stack.isEmpty() && stack.isDamageableItem();
		int max = wears ? stack.getMaxDamage() : 0;
		int left = wears ? max - stack.getDamageValue() : 0;
		fraction[i] = wears && max > 0 ? left / (float) max : -1f;
		if (!wears) {
			if (!text[i].isEmpty()) {
				text[i] = "";
				textWidth[i] = 0;
			}
			textStyle[i] = null;
		} else if (left != remaining[i] || max != total[i] || wanted != textStyle[i]) {
			text[i] = durabilityText(wanted, left, max);
			textWidth[i] = font.width(text[i]);
			textStyle[i] = wanted;
		}
		remaining[i] = left;
		total[i] = max;

		int count = counts.get() && player != null && PARTS[i].slot.getType() == EquipmentSlot.Type.HAND ? count(player.getInventory(), stack) : -1;
		String shown = count >= 0 ? Integer.toString(count) : "";
		if (!shown.equals(countText[i])) {
			countText[i] = shown;
			countWidth[i] = font.width(shown);
		}
	}

	/**
	 * How many of a held thing the player has: the same stackable item, or arrows for a
	 * bow or crossbow. -1 for nothing to say: not something that stacks, or only the one.
	 */
	private static int count(Inventory inventory, ItemStack held) {
		if (held.isEmpty()) {
			return -1;
		}
		boolean arrows = held.getItem() instanceof ProjectileWeaponItem;
		if (!arrows && held.getMaxStackSize() <= 1) {
			return -1;
		}
		int count = 0;
		for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
			ItemStack stack = inventory.getItem(slot);
			if (stack.isEmpty()) {
				continue;
			}
			if (arrows ? stack.is(ItemTags.ARROWS) : ItemStack.isSameItemSameComponents(stack, held)) {
				count += stack.getCount();
			}
		}
		// A bow with no arrows says so; a lone item needs no number.
		return arrows || count > 1 ? count : -1;
	}

	private boolean hasText(int i) {
		return !off[i] && !text[i].isEmpty();
	}

	private void measure() {
		boolean vertical = layout.get() == Layout.VERTICAL;
		TextSide side = textSide.get();
		textOnLeft = side == TextSide.LEFT || side == TextSide.AUTO && position.anchorX == AnchorX.RIGHT;
		int widestText = 0;
		boolean any = false;
		boolean anyText = false;
		for (int i = 0; i < COUNT; i++) {
			if (drawn[i]) {
				any = true;
				if (hasText(i)) {
					anyText = true;
					widestText = Math.max(widestText, textWidth[i]);
				}
			}
		}
		if (!any) {
			width = 0;
			height = 0;
			return;
		}
		int x = PADDING;
		int y = PADDING;
		if (vertical) {
			int rowWidth = ICON + (anyText ? TEXT_GAP + widestText : 0);
			for (int i = 0; i < COUNT; i++) {
				if (drawn[i]) {
					slotX[i] = x;
					slotY[i] = y;
					slotW[i] = rowWidth;
					slotH[i] = ICON;
					y += ICON + ROW_GAP;
				}
			}
			width = rowWidth + PADDING * 2;
			height = y - ROW_GAP + PADDING;
		} else {
			int rowHeight = ICON + (anyText ? 2 + 8 : 0);
			for (int i = 0; i < COUNT; i++) {
				if (drawn[i]) {
					slotX[i] = x;
					slotY[i] = y;
					slotW[i] = Math.max(ICON, hasText(i) ? textWidth[i] : 0);
					slotH[i] = rowHeight;
					x += slotW[i] + COLUMN_GAP;
				}
			}
			width = x - COLUMN_GAP + PADDING;
			height = rowHeight + PADDING * 2;
		}
		coverX = 0;
		coverY = 0;
		coverW = width;
		coverH = height;
		Start from = start.get();
		if (from == Start.AUTO || editing) {
			return;
		}
		// Room for all six, with the ones shown gathered at one end of it.
		int missing = 0;
		for (int i = 0; i < COUNT; i++) {
			if (!drawn[i]) {
				missing++;
			}
		}
		int spareX = vertical ? 0 : missing * (ICON + COLUMN_GAP);
		int spareY = vertical ? missing * (ICON + ROW_GAP) : 0;
		if (from == Start.END) {
			for (int i = 0; i < COUNT; i++) {
				slotX[i] += spareX;
				slotY[i] += spareY;
			}
			coverX = spareX;
			coverY = spareY;
		}
		width += spareX;
		height += spareY;
	}

	@Override
	public int width() {
		return width;
	}

	@Override
	public int height() {
		return height;
	}

	// ------------------------------------------------------------------ drawing

	@Override
	protected void draw(GuiGraphicsExtractor graphics, Font font) {
		if (width == 0 || height == 0) {
			return;
		}
		if (background.get()) {
			graphics.fill(coverX, coverY, coverX + coverW, coverY + coverH, BACKDROP);
		}
		boolean vertical = layout.get() == Layout.VERTICAL;
		boolean shadow = textShadow.get();
		boolean blinkOff = System.currentTimeMillis() / 400 % 2 == 0;
		for (int i = 0; i < COUNT; i++) {
			if (!drawn[i]) {
				continue;
			}
			int iconX = vertical ? (textOnLeft ? slotX[i] + slotW[i] - ICON : slotX[i]) : slotX[i] + (slotW[i] - ICON) / 2;
			int iconY = slotY[i];
			if (off[i]) {
				// Switched off: an empty box with the part's letter, only in the editor.
				graphics.outline(iconX, iconY, ICON, ICON, 0x60FFFFFF);
				graphics.text(font, PARTS[i].letter, iconX + (ICON - font.width(PARTS[i].letter)) / 2 + 1, iconY + 4, 0x90FFFFFF, false);
				continue;
			}
			ItemStack stack = stacks[i];
			if (!stack.isEmpty()) {
				if (!drawKept(graphics, i, iconX, iconY)) {
					// Shown in a slot of its own, as on the hotbar: the enchant glint's choice for slots applies.
					boolean before = EnchantGlint.inventory(true);
					try {
						graphics.item(stack, iconX, iconY);
					} finally {
						EnchantGlint.inventory(before);
					}
				}
			} else {
				graphics.outline(iconX, iconY, ICON, ICON, 0x40FFFFFF);
			}
			if (!countText[i].isEmpty()) {
				graphics.text(font, countText[i], iconX + ICON + 1 - countWidth[i], iconY + 9, 0xFFFFFFFF, true);
			}
			if (fraction[i] < 0f) {
				continue;
			}
			boolean warn = warning.get() && low(fraction[i], warnPercent.get());
			int color = warn ? warnColor.get() : colorByDurability.get() ? durabilityColor(fraction[i]) : textColor.get();
			if (warn && blinkOff) {
				color = color & 0x00FFFFFF | 0x59000000;
			}
			Durability how = style[i].get();
			if (how == Durability.BAR) {
				if (fraction[i] >= 1f) {
					// Nothing worn off: no bar, as the game shows none on a new item.
					continue;
				}
				int barX = iconX + 1;
				int barY = iconY + ICON - 2;
				graphics.fill(barX, barY, barX + 14, barY + 2, 0xFF000000);
				graphics.fill(barX, barY, barX + Math.max(1, Math.round(14 * fraction[i])), barY + 1, color);
			} else if (!text[i].isEmpty()) {
				int textX;
				int textY;
				if (vertical) {
					textX = textOnLeft ? iconX - TEXT_GAP - textWidth[i] : iconX + ICON + TEXT_GAP;
					textY = iconY + 4;
				} else {
					textX = slotX[i] + (slotW[i] - textWidth[i]) / 2;
					textY = iconY + ICON + 2;
				}
				graphics.text(font, text[i], textX, textY, color, shadow);
			}
		}
	}

	/**
	 * Draw a part's item from its model as worked out this tick, if there is one. Working
	 * out an item's model (which pieces, which textures, whether it glints) is nearly all
	 * of what drawing it costs, and what a slot holds only changes on a tick; the game
	 * does it again for every item every frame. False means draw it the game's way.
	 */
	private boolean drawKept(GuiGraphicsExtractor graphics, int i, int x, int y) {
		Minecraft minecraft = Minecraft.getInstance();
		// Only as the HUD in a world, unclipped. The editor and the previews go the game's way.
		if (editing || minecraft.level == null || minecraft.player == null || !Stacks.ready()
				|| !graphics.containsPointInScissor(Integer.MIN_VALUE / 2, Integer.MIN_VALUE / 2)) {
			return false;
		}
		ItemStack stack = stacks[i];
		if (models[i] == null || modelFor[i] != stack || modelTick[i] != lastTick || modelLevel != minecraft.level) {
			// A new one each time. The game's keeps a list of what the model was made from, to
			// tell one item's picture from another's, and only ever adds to it: one used twice
			// would look like a different item every tick.
			net.minecraft.client.renderer.item.TrackingItemStackRenderState model = new net.minecraft.client.renderer.item.TrackingItemStackRenderState();
			boolean before = EnchantGlint.inventory(true);
			try {
				minecraft.getItemModelResolver().updateForTopItem(model, stack, net.minecraft.world.item.ItemDisplayContext.GUI,
						minecraft.level, minecraft.player, 0);
			} catch (RuntimeException e) {
				// Whatever is wrong with this item, the game's own way reports it properly.
				models[i] = null;
				return false;
			} finally {
				EnchantGlint.inventory(before);
			}
			models[i] = model;
			modelFor[i] = stack;
			modelTick[i] = lastTick;
			modelLevel = minecraft.level;
		}
		((dev.glintclient.mixin.GuiGraphicsExtractorAccessor) graphics).glint$guiRenderState().addItem(
				new net.minecraft.client.renderer.state.gui.GuiItemRenderState(new org.joml.Matrix3x2f(graphics.pose()), models[i], x, y, null));
		return true;
	}

	// Each part's item model as last worked out, the stack and tick it was worked out for.
	private final net.minecraft.client.renderer.item.TrackingItemStackRenderState[] models =
			new net.minecraft.client.renderer.item.TrackingItemStackRenderState[COUNT];
	private final ItemStack[] modelFor = new ItemStack[COUNT];
	private final int[] modelTick = new int[COUNT];
	private Object modelLevel;

	// ------------------------------------------------------------ the HUD editor

	private int partAt(int x, int y) {
		for (int i = 0; i < COUNT; i++) {
			if (drawn[i] && x >= slotX[i] && x < slotX[i] + slotW[i] && y >= slotY[i] - 1 && y < slotY[i] + slotH[i] + 1) {
				return i;
			}
		}
		return -1;
	}

	@Override
	public String editHint() {
		return "Click an item to hide or show it";
	}

	@Override
	public boolean editClick(int x, int y) {
		int index = partAt(x, y);
		if (index < 0) {
			return false;
		}
		show[index].toggle();
		return true;
	}

	@Override
	public int[] part(String name) {
		for (Part part : PARTS) {
			int i = part.ordinal();
			if (part.id.equals(name) && drawn[i]) {
				return new int[] {slotX[i], slotY[i], slotW[i], slotH[i]};
			}
		}
		return null;
	}

	/** Whether a part's durability bar is drawn now: bar style, and something worn off. */
	public boolean barShown(String partId) {
		for (Part part : PARTS) {
			int i = part.ordinal();
			if (part.id.equals(partId)) {
				return drawn[i] && !off[i] && style[i].get() == Durability.BAR && fraction[i] >= 0f && fraction[i] < 1f;
			}
		}
		return false;
	}

	/** What is drawn, a part a line as "id:durability text:count", for the in-game test. */
	public String shown() {
		StringBuilder out = new StringBuilder();
		for (int i = 0; i < COUNT; i++) {
			if (drawn[i]) {
				if (out.length() > 0) {
					out.append('\n');
				}
				out.append(PARTS[i].id).append(':').append(off[i] ? "off" : text[i]).append(':').append(countText[i]);
			}
		}
		return out.toString();
	}
}
