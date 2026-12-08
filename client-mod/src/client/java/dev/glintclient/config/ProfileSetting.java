package dev.glintclient.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import dev.glintclient.profiles.KeybindProfile;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Which of the launcher's keybind profiles was switched to last, shown as a dropdown of
 * the profiles there are now. Choosing one switches to it; the value itself is only the
 * profile's id, remembered so the dropdown can show its name next time. Reading that id
 * back from the config switches nothing.
 */
public final class ProfileSetting extends Setting<String> implements Choices {
	private final Supplier<List<KeybindProfile>> profiles;
	private final Consumer<KeybindProfile> choose;

	/**
	 * @param profiles the profiles there are, asked every time the dropdown is shown
	 * @param choose   called with a profile when the player picks it
	 */
	public ProfileSetting(String id, String name, String description, Supplier<List<KeybindProfile>> profiles, Consumer<KeybindProfile> choose) {
		super(id, name, description, "");
		this.profiles = profiles;
		this.choose = choose;
	}

	/** The first option stands for no profile; the rest are the profiles, by name. */
	@Override
	public String[] labels() {
		List<KeybindProfile> all = profiles.get();
		String[] labels = new String[all.size() + 1];
		labels[0] = all.isEmpty() ? "None saved" : "None";
		for (int i = 0; i < all.size(); i++) {
			labels[i + 1] = all.get(i).name();
		}
		return labels;
	}

	/** The profile switched to last, if it is still there; otherwise none. */
	@Override
	public int index() {
		List<KeybindProfile> all = profiles.get();
		for (int i = 0; i < all.size(); i++) {
			if (all.get(i).id().equals(get())) {
				return i + 1;
			}
		}
		return 0;
	}

	@Override
	public void select(int index) {
		List<KeybindProfile> all = profiles.get();
		if (index <= 0 || index > all.size()) {
			// "None" forgets the choice. The keys stay as they are: there is nothing to go back to.
			set("");
			return;
		}
		KeybindProfile profile = all.get(index - 1);
		set(profile.id());
		// Also when it is already the one shown: its keys may have been changed since.
		choose.accept(profile);
	}

	@Override
	protected String sanitize(String candidate) {
		return candidate == null ? "" : candidate;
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
