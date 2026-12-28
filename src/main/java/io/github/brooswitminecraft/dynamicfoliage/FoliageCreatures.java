package io.github.brooswitminecraft.dynamicfoliage;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/** Slows people and animals that push through foliage. */
public final class FoliageCreatures {
    private FoliageCreatures() {
    }

    public static void inside(final Entity entity) {
        if (!(entity instanceof LivingEntity) || entity.isPassenger()) {
            return;
        }
        final FoliageSettings settings = FoliageSettings.current();
        if (entity instanceof final Player player) {
            if (player.isSpectator() || player.getAbilities().flying) {
                return;
            }
        } else if (settings.playersOnly()) {
            return;
        }

        final FoliageVisitor visitor = (FoliageVisitor) entity;
        if (visitor.dynamicfoliage$lastSlowed() == entity.tickCount) {
            return;
        }
        visitor.dynamicfoliage$setLastSlowed(entity.tickCount);

        final Vec3 motion = entity.getDeltaMovement();
        entity.setDeltaMovement(motion.x * settings.horizontalSpeed(),
                motion.y < 0.0 ? motion.y * settings.fallingSpeed() : motion.y,
                motion.z * settings.horizontalSpeed());
        entity.fallDistance *= (float) settings.fallDistance();
    }
}
