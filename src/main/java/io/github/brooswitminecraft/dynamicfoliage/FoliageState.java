package io.github.brooswitminecraft.dynamicfoliage;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** What this mod adds to every block state. */
public interface FoliageState {
    void dynamicfoliage$mark(boolean passable, boolean drag);

    boolean dynamicfoliage$isPassable();

    boolean dynamicfoliage$hasDrag();

    /** The collision shape the block has without this mod. */
    VoxelShape dynamicfoliage$ownCollisionShape(BlockGetter level, BlockPos pos, CollisionContext context);
}
