package io.github.brooswitminecraft.dynamicfoliage;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** A ray that still stops at foliage, for what looks or blasts rather than moves. */
public final class SolidFoliageClip extends ClipContext {
    private final ClipContext own;

    public SolidFoliageClip(final ClipContext own) {
        super(own.getFrom(), own.getTo(), Block.COLLIDER, Fluid.NONE, CollisionContext.empty());
        this.own = own;
    }

    @Override
    public VoxelShape getBlockShape(final BlockState state, final BlockGetter level, final BlockPos pos) {
        final FoliageState foliage = (FoliageState) state;
        return foliage.dynamicfoliage$isPassable()
                ? foliage.dynamicfoliage$ownCollisionShape(level, pos, CollisionContext.empty())
                : this.own.getBlockShape(state, level, pos);
    }

    @Override
    public VoxelShape getFluidShape(final FluidState state, final BlockGetter level, final BlockPos pos) {
        return this.own.getFluidShape(state, level, pos);
    }
}
