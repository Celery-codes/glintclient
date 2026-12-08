package dev.glintclient.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.glintclient.perf.Tweaks;
import net.minecraft.client.particle.Particle;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/**
 * Performance tweaks for particles. A particle only moves on game ticks, so the light at
 * its block is looked up once a tick instead of once a frame; and one moving through
 * nothing but air skips the game's collision search.
 */
@Mixin(Particle.class)
abstract class ParticleMixin {
	@Unique
	private int glintclient$light;
	@Unique
	private int glintclient$lightTick = -1;

	@WrapMethod(method = "getLightCoords")
	private int glintclient$light(float partialTick, Operation<Integer> original) {
		if (!Tweaks.on(Tweaks.Tweak.PARTICLE_LIGHT)) {
			return original.call(partialTick);
		}
		if (glintclient$lightTick != Tweaks.tick) {
			glintclient$light = original.call(partialTick);
			glintclient$lightTick = Tweaks.tick;
		}
		return glintclient$light;
	}

	@WrapOperation(
			method = "move",
			at = @At(
					value = "INVOKE",
					target = "Lnet/minecraft/world/entity/Entity;collideBoundingBox(Lnet/minecraft/world/phys/shapes/CollisionContext;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/AABB;Lnet/minecraft/world/level/Level;Ljava/util/List;)Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 glintclient$collide(CollisionContext context, Vec3 movement, AABB box, Level level, List<VoxelShape> shapes,
			Operation<Vec3> original) {
		if (Tweaks.on(Tweaks.Tweak.PARTICLE_COLLISION) && Tweaks.onlyAir(level, box, movement)) {
			return movement;
		}
		return original.call(context, movement, box, level, shapes);
	}
}
