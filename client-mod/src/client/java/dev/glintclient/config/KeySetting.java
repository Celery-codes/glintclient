package dev.glintclient.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * A key or mouse button, optionally with modifiers held with it: {@code alt+key.mouse.left}
 * is Alt and the left mouse button. The last part is the game's own name for the key
 * ({@code key.keyboard.right.shift}), which is what the game writes to its options file;
 * the parts before it are {@code ctrl}, {@code shift} or {@code alt}, either side counting.
 * {@link #NONE} means nothing is bound.
 *
 * <p>The game's own key binding only knows one key, so a feature gives it {@link #main()}
 * and asks {@link #pressed} or {@link #held} instead of the binding directly; those add
 * the modifiers. A binding without modifiers works whatever else is held, so a key used
 * while sprinting with Ctrl still works.
 */
public final class KeySetting extends Setting<String> {
	public static final String NONE = "key.keyboard.unknown";

	public enum Modifier {
		CTRL("ctrl", "Ctrl", InputConstants.KEY_LCONTROL, InputConstants.KEY_RCONTROL),
		SHIFT("shift", "Shift", InputConstants.KEY_LSHIFT, InputConstants.KEY_RSHIFT),
		ALT("alt", "Alt", InputConstants.KEY_LALT, InputConstants.KEY_RALT);

		private final String token;
		private final String label;
		private final int left;
		private final int right;

		Modifier(String token, String label, int left, int right) {
			this.token = token;
			this.label = label;
			this.left = left;
			this.right = right;
		}

		public String label() {
			return label;
		}

		/** Whether this is one of the keys of this modifier. */
		public boolean is(int keyCode) {
			return keyCode == left || keyCode == right;
		}

		/** Whether either of its keys is held now. */
		public boolean held() {
			return InputConstants.isKeyDown(left) || InputConstants.isKeyDown(right);
		}

		/** The modifier a key is, or null for any other key. */
		public static Modifier of(int keyCode) {
			for (Modifier modifier : values()) {
				if (modifier.is(keyCode)) {
					return modifier;
				}
			}
			return null;
		}

		static Modifier ofToken(String token) {
			for (Modifier modifier : values()) {
				if (modifier.token.equals(token)) {
					return modifier;
				}
			}
			return null;
		}
	}

	public KeySetting(String id, String name, String description, String defaultValue) {
		super(id, name, description, defaultValue);
	}

	/** A binding of these modifiers and this key, written the way the setting keeps it. */
	public static String combine(Set<Modifier> modifiers, String key) {
		if (key == null || key.isBlank() || NONE.equals(key)) {
			return NONE;
		}
		StringBuilder out = new StringBuilder();
		// Always in the same order, so the same combination is always the same text.
		for (Modifier modifier : Modifier.values()) {
			if (modifiers.contains(modifier)) {
				out.append(modifier.token).append('+');
			}
		}
		return out.append(key).toString();
	}

	public boolean isBound() {
		return !NONE.equals(get());
	}

	/** The key itself, without modifiers: what the game's binding is set to. */
	public String main() {
		String value = get();
		int plus = value.lastIndexOf('+');
		return plus < 0 ? value : value.substring(plus + 1);
	}

	/** The modifiers that must be held with the key. Empty for a plain key. */
	public Set<Modifier> modifiers() {
		return modifiersOf(get());
	}

	private static Set<Modifier> modifiersOf(String value) {
		Set<Modifier> modifiers = EnumSet.noneOf(Modifier.class);
		String[] parts = value.split("\\+");
		for (int i = 0; i < parts.length - 1; i++) {
			Modifier modifier = Modifier.ofToken(parts[i].trim().toLowerCase(Locale.ROOT));
			if (modifier != null) {
				modifiers.add(modifier);
			}
		}
		return modifiers;
	}

	/** Whether every modifier of the binding is held. True for a plain key. */
	public boolean modifiersHeld() {
		for (Modifier modifier : modifiers()) {
			if (!modifier.held()) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Take the key the game's binding has now, in case it was changed in the game's
	 * Controls screen. The modifiers stay while the key is the same; a different key
	 * there is a new binding, so they go.
	 */
	public void adoptMain(String gameKey) {
		if (!gameKey.equals(main())) {
			set(gameKey);
		}
	}

	/** Whether the binding was pressed since last asked: its key, with its modifiers held. Uses up the key's presses. */
	public boolean pressed(KeyMapping mapping) {
		boolean pressed = false;
		while (mapping.consumeClick()) {
			pressed = true;
		}
		return pressed && modifiersHeld();
	}

	/** Whether the binding's key and its modifiers are all held now. */
	public boolean held(KeyMapping mapping) {
		return mapping.isDown() && modifiersHeld();
	}

	/**
	 * The binding in words, such as "Alt + Left Button".
	 *
	 * @param keyName the game's name for a key, from its key name
	 */
	public String describe(UnaryOperator<String> keyName) {
		if (!isBound()) {
			return "Not Bound";
		}
		List<String> parts = new ArrayList<>();
		for (Modifier modifier : modifiers()) {
			parts.add(modifier.label());
		}
		parts.add(keyName.apply(main()));
		return String.join(" + ", parts);
	}

	@Override
	protected String sanitize(String candidate) {
		if (candidate == null || candidate.isBlank()) {
			return NONE;
		}
		int plus = candidate.lastIndexOf('+');
		String key = plus < 0 ? candidate.trim() : candidate.substring(plus + 1).trim();
		return combine(modifiersOf(candidate), key);
	}

	@Override
	public JsonElement toJson() {
		return new JsonPrimitive(get());
	}

	@Override
	public void fromJson(JsonElement json) {
		if (json != null && json.isJsonPrimitive() && json.getAsJsonPrimitive().isString()) {
			set(json.getAsString());
		}
	}
}
