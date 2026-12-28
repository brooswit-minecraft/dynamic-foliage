package io.github.brooswitminecraft.dynamicfoliage.sable;

import io.github.brooswitminecraft.dynamicfoliage.FoliageBlocks;
import io.github.brooswitminecraft.dynamicfoliage.drag.SectionLookup;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

/** The foliage of one dimension. Reads only chunks that are loaded already and changes nothing. */
record FoliageSections(ServerLevel level) implements SectionLookup.World<LevelChunkSection> {
    @Override
    public LevelChunkSection foliageSection(final int x, final int y, final int z) {
        if (y < this.level.getMinSection() || y >= this.level.getMaxSection()) {
            return null;
        }
        final LevelChunk chunk = this.level.getChunkSource().getChunkNow(x, z);
        if (chunk == null) {
            return null;
        }
        final LevelChunkSection section = chunk.getSection(chunk.getSectionIndexFromSectionY(y));
        return section.hasOnlyAir() || !section.maybeHas(FoliageBlocks::hasDrag) ? null : section;
    }

    @Override
    public boolean hasDrag(final LevelChunkSection section, final int x, final int y, final int z) {
        return FoliageBlocks.hasDrag(section.getBlockState(x & 15, y & 15, z & 15));
    }
}
