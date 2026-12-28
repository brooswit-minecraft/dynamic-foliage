package io.github.brooswitminecraft.dynamicfoliage.mixin;

import io.github.brooswitminecraft.dynamicfoliage.SolidFoliageClip;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ClipContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** Leaves still shelter from a blast as they did. */
@Mixin(Explosion.class)
public abstract class ExplosionMixin {
    @ModifyArg(method = "getSeenPercent", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;clip(Lnet/minecraft/world/level/ClipContext;)Lnet/minecraft/world/phys/BlockHitResult;"))
    private static ClipContext dynamicfoliage$stopAtFoliage(final ClipContext ray) {
        return new SolidFoliageClip(ray);
    }
}
