package io.github.brooswitminecraft.dynamicfoliage.probe;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.stream.Collectors;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Old snow on leaves, over four starts of one world: made as the game's own snow, converted by Layered Blocks, disturbed,
 * and looked at once more. tools/ci/snow.sh says which mods each start has.
 */
final class SnowGroup implements FoliageProbe.Group {
    enum Start { MADE, CONVERTED, CHANGED, RESTARTED }

    private enum Touch { NOTHING, BELOW, ABOVE, UNSUPPORTED }

    private record Place(String name, BlockPos pos, Block floor, Touch touch, int layers) {
    }

    private static final List<Block> FLOORS = List.of(Blocks.OAK_LEAVES, Blocks.SPRUCE_LEAVES, Blocks.BIRCH_LEAVES,
            Blocks.JUNGLE_LEAVES, Blocks.ACACIA_LEAVES, Blocks.DARK_OAK_LEAVES, Blocks.MANGROVE_LEAVES, Blocks.CHERRY_LEAVES,
            Blocks.AZALEA_LEAVES, Blocks.FLOWERING_AZALEA_LEAVES, Blocks.OAK_LOG, Blocks.STONE);
    private static final int Y = 100, APART = 4;
    private static final int CONVERSION_TICKS = 1200, SETTLE_TICKS = 40;

    private final Start start;
    private final List<Place> places = new ArrayList<>();
    private int phase;
    private int ticks;

    SnowGroup(final Start start) {
        this.start = start;
        for (int x = 0; x < FLOORS.size(); x++) {
            int z = 0;
            for (final Touch touch : Touch.values()) {
                for (final int layers : new int[] {1, 4}) {
                    final Block floor = FLOORS.get(x);
                    this.places.add(new Place(BuiltInRegistries.BLOCK.getKey(floor).getPath() + '/' + touch.name().toLowerCase(java.util.Locale.ROOT)
                            + '/' + layers, new BlockPos(x * APART + 2, Y, z++ * APART + 2), floor, touch, layers));
                }
            }
        }
    }

    @Override
    public boolean before(final ServerLevel level) {
        this.ticks++;
        final int x1 = FLOORS.size() * APART, z1 = Touch.values().length * 2 * APART;
        switch (this.phase) {
            case 0 -> {
                // Nothing but the test itself touches the snow: no melting, no weather.
                level.getGameRules().getRule(GameRules.RULE_RANDOMTICKING).set(0, level.getServer());
                level.getGameRules().getRule(GameRules.RULE_WEATHER_CYCLE).set(false, level.getServer());
                Ground.keepLoaded(level, 0, 0, x1, z1);
                this.next();
            }
            case 1 -> {
                if (Ground.loaded(level, 0, 0, x1, z1)) {
                    if (this.start == Start.MADE) {
                        this.places.forEach(place -> make(level, place));
                    }
                    this.next();
                } else if (this.ticks > 1200) {
                    throw new IllegalStateException("The test land never loaded");
                }
            }
            case 2 -> {
                // Layered Blocks converts a chunk a moment after it loads. The judge says whether all of it was.
                final boolean waiting = this.start == Start.CONVERTED && this.ticks < CONVERSION_TICKS
                        && this.places.stream().anyMatch(place -> level.getBlockState(place.pos().above()).is(Blocks.SNOW));
                if (this.ticks >= SETTLE_TICKS && !waiting) {
                    this.report(level, this.start == Start.CHANGED ? "opened" : this.start.name().toLowerCase(java.util.Locale.ROOT));
                    if (this.start != Start.CHANGED) {
                        return true;
                    }
                    this.places.forEach(place -> disturb(level, place));
                    this.next();
                }
            }
            case 3 -> {
                if (this.ticks >= SETTLE_TICKS) {
                    this.report(level, "changed");
                    return true;
                }
            }
            default -> throw new IllegalStateException();
        }
        return false;
    }

    private void next() {
        this.phase++;
        this.ticks = 0;
    }

    private static void make(final ServerLevel level, final Place place) {
        final BlockState floor = place.floor().defaultBlockState();
        level.setBlockAndUpdate(place.pos(), floor.hasProperty(LeavesBlock.PERSISTENT) ? floor.setValue(LeavesBlock.PERSISTENT, true) : floor);
        level.setBlockAndUpdate(place.pos().above(), Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, place.layers()));
    }

    /** What happens around snow in play. Only the last one takes away what carries it. */
    private static void disturb(final ServerLevel level, final Place place) {
        switch (place.touch()) {
            case NOTHING -> { }
            case BELOW -> {
                final BlockState floor = level.getBlockState(place.pos());
                level.setBlockAndUpdate(place.pos(), floor.hasProperty(LeavesBlock.DISTANCE) ? floor.setValue(LeavesBlock.DISTANCE, 3)
                        : floor.hasProperty(RotatedPillarBlock.AXIS) ? floor.setValue(RotatedPillarBlock.AXIS, Direction.Axis.X)
                        : Blocks.ANDESITE.defaultBlockState());
            }
            case ABOVE -> {
                level.setBlockAndUpdate(place.pos().above(2), Blocks.GLASS.defaultBlockState());
                level.setBlockAndUpdate(place.pos().above(2), Blocks.AIR.defaultBlockState());
            }
            case UNSUPPORTED -> level.setBlockAndUpdate(place.pos(), Blocks.AIR.defaultBlockState());
        }
    }

    private void report(final ServerLevel level, final String when) {
        final StringJoiner line = new StringJoiner(",", "{", "}");
        this.places.forEach(place -> line.add("\"" + place.name() + "\":\"" + kind(level.getBlockState(place.pos().above()), place.layers()) + "\""));
        FoliageProbe.result("snow." + when, line.toString());
    }

    /** The game's own snow and Layered Blocks' converted snow, each only at the height it was made with. */
    private static String kind(final BlockState state, final int layers) {
        if (state.isAir()) {
            return "gone";
        }
        final String block = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        final Map<String, String> values = state.getValues().entrySet().stream()
                .collect(Collectors.toMap(value -> value.getKey().getName(), value -> Util.getPropertyName(value.getKey(), value.getValue())));
        if (state.is(Blocks.SNOW) && values.get("layers").equals("" + layers)) {
            return "snow";
        }
        // Layered Blocks counts sixteenths of a block, the game eighths.
        return block.equals("dynamicterrain:layered_snow_block") && "true".equals(values.get("migrated"))
                && "floor".equals(values.get("anchor")) && ("" + 2 * layers).equals(values.get("layers")) ? "converted" : block + values;
    }
}
