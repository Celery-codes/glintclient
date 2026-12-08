package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.glintclient.features.Particles;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The particles feature: your own potion effect particles can be left out in first person. */
@Mixin(LivingEntity.class)
abstract class LivingEntityMixin {
	@WrapOperation(
			method = "tickEffects",
			at = @At(
					value = "INVOKE",
					target = "Lnet/minecraft/world/level/Level;addParticle(Lnet/minecraft/core/particles/ParticleOptions;DDDDDD)V"))
	private void glintclient$effectParticle(Level level, ParticleOptions options, double x, double y, double z, double xd, double yd,
			double zd, Operation<Void> original) {
		Particles particles = level.isClientSide() ? Particles.get() : null;
		if (particles == null || !particles.hidesEffectsOf((Entity) (Object) this)) {
			original.call(level, options, x, y, z, xd, yd, zd);
		}
	}
}
