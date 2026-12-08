package dev.glintclient.features;

import dev.glintclient.config.BoolSetting;
import dev.glintclient.config.FloatSetting;
import dev.glintclient.config.KeyedSetting;
import dev.glintclient.config.Setting;
import dev.glintclient.feature.Category;
import dev.glintclient.feature.Feature;
import dev.glintclient.ui.Icon;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;

import java.util.ArrayList;
import java.util.List;

/**
 * Control over particles: more or fewer of everything, each kind switched off or
 * resized, a ceiling on how many there are at once, crit and sharpness particles on
 * every hit, and no particles from your own potion effects or from breaking blocks.
 *
 * <p>Everything is decided at the one place the game makes a particle
 * ({@code ParticleEngineMixin}), by looking the kind up in two small arrays. Nothing is
 * allocated, and a particle that is switched off is never made at all.
 */
public final class Particles extends Feature {
	private static Particles instance;

	private final FloatSetting multiplier;
	private final FloatSetting cap;
	private final BoolSetting alwaysCrit;
	private final BoolSetting alwaysSharp;
	private final BoolSetting hideOwnEffects;
	private final BoolSetting hideBreaking;
	public final KeyedSetting kinds;

	private float plainMultiplier = 1f;
	private int plainCap;
	private boolean critOn;
	private boolean sharpOn;
	private boolean ownEffectsHidden;
	private boolean breakingHidden;
	/** Per kind of particle, by the game's number for it: whether it is on, and its size. Null until first needed. */
	private boolean[] on;
	private float[] scale;
	/** How many particles there are, counted each tick and added to as more are made. */
	private int alive;
	private int dropped;

	public Particles() {
		super("particles", "Particles", "More, fewer, bigger or none: every kind of particle is yours to set.", Category.VISUAL, false);
		multiplier = setting(new FloatSetting("multiplier", "Amount", "How many particles there are of every kind. 1x is the game's own amount.",
				1f, 0f, 5f, 0.25f, "x"));
		cap = setting(new FloatSetting("cap", "Most at once", "No more particles are made past this, to keep the frame rate up.",
				16000f, 500f, 16000f, 500f, ""));
		group("Combat");
		alwaysCrit = setting(new BoolSetting("always-crit", "Crit particles on every hit", "Even when the hit wasn't a critical one.", false));
		alwaysSharp = setting(new BoolSetting("always-sharp", "Sharpness particles on every hit", "Even without an enchanted weapon.", false));
		group("Hide");
		hideOwnEffects = setting(new BoolSetting("hide-own-effects", "Your own potion particles in first person", "", false));
		hideBreaking = setting(new BoolSetting("hide-breaking", "Block breaking particles", "", false));
		group("Each kind");
		kinds = setting(new KeyedSetting("kinds", "Kinds of particle", "Switch a kind off, or change its size with - and +.", Particles::kindKeys));
		instance = this;
		readSettings();
	}

	/** The feature, for the hooks. Null before the mod is initialized. */
	public static Particles get() {
		return instance;
	}

	@Override
	public Icon icon() {
		return Icon.PARTICLES;
	}

	/** What a kind of particle is listed and saved as: its name, without "minecraft:". */
	private static String key(Identifier id) {
		return id.getNamespace().equals(Identifier.DEFAULT_NAMESPACE) ? id.getPath() : id.toString();
	}

	private static List<String> kindKeys() {
		List<String> keys = new ArrayList<>();
		for (Identifier id : BuiltInRegistries.PARTICLE_TYPE.keySet()) {
			keys.add(key(id));
		}
		return keys;
	}

	@Override
	protected void settingChanged(Setting<?> setting) {
		readSettings();
		if (setting == kinds) {
			on = null;
		}
	}

	private void readSettings() {
		plainMultiplier = multiplier.get();
		plainCap = Math.round(cap.get());
		critOn = alwaysCrit.get();
		sharpOn = alwaysSharp.get();
		ownEffectsHidden = hideOwnEffects.get();
		breakingHidden = hideBreaking.get();
	}

	private void index() {
		int size = BuiltInRegistries.PARTICLE_TYPE.size();
		on = new boolean[size];
		scale = new float[size];
		for (Identifier id : BuiltInRegistries.PARTICLE_TYPE.keySet()) {
			int number = BuiltInRegistries.PARTICLE_TYPE.getId(BuiltInRegistries.PARTICLE_TYPE.getValue(id));
			if (number >= 0 && number < size) {
				String key = key(id);
				on[number] = kinds.on(key);
				scale[number] = kinds.scale(key);
			}
		}
	}

	private int number(ParticleOptions options) {
		if (on == null) {
			index();
		}
		int number = BuiltInRegistries.PARTICLE_TYPE.getId(options.getType());
		return number >= 0 && number < on.length ? number : -1;
	}

	/**
	 * How many of a particle to make where the game asked for one: none if its kind is
	 * off or there are too many already, otherwise the amount, with the fraction decided
	 * by chance (1.25x is one, and a second a quarter of the time).
	 */
	public int copies(ParticleOptions options, RandomSource random) {
		int number = number(options);
		if (number >= 0 && !on[number]) {
			return 0;
		}
		int copies = copies(plainMultiplier, random.nextFloat());
		if (alive + copies > plainCap) {
			copies = Math.max(0, plainCap - alive);
			dropped++;
		}
		alive += copies;
		return copies;
	}

	/** The whole part of the amount, plus one more when {@code chance} (0 to 1) falls under the fraction. */
	public static int copies(float amount, float chance) {
		int whole = (int) amount;
		return chance < amount - whole ? whole + 1 : whole;
	}

	/** The size to make a particle, as a multiple of its usual size. */
	public float scale(ParticleOptions options) {
		int number = number(options);
		return number < 0 ? 1f : scale[number];
	}

	/** The game counted its particles: start this tick from there. */
	public void counted(int particles) {
		alive = particles;
	}

	/** The player hit something: add the particles a critical or enchanted hit would have. */
	public void attacked(Minecraft minecraft, Entity target) {
		if (!isEnabled() || target == null) {
			return;
		}
		if (critOn) {
			minecraft.particleEngine.createTrackingEmitter(target, ParticleTypes.CRIT);
		}
		if (sharpOn) {
			minecraft.particleEngine.createTrackingEmitter(target, ParticleTypes.ENCHANTED_HIT);
		}
	}

	/** Whether this entity's potion particles should be left out: only your own, seen from your own eyes. */
	public boolean hidesEffectsOf(Entity entity) {
		if (!ownEffectsHidden || !isEnabled()) {
			return false;
		}
		Minecraft minecraft = Minecraft.getInstance();
		return entity == minecraft.player && minecraft.options.getCameraType().isFirstPerson();
	}

	public boolean hidesBlockBreaking() {
		return breakingHidden && isEnabled();
	}

	/** How many particles there are, as last counted, for tests. */
	public int alive() {
		return alive;
	}

	/** How many times the ceiling has turned particles away, for tests. */
	public int dropped() {
		return dropped;
	}
}
