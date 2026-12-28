package io.github.brooswitminecraft.dynamicfoliage.mixin;

import io.github.brooswitminecraft.dynamicfoliage.FoliageVisitor;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(Entity.class)
public abstract class EntityMixin implements FoliageVisitor {
    @Unique
    private int dynamicfoliage$slowedAt = -1;

    @Override
    public int dynamicfoliage$lastSlowed() {
        return this.dynamicfoliage$slowedAt;
    }

    @Override
    public void dynamicfoliage$setLastSlowed(final int tick) {
        this.dynamicfoliage$slowedAt = tick;
    }
}
