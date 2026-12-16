package dev.glintclient.features;

import dev.glintclient.config.Setting;
import dev.glintclient.config.SoundsSetting;
import dev.glintclient.feature.Category;
import dev.glintclient.feature.Feature;
import dev.glintclient.ui.Icon;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A volume for every single sound: each can be turned down, muted, or turned up to twice
 * as loud, on top of the game's own category sliders. Applied where the sound engine
 * works out a sound's volume, so sounds already playing follow a change.
 */
public final class SoundController extends Feature {
	private static SoundController instance;
	/** Whether the audio system took a volume above full the first time one was asked for; null until then. */
	private static volatile Boolean boostTaken;

	private final SoundsSetting sounds = setting(new SoundsSetting(
			"sounds", "Sounds", "Drag a bar for 0 to 200%. M mutes, > plays the sound, x puts it back. Search by name or id."));

	/** What each changed sound's volume is multiplied by. Read for every sound played, so kept ready here. */
	private final Map<Identifier, Float> factors = new HashMap<>();

	public SoundController() {
		super("sounds", "Sound controller", "Set the volume of every sound on its own, or mute it.", Category.QOL, false);
		instance = this;
		sounds.source(SoundController::available, SoundController::play);
		enabled.onChange(() -> {
			refresh();
			changed();
		});
	}

	public static SoundController get() {
		return instance;
	}

	@Override
	public Icon icon() {
		return Icon.SOUND;
	}

	public SoundsSetting sounds() {
		return sounds;
	}

	private static List<String> available() {
		List<String> ids = new ArrayList<>();
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft != null) {
			for (Identifier id : minecraft.getSoundManager().getAvailableSounds()) {
				ids.add(id.toString());
			}
		}
		return ids;
	}

	private static void play(String id) {
		Identifier sound = Identifier.tryParse(id);
		Minecraft minecraft = Minecraft.getInstance();
		if (sound != null && minecraft != null) {
			// As a menu sound: full volume, not placed in the world, heard while the game is paused.
			minecraft.getSoundManager().play(SimpleSoundInstance.forUI(net.minecraft.core.Holder.direct(SoundEvent.createVariableRangeEvent(sound)), 1f, 1f));
		}
	}

	@Override
	protected void settingChanged(Setting<?> setting) {
		refresh();
	}

	/** Take the settings as they are now, and have the sounds that are playing follow them. */
	private void refresh() {
		factors.clear();
		for (Map.Entry<String, SoundsSetting.Level> change : sounds.changes().entrySet()) {
			Identifier id = Identifier.tryParse(change.getKey());
			if (id != null) {
				factors.put(id, sounds.factor(change.getKey()));
			}
		}
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft != null && minecraft.getSoundManager() != null) {
			minecraft.getSoundManager().refreshCategoryVolume(SoundSource.MASTER);
		}
	}

	/** What a sound's volume is multiplied by: 1 for a sound left alone or with the card off. */
	public float factor(Identifier sound) {
		if (factors.isEmpty() || !isEnabled()) {
			return 1f;
		}
		Float factor = factors.get(sound);
		return factor == null ? 1f : factor;
	}

	/** Told by the audio channel, once, whether a volume above full was accepted. */
	public static void boostTaken(boolean taken) {
		boostTaken = taken;
	}

	/** Whether the audio system accepts volumes above full; null if none has been asked for yet. */
	public static Boolean boostTaken() {
		return boostTaken;
	}
}
