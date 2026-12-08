package dev.glintclient.notes;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * What an item is made of, all the way down: the raw materials for a number of it,
 * worked out from crafting recipes. Free of game classes; items are their ids.
 *
 * <p>An item is raw when no recipe for it is known, or when it is the unit something is
 * packed from: nine iron ingots come out of an iron block and the block is made of nine
 * ingots, so the block is ingots and the ingot is raw. What is left over at each step (four planks
 * from a log when two were needed) is kept and used before more is crafted.
 */
public final class Breakdown {
	/** One way to craft an item: how many it makes, and how many of what goes in. */
	public record Recipe(String id, int makes, Map<String, Integer> ingredients) {
	}

	/** What a number of an item comes down to. */
	public record Result(Map<String, Long> raw, Map<String, Long> leftovers, int crafts, boolean top) {
		/** Whether the item itself could be broken down at all. */
		public boolean brokenDown() {
			return top;
		}
	}

	private static final int MAX_DEPTH = 24;

	private final Function<String, List<Recipe>> recipes;
	private final Map<String, Recipe> chosen = new HashMap<>();
	private final Set<String> noWay = new HashSet<>();

	/** @param recipes the recipes that make an item, or an empty list */
	public Breakdown(Function<String, List<Recipe>> recipes) {
		this.recipes = recipes;
	}

	/** The raw materials for a number of an item, most needed first. */
	public Result of(String item, long amount) {
		Map<String, Long> raw = new LinkedHashMap<>();
		Map<String, Long> spare = new HashMap<>();
		int[] crafts = {0};
		boolean top = recipe(item, new HashSet<>()) != null;
		need(item, Math.max(0, amount), raw, spare, crafts, new HashSet<>(), 0);
		List<Map.Entry<String, Long>> sorted = new ArrayList<>(raw.entrySet());
		sorted.sort(Map.Entry.<String, Long>comparingByValue(Comparator.reverseOrder()).thenComparing(Map.Entry.comparingByKey()));
		Map<String, Long> ordered = new LinkedHashMap<>();
		for (Map.Entry<String, Long> entry : sorted) {
			ordered.put(entry.getKey(), entry.getValue());
		}
		Map<String, Long> left = new LinkedHashMap<>();
		spare.entrySet().stream().filter(entry -> entry.getValue() > 0).sorted(Map.Entry.comparingByKey())
				.forEach(entry -> left.put(entry.getKey(), entry.getValue()));
		return new Result(ordered, left, crafts[0], top);
	}

	private void need(String item, long amount, Map<String, Long> raw, Map<String, Long> spare, int[] crafts, Set<String> making, int depth) {
		if (amount <= 0) {
			return;
		}
		long have = spare.getOrDefault(item, 0L);
		if (have > 0) {
			long used = Math.min(have, amount);
			spare.put(item, have - used);
			amount -= used;
			if (amount == 0) {
				return;
			}
		}
		Recipe recipe = depth >= MAX_DEPTH ? null : recipe(item, making);
		if (recipe == null) {
			raw.merge(item, amount, Long::sum);
			return;
		}
		long times = (amount + recipe.makes() - 1) / recipe.makes();
		crafts[0] += (int) Math.min(Integer.MAX_VALUE - crafts[0], times);
		long over = times * recipe.makes() - amount;
		if (over > 0) {
			spare.merge(item, over, Long::sum);
		}
		making.add(item);
		for (Map.Entry<String, Integer> ingredient : recipe.ingredients().entrySet()) {
			need(ingredient.getKey(), times * ingredient.getValue(), raw, spare, crafts, making, depth + 1);
		}
		making.remove(item);
	}

	/**
	 * The recipe to make an item with, or null if it is raw. Of several, the one named
	 * after the item is taken first (the game's own main recipe), then the shortest name.
	 * A recipe is no use if making one of its ingredients needs the item again.
	 */
	private Recipe recipe(String item, Set<String> making) {
		if (making.contains(item) || noWay.contains(item)) {
			return null;
		}
		Recipe known = chosen.get(item);
		if (known != null) {
			return known;
		}
		List<Recipe> ways = new ArrayList<>(recipes.apply(item));
		String plain = item.substring(item.indexOf(':') + 1);
		ways.sort(Comparator.<Recipe, Boolean>comparing(way -> !way.id().substring(way.id().indexOf(':') + 1).equals(plain))
				.thenComparing(way -> way.id().length()).thenComparing(Recipe::id));
		// Something that comes out of unpacking (nine ingots from a block) is the unit the packed thing
		// is made of: none of the recipes that pack and unpack it is a way to get it.
		boolean unit = false;
		for (Recipe way : ways) {
			unit |= unpacks(item, way);
		}
		for (Recipe way : ways) {
			if (way.makes() > 0 && !way.ingredients().isEmpty() && !way.ingredients().containsKey(item) && !(unit && undoes(item, way))) {
				chosen.put(item, way);
				return way;
			}
		}
		noWay.add(item);
		return null;
	}

	/** Whether a recipe has an ingredient that is itself crafted from the item: the two pack and unpack the same thing. */
	private boolean undoes(String item, Recipe way) {
		for (String ingredient : way.ingredients().keySet()) {
			for (Recipe back : recipes.apply(ingredient)) {
				if (back.ingredients().containsKey(item)) {
					return true;
				}
			}
		}
		return false;
	}

	/** Whether a recipe unpacks: it gives more of the item than it takes of something that is crafted from the item. */
	private boolean unpacks(String item, Recipe way) {
		for (Map.Entry<String, Integer> ingredient : way.ingredients().entrySet()) {
			if (way.makes() <= ingredient.getValue()) {
				continue;
			}
			for (Recipe back : recipes.apply(ingredient.getKey())) {
				if (back.ingredients().containsKey(item)) {
					return true;
				}
			}
		}
		return false;
	}
}
