package io.github.brooswitminecraft.dynamicfoliage;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** Which blocks count as foliage. Kept on the block states themselves, because it is asked all the time. */
public final class FoliageBlocks {
    /** Blocks that everything passes through. */
    public static final TagKey<Block> PASSABLE = tag("passable");
    /** Blocks that slow moving Sable bodies. */
    public static final TagKey<Block> DRAG = tag("drag");

    private FoliageBlocks() {
    }

    private static TagKey<Block> tag(final String name) {
        return TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(DynamicFoliage.MOD_ID, name));
    }

    /** Works the marks out again after the settings or the tags changed. */
    static void refresh() {
        final FoliageSettings settings = FoliageSettings.current();
        for (final BlockState state : Block.BLOCK_STATE_REGISTRY) {
            final boolean passable = settings.enabled() && state.is(PASSABLE);
            // A block that stays solid is Sable's own business; drag on top would count it twice.
            ((FoliageState) state).dynamicfoliage$mark(passable, passable && settings.dragEnabled() && state.is(DRAG));
        }
    }

    public static boolean isPassable(final BlockState state) {
        return ((FoliageState) state).dynamicfoliage$isPassable();
    }

    public static boolean hasDrag(final BlockState state) {
        return ((FoliageState) state).dynamicfoliage$hasDrag();
    }
}
