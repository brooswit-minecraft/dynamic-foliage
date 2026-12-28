package io.github.brooswitminecraft.dynamicfoliage.litter;

import io.github.brooswitminecraft.dynamicfoliage.DynamicFoliage;
import java.lang.reflect.Method;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

/** Optional, version-tolerant Layered Blocks API; no required build/runtime dependency. */
final class LeafLitterBridge {
    private record Api(Class<?> layer, Method lookup, Method full, Method add) {
        static Api resolve() {
            try {
                String root = "io.github.brooswitminecraft.layeredslopes.";
                Class<?> layer = Class.forName(root + "LayeredBlock");
                return new Api(layer, Class.forName(root + "LeafLitterMaterials").getMethod("litterOf", BlockState.class),
                        Class.forName(root + "LayeredMaterials").getMethod("fullBlockOf", layer),
                        Class.forName(root + "LayeredCells").getMethod("addLayer", ServerLevel.class, BlockPos.class, layer, Direction.class));
            } catch (ReflectiveOperationException | LinkageError missing) {
                return null;
            }
        }
    }
    private static final Api API = Api.resolve();
    private static boolean warned;

    static Block lookup(BlockState source) {
        if (API == null) return null;
        try {
            Object mapped = ((Optional<?>) API.lookup.invoke(null, source)).orElse(null);
            return mapped instanceof Block b && valid(b) ? b : null;
        } catch (ReflectiveOperationException | LinkageError failure) {
            warn(failure);
            return null;
        }
    }

    static boolean available() { return API != null; }

    static Block knownMaterial(ResourceLocation id) {
        if (id == null || API == null) return null;
        var block = BuiltInRegistries.BLOCK.getOptional(id).orElse(null);
        return block != null && API.layer.isInstance(block) ? block : null;
    }

    static Block material(ResourceLocation id) {
        var block = knownMaterial(id);
        return valid(block) ? block : null;
    }

    private static boolean valid(Block block) {
        if (block == null || API == null || !API.layer.isInstance(block) || block.asItem() == Items.AIR) return false;
        try {
            // Do not let a decay datapack turn canopy into an ordinary full block via this path.
            return ((Optional<?>) API.full.invoke(null, block)).isEmpty();
        } catch (ReflectiveOperationException | LinkageError failure) {
            warn(failure);
            return false;
        }
    }

    enum Grant { COMMITTED, REFUSED, AMBIGUOUS }

    static Grant grant(ServerLevel level, BlockPos pos, Block block) {
        // A stable complete support only; never trigger GravityLayeredBlock's separate unsupported fall.
        if (API == null || !level.isLoaded(pos) || !level.isLoaded(pos.below()) || !level.isLoaded(pos.above())
                || !level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)) return Grant.REFUSED;
        BlockState before = level.getBlockState(pos);
        BlockState expected = expected(before, block);
        if (expected == null) return Grant.REFUSED;
        try (var receipt = LitterPaletteReceipt.begin(level, pos)) {
            boolean accepted = (boolean) API.add.invoke(null, level, pos, block, Direction.DOWN);
            BlockState actual = level.getBlockState(pos);
            if (accepted && receipt.committed(before, expected) && actual == expected) return Grant.COMMITTED;
            // A same-cell restore after a real write is not proof the new layer was undone:
            // an arbitrary callback may have moved it elsewhere. Only a no-write refusal is safe.
            if (!accepted && actual == before && !receipt.sawWrite()) return Grant.REFUSED;
            return Grant.AMBIGUOUS;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            warn(failure);
            return Grant.AMBIGUOUS;
        }
    }

    /** The exact floor-layer state which an ordinary one-layer grant is allowed to commit. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static BlockState expected(BlockState before, Block block) {
        if (!before.isAir() && !before.is(block)) return null;
        BlockState from = before.isAir() ? block.defaultBlockState() : before;
        Property anchor = block.getStateDefinition().getProperty("anchor");
        Property layers = block.getStateDefinition().getProperty("layers");
        if (anchor == null || layers == null) return null;
        var floor = anchor.getValue("floor").orElse(null);
        if (floor == null || (!before.isAir() && from.getValue(anchor) != floor)) return null;
        int count = before.isAir() ? 1 : ((Integer) from.getValue(layers)) + 1;
        var amount = layers.getValue(Integer.toString(count)).orElse(null);
        return amount == null ? null : from.setValue(anchor, (Comparable) floor).setValue(layers, (Comparable) amount);
    }

    private static void warn(Throwable e) {
        if (!warned) {
            warned = true;
            DynamicFoliage.LOGGER.warn("Optional leaf litter API unavailable", e);
        }
    }
}
