package io.github.brooswitminecraft.dynamicfoliage.probe;

import dev.ryanhcode.sable.api.physics.PhysicsPipelineBody;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.companion.SubLevelAccess;
import java.util.Locale;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

/**
 * One structure many chunks wide, whose land is unloaded and loaded again several times, sometimes only half
 * of it. What the mod knows about it has to be the same each time it is back. At the end it is pushed up
 * through leaves.
 */
final class ReloadGroup implements FoliageProbe.Group {
    private static final int X = 640, SIZE = 40, Y = 100, LAND = X + 63;
    /** Long enough for chunks to be let go, matched and read. */
    private static final int WAIT = 200;
    private static final String[] CYCLES = {"whole", "half", "whole", "half", "whole"};

    private Plots plots;
    private PhysicsPipelineBody body;
    private int phase, ticks, cycle, landBack, loads, unloads, slowed;
    private double fastest;

    @Override
    public boolean before(final ServerLevel level) {
        this.ticks++;
        switch (this.phase) {
            case 0 -> {
                this.plots = new Plots(level);
                Ground.keepLoaded(level, X, 0, LAND, 63);
                this.next();
            }
            case 1 -> {
                if (Ground.loaded(level, X, 0, LAND, 63)) {
                    Ground.fill(level, X + 5, Y - 1, 5, X + 13 + SIZE, Y - 1, 13 + SIZE, Ground.STONE);
                    Ground.fill(level, X + 10, Y, 10, X + 9 + SIZE, Y, 9 + SIZE, Blocks.OAK_PLANKS.defaultBlockState());
                    this.next();
                } else if (this.ticks > 1200) {
                    throw new IllegalStateException("The test land never loaded");
                }
            }
            case 2 -> {
                if (this.ticks == 40) {
                    final CommandSourceStack source = level.getServer().createCommandSourceStack().withPosition(new Vec3(X + 10, Y, 10)).withLevel(level);
                    level.getServer().getCommands().performPrefixedCommand(source, String.format(Locale.ROOT,
                            "sable assemble area %d %d %d %d %d %d", X + 10, Y, 10, X + 9 + SIZE, Y, 9 + SIZE));
                } else if (this.ticks == 40 + WAIT) {
                    this.body = this.find(level);
                    if (this.body == null) {
                        throw new IllegalStateException("No structure came of it. Chunks: " + this.plots.loaded.size());
                    }
                    this.report(level, "reload.start", "");
                    this.next();
                }
            }
            case 3 -> {
                if (this.ticks == 1) {
                    this.loads = this.plots.loads;
                    this.unloads = this.plots.unloads;
                    Ground.release(level, CYCLES[this.cycle].equals("whole") ? X : X + 32, 0, LAND, 63);
                } else if (this.ticks == WAIT) {
                    this.report(level, "reload." + this.cycle + ".away", CYCLES[this.cycle]);
                    Ground.keepLoaded(level, X, 0, LAND, 63);
                    this.next();
                }
            }
            case 4 -> {
                if (!Ground.loaded(level, X, 0, LAND, 63)) {
                    if (this.ticks > 1200) {
                        throw new IllegalStateException("The test land never came back");
                    }
                    this.landBack = this.ticks;
                } else if (this.ticks == this.landBack + WAIT) {
                    this.report(level, "reload." + this.cycle + ".back", CYCLES[this.cycle]);
                    this.body = this.find(level);
                    this.landBack = 0;
                    if (++this.cycle < CYCLES.length) {
                        this.phase = 3;
                        this.ticks = 0;
                    } else {
                        Ground.fill(level, X + 5, Y + 2, 5, X + 13 + SIZE, Y + 9, 13 + SIZE, Ground.LEAVES);
                        this.next();
                    }
                }
            }
            case 5 -> {
                final RigidBodyHandle handle = this.body == null ? null : RigidBodyHandle.of(level, this.body);
                if (handle == null) {
                    throw new IllegalStateException("The structure never came back");
                }
                final Vector3d v = handle.getLinearVelocity(new Vector3d());
                this.fastest = Math.max(this.fastest, v.y);
                handle.addLinearAndAngularVelocity(new Vector3d(-v.x, 4.0 - v.y, -v.z), new Vector3d());
                this.slowed = Math.max(this.slowed, Inside.describe(level).getOrDefault("slowed", 0));
                if (this.ticks == 30) {
                    FoliageProbe.result("reload.push", String.format(Locale.ROOT, "{\"slowed\":%d,\"speed\":%.3f}", this.slowed, this.fastest));
                    Ground.release(level, X, 0, LAND, 63);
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

    private PhysicsPipelineBody find(final ServerLevel level) {
        final SubLevelAccess found = this.plots.only(level);
        return (PhysicsPipelineBody) found;
    }

    /** How many chunks are there by the game's own events, and what the mod makes of them. */
    private void report(final ServerLevel level, final String name, final String kind) {
        FoliageProbe.result(name, String.format(Locale.ROOT,
                "{\"kind\":\"%s\",\"plots\":%d,\"loads\":%d,\"unloads\":%d,\"sameChunkAgain\":%d,\"unknownUnloads\":%d,"
                        + "\"oldBodyRemoved\":%b,\"sameBody\":%b,\"mod\":%s}",
                kind, this.plots.loaded.size(), this.plots.loads - this.loads, this.plots.unloads - this.unloads, this.plots.seenAgain,
                this.plots.unknownUnloads, this.body.isRemoved(), this.body == this.find(level), Inside.json(Inside.describe(level))));
    }
}
