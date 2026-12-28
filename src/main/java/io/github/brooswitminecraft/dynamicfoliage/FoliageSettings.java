package io.github.brooswitminecraft.dynamicfoliage;

import io.github.brooswitminecraft.dynamicfoliage.drag.DragLimits;
import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * The settings as they stand, in one immutable piece, so that nothing asks the config file from inside
 * a collision check. Everything is off until the file has been read.
 */
public record FoliageSettings(boolean enabled, boolean playersOnly, double horizontalSpeed, double fallingSpeed,
                              double fallDistance, boolean dragEnabled, DragLimits limits, int pointsPerBody,
                              int pointsPerTick, int structureBlocksPerTick) {
    public static final FoliageSettings OFF = new FoliageSettings(false, false, 1.0, 1.0, 1.0, false,
            new DragLimits(0.0, 0.0, 0.0, 0.0), 0, 0, 0);
    public static final ModConfigSpec SPEC;

    private static final ModConfigSpec.BooleanValue ENABLED;
    private static final ModConfigSpec.BooleanValue PLAYERS_ONLY;
    private static final ModConfigSpec.DoubleValue HORIZONTAL_SPEED;
    private static final ModConfigSpec.DoubleValue FALLING_SPEED;
    private static final ModConfigSpec.DoubleValue FALL_DISTANCE;
    private static final ModConfigSpec.BooleanValue DRAG_ENABLED;
    private static final ModConfigSpec.DoubleValue DRAG_RATE;
    private static final ModConfigSpec.DoubleValue MAX_DECELERATION;
    private static final ModConfigSpec.DoubleValue MAX_ANGULAR;
    private static final ModConfigSpec.DoubleValue MIN_SPEED;
    private static final ModConfigSpec.IntValue POINTS_PER_BODY;
    private static final ModConfigSpec.IntValue POINTS_PER_TICK;
    private static final ModConfigSpec.IntValue STRUCTURE_BLOCKS;

    private static volatile FoliageSettings current = OFF;

    static {
        final ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        ENABLED = builder
                .comment("Off: foliage is solid again and nothing else of this mod runs.",
                        "Which blocks count as foliage is set by the block tags dynamicfoliage:passable and dynamicfoliage:drag.",
                        "Sable remembers the shape of the land it has loaded, so restart after changing this or the passable tag.")
                .worldRestart()
                .define("enabled", true);

        builder.comment("People and animals in foliage. Items, arrows and falling blocks pass freely.").push("creatures");
        PLAYERS_ONLY = builder
                .comment("Only players are slowed. Everybody passes through either way.")
                .define("playersOnly", false);
        HORIZONTAL_SPEED = builder
                .comment("Share of their sideways speed creatures keep each tick. 1 = no slowing.")
                .defineInRange("horizontalSpeed", 0.85, 0.0, 1.0);
        FALLING_SPEED = builder
                .comment("Share of their falling speed creatures keep each tick. 1 = no slowing.")
                .defineInRange("fallingSpeed", 0.9, 0.0, 1.0);
        FALL_DISTANCE = builder
                .comment("Share of the height they have fallen that still counts after each tick. 1 = foliage breaks no fall.")
                .defineInRange("fallDistance", 0.8, 0.0, 1.0);
        builder.pop();

        builder.comment("Drag on moving Sable bodies: vehicles and moving structures.").push("drag");
        DRAG_ENABLED = builder.define("enabled", true);
        DRAG_RATE = builder
                .comment("Share of its speed a body that is wholly inside foliage loses per second. A body that only",
                        "touches with a part loses that part's share, and turns towards that side.")
                .defineInRange("ratePerSecond", 0.15, 0.0, 10.0);
        MAX_DECELERATION = builder
                .comment("Never slows a body harder than this, in blocks per second, per second.")
                .defineInRange("maxDeceleration", 1.5, 0.0, 20.0);
        MAX_ANGULAR = builder
                .comment("Never changes how fast a body turns by more than this, in radians per second, per second.")
                .defineInRange("maxAngularAcceleration", 1.5, 0.0, 20.0);
        MIN_SPEED = builder
                .comment("Contacts slower than this, in blocks per second, give no drag, so parked bodies stay asleep.")
                .defineInRange("minContactSpeed", 0.05, 0.001, 1.0);
        POINTS_PER_BODY = builder
                .comment("Points tested in one body each tick. Big bodies are tested more coarsely.")
                .defineInRange("maxPointsPerBody", 256, 8, 4096);
        POINTS_PER_TICK = builder
                .comment("Work for one dimension each tick, over all bodies: points tested plus chunk sections looked at.",
                        "Bodies past the limit wait for the next tick and come first in it.")
                .defineInRange("maxPointsPerTick", 16384, 64, 1048576);
        STRUCTURE_BLOCKS = builder
                .comment("Blocks of moving structures read in one dimension each tick, after a structure appeared or changed.",
                        "What is left over is read in the next ticks, structures taking turns.")
                .defineInRange("maxStructureBlocksPerTick", 32768, 4096, 16777216);
        builder.pop();
        SPEC = builder.build();
    }

    public static FoliageSettings current() {
        return current;
    }

    static void update(final boolean unloading) {
        current = unloading ? OFF : new FoliageSettings(ENABLED.get(), PLAYERS_ONLY.get(), HORIZONTAL_SPEED.get(),
                FALLING_SPEED.get(), FALL_DISTANCE.get(), ENABLED.get() && DRAG_ENABLED.get(),
                new DragLimits(DRAG_RATE.get(), MAX_DECELERATION.get(), MAX_ANGULAR.get(), MIN_SPEED.get()),
                POINTS_PER_BODY.get(), POINTS_PER_TICK.get(), STRUCTURE_BLOCKS.get());
    }
}
