package dev.glintclient.feature;

import com.google.gson.JsonObject;
import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.Setting;
import dev.glintclient.ui.Icon;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * One thing Glint adds to the game. To add a feature: extend this (or {@code HudElement}),
 * declare its settings with {@link #setting}, and register it in {@code GlintClient}. The
 * menu card, settings panel, search and config file all follow from that.
 */
public abstract class Feature {
	public final String id;
	public final String name;
	public final String description;
	public final Category category;
	public final BoolSetting enabled;
	private final List<Setting<?>> settings = new ArrayList<>();
	private Runnable onChange = () -> { };
	private String group = "";

	protected Feature(String id, String name, String description, Category category, boolean enabledByDefault) {
		this.id = id;
		this.name = name;
		this.description = description;
		this.category = category;
		this.enabled = new BoolSetting("enabled", "Enabled", "", enabledByDefault);
		this.enabled.onChange(this::changed);
	}

	/** Declare a setting. Call from the constructor, in the order it should be listed. */
	protected final <S extends Setting<?>> S setting(S setting) {
		setting.group(group);
		setting.onChange(() -> {
			settingChanged(setting);
			changed();
		});
		settings.add(setting);
		return setting;
	}

	/** Start a heading in the settings page; settings declared after this are listed under it. */
	protected final void group(String name) {
		this.group = name;
	}

	/** Called when one of this feature's settings changes, before the config is marked for saving. */
	protected void settingChanged(Setting<?> setting) {
	}

	/** The picture on this feature's card. */
	public Icon icon() {
		return switch (category) {
			case HUD -> Icon.HUD;
			case PVP -> Icon.PVP;
			case QOL -> Icon.QOL;
			case VISUAL -> Icon.VISUAL;
			case GENERAL -> Icon.SETTINGS;
		};
	}

	/**
	 * Something the player should know about this feature right now, shown at the top of
	 * its settings page, or null. Asked when the page is opened.
	 */
	public String notice() {
		return null;
	}

	/** A few words for the corner of this feature's card about its state right now, or null. */
	public String cardNote() {
		return null;
	}

	/** False for something that is always on and so has no switch. */
	public boolean toggleable() {
		return true;
	}

	public final List<Setting<?>> settings() {
		return Collections.unmodifiableList(settings);
	}

	/** The setting with this id. Throws if there is none: ids are fixed in the code. */
	public final Setting<?> find(String settingId) {
		for (Setting<?> setting : settings) {
			if (setting.id().equals(settingId)) {
				return setting;
			}
		}
		throw new IllegalArgumentException(id + " has no setting " + settingId);
	}

	public final boolean isEnabled() {
		return enabled.get();
	}

	/** Anything that should be written to the config calls this. */
	protected final void changed() {
		onChange.run();
	}

	public final void onChange(Runnable listener) {
		this.onChange = listener;
	}

	/** Called once per game tick while the feature is enabled. */
	public void tick(Minecraft minecraft) {
	}

	/** Save state that isn't a plain setting, such as a HUD position. */
	public void writeExtra(JsonObject json) {
	}

	public void readExtra(JsonObject json) {
	}
}
