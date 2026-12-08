package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.glintclient.features.Particles;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.client.particle.ParticleGroup;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.util.RandomSource;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;

/**
 * Where the game makes a particle. The particles feature decides here how many to make
 * (none, one, several) and how big, and is told each tick how many there are.
 */
@Mixin(ParticleEngine.class)
abstract class ParticleEngineMixin {
	@Shadow
	@Final
	private Map<ParticleRenderType, ParticleGroup<?>> particles;

	@Shadow
	@Final
	private RandomSource random;

	@WrapMethod(method = "createParticle")
	private Particle glintclient$create(ParticleOptions options, double x, double y, double z, double xd, double yd, double zd,
			Operation<Particle> original) {
		Particles feature = Particles.get();
		if (feature == null || !feature.isEnabled()) {
			return original.call(options, x, y, z, xd, yd, zd);
		}
		int copies = feature.copies(options, random);
		Particle first = null;
		for (int i = 0; i < copies; i++) {
			Particle made = original.call(options, x, y, z, xd, yd, zd);
			if (made == null) {
				break;
			}
			float scale = feature.scale(options);
			if (scale != 1f) {
				made.scale(scale);
			}
			if (first == null) {
				first = made;
			}
		}
		return first;
	}

	@Inject(method = "tick", at = @At("TAIL"))
	private void glintclient$count(CallbackInfo ci) {
		Particles feature = Particles.get();
		if (feature != null && feature.isEnabled()) {
			int total = 0;
			for (ParticleGroup<?> group : particles.values()) {
				total += group.size();
			}
			feature.counted(total);
		}
	}
}
