package dev.glintclient.config;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * A list the player makes: rules that match text (hide these messages, highlight these
 * words), optionally each with a second text (replace this with that). The menu shows it
 * as lines that can be added, edited and removed.
 *
 * <p>The setting's own value is just a counter that goes up with every change.
 */
public final class RulesSetting extends Setting<Integer> {
	public static final int MAX_RULES = 64;
	public static final int MAX_TEXT = 128;

	/** How a rule's text is compared with a message. Letter case never matters, except in a regex. */
	public enum Kind {
		CONTAINS("Contains"),
		STARTS_WITH("Starts with"),
		REGEX("Regex");

		public final String label;

		Kind(String label) {
			this.label = label;
		}

		static Kind named(String name) {
			for (Kind kind : values()) {
				if (kind.name().equalsIgnoreCase(name)) {
					return kind;
				}
			}
			return CONTAINS;
		}
	}

	/** One line of the list. Unchanging: an edit makes a new one. */
	public static final class Rule {
		public final Kind kind;
		public final String text;
		/** The second text, empty where the list has no second column. */
		public final String extra;
		/** What the rule belongs to (a chat tab), empty where the list has no names. */
		public final String name;
		/** Null for an empty text or a regex that doesn't compile: such a rule matches nothing. */
		private final Pattern pattern;

		public Rule(Kind kind, String text, String extra) {
			this(kind, text, extra, "");
		}

		public Rule(Kind kind, String text, String extra, String name) {
			this.kind = kind == null ? Kind.CONTAINS : kind;
			this.text = clip(text);
			this.extra = clip(extra);
			this.name = clip(name).strip();
			this.pattern = compile(this.kind, this.text);
		}

		private static String clip(String text) {
			if (text == null) {
				return "";
			}
			return text.length() > MAX_TEXT ? text.substring(0, MAX_TEXT) : text;
		}

		private static Pattern compile(Kind kind, String text) {
			if (text.isEmpty()) {
				return null;
			}
			int anyCase = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
			try {
				return switch (kind) {
					case CONTAINS -> Pattern.compile(Pattern.quote(text), anyCase);
					case STARTS_WITH -> Pattern.compile("^" + Pattern.quote(text), anyCase);
					case REGEX -> Pattern.compile(text);
				};
			} catch (PatternSyntaxException e) {
				return null;
			}
		}

		/** False for a regex that can't be used, so the menu can point it out. */
		public boolean valid() {
			return pattern != null || text.isEmpty();
		}

		public boolean matches(String message) {
			return pattern != null && pattern.matcher(message).find();
		}

		/** Add where this rule matches in a message, as start and end pairs. */
		public void ranges(String message, List<int[]> out) {
			if (pattern == null) {
				return;
			}
			Matcher matcher = pattern.matcher(message);
			while (matcher.find()) {
				if (matcher.end() > matcher.start()) {
					out.add(new int[] {matcher.start(), matcher.end()});
				}
			}
		}
	}

	private final boolean kinds;
	private final String textHint;
	private final String extraHint;
	private final String nameHint;
	private final List<Rule> rules = new ArrayList<>();

	/**
	 * @param kinds     whether each rule chooses how it matches; if not, every rule is "contains"
	 * @param textHint  what the text is, shown in an empty box
	 * @param extraHint what the second text is, or null for a list without one
	 */
	public RulesSetting(String id, String name, String description, boolean kinds, String textHint, String extraHint) {
		this(id, name, description, kinds, textHint, extraHint, null);
	}

	/** @param nameHint what a rule's name is (rules with one name belong together), or null for a list without names */
	public RulesSetting(String id, String name, String description, boolean kinds, String textHint, String extraHint, String nameHint) {
		super(id, name, description, 0);
		this.kinds = kinds;
		this.textHint = textHint;
		this.extraHint = extraHint;
		this.nameHint = nameHint;
	}

	public boolean hasNames() {
		return nameHint != null;
	}

	public String nameHint() {
		return nameHint == null ? "" : nameHint;
	}

	/** The names in use, in the order they first appear. */
	public List<String> names() {
		List<String> names = new ArrayList<>();
		for (Rule rule : rules) {
			if (!rule.name.isEmpty() && indexOfName(names, rule.name) < 0) {
				names.add(rule.name);
			}
		}
		return names;
	}

	private static int indexOfName(List<String> names, String name) {
		for (int i = 0; i < names.size(); i++) {
			if (names.get(i).equalsIgnoreCase(name)) {
				return i;
			}
		}
		return -1;
	}

	/** Whether any rule with this name matches the message. */
	public boolean matchesNamed(String name, String message) {
		for (int i = 0; i < rules.size(); i++) {
			Rule rule = rules.get(i);
			if (rule.name.equalsIgnoreCase(name) && rule.matches(message)) {
				return true;
			}
		}
		return false;
	}

	/** The first second-text given for this name, or empty. */
	public String extraOf(String name) {
		for (Rule rule : rules) {
			if (rule.name.equalsIgnoreCase(name) && !rule.extra.isBlank()) {
				return rule.extra;
			}
		}
		return "";
	}

	public int add(Kind kind, String text, String extra, String name) {
		if (full()) {
			return -1;
		}
		rules.add(new Rule(kinds ? kind : Kind.CONTAINS, text, extra, hasNames() ? name : ""));
		bump();
		return rules.size() - 1;
	}

	public void setName(int index, String name) {
		Rule old = rules.get(index);
		replace(index, new Rule(old.kind, old.text, old.extra, name));
	}

	public boolean hasKinds() {
		return kinds;
	}

	public boolean hasExtra() {
		return extraHint != null;
	}

	public String textHint() {
		return textHint;
	}

	public String extraHint() {
		return extraHint == null ? "" : extraHint;
	}

	public List<Rule> rules() {
		return Collections.unmodifiableList(rules);
	}

	public boolean full() {
		return rules.size() >= MAX_RULES;
	}

	/** Add an empty rule at the end. Returns its index, or -1 if the list is full. */
	public int add() {
		return add(Kind.CONTAINS, "", "");
	}

	public int add(Kind kind, String text, String extra) {
		if (full()) {
			return -1;
		}
		rules.add(new Rule(kinds ? kind : Kind.CONTAINS, text, extra));
		bump();
		return rules.size() - 1;
	}

	public void remove(int index) {
		if (index >= 0 && index < rules.size()) {
			rules.remove(index);
			bump();
		}
	}

	public void setKind(int index, Kind kind) {
		replace(index, new Rule(kind, rules.get(index).text, rules.get(index).extra, rules.get(index).name));
	}

	public void setText(int index, String text) {
		replace(index, new Rule(rules.get(index).kind, text, rules.get(index).extra, rules.get(index).name));
	}

	public void setExtra(int index, String extra) {
		replace(index, new Rule(rules.get(index).kind, rules.get(index).text, extra, rules.get(index).name));
	}

	private void replace(int index, Rule rule) {
		Rule old = rules.get(index);
		if (old.kind != rule.kind || !old.text.equals(rule.text) || !old.extra.equals(rule.extra) || !old.name.equals(rule.name)) {
			rules.set(index, rule);
			bump();
		}
	}

	private void bump() {
		// Never back to zero, which means "reset".
		set(get() == Integer.MAX_VALUE ? 1 : get() + 1);
	}

	/** Whether any rule matches this message. */
	public boolean matchesAny(String message) {
		for (int i = 0; i < rules.size(); i++) {
			if (rules.get(i).matches(message)) {
				return true;
			}
		}
		return false;
	}

	@Override
	protected Integer sanitize(Integer candidate) {
		// Zero is the default value: a reset, which empties the list.
		if (candidate == null || candidate == 0) {
			rules.clear();
			return 0;
		}
		return candidate;
	}

	@Override
	public JsonElement toJson() {
		JsonArray json = new JsonArray();
		for (Rule rule : rules) {
			JsonObject one = new JsonObject();
			if (kinds) {
				one.addProperty("kind", rule.kind.name().toLowerCase(java.util.Locale.ROOT));
			}
			one.addProperty("text", rule.text);
			if (hasExtra()) {
				one.addProperty("extra", rule.extra);
			}
			if (hasNames()) {
				one.addProperty("name", rule.name);
			}
			json.add(one);
		}
		return json;
	}

	@Override
	public void fromJson(JsonElement json) {
		if (json == null || !json.isJsonArray()) {
			return;
		}
		rules.clear();
		for (JsonElement element : json.getAsJsonArray()) {
			if (!element.isJsonObject() || rules.size() >= MAX_RULES) {
				continue;
			}
			JsonObject one = element.getAsJsonObject();
			String text = string(one, "text");
			if (text == null) {
				continue;
			}
			String kind = string(one, "kind");
			String extra = string(one, "extra");
			rules.add(new Rule(kinds && kind != null ? Kind.named(kind) : Kind.CONTAINS, text, hasExtra() ? extra : "",
					hasNames() ? string(one, "name") : ""));
		}
		bump();
	}

	private static String string(JsonObject json, String key) {
		JsonElement value = json.get(key);
		return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() ? value.getAsString() : null;
	}
}
