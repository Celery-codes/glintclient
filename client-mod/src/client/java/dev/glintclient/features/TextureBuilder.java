package dev.glintclient.features;

import com.mojang.blaze3d.platform.InputConstants;
import dev.glintclient.config.ActionSetting;
import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.ChoiceSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.KeySetting;
import dev.glintclient.config.PoolSetting;
import dev.glintclient.config.Setting;
import dev.glintclient.feature.Category;
import dev.glintclient.hud.HudPosition;
import dev.glintclient.hud.HudPosition.AnchorX;
import dev.glintclient.hud.HudPosition.AnchorY;
import dev.glintclient.hud.TextHudElement;
import dev.glintclient.ui.Icon;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.HitResult;

import java.util.Random;

/**
 * Building with mixed textures without switching hotbar slots by hand. While it is on,
 * each block placed comes from a slot of the pool picked by weight, in turn, or along a
 * gradient.
 *
 * <p>All it does is select a hotbar slot, the moment before the game handles a use
 * click on a block ({@code MinecraftMixin}). The game then places from that slot as it
 * would after a press of its number key: the slot change and the placement go to the
 * server the ordinary way, in that order. The slot stays selected, so the block in
 * hand is the one just placed.
 */
public final class TextureBuilder extends TextHudElement {
	private static final int SLOTS = PoolSetting.SLOTS;

	private static TextureBuilder instance;

	{
		group("Building");
	}

	private final KeySetting key = setting(new KeySetting("key", "On/off key", "Turns the Texture Builder on and off while playing.", KeySetting.NONE));
	private final ActionSetting switchAction = setting(new ActionSetting(
			"switch", "Texture Builder", "The same as the key. It starts off each time the game does.", index -> toggle(Minecraft.getInstance()), "Turn on or off"));
	private final ChoiceSetting<TexturePool.Mode> mode = setting(new ChoiceSetting<>(
			"mode", "Mode",
			"Random picks a slot for every block, each as often as its weight. Cycle goes through the slots in order. Gradient shifts from the first slot of the pool to the last as you place.",
			TexturePool.Mode.RANDOM));
	private final FloatSetting gradientLength = setting(new FloatSetting(
			"gradient-length", "Gradient length", "How many blocks it takes to get from one end to the other.", 32f, 4f, 256f, 4f, " blocks"));
	private final ChoiceSetting<TexturePool.End> gradientEnd = setting(new ChoiceSetting<>("gradient-end", "At the end of a gradient", "", TexturePool.End.STAY));
	private final ActionSetting restartAction = setting(new ActionSetting(
			"restart", "Cycle and gradient", "Begin again from the first slot. Turning the builder on does the same.", index -> restart(), "Start over"));

	{
		group("Pool");
	}

	private final PoolSetting pool = setting(new PoolSetting(
			"pool", "Hotbar slots", "Which slots to place from, and how often each in Random mode. Only slots holding blocks count. Save a pool to load it again later."));

	{
		group("Restock");
	}

	private final BoolSetting restock = setting(new BoolSetting(
			"restock", "Refill a slot that runs out",
			"When the last block of a slot is placed, the same block is moved up from your inventory. That is an inventory click with no screen open, which a strict server may not like. Creative never runs out.",
			false));

	{
		group("Indicator");
	}

	private final BoolSetting showOff = setting(new BoolSetting("show-off", "Show while off", "Say \"OFF\" on the HUD instead of showing nothing.", false));

	private final TexturePool state = new TexturePool();
	private final Random random = new Random();
	private final boolean[] usable = new boolean[SLOTS];
	private boolean active;
	private KeyMapping mapping;
	/** The slot picked for the use click being handled, or -1. */
	private int pending = -1;
	private ItemStack before = ItemStack.EMPTY;
	private int beforeCount;
	private String line = "";
	private TexturePool.Mode lineMode;
	private boolean lineActive;
	private int placements;
	private int restocks;

	public TextureBuilder() {
		super("texture-builder", "Texture Builder", "Place from several hotbar slots at once: mixed, in turn or as a gradient.", Category.QOL, false,
				new HudPosition(AnchorX.CENTER, AnchorY.TOP, 0, 4, 1f), 1);
		instance = this;
	}

	public static TextureBuilder get() {
		return instance;
	}

	@Override
	public Icon icon() {
		return Icon.BUILDER;
	}

	// ------------------------------------------------------------- the key

	public KeySetting key() {
		return key;
	}

	public PoolSetting pool() {
		return pool;
	}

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

	@Override
	protected void settingChanged(Setting<?> setting) {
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

	// ----------------------------------------------------------- on and off

	public boolean active() {
		return active && isEnabled();
	}

	public TexturePool.Mode mode() {
		return mode.get();
	}

	/** Turn building on or off, and say so above the hotbar. */
	public void toggle(Minecraft minecraft) {
		active = !active;
		if (active) {
			restart();
		}
		pending = -1;
		if (minecraft.player != null) {
			minecraft.gui.hud.setOverlayMessage(Component.literal(text(active, mode.get())), false);
		}
	}

	/** Begin the cycle and the gradient again. */
	public void restart() {
		state.restart();
	}

	@Override
	public void tick(Minecraft minecraft) {
		if (minecraft.player == null && active) {
			// Left the world: off until asked for again.
			active = false;
			pending = -1;
		}
	}

	private static String text(boolean on, TexturePool.Mode mode) {
		return on ? "Texture Builder: ON (" + mode + ")" : "Texture Builder: OFF";
	}

	// ------------------------------------------------------------- placing

	/**
	 * The game is about to handle a use click. If it is on a block, and the slot in hand
	 * is one of the pool's, select the slot this block comes from.
	 */
	public void beforeUse(Minecraft minecraft) {
		pending = -1;
		LocalPlayer player = minecraft.player;
		if (!active() || player == null || minecraft.gameMode == null || minecraft.gameMode.isSpectator()
				|| minecraft.hitResult == null || minecraft.hitResult.getType() != HitResult.Type.BLOCK) {
			return;
		}
		Inventory inventory = player.getInventory();
		int selected = inventory.getSelectedSlot();
		if (selected < 0 || selected >= SLOTS || !pool.in(selected)) {
			// A tool, food, or a slot kept out of the pool: left to the player.
			return;
		}
		for (int slot = 0; slot < SLOTS; slot++) {
			usable[slot] = inventory.getItem(slot).getItem() instanceof BlockItem;
		}
		if (!usable[selected]) {
			return;
		}
		int pick = state.pick(mode.get(), pool, usable, Math.round(gradientLength.get()), gradientEnd.get(), random::nextDouble);
		if (pick < 0) {
			return;
		}
		if (pick != selected) {
			inventory.setSelectedSlot(pick);
		}
		pending = pick;
		before = inventory.getItem(pick).copy();
		beforeCount = before.getCount();
	}

	/** What the game's use click on a block came to. A block placed moves the cycle and gradient on, and may empty its slot. */
	public void afterUse(Minecraft minecraft, InteractionHand hand, InteractionResult result) {
		int slot = pending;
		LocalPlayer player = minecraft.player;
		if (slot < 0 || hand != InteractionHand.MAIN_HAND || player == null) {
			return;
		}
		pending = -1;
		ItemStack now = player.getInventory().getItem(slot);
		// With blocks that run out, one fewer is a block placed; in creative the game's answer has to do.
		boolean placed = result.consumesAction() && (player.hasInfiniteMaterials() || now.getCount() < beforeCount);
		if (!placed) {
			return;
		}
		placements++;
		state.placed(slot);
		if (restock.get() && now.isEmpty() && !player.hasInfiniteMaterials()) {
			refill(minecraft, player, slot, before);
		}
	}

	/** Move the same block up from the inventory into an emptied hotbar slot, as a number-key press over it would. */
	private void refill(Minecraft minecraft, LocalPlayer player, int slot, ItemStack wanted) {
		if (player.containerMenu != player.inventoryMenu) {
			return;
		}
		Inventory inventory = player.getInventory();
		for (int index = SLOTS; index < Inventory.INVENTORY_SIZE; index++) {
			if (ItemStack.isSameItemSameComponents(inventory.getItem(index), wanted)) {
				// In the player's own inventory screen, a slot of the main inventory has the number it has in the inventory.
				minecraft.gameMode.handleContainerInput(player.inventoryMenu.containerId, index, slot, ContainerInput.SWAP, player);
				restocks++;
				return;
			}
		}
	}

	// ------------------------------------------------------------- the HUD

	@Override
	protected void update(Minecraft minecraft) {
		boolean on = active();
		boolean editing = minecraft.player == null || dev.glintclient.hud.HudManager.showingOff(minecraft);
		if (!on && !showOff.get() && !editing) {
			setLineCount(0);
			return;
		}
		// In the editor, with it off, the line it would show stands in.
		boolean shownOn = on || editing && !showOff.get();
		TexturePool.Mode shownMode = mode.get();
		if (shownOn != lineActive || shownMode != lineMode || line.isEmpty()) {
			lineActive = shownOn;
			lineMode = shownMode;
			line = text(shownOn, shownMode);
		}
		setLine(0, line);
		setLineCount(1);
	}

	@Override
	public int width() {
		return shownLines() == 0 ? 0 : super.width();
	}

	@Override
	public int height() {
		return shownLines() == 0 ? 0 : super.height();
	}

	private int shownLines() {
		Minecraft minecraft = Minecraft.getInstance();
		boolean editing = minecraft.player == null || dev.glintclient.hud.HudManager.showingOff(minecraft);
		return active() || showOff.get() || editing ? 1 : 0;
	}

	// --------------------------------------------------------------- tests

	/** What the HUD line says, or nothing while it isn't shown. */
	public String shown() {
		return shownLines() == 0 ? "" : line;
	}

	/** How many blocks it has counted as placed. */
	public int placements() {
		return placements;
	}

	public int restocks() {
		return restocks;
	}

	/** Use this seed for the random picks from now on. */
	public void seed(long seed) {
		random.setSeed(seed);
	}
}
