package io.github.brooswitminecraft.dynamicfoliage.sable;

import io.github.brooswitminecraft.dynamicfoliage.FoliageBlocks;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

/**
 * The chunk sections around one body that hold foliage. Reads only chunks that are loaded already and
 * changes nothing.
 */
final class FoliageMap {
    /** A body whose bounds take more sections than this is not looked at. That is 512 blocks each way. */
    private static final int MAX_SECTIONS = 1 << 15;

    private LevelChunkSection[] sections = new LevelChunkSection[0];
    private int x0, y0, z0, sizeX, sizeY, sizeZ;

    /** Loads the sections between two corners, and says whether any of them holds foliage. */
    boolean load(final ServerLevel level, final double minX, final double minY, final double minZ,
                 final double maxX, final double maxY, final double maxZ) {
        this.x0 = Mth.floor(minX) >> 4;
        this.y0 = Math.max(Mth.floor(minY) >> 4, level.getMinSection());
        this.z0 = Mth.floor(minZ) >> 4;
        this.sizeX = (Mth.floor(maxX) >> 4) - this.x0 + 1;
        this.sizeY = Math.min(Mth.floor(maxY) >> 4, level.getMaxSection() - 1) - this.y0 + 1;
        this.sizeZ = (Mth.floor(maxZ) >> 4) - this.z0 + 1;
        final long size = (long) this.sizeX * this.sizeY * this.sizeZ;
        if (this.sizeY <= 0 || size > MAX_SECTIONS || size <= 0) {
            return false;
        }
        if (this.sections.length < size) {
            this.sections = new LevelChunkSection[(int) size];
        }

        boolean any = false;
        int i = 0;
        for (int x = 0; x < this.sizeX; x++) {
            for (int z = 0; z < this.sizeZ; z++) {
                final LevelChunk chunk = level.getChunkSource().getChunkNow(this.x0 + x, this.z0 + z);
                for (int y = 0; y < this.sizeY; y++) {
                    LevelChunkSection section = null;
                    if (chunk != null) {
                        section = chunk.getSection(chunk.getSectionIndexFromSectionY(this.y0 + y));
                        if (section.hasOnlyAir() || !section.maybeHas(FoliageBlocks::hasDrag)) {
                            section = null;
                        }
                    }
                    any |= section != null;
                    this.sections[i++] = section;
                }
            }
        }
        return any;
    }

    /** Whether the block at this place, which lies between the two corners, slows bodies. */
    boolean hasDrag(final double x, final double y, final double z) {
        final int bx = Mth.floor(x), by = Mth.floor(y), bz = Mth.floor(z);
        final int sx = (bx >> 4) - this.x0, sy = (by >> 4) - this.y0, sz = (bz >> 4) - this.z0;
        if (sx < 0 || sy < 0 || sz < 0 || sx >= this.sizeX || sy >= this.sizeY || sz >= this.sizeZ) {
            return false;
        }
        final LevelChunkSection section = this.sections[(sx * this.sizeZ + sz) * this.sizeY + sy];
        return section != null && FoliageBlocks.hasDrag(section.getBlockState(bx & 15, by & 15, bz & 15));
    }

    /** Lets go of the chunks. */
    void clear() {
        java.util.Arrays.fill(this.sections, null);
    }
}
