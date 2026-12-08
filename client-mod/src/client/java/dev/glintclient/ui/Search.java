package dev.glintclient.ui;

import dev.glintclient.config.Setting;
import dev.glintclient.feature.Feature;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/** The menu's search: finds features, and individual settings inside any feature. */
public final class Search {
	public record SettingHit(Feature feature, Setting<?> setting) {
	}

	private Search() {
	}

	/** Lower-cased words of the query. Every word has to appear for something to match. */
	static String[] words(String query) {
		String trimmed = query.trim().toLowerCase(Locale.ROOT);
		return trimmed.isEmpty() ? new String[0] : trimmed.split("\\s+");
	}

	static boolean matches(String[] words, String... fields) {
		String haystack = String.join(" ", fields).toLowerCase(Locale.ROOT);
		for (String word : words) {
			if (!haystack.contains(word)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Whether a setting answers a query. Its owner's name counts too, so "fps color"
	 * finds FPS's text color. But a query that is just the owner's name ("fps")
	 * shouldn't list all its settings: the owner itself is already in the results.
	 */
	static boolean settingMatches(String[] words, Setting<?> setting, String owner) {
		if (words.length == 0) {
			return false;
		}
		boolean own = matches(words, setting.name(), setting.description());
		boolean withOwner = matches(words, setting.name(), setting.description(), owner) && !matches(words, owner);
		return own || withOwner;
	}

	/** Features that pass {@code filter} and whose name, description or category match. */
	public static List<Feature> features(List<Feature> all, String query, Predicate<Feature> filter) {
		String[] words = words(query);
		List<Feature> found = new ArrayList<>();
		for (Feature feature : all) {
			if (!filter.test(feature)) {
				continue;
			}
			if (matches(words, feature.name, feature.description, feature.category.label)) {
				found.add(feature);
			}
		}
		return found;
	}

	/**
	 * Settings whose own name or description match. An empty query matches nothing here:
	 * listing every setting of every feature isn't a search result.
	 */
	public static List<SettingHit> settings(List<Feature> all, String query) {
		String[] words = words(query);
		List<SettingHit> found = new ArrayList<>();
		if (words.length == 0) {
			return found;
		}
		for (Feature feature : all) {
			for (Setting<?> setting : feature.settings()) {
				if (settingMatches(words, setting, feature.name)) {
					found.add(new SettingHit(feature, setting));
				}
			}
		}
		return found;
	}
}
