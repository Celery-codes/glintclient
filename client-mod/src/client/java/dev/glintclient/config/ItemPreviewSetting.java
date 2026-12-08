package dev.glintclient.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import net.minecraft.world.item.ItemStack;

import java.util.function.Supplier;

/**
 * Not a value but a look at one: an item drawn large in the settings page, as the game
 * draws it with the settings around it as they are. Nothing about it is saved.
 */
public final class ItemPreviewSetting extends Setting<Integer> {
	private final Supplier<ItemStack> stack;

	public ItemPreviewSetting(String id, String name, String description, Supplier<ItemStack> stack) {
		super(id, name, description, 0);
		this.stack = stack;
		notPersisted();
	}

	/** The item to draw. */
	public ItemStack stack() {
		return stack.get();
	}

	@Override
	public JsonElement toJson() {
		return JsonNull.INSTANCE;
	}

	@Override
	public void fromJson(JsonElement json) {
	}
}
