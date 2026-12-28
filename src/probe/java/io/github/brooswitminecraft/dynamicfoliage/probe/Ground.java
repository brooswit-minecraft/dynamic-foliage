package io.github.brooswitminecraft.dynamicfoliage.probe;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Test land, high above the flat world. */
final class Ground {
    static final BlockState LEAVES = Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
    static final BlockState LOG = Blocks.OAK_LOG.defaultBlockState();
    static final BlockState STONE = Blocks.STONE.defaultBlockState();

    private Ground() {
    }

    static void keepLoaded(final ServerLevel level, final int x0, final int z0, final int x1, final int z1) {
        for (int x = x0 >> 4; x <= x1 >> 4; x++) {
            for (int z = z0 >> 4; z <= z1 >> 4; z++) {
                level.setChunkForced(x, z, true);
            }
        }
    }

    static void release(final ServerLevel level, final int x0, final int z0, final int x1, final int z1) {
        for (int x = x0 >> 4; x <= x1 >> 4; x++) {
            for (int z = z0 >> 4; z <= z1 >> 4; z++) {
                level.setChunkForced(x, z, false);
            }
        }
    }

    static boolean loaded(final ServerLevel level, final int x0, final int z0, final int x1, final int z1) {
        for (int x = x0 >> 4; x <= x1 >> 4; x++) {
            for (int z = z0 >> 4; z <= z1 >> 4; z++) {
                if (level.getChunkSource().getChunkNow(x, z) == null || !level.isPositionEntityTicking(new ChunkPos(x, z).getMiddleBlockPosition(64))) {
                    return false;
                }
            }
        }
        return true;
    }

    static void fill(final ServerLevel level, final int x0, final int y0, final int z0, final int x1, final int y1, final int z1,
                     final BlockState state) {
        for (final BlockPos pos : BlockPos.betweenClosed(x0, y0, z0, x1, y1, z1)) {
            level.setBlock(pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
    }

    /** A number that changes when any block between the corners does. */
    static long fingerprint(final ServerLevel level, final int x0, final int y0, final int z0, final int x1, final int y1, final int z1) {
        long hash = 17;
        for (final BlockPos pos : BlockPos.betweenClosed(x0, y0, z0, x1, y1, z1)) {
            hash = hash * 31 + Block.getId(level.getBlockState(pos));
        }
        return hash;
    }
}
