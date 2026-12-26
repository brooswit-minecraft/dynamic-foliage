package io.github.brooswitminecraft.dynamicfoliage.mixin;

import io.github.brooswitminecraft.dynamicfoliage.SolidFoliageClip;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** Mobs still can't see through leaves. */
@Mixin(LivingEntity.class)
public abstract class LivingEntityMixin {
    @ModifyArg(method = "hasLineOfSight", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;clip(Lnet/minecraft/world/level/ClipContext;)Lnet/minecraft/world/phys/BlockHitResult;"))
    private ClipContext dynamicfoliage$stopAtFoliage(final ClipContext ray) {
        return new SolidFoliageClip(ray);
    }
}
