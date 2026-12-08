package dev.glintclient.features;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Items made for show: samples in the HUD editor, previews, icons. The game cannot make an
 * item until its components are bound, which happens some time after the first screen is
 * drawn (later still with a mod that removes the loading screen), and making one before
 * then crashes the game. Everything that makes an item outside a world asks here first.
 */
public final class Stacks {
	private Stacks() {
	}

	/** Whether the game can make items yet. */
	public static boolean ready() {
		return Items.DIAMOND_SWORD.builtInRegistryHolder().areComponentsBound();
	}

	/** Whether this item can be made yet. */
	public static boolean ready(Item item) {
		return item.builtInRegistryHolder().areComponentsBound();
	}

	/** One of the item, or nothing while the game cannot make it yet. */
	public static ItemStack of(Item item) {
		return ready(item) ? new ItemStack(item) : ItemStack.EMPTY;
	}

	/** What the item is called; the plain name while the game cannot make it yet. */
	public static Component name(Item item) {
		return ready(item) ? item.getName(new ItemStack(item)) : Component.translatable(item.getDescriptionId());
	}
}
