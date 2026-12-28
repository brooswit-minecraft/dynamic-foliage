package io.github.brooswitminecraft.dynamicfoliage.probe;

import dev.ryanhcode.sable.api.physics.PhysicsPipelineBody;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.companion.SubLevelAccess;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

/**
 * What many moving bodies cost: first none, then 64 in the open, the same inside leaves, then twice as many
 * bigger ones, which is more than the limit for a tick, and last the 64 together with one wide, thin structure.
 */
final class LoadGroup implements FoliageProbe.Group {
    /** Sixteen vehicles of four boxes each. */
    private static final int BODIES = 64;
    private static final int CROWD_X = 12, CROWD_Z = 11;
    /** Where the frame of planks stands: only the edges of a box of 112 by 96 by 112 blocks. */
    private static final int FRAME = 24, FRAME_TOP = FRAME + 111, FRAME_Y = 130, FRAME_HIGH = FRAME_Y + 95;
    private static final int WARM_UP = 200, MEASURED = 800;
    private static final int SIZE = 175;
    private static final double SPEED = 6.0;

    private final List<Lane> lanes = new ArrayList<>();
    private final String[] parts = {"none", "open", "leaves", "crowd", "sparse"};
    private final long[] handler = new long[MEASURED];
    private final long[] tick = new long[MEASURED];
    private int phase, part, ticks;
    private long handlerStart, tickStart, settling;
    private Plots plots;
    private PhysicsPipelineBody frame;
    private RigidBodyHandle frameHandle;
    private final Vector3d frameStart = new Vector3d();
    /** The most the mod did in any tick of a part, from the first one on. */
    private final Map<String, Integer> most = new LinkedHashMap<>();
    private long slowed;
    /** Every tick in which blocks of structures were read: how many, and how long all of our work took. */
    private final List<String> reading = new ArrayList<>();

    @Override
    public boolean before(final ServerLevel level) {
        this.ticks++;
        switch (this.phase) {
            case 0 -> {
                this.plots = new Plots(level);
                Ground.keepLoaded(level, 0, 0, SIZE, SIZE);
                this.next();
            }
            case 1 -> {
                if (Ground.loaded(level, 0, 0, SIZE, SIZE)) {
                    // The upper floor is open air, the lower one a wood without gaps.
                    Ground.fill(level, 0, 96, 0, SIZE, 104, SIZE, Ground.LEAVES);
                    this.next();
                }
            }
            case 2 -> {
                if (this.ticks == 60) {
                    this.start(level);
                    this.phase++;
                    this.ticks = 0;
                }
            }
            default -> {
                if (this.lanes.stream().allMatch(Lane::ready)) {
                    if (this.ticks <= 1 || this.launch) {
                        this.lanes.forEach(lane -> lane.launch(level));
                        this.launch = false;
                    }
                    this.lanes.forEach(this::keepMoving);
                } else {
                    this.ticks = 0;
                    this.launch = true;
                }
                if (this.parts[this.part].equals("sparse")) {
                    this.moveFrame(level);
                }
                if (this.ticks == WARM_UP + MEASURED) {
                    this.report();
                    this.lanes.forEach(lane -> lane.remove(level));
                    this.lanes.clear();
                    if (++this.part == this.parts.length) {
                        return true;
                    }
                    this.start(level);
                    this.ticks = 0;
                    this.launch = true;
                }
            }
        }
        this.tickStart = System.nanoTime();
        return false;
    }

    private boolean launch = true;

    private void next() {
        this.phase++;
        this.ticks = 0;
    }

    private void start(final ServerLevel level) {
        if (this.part == 0) {
            return;
        }
        if (this.parts[this.part].equals("crowd")) {
            for (int i = 0; i < CROWD_X * CROWD_Z; i++) {
                this.lanes.add(new Lane("load", new Vector3d(20.0 + (i % CROWD_X) * 12.0, 100.0, 20.0 + (i / CROWD_X) * 12.0),
                        new Vector3d(), new Vector3d(), 0.0, new Vector3d(2.4, 0.75, 1.5), 1500.0));
                this.lanes.getLast().add(level);
            }
            return;
        }
        for (int i = 0; i < BODIES; i++) {
            this.lanes.add(new Lane("load", new Vector3d(20.0 + (i % 8) * 18.0, this.part == 1 ? 160.0 : 100.0, 20.0 + (i / 8) * 18.0),
                    new Vector3d(), new Vector3d(), 0.0, new Vector3d(1.0, 0.6, 1.2), 500.0));
            this.lanes.getLast().add(level);
        }
    }

    /** Holds the body at its height and drives it round in a circle, whatever slows it. */
    private void keepMoving(final Lane lane) {
        lane.push(this.wanted(lane.start.y - lane.position().y).sub(lane.linear()));
    }

    private Vector3d wanted(final double tooLow) {
        final double angle = this.ticks * 0.05;
        return new Vector3d(Math.cos(angle) * SPEED, tooLow * 2.0 + 0.4, Math.sin(angle) * SPEED);
    }

    /** Builds the frame, has Sable make a structure of it, and then drives it round like the boxes. */
    private void moveFrame(final ServerLevel level) {
        if (this.ticks == 5) {
            for (int i = 0; i < 4; i++) {
                final int a = (i & 1) == 0 ? FRAME : FRAME_TOP, b = (i >> 1) == 0 ? FRAME : FRAME_TOP, y = (i & 1) == 0 ? FRAME_Y : FRAME_HIGH;
                Ground.fill(level, a, FRAME_Y, b, a, FRAME_HIGH, b, Blocks.OAK_PLANKS.defaultBlockState());
                Ground.fill(level, FRAME, y, b, FRAME_TOP, y, b, Blocks.OAK_PLANKS.defaultBlockState());
                Ground.fill(level, b, y, FRAME, b, y, FRAME_TOP, Blocks.OAK_PLANKS.defaultBlockState());
            }
        } else if (this.ticks == 45) {
            final CommandSourceStack source = level.getServer().createCommandSourceStack().withPosition(new Vec3(FRAME, FRAME_Y, FRAME)).withLevel(level);
            level.getServer().getCommands().performPrefixedCommand(source, String.format(Locale.ROOT, "sable assemble area %d %d %d %d %d %d",
                    FRAME, FRAME_Y, FRAME, FRAME_TOP, FRAME_HIGH, FRAME_TOP));
        } else if (this.ticks > 45 && this.frameHandle == null) {
            final SubLevelAccess found = this.plots.only(level);
            this.frame = (PhysicsPipelineBody) found;
            this.frameHandle = found == null ? null : RigidBodyHandle.of(level, this.frame);
            if (this.frameHandle != null) {
                this.frameStart.set(this.frameCentre());
                if (!Inside.describe(level).isEmpty()) {
                    // Two of its posts pass through these. Without the mod they would be a wall.
                    Ground.fill(level, 8, 160, 8, 151, 167, 48, Ground.LEAVES);
                }
            } else if (this.ticks >= WARM_UP) {
                throw new IllegalStateException("The frame never became a structure. Chunks: " + this.plots.loaded.size());
            }
        }
        if (this.frameHandle != null) {
            final Vector3d v = this.frameHandle.getLinearVelocity(new Vector3d());
            final Vector3d w = this.frameHandle.getAngularVelocity(new Vector3d());
            this.frameHandle.addLinearAndAngularVelocity(this.wanted(this.frameStart.y - this.frameCentre().y).sub(v), w.negate());
        }
    }

    private Vector3d frameCentre() {
        final Vector3d at = new Vector3d(this.frame.getMassTracker().getCenterOfMass());
        ((SubLevelAccess) this.frame).logicalPose().transformPosition(at);
        return at;
    }

    @Override
    public void first(final ServerLevel level) {
        this.handlerStart = System.nanoTime();
    }

    @Override
    public void last(final ServerLevel level) {
        final long now = System.nanoTime();
        final int i = this.ticks - WARM_UP;
        if (this.phase >= 3 && i >= 0 && i < MEASURED) {
            this.handler[i] = now - this.handlerStart;
            this.tick[i] = now - this.tickStart;
        } else if (this.phase >= 3) {
            this.settling = Math.max(this.settling, now - this.handlerStart);
        }
        if (this.phase >= 3) {
            final Map<String, Integer> work = Inside.describe(level);
            work.forEach((name, value) -> this.most.merge(name, value, Math::max));
            this.most.merge("work", work.getOrDefault("points", 0) + work.getOrDefault("sections", 0), Math::max);
            if (work.getOrDefault("blocksRead", 0) > 0) {
                this.reading.add(String.format(Locale.ROOT, "[%d,%.3f]", work.get("blocksRead"), (now - this.handlerStart) / 1.0E6));
            }
            if (i >= 0) {
                this.slowed += work.getOrDefault("slowed", 0);
            }
        }
    }

    private void report() {
        FoliageProbe.result("load." + this.parts[this.part], "{\"bodies\":" + (this.lanes.size() + (this.frameHandle == null ? 0 : 1))
                + ",\"handler\":" + summary(this.handler) + ",\"levelTick\":" + summary(this.tick)
                + String.format(Locale.ROOT, ",\"settlingMaxMs\":%.4f,\"slowedATick\":%.1f,\"frameChunks\":%d,\"most\":",
                this.settling / 1.0E6, (double) this.slowed / MEASURED, this.plots.loaded.size()) + Inside.json(this.most) + ",\"reading\":" + this.reading + "}");
        this.reading.clear();
        this.most.clear();
        this.settling = this.slowed = 0L;
    }

    private static String summary(final long[] nanos) {
        final long[] sorted = nanos.clone();
        Arrays.sort(sorted);
        return String.format(Locale.ROOT, "{\"meanMs\":%.4f,\"medianMs\":%.4f,\"p95Ms\":%.4f,\"p99Ms\":%.4f,\"maxMs\":%.4f}",
                Arrays.stream(sorted).average().orElse(0.0) / 1.0E6, sorted[sorted.length / 2] / 1.0E6,
                sorted[(int) (sorted.length * 0.95)] / 1.0E6, sorted[(int) (sorted.length * 0.99)] / 1.0E6,
                sorted[sorted.length - 1] / 1.0E6);
    }
}
