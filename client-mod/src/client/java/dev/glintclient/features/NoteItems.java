package dev.glintclient.features;

import dev.glintclient.notes.Breakdown;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.display.RecipeDisplay;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import net.minecraft.world.item.crafting.display.ShapedCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.ShapelessCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What the notes overlay asks of the game about items: how many of one the player
 * carries, which item a name means, and which crafting recipes are known.
 */
public final class NoteItems {
	/** Where the recipes for a breakdown came from. */
	public enum Source {
		/** Singleplayer: every recipe of the world. */
		WORLD,
		/** A server: the recipes the recipe book has been sent, which are the ones unlocked. */
		RECIPE_BOOK
	}

	/** For the in-game test, which has no server to join: use the recipe book as on a server. */
	public static boolean pretendServer;

	private final Map<Item, Integer> carried = new HashMap<>();
	private int carriedAt = -1;
	private Object carriedBy;

	private final List<Item> items = new ArrayList<>();
	private final List<String> names = new ArrayList<>();
	private final Map<String, Item> byName = new HashMap<>();
	private String namesLanguage;

	private Map<String, List<Breakdown.Recipe>> recipes = Map.of();
	private Source source = Source.WORLD;
	private Object recipesFor;
	private Source builtFrom;
	private int recipeCount = -1;

	// ----------------------------------------------------------- inventory

	/** Something that goes up whenever the player's inventory changes, so what is drawn from it knows when to look again. */
	public int inventoryVersion(Minecraft minecraft) {
		return minecraft.player == null ? -1 : minecraft.player.getInventory().getTimesChanged();
	}

	/** How many of an item the player carries: main inventory, hotbar, armor and off hand. Counted again only when the inventory changed. */
	public long have(Minecraft minecraft, String itemId) {
		if (minecraft.player == null || itemId.isEmpty()) {
			return 0;
		}
		Inventory inventory = minecraft.player.getInventory();
		if (carriedBy != minecraft.player || carriedAt != inventory.getTimesChanged()) {
			carriedBy = minecraft.player;
			carriedAt = inventory.getTimesChanged();
			carried.clear();
			for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
				ItemStack stack = inventory.getItem(slot);
				if (!stack.isEmpty()) {
					carried.merge(stack.getItem(), stack.getCount(), Integer::sum);
				}
			}
		}
		Item item = item(itemId);
		return item == null ? 0 : carried.getOrDefault(item, 0);
	}

	// --------------------------------------------------------------- names

	/** The item with this id, or null. */
	public static Item item(String id) {
		Identifier identifier = Identifier.tryParse(id);
		if (identifier == null) {
			return null;
		}
		Item item = BuiltInRegistries.ITEM.getOptional(identifier).orElse(null);
		return item == Items.AIR ? null : item;
	}

	public static String id(Item item) {
		return BuiltInRegistries.ITEM.getKey(item).toString();
	}

	/** What an item is called, or its id if there is no such item. */
	public static String label(String id) {
		Item item = item(id);
		return item == null ? id : Stacks.name(item).getString();
	}

	/** The biggest stack an item makes; 64 for an id that is no item. */
	public static int stackSize(String id) {
		Item item = item(id);
		return item == null ? 64 : item.getDefaultMaxStackSize();
	}

	private void names(Minecraft minecraft) {
		String language = minecraft.options.languageCode;
		if (language.equals(namesLanguage) && !items.isEmpty()) {
			return;
		}
		namesLanguage = language;
		items.clear();
		names.clear();
		byName.clear();
		for (Item item : BuiltInRegistries.ITEM) {
			if (item == Items.AIR) {
				continue;
			}
			String name = Stacks.name(item).getString().toLowerCase(Locale.ROOT);
			items.add(item);
			names.add(name);
			// Two items with one name: the first registered keeps it.
			byName.putIfAbsent(name, item);
		}
	}

	/**
	 * The items whose name has the text in it, names that start with it first, then by
	 * name. Also finds an item by its id.
	 */
	public List<Item> search(Minecraft minecraft, String text, int most) {
		List<Item> found = new ArrayList<>();
		String wanted = text.strip().toLowerCase(Locale.ROOT);
		if (wanted.isEmpty()) {
			return found;
		}
		names(minecraft);
		// The id is tried as well, with its underscores typed as spaces: "iron block" finds Block of Iron.
		String asId = wanted.replace(' ', '_');
		for (int pass = 0; pass < 2 && found.size() < most; pass++) {
			for (int i = 0; i < items.size() && found.size() < most; i++) {
				String name = names.get(i);
				String id = id(items.get(i));
				String path = id.substring(id.indexOf(':') + 1);
				boolean starts = name.startsWith(wanted) || path.startsWith(asId);
				boolean matches = starts || name.contains(wanted) || id.contains(asId);
				if (matches && starts == (pass == 0)) {
					found.add(items.get(i));
				}
			}
		}
		return found;
	}

	/** The item a name means: the name as the game shows it, or an id with or without "minecraft:". Null if none. */
	public Item named(Minecraft minecraft, String name) {
		names(minecraft);
		String wanted = name.strip().toLowerCase(Locale.ROOT);
		Item item = byName.get(wanted);
		if (item != null) {
			return item;
		}
		String asId = wanted.replace(' ', '_');
		return item(asId.contains(":") ? asId : "minecraft:" + asId);
	}

	// ------------------------------------------------------------- recipes

	public Source source() {
		return source;
	}

	/** How many crafting recipes are known. */
	public int recipeCount() {
		return recipeCount;
	}

	/**
	 * The crafting recipes known right now, by the item each makes. In singleplayer these
	 * are the world's; on a server, the ones the recipe book was sent. Put together again
	 * when the world or the number of recipes changes.
	 */
	public Map<String, List<Breakdown.Recipe>> recipes(Minecraft minecraft) {
		if (minecraft.level == null || minecraft.player == null) {
			return Map.of();
		}
		IntegratedServer server = pretendServer ? null : minecraft.getSingleplayerServer();
		List<RecipeDisplay> displays = new ArrayList<>();
		List<String> ids = new ArrayList<>();
		if (server != null) {
			source = Source.WORLD;
			if (recipesFor == minecraft.level && recipeCount >= 0 && builtFrom == Source.WORLD) {
				return recipes;
			}
			for (RecipeHolder<?> holder : server.getRecipeManager().getRecipes()) {
				for (RecipeDisplay display : holder.value().display()) {
					displays.add(display);
					ids.add(holder.id().identifier().toString());
				}
			}
		} else {
			source = Source.RECIPE_BOOK;
			int known = 0;
			for (RecipeCollection collection : minecraft.player.getRecipeBook().getCollections()) {
				known += collection.getRecipes().size();
			}
			if (recipesFor == minecraft.level && known == recipeCount && builtFrom == Source.RECIPE_BOOK) {
				return recipes;
			}
			int number = 0;
			for (RecipeCollection collection : minecraft.player.getRecipeBook().getCollections()) {
				for (RecipeDisplayEntry entry : collection.getRecipes()) {
					displays.add(entry.display());
					ids.add(String.format(Locale.ROOT, "book:%05d", number++));
				}
			}
		}
		ContextMap context = SlotDisplayContext.fromLevel(minecraft.level);
		Map<String, List<Breakdown.Recipe>> built = new HashMap<>();
		int count = 0;
		for (int i = 0; i < displays.size(); i++) {
			Breakdown.Recipe recipe = recipe(displays.get(i), ids.get(i), context);
			if (recipe != null) {
				String made = recipe.id().substring(recipe.id().indexOf('>') + 1);
				built.computeIfAbsent(made, key -> new ArrayList<>()).add(new Breakdown.Recipe(recipe.id().substring(0, recipe.id().indexOf('>')), recipe.makes(), recipe.ingredients()));
				count++;
			}
		}
		recipes = built;
		builtFrom = source;
		recipesFor = minecraft.level;
		recipeCount = server != null ? count : displays.size();
		return recipes;
	}

	/** A crafting recipe from what the game shows of it; its id carries the item made after a ">". Null for anything that is not crafting. */
	private static Breakdown.Recipe recipe(RecipeDisplay display, String id, ContextMap context) {
		List<SlotDisplay> slots;
		if (display instanceof ShapedCraftingRecipeDisplay shaped) {
			slots = shaped.ingredients();
		} else if (display instanceof ShapelessCraftingRecipeDisplay shapeless) {
			slots = shapeless.ingredients();
		} else {
			return null;
		}
		ItemStack result = display.result().resolveForFirstStack(context);
		if (result.isEmpty()) {
			return null;
		}
		Map<String, Integer> ingredients = new LinkedHashMap<>();
		for (SlotDisplay slot : slots) {
			// A slot that takes any of several items (any planks) counts as the first of them.
			ItemStack first = slot.resolveForFirstStack(context);
			if (!first.isEmpty()) {
				ingredients.merge(id(first.getItem()), 1, Integer::sum);
			}
		}
		if (ingredients.isEmpty()) {
			return null;
		}
		return new Breakdown.Recipe(id + ">" + id(result.getItem()), result.getCount(), ingredients);
	}
}
