package io.github.brooswitminecraft.dynamicfoliage.litter;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

/** First direct palette write belongs to an exact synchronous operation, not later callbacks. */
public final class LitterPaletteReceipt implements AutoCloseable {
    private static final ThreadLocal<LitterPaletteReceipt> ACTIVE = new ThreadLocal<>();
    private final LitterPaletteReceipt previous;
    private final ServerLevel level;
    private final BlockPos pos;
    private BlockState prior, next;
    private int writes;

    private LitterPaletteReceipt(ServerLevel level, BlockPos pos) {
        this.level = level;
        this.pos = pos.immutable();
        previous = ACTIVE.get();
        ACTIVE.set(this);
    }

    static LitterPaletteReceipt begin(ServerLevel level, BlockPos pos) {
        return new LitterPaletteReceipt(level, pos);
    }

    public static void capture(LevelChunk chunk, BlockPos pos, BlockState prior, BlockState next) {
        var scope = ACTIVE.get();
        if (scope != null && chunk.getLevel() == scope.level && scope.pos.equals(pos) && prior != next) {
            if (scope.writes == 0) { scope.prior = prior; scope.next = next; }
            scope.writes++;
        }
    }

    boolean sawWrite() { return writes != 0; }
    boolean committed(BlockState before, BlockState after) { return writes == 1 && prior == before && next == after; }
    boolean removed(BlockState source) { return prior == source && next != null && !next.is(source.getBlock()); }

    @Override public void close() {
        if (previous == null) ACTIVE.remove();
        else ACTIVE.set(previous);
    }
}
